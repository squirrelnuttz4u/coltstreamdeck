package com.coltstreamdeck.deck.core.net

import android.util.Log
import com.coltstreamdeck.deck.core.model.Action
import com.coltstreamdeck.deck.core.model.ConnectionState
import com.coltstreamdeck.deck.core.model.HostDef
import com.coltstreamdeck.deck.core.model.HostStatus
import com.coltstreamdeck.deck.core.model.Profile
import com.coltstreamdeck.deck.core.proto.Ack
import com.coltstreamdeck.deck.core.proto.ClaudeEvent
import com.coltstreamdeck.deck.core.proto.DeckJson
import com.coltstreamdeck.deck.core.proto.Envelope
import com.coltstreamdeck.deck.core.proto.Hello
import com.coltstreamdeck.deck.core.proto.HostLogLine
import com.coltstreamdeck.deck.core.proto.MsgType
import com.coltstreamdeck.deck.core.proto.PROTOCOL_VERSION
import com.coltstreamdeck.deck.core.proto.PermissionRequest
import com.coltstreamdeck.deck.core.proto.PermissionRespond
import com.coltstreamdeck.deck.core.proto.PermissionResolved
import com.coltstreamdeck.deck.core.proto.Press
import com.coltstreamdeck.deck.core.proto.ProfileActivate
import com.coltstreamdeck.deck.core.proto.ProfileData
import com.coltstreamdeck.deck.core.proto.ProfileSave
import com.coltstreamdeck.deck.core.proto.ProtocolError
import com.coltstreamdeck.deck.core.proto.Run
import com.coltstreamdeck.deck.core.proto.StatePatch
import com.coltstreamdeck.deck.core.proto.TextSend
import com.coltstreamdeck.deck.core.proto.Toast
import com.coltstreamdeck.deck.core.proto.Welcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.random.Random

private const val TAG = "DeckConnection"

/**
 * One host, one socket.
 *
 * Reconnects on its own with capped exponential backoff, because the USB path
 * drops every time the cable is nudged or the daemon restarts, and the deck
 * needs to come back without the user touching anything. Backoff resets as soon
 * as a `welcome` lands, so a flaky cable does not push the retry interval to a
 * minute.
 *
 * Authentication failures are terminal: retrying a rejected token just burns
 * battery, so the connection parks in [ConnectionState.UNAUTHORIZED] until the
 * user fixes the host entry.
 */
