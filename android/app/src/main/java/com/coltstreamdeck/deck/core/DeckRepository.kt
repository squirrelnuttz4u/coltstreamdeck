package com.coltstreamdeck.deck.core

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.coltstreamdeck.deck.BuildConfig
import com.coltstreamdeck.deck.core.model.Action
import com.coltstreamdeck.deck.core.model.ButtonDef
import com.coltstreamdeck.deck.core.model.ButtonState
import com.coltstreamdeck.deck.core.model.HostDef
import com.coltstreamdeck.deck.core.model.HostStatus
import com.coltstreamdeck.deck.core.model.Page
import com.coltstreamdeck.deck.core.model.Profile
import com.coltstreamdeck.deck.core.net.ConnectionManager
import com.coltstreamdeck.deck.core.net.DeckEvent
import com.coltstreamdeck.deck.core.proto.ClaudeEvent
import com.coltstreamdeck.deck.core.proto.PermissionRequest
import com.coltstreamdeck.deck.core.proto.Press
import com.coltstreamdeck.deck.core.proto.asDisplayMap
import com.coltstreamdeck.deck.core.store.DeckSettings
import com.coltstreamdeck.deck.core.store.DeckStore
import com.coltstreamdeck.deck.core.store.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers

private const val TAG = "DeckRepository"
private const val MAX_LOG_LINES = 300
private const val MAX_ACTIVITY = 60

/** A permission card awaiting an answer, tagged with the host that asked. */
data class PendingPermission(
    val hostId: String,
    val request: PermissionRequest,
)

/** One line in the activity feed. */
data class ActivityEntry(
    val text: String,
    val kind: String,
    val at: Long = System.currentTimeMillis(),
)

/**
 * Owns every piece of long-lived state: stored profiles and hosts, live
 * connections, host-pushed button state, permission cards and the activity
 * feed. The UI layer reads flows from here and never touches sockets directly.
 */
