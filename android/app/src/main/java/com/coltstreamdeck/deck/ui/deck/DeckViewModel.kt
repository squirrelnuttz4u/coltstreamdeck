package com.coltstreamdeck.deck.ui.deck

import android.app.Application
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.coltstreamdeck.deck.core.ActivityEntry
import com.coltstreamdeck.deck.core.DeckRepository
import com.coltstreamdeck.deck.core.PendingPermission
import com.coltstreamdeck.deck.core.model.ButtonDef
import com.coltstreamdeck.deck.core.model.ConnectionState
import com.coltstreamdeck.deck.core.model.HostDef
import com.coltstreamdeck.deck.core.model.HostStatus
import com.coltstreamdeck.deck.core.model.Page
import com.coltstreamdeck.deck.core.model.Profile
import com.coltstreamdeck.deck.core.store.DeckSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything the deck screen renders, in one snapshot. */
data class DeckUiState(
    val profiles: List<Profile> = emptyList(),
    val profile: Profile? = null,
    val page: Page? = null,
    val hosts: List<HostDef> = emptyList(),
    val statuses: Map<String, HostStatus> = emptyMap(),
    val activeHostId: String? = null,
    val settings: DeckSettings = DeckSettings(),
    val permissions: List<PendingPermission> = emptyList(),
    val activity: List<ActivityEntry> = emptyList(),
    val telemetry: Map<String, String> = emptyMap(),
    val log: List<String> = emptyList(),
) {
    val connection: ConnectionState
        get() = when {
            statuses.values.any { it.state == ConnectionState.CONNECTED } -> ConnectionState.CONNECTED
            statuses.values.any { it.state == ConnectionState.CONNECTING } -> ConnectionState.CONNECTING
            statuses.values.any { it.state == ConnectionState.UNAUTHORIZED } -> ConnectionState.UNAUTHORIZED
            statuses.values.any { it.state == ConnectionState.ERROR } -> ConnectionState.ERROR
            else -> ConnectionState.DISCONNECTED
        }

    val connectedHosts: List<HostStatus>
        get() = statuses.values.filter { it.state == ConnectionState.CONNECTED }
}

class DeckViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = DeckRepository.get(app)

    /** Pending confirmation dialog, when a button is marked `confirm`. */
    private val _confirming = MutableStateFlow<ButtonDef?>(null)
    val confirming: StateFlow<ButtonDef?> = _confirming

    private val _editMode = MutableStateFlow(false)
    val editMode: StateFlow<Boolean> = _editMode

    val buttonStates = repo.buttonStates
    val toasts = repo.toasts

    val uiState: StateFlow<DeckUiState> = combine(
        combine(repo.profiles, repo.activeProfileId, repo.activePageId) { profiles, pid, pageId ->
            val profile = profiles.firstOrNull { it.id == pid } ?: profiles.firstOrNull()
            Triple(profiles, profile, profile?.pages?.firstOrNull { it.id == pageId } ?: profile?.pages?.firstOrNull())
        },
        combine(repo.hosts, repo.hostStatuses, repo.activeHostId) { hosts, statuses, active ->
            Triple(hosts, statuses, active)
        },
        repo.settings,
        combine(repo.permissions, repo.activity, repo.log) { perms, activity, log ->
            Triple(perms, activity, log)
        },
        repo.hostTelemetry,
    ) { profileBits, hostBits, settings, feedBits, telemetry ->
        val (profiles, profile, page) = profileBits
        val (hosts, statuses, activeHost) = hostBits
        val (permissions, activity, log) = feedBits
        DeckUiState(
            profiles = profiles,
            profile = profile,
            page = page,
            hosts = hosts,
            statuses = statuses,
            activeHostId = activeHost,
            settings = settings,
            permissions = permissions,
            activity = activity,
            telemetry = activeHost?.let { telemetry[it] } ?: telemetry.values.firstOrNull().orEmpty(),
            log = log,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DeckUiState())

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = app.getSystemService(VibratorManager::class.java)
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            app.getSystemService(Vibrator::class.java)
        }
    }

    fun setEditMode(on: Boolean) {
        _editMode.value = on
    }

    fun onButtonGesture(button: ButtonDef, gesture: DeckRepository.Gesture) {
        val needsConfirm = button.confirm || (uiState.value.settings.confirmAll && isDestructive(button))
        if (needsConfirm && gesture != DeckRepository.Gesture.REPEAT) {
            _confirming.value = button
            return
        }
        dispatch(button, gesture)
    }

    fun confirm(button: ButtonDef) {
        _confirming.value = null
        dispatch(button, DeckRepository.Gesture.TAP)
    }

    fun cancelConfirm() {
        _confirming.value = null
    }

    private fun dispatch(button: ButtonDef, gesture: DeckRepository.Gesture) {
        when (repo.press(button, gesture)) {
            is DeckRepository.PressOutcome.NoHost -> repo.toastLocal("No host connected")
            is DeckRepository.PressOutcome.NoAction -> Unit
            else -> Unit
        }
    }

    /** Buttons that push, delete or clear get a confirmation under "confirm all". */
    private fun isDestructive(button: ButtonDef): Boolean {
        val text = listOfNotNull(button.label, button.sublabel).joinToString(" ").lowercase()
        return listOf("push", "delete", "clear", "reset", "drop", "force").any { it in text }
    }

    fun haptic() {
        val settings = uiState.value.settings
        if (!settings.haptics) return
        val v = vibrator ?: return
        val ms = when (settings.hapticStrength) {
            0 -> return
            1 -> 8L
            3 -> 30L
            else -> 16L
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(ms)
        }
    }

    fun selectPage(id: String) = repo.selectPage(id)
    fun selectProfile(id: String) = repo.selectProfile(id)
    fun selectHost(id: String) = repo.selectHost(id)
    fun reconnect() = repo.reconnectAll()

    fun respond(pending: PendingPermission, decision: String) = repo.respondPermission(pending, decision)

    fun sendText(text: String, submit: Boolean) = repo.sendFreeText(text, submit)

    fun saveProfile(profile: Profile) = repo.saveProfile(profile)

    fun saveHost(host: HostDef) {
        repo.saveHost(host)
    }

    fun deleteHost(id: String) {
        repo.deleteHost(id)
    }

    fun clearLog() = repo.clearLog()

    /** Badge text for a button bound to a host telemetry key. */
    fun badgeFor(button: ButtonDef, state: DeckUiState): String? {
        val key = button.stateKey ?: return null
        return state.telemetry[key]?.takeIf { it.isNotBlank() }
    }
}