class DeckConnection(
    initialHost: HostDef,
    private val scope: CoroutineScope,
    private val deviceId: String,
    private val deviceName: String,
    private val appVersion: String,
    private val androidRelease: String,
    private val client: OkHttpClient = defaultClient(),
) {
    private val _status = MutableStateFlow(HostStatus(initialHost))
    val status: StateFlow<HostStatus> = _status.asStateFlow()

    private val _events = MutableSharedFlow<DeckEvent>(replay = 0, extraBufferCapacity = 128)
    val events: SharedFlow<DeckEvent> = _events.asSharedFlow()

    @Volatile
    private var host: HostDef = initialHost

    @Volatile
    private var socket: WebSocket? = null

    private var loop: Job? = null
    private var attempt = 0

    @Volatile
    private var wantConnected = false

    @Volatile
    private var lastPingSentAt = 0L

    val hostId: String get() = host.id
    val hostDef: HostDef get() = host

    fun start() {
        if (loop?.isActive == true) return
        wantConnected = true
        loop = scope.launch { runLoop() }
    }

    fun stop() {
        wantConnected = false
        loop?.cancel()
        loop = null
        socket?.close(1000, "client stopping")
        socket = null
        update { it.copy(state = ConnectionState.DISCONNECTED, retryInSeconds = null) }
    }

    /** Apply an edited host entry; reconnects when the endpoint actually moved. */
    fun updateHost(next: HostDef) {
        val moved = next.url != host.url || next.token != host.token
        host = next
        update { it.copy(host = next) }
        if (moved && wantConnected) {
            attempt = 0
            socket?.close(1000, "host reconfigured")
        }
    }

    /** Drop backoff and try again right now. */
    fun reconnectNow() {
        attempt = 0
        socket?.close(1000, "manual reconnect")
        if (!wantConnected) start()
    }

    private suspend fun runLoop() {
        while (scope.isActive && wantConnected) {
            if (!host.enabled) {
                update { it.copy(state = ConnectionState.DISCONNECTED) }
                delay(2_000)
                continue
            }
            val terminal = connectOnce()
            if (!wantConnected) break
            if (terminal) {
                // Bad token or protocol mismatch: stop hammering the host.
                return
            }
            val wait = backoffMillis(attempt++)
            update { it.copy(retryInSeconds = ((wait + 999) / 1000).toInt()) }
            countdown(wait)
        }
    }

    private suspend fun countdown(totalMs: Long) {
        var remaining = totalMs
        while (remaining > 0 && wantConnected && scope.isActive) {
            val step = min(1_000L, remaining)
            delay(step)
            remaining -= step
            update { it.copy(retryInSeconds = ((remaining + 999) / 1000).toInt()) }
        }
        update { it.copy(retryInSeconds = null) }
    }

    /** Returns true when the failure is terminal and the loop should give up. */
    private suspend fun connectOnce(): Boolean {
        update { it.copy(state = ConnectionState.CONNECTING, lastError = null) }
        val target = host
        val request = Request.Builder().url(target.url).build()

        var terminal = false
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "socket open to ${target.url}")
                send(
                    webSocket,
                    MsgType.HELLO,
                    Hello.serializer(),
                    Hello(
                        token = target.token,
                        deviceId = deviceId,
                        deviceName = deviceName,
                        appVersion = appVersion,
                        androidRelease = androidRelease,
                    ),
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val env = runCatching { DeckJson.decodeFromString(Envelope.serializer(), text) }.getOrNull()
                if (env == null) {
                    Log.w(TAG, "undecodable frame: ${text.take(160)}")
                    return
                }
                if (handle(env) == HandleResult.TERMINAL) {
                    terminal = true
                    webSocket.close(1000, "terminal")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val message = t.message ?: t::class.java.simpleName
                Log.w(TAG, "socket failure for ${target.name}: $message")
                update { it.copy(state = ConnectionState.ERROR, lastError = friendlyError(message)) }
                emit(DeckEvent.Failed(target.id, friendlyError(message), fatal = false))
                socket = null
                done.complete(Unit)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.i(TAG, "socket closed (${code}) ${reason}")
                if (!terminal) {
                    update { it.copy(state = ConnectionState.DISCONNECTED) }
                }
                emit(DeckEvent.Disconnected(target.id, reason.ifBlank { null }))
                socket = null
                done.complete(Unit)
            }
        }

        val ws = client.newWebSocket(request, listener)
        socket = ws

        val pinger = scope.launch {
            while (isActive) {
                delay(15_000)
                lastPingSentAt = System.currentTimeMillis()
                sendBare(ws, MsgType.PING)
            }
        }

        try {
            done.await()
        } finally {
            pinger.cancel()
            ws.cancel()
            socket = null
        }
        return terminal
    }

    private enum class HandleResult { OK, TERMINAL }

    private fun handle(env: Envelope): HandleResult {
        val payload = env.payload
        when (env.type) {
            MsgType.WELCOME -> {
                val welcome = decode(payload, Welcome.serializer()) ?: return HandleResult.OK
                attempt = 0
                update {
                    it.copy(
                        state = ConnectionState.CONNECTED,
                        hostName = welcome.hostName,
                        os = welcome.os,
                        capabilities = welcome.capabilities.toSet(),
                        transportReported = welcome.transport,
                        lastError = null,
                        retryInSeconds = null,
                    )
                }
                emit(DeckEvent.Connected(host.id, welcome))
            }

            MsgType.PONG -> {
                if (lastPingSentAt > 0) {
                    val rtt = System.currentTimeMillis() - lastPingSentAt
                    update { it.copy(latencyMs = rtt) }
                }
            }

            MsgType.PROFILE_DATA ->
                decode(payload, ProfileData.serializer())?.let { emit(DeckEvent.Profiles(host.id, it)) }

            MsgType.STATE_PATCH ->
                decode(payload, StatePatch.serializer())?.let { emit(DeckEvent.State(host.id, it)) }

            MsgType.CLAUDE_EVENT ->
                decode(payload, ClaudeEvent.serializer())?.let { emit(DeckEvent.Claude(host.id, it)) }

            MsgType.PERMISSION_REQUEST ->
                decode(payload, PermissionRequest.serializer())?.let { emit(DeckEvent.Permission(host.id, it)) }

            MsgType.PERMISSION_RESOLVED ->
                decode(payload, PermissionResolved.serializer())?.let { emit(DeckEvent.PermissionDone(host.id, it)) }

            MsgType.TOAST ->
                decode(payload, Toast.serializer())?.let { emit(DeckEvent.Notice(host.id, it)) }

            MsgType.LOG ->
                decode(payload, HostLogLine.serializer())?.let { emit(DeckEvent.Log(host.id, it)) }

            MsgType.ACK ->
                decode(payload, Ack.serializer())?.let { emit(DeckEvent.Acked(host.id, env.re, it)) }

            MsgType.ERROR -> {
                val err = decode(payload, ProtocolError.serializer()) ?: return HandleResult.OK
                Log.w(TAG, "host error ${err.code}: ${err.message}")
                val fatal = err.code == "badToken" || err.code == "protocolMismatch"
                update {
                    it.copy(
                        state = if (fatal) ConnectionState.UNAUTHORIZED else it.state,
                        lastError = err.message,
                    )
                }
                emit(DeckEvent.Failed(host.id, err.message, fatal))
                if (fatal) return HandleResult.TERMINAL
            }
        }
        return HandleResult.OK
    }

    /* ------------------------------------------------------------------ */
    /* Outbound                                                            */
    /* ------------------------------------------------------------------ */

    fun sendPress(press: Press): String? = sendTracked(MsgType.PRESS, Press.serializer(), press)

    fun sendRun(action: Action): String? = sendTracked(MsgType.RUN, Run.serializer(), Run(action))

    fun sendText(text: String, submit: Boolean, route: String? = null): String? =
        sendTracked(MsgType.TEXT_SEND, TextSend.serializer(), TextSend(text, submit, route))

    fun respondPermission(requestId: String, decision: String) {
        val ws = socket ?: return
        send(ws, MsgType.PERMISSION_RESPOND, PermissionRespond.serializer(), PermissionRespond(requestId, decision))
    }

    fun requestProfiles() {
        val ws = socket ?: return
        sendBare(ws, MsgType.PROFILE_LIST)
    }

    fun saveProfile(profile: Profile) {
        val ws = socket ?: return
        send(ws, MsgType.PROFILE_SAVE, ProfileSave.serializer(), ProfileSave(profile))
    }

    fun activateProfile(id: String) {
        val ws = socket ?: return
        send(ws, MsgType.PROFILE_ACTIVATE, ProfileActivate.serializer(), ProfileActivate(id))
    }

    fun syncState() {
        val ws = socket ?: return
        sendBare(ws, MsgType.STATE_SYNC)
    }

    private fun <T> sendTracked(type: String, serializer: KSerializer<T>, payload: T): String? {
        val ws = socket ?: return null
        val id = UUID.randomUUID().toString().take(8)
        send(ws, type, serializer, payload, id)
        return id
    }

    private fun <T> send(ws: WebSocket, type: String, serializer: KSerializer<T>, payload: T, id: String? = null) {
        write(ws, type, DeckJson.encodeToJsonElement(serializer, payload), id)
    }

    /** A frame with no payload, e.g. ping / profile.list / state.sync. */
    private fun sendBare(ws: WebSocket, type: String, id: String? = null) {
        write(ws, type, null, id)
    }

    private fun write(ws: WebSocket, type: String, element: JsonElement?, id: String?) {
        val env = Envelope(v = PROTOCOL_VERSION, type = type, id = id, ts = System.currentTimeMillis(), payload = element)
        if (!ws.send(DeckJson.encodeToString(Envelope.serializer(), env))) {
            Log.w(TAG, "send queue rejected a $type frame")
        }
    }

    private fun <T> decode(element: JsonElement?, serializer: KSerializer<T>): T? {
        if (element == null) return null
        return runCatching { DeckJson.decodeFromJsonElement(serializer, element) }
            .onFailure { Log.w(TAG, "failed to decode payload: ${it.message}") }
            .getOrNull()
    }

    private fun emit(event: DeckEvent) {
        if (!_events.tryEmit(event)) {
            scope.launch { _events.emit(event) }
        }
    }

    private fun update(block: (HostStatus) -> HostStatus) {
        _status.value = block(_status.value).copy(host = host)
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            // No read timeout: an idle deck is normal, liveness comes from pings.
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        /** 0.5s, 1s, 2s, 4s, 8s, capped at 15s, with jitter to avoid lockstep retries. */
        fun backoffMillis(attempt: Int): Long {
            val base = min(15_000L, 500L * (1L shl min(attempt, 5)))
            return base + Random.nextLong(0, 400)
        }

        fun friendlyError(raw: String): String = when {
            raw.contains("ECONNREFUSED", true) || raw.contains("failed to connect", true) ->
                "No host listening. Is the daemon running and `adb reverse` installed?"
            raw.contains("EHOSTUNREACH", true) || raw.contains("unreachable", true) ->
                "Host unreachable on this network."
            raw.contains("timeout", true) -> "Connection timed out."
            else -> raw
        }
    }
}
