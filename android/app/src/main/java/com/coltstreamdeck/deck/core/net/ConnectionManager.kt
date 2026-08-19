package com.coltstreamdeck.deck.core.net

import com.coltstreamdeck.deck.core.model.Action
import com.coltstreamdeck.deck.core.model.ConnectionState
import com.coltstreamdeck.deck.core.model.HostDef
import com.coltstreamdeck.deck.core.model.HostStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Holds one [DeckConnection] per configured host and merges their event streams.
 *
 * The phone has a single USB port, so in practice one host is on the cable and
 * others are on Wi-Fi - but nothing here assumes that. Every enabled host keeps
 * its own socket, and a button can be routed to a specific host id, which is
 * what makes "this button builds on the Mac, that one runs tests on the PC"
 * work from one page.
 */
class ConnectionManager(
    private val scope: CoroutineScope,
    private val deviceId: String,
    private val deviceName: String,
    private val appVersion: String,
    private val androidRelease: String,
) {
    private val client: OkHttpClient = DeckConnection.defaultClient()
    private val connections = ConcurrentHashMap<String, DeckConnection>()
    private val statusJobs = ConcurrentHashMap<String, Job>()

    private val _statuses = MutableStateFlow<Map<String, HostStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, HostStatus>> = _statuses.asStateFlow()

    private val _events = MutableSharedFlow<DeckEvent>(replay = 0, extraBufferCapacity = 256)
    val events: SharedFlow<DeckEvent> = _events.asSharedFlow()

    private val _activeHostId = MutableStateFlow<String?>(null)
    val activeHostId: StateFlow<String?> = _activeHostId.asStateFlow()

    /** Reconcile live connections with the configured host list. */
    fun sync(hosts: List<HostDef>) {
        val wanted = hosts.associateBy { it.id }

        for (id in connections.keys.toList()) {
            if (id !in wanted) remove(id)
        }

        for (host in hosts) {
            val existing = connections[host.id]
            if (existing == null) {
                add(host)
            } else {
                existing.updateHost(host)
                if (host.enabled && host.autoConnect) existing.start() else existing.stop()
            }
        }

        val active = _activeHostId.value
        if (active == null || active !in wanted) {
            _activeHostId.value = hosts.firstOrNull { it.enabled }?.id
        }
        publish()
    }

    private fun add(host: HostDef) {
        val conn = DeckConnection(
            initialHost = host,
            scope = scope,
            deviceId = deviceId,
            deviceName = deviceName,
            appVersion = appVersion,
            androidRelease = androidRelease,
            client = client,
        )
        connections[host.id] = conn
        statusJobs[host.id] = scope.launch {
            launch { conn.status.collect { publish() } }
            launch { conn.events.collect { _events.emit(it) } }
        }
        if (host.enabled && host.autoConnect) conn.start()
    }

    private fun remove(id: String) {
        connections.remove(id)?.stop()
        statusJobs.remove(id)?.cancel()
    }

    private fun publish() {
        _statuses.value = connections.mapValues { (_, conn) -> conn.status.value }
    }

    fun setActive(hostId: String) {
        if (connections.containsKey(hostId)) _activeHostId.value = hostId
    }

    fun connection(hostId: String?): DeckConnection? {
        val id = hostId ?: _activeHostId.value ?: return null
        return connections[id]
    }

    /**
     * Resolve which connection a button should use.
     *
     * Falls back to the active host, and then - so a press is not simply
     * swallowed when the active host is asleep - to any single connected host.
     */
    fun resolve(preferredHostId: String?): DeckConnection? {
        preferredHostId?.let { id -> connections[id]?.let { return it } }
        connection(null)?.let { if (it.status.value.isUsable) return it }
        val connected = connections.values.filter { it.status.value.isUsable }
        return if (connected.size == 1) connected.first() else connection(null)
    }

    fun connectedCount(): Int = connections.values.count { it.status.value.isUsable }

    fun anyConnected(): Boolean = connectedCount() > 0

    fun reconnectAll() {
        connections.values.forEach { it.reconnectNow() }
    }

    fun startAll() {
        connections.values.forEach { if (it.hostDef.enabled && it.hostDef.autoConnect) it.start() }
    }

    fun stopAll() {
        connections.values.forEach { it.stop() }
    }

    /** Broadcast a permission answer; only the host holding that request acts on it. */
    fun respondPermission(hostId: String, requestId: String, decision: String) {
        connections[hostId]?.respondPermission(requestId, decision)
    }

    fun run(action: Action, hostId: String? = null): Boolean {
        val conn = resolve(hostId) ?: return false
        return conn.sendRun(action) != null
    }

    fun statusFor(hostId: String): HostStatus? = connections[hostId]?.status?.value

    fun shutdown() {
        connections.keys.toList().forEach { remove(it) }
        publish()
    }

    /** Coarse indicator for the status bar. */
    fun overallState(): ConnectionState {
        val states = connections.values.map { it.status.value.state }
        return when {
            states.any { it == ConnectionState.CONNECTED } -> ConnectionState.CONNECTED
            states.any { it == ConnectionState.CONNECTING } -> ConnectionState.CONNECTING
            states.any { it == ConnectionState.UNAUTHORIZED } -> ConnectionState.UNAUTHORIZED
            states.any { it == ConnectionState.ERROR } -> ConnectionState.ERROR
            else -> ConnectionState.DISCONNECTED
        }
    }
}