class DeckRepository(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val appContext = context.applicationContext
    val store = DeckStore(appContext)
    val settingsStore = SettingsStore(appContext)

    private val deviceId: String = runCatching {
        Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "coltdeck-unknown"

    val connections = ConnectionManager(
        scope = scope,
        deviceId = deviceId,
        deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
        appVersion = BuildConfig.VERSION_NAME,
        androidRelease = Build.VERSION.RELEASE ?: "",
    )

    val profiles: StateFlow<List<Profile>> get() = store.profiles
    val hosts: StateFlow<List<HostDef>> get() = store.hosts
    val hostStatuses: StateFlow<Map<String, HostStatus>> get() = connections.statuses
    val activeHostId: StateFlow<String?> get() = connections.activeHostId

    private val _settings = MutableStateFlow(DeckSettings())
    val settings: StateFlow<DeckSettings> = _settings.asStateFlow()

    private val _activeProfileId = MutableStateFlow("")
    val activeProfileId: StateFlow<String> = _activeProfileId.asStateFlow()

    private val _activePageId = MutableStateFlow("")
    val activePageId: StateFlow<String> = _activePageId.asStateFlow()

    /** Host-pushed overlays, keyed by button id. */
    private val _buttonStates = MutableStateFlow<Map<String, ButtonState>>(emptyMap())
    val buttonStates: StateFlow<Map<String, ButtonState>> = _buttonStates.asStateFlow()

    /** Host telemetry (claude.status, git.branch, ...), keyed by host id. */
    private val _hostTelemetry = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
    val hostTelemetry: StateFlow<Map<String, Map<String, String>>> = _hostTelemetry.asStateFlow()

    private val _permissions = MutableStateFlow<List<PendingPermission>>(emptyList())
    val permissions: StateFlow<List<PendingPermission>> = _permissions.asStateFlow()

    private val _activity = MutableStateFlow<List<ActivityEntry>>(emptyList())
    val activity: StateFlow<List<ActivityEntry>> = _activity.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    @Volatile
    private var started = false

    fun start() {
        if (started) return
        started = true

        scope.launch {
            store.load()
            connections.sync(store.hosts.value)
        }

        scope.launch {
            settingsStore.settings.collect { s ->
                _settings.value = s
                if (_activeProfileId.value.isEmpty() && s.activeProfileId.isNotEmpty()) {
                    _activeProfileId.value = s.activeProfileId
                }
                if (_activePageId.value.isEmpty() && s.activePageId.isNotEmpty()) {
                    _activePageId.value = s.activePageId
                }
            }
        }

        // Keep connections aligned with the stored host list.
        scope.launch { store.hosts.collect { connections.sync(it) } }

        // Default the active profile/page once profiles are available.
        scope.launch {
            combine(store.profiles, _activeProfileId) { profiles, active -> profiles to active }
                .collect { (profiles, active) ->
                    if (profiles.isEmpty()) return@collect
                    val resolved = profiles.firstOrNull { it.id == active } ?: profiles.first()
                    if (resolved.id != active) _activeProfileId.value = resolved.id
                    if (resolved.pages.none { it.id == _activePageId.value }) {
                        _activePageId.value = resolved.pages.firstOrNull()?.id ?: ""
                    }
                }
        }

        scope.launch { connections.events.collect(::onEvent) }
    }

    private suspend fun onEvent(event: DeckEvent) {
        when (event) {
            is DeckEvent.Connected -> {
                pushActivity("${event.welcome.hostName} connected (${event.welcome.os})", "connect")
                connections.connection(event.hostId)?.syncState()
            }

            is DeckEvent.Disconnected -> pushActivity("${nameOf(event.hostId)} disconnected", "disconnect")

            is DeckEvent.Failed ->
                pushActivity("${nameOf(event.hostId)}: ${event.message}", if (event.fatal) "error" else "warn")

            is DeckEvent.Profiles -> store.mergeFromHost(event.data.profiles)

            is DeckEvent.State -> {
                event.patch.buttons?.let { patch ->
                    _buttonStates.value = _buttonStates.value.toMutableMap().apply {
                        for ((id, state) in patch) this[id] = merge(this[id], state)
                    }
                }
                event.patch.host?.let { telemetry ->
                    val current = _hostTelemetry.value.toMutableMap()
                    val existing = current[event.hostId].orEmpty().toMutableMap()
                    existing.putAll(telemetry.asDisplayMap())
                    current[event.hostId] = existing
                    _hostTelemetry.value = current
                }
            }

            is DeckEvent.Claude -> onClaudeEvent(event.event)

            is DeckEvent.Permission -> {
                _permissions.value = _permissions.value
                    .filterNot { it.request.requestId == event.request.requestId } +
                    PendingPermission(event.hostId, event.request)
                pushActivity("permission: ${event.request.tool} - ${event.request.summary}", "permission")
            }

            is DeckEvent.PermissionDone -> {
                _permissions.value = _permissions.value.filterNot { it.request.requestId == event.resolved.requestId }
            }

            is DeckEvent.Notice -> {
                _toasts.tryEmit(event.toast.text)
                if (event.toast.level == "error" || event.toast.level == "warn") {
                    pushActivity(event.toast.text, event.toast.level)
                }
            }

            is DeckEvent.Log -> appendLog(event.line.line)

            is DeckEvent.Acked -> {
                if (!event.ack.ok) {
                    val message = event.ack.error ?: "action failed"
                    _toasts.tryEmit(message)
                    pushActivity(message, "error")
                }
            }
        }
    }

    private fun onClaudeEvent(event: ClaudeEvent) {
        val text = when (event.kind) {
            "sessionStart" -> "session started${event.cwd?.let { " in ${it.substringAfterLast('/')}" } ?: ""}"
            "sessionEnd" -> "session ended"
            "userPrompt" -> "prompt: ${event.summary.orEmpty().take(80)}"
            "preTool" -> "${event.tool}: ${event.summary.orEmpty().take(80)}"
            "postTool" -> null // too chatty for the feed; state already reflects it
            "notification" -> event.summary ?: "Claude needs attention"
            "stop" -> "turn finished"
            "compact" -> event.summary ?: "compacting"
            "headlessOutput" -> event.summary
            "headlessDone" -> "job ${event.jobId}: ${event.summary}"
            else -> event.summary
        }
        if (!text.isNullOrBlank()) pushActivity(text, event.kind)
    }

    private fun merge(old: ButtonState?, new: ButtonState): ButtonState {
        if (old == null) return new
        return ButtonState(
            label = new.label ?: old.label,
            sublabel = new.sublabel ?: old.sublabel,
            badge = new.badge ?: old.badge,
            color = new.color ?: old.color,
            textColor = new.textColor ?: old.textColor,
            icon = new.icon ?: old.icon,
            active = new.active ?: old.active,
            progress = new.progress ?: old.progress,
            disabled = new.disabled ?: old.disabled,
        )
    }

    private fun pushActivity(text: String, kind: String) {
        _activity.value = (listOf(ActivityEntry(text, kind)) + _activity.value).take(MAX_ACTIVITY)
    }

    private fun appendLog(line: String) {
        _log.value = (_log.value + line).takeLast(MAX_LOG_LINES)
    }

    private fun nameOf(hostId: String): String =
        hosts.value.firstOrNull { it.id == hostId }?.name ?: hostId

    /* ------------------------------------------------------------------ */
    /* Actions from the UI                                                 */
    /* ------------------------------------------------------------------ */

    fun activeProfile(): Profile? =
        profiles.value.firstOrNull { it.id == _activeProfileId.value } ?: profiles.value.firstOrNull()

    fun activePage(): Page? {
        val profile = activeProfile() ?: return null
        return profile.pages.firstOrNull { it.id == _activePageId.value } ?: profile.pages.firstOrNull()
    }

    fun selectProfile(id: String) {
        _activeProfileId.value = id
        val first = profiles.value.firstOrNull { it.id == id }?.pages?.firstOrNull()?.id
        if (first != null) _activePageId.value = first
        scope.launch { settingsStore.update { it.activeProfileId = id } }
    }

    fun selectPage(id: String) {
        _activePageId.value = id
        scope.launch { settingsStore.update { it.activePageId = id } }
    }

    fun selectHost(id: String) = connections.setActive(id)

    /**
     * Run a button's action.
     *
     * Local actions (page/profile/host switches) never leave the phone.
     * Everything else is forwarded with the action inlined, so the host does
     * not need its profile copy to match the phone's.
     */
    fun press(button: ButtonDef, gesture: Gesture): PressOutcome {
        val action = when (gesture) {
            Gesture.TAP, Gesture.REPEAT -> button.tap
            Gesture.LONG -> button.longPress ?: button.tap
            Gesture.DOUBLE -> button.doubleTap ?: button.tap
        } ?: return PressOutcome.NoAction

        if (action.isLocal) {
            applyLocal(action)
            return PressOutcome.Local
        }

        val conn = connections.resolve(button.hostId) ?: return PressOutcome.NoHost
        if (!conn.status.value.isUsable) return PressOutcome.NoHost

        val sent = conn.sendPress(
            Press(
                buttonId = button.id,
                profileId = _activeProfileId.value,
                pageId = _activePageId.value,
                gesture = gesture.wire,
                action = action,
            ),
        )
        return if (sent != null) PressOutcome.Sent(conn.hostId) else PressOutcome.NoHost
    }

    private fun applyLocal(action: Action) {
        when (action) {
            is Action.SwitchPage -> selectPage(action.pageId)
            is Action.SwitchProfile -> selectProfile(action.profileId)
            is Action.SwitchHost -> selectHost(action.hostId)
            is Action.Noop -> Unit
            is Action.Unknown -> _toasts.tryEmit("This build does not support \"${action.type}\"")
            else -> Log.w(TAG, "applyLocal called with a non-local action: ${action.type}")
        }
    }

    fun sendFreeText(text: String, submit: Boolean, hostId: String? = null): Boolean {
        val conn = connections.resolve(hostId) ?: return false
        return conn.sendText(text, submit) != null
    }

    fun respondPermission(pending: PendingPermission, decision: String) {
        connections.respondPermission(pending.hostId, pending.request.requestId, decision)
        _permissions.value = _permissions.value.filterNot { it.request.requestId == pending.request.requestId }
    }

    fun saveProfile(profile: Profile, pushToHost: Boolean = true) {
        scope.launch {
            store.saveProfile(profile)
            if (pushToHost) {
                connections.connection(null)?.saveProfile(profile)
            }
        }
    }

    fun deleteProfile(id: String) = scope.launch { store.deleteProfile(id) }

    fun saveHost(host: HostDef) = scope.launch { store.saveHost(host) }

    fun deleteHost(id: String) = scope.launch { store.deleteHost(id) }

    fun updateSettings(block: (SettingsStore.MutablePrefs) -> Unit) {
        scope.launch { settingsStore.update(block) }
    }

    fun clearLog() {
        _log.value = emptyList()
    }

    /** Surface a message that originated on the phone, not from a host. */
    fun toastLocal(text: String) {
        _toasts.tryEmit(text)
    }

    fun reconnectAll() = connections.reconnectAll()

    fun onAppForeground() = connections.startAll()

    fun shutdown() = connections.shutdown()

    enum class Gesture(val wire: String) {
        TAP("tap"), LONG("long"), DOUBLE("double"), REPEAT("repeat")
    }

    sealed interface PressOutcome {
        data class Sent(val hostId: String) : PressOutcome
        data object Local : PressOutcome
        data object NoHost : PressOutcome
        data object NoAction : PressOutcome
    }

    companion object {
        @Volatile
        private var instance: DeckRepository? = null

        /** Single instance shared by the activity and the foreground service. */
        fun get(context: Context): DeckRepository =
            instance ?: synchronized(this) {
                instance ?: DeckRepository(context).also {
                    instance = it
                    it.start()
                }
            }
    }
}
