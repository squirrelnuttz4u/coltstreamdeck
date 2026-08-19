package com.coltstreamdeck.deck.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/** Live overlay pushed by the host on top of a button's static definition. */
@Serializable
data class ButtonState(
    val label: String? = null,
    val sublabel: String? = null,
    val badge: String? = null,
    val color: String? = null,
    val textColor: String? = null,
    val icon: String? = null,
    val active: Boolean? = null,
    val progress: Float? = null,
    val disabled: Boolean? = null,
)

@Serializable
data class ButtonDef(
    val id: String = UUID.randomUUID().toString().take(8),
    /** Slot in the page grid, row-major from zero. */
    val index: Int = 0,
    val label: String? = null,
    val sublabel: String? = null,
    /** "mi:play_arrow", "emoji:🚀" or "text:CC". */
    val icon: String? = null,
    val color: String? = null,
    val textColor: String? = null,
    /** Send this button to a specific host instead of the active one. */
    val hostId: String? = null,
    val tap: Action? = null,
    val longPress: Action? = null,
    val doubleTap: Action? = null,
    val holdRepeat: Boolean = false,
    val holdRepeatMs: Int = 220,
    val confirm: Boolean = false,
    /** Host state key whose value is rendered as this button's badge. */
    val stateKey: String? = null,
) {
    val isEmpty: Boolean
        get() = tap == null && longPress == null && doubleTap == null && label.isNullOrBlank() && icon.isNullOrBlank()
}

@Serializable
data class Page(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String = "Page",
    val icon: String? = null,
    val rows: Int = 3,
    val cols: Int = 4,
    val buttons: List<ButtonDef> = emptyList(),
) {
    val slotCount: Int get() = rows * cols

    fun buttonAt(index: Int): ButtonDef? = buttons.firstOrNull { it.index == index }

    /** Replace or insert the button occupying [button].index. */
    fun withButton(button: ButtonDef): Page =
        copy(buttons = buttons.filterNot { it.index == button.index } + button)

    fun withoutButtonAt(index: Int): Page = copy(buttons = buttons.filterNot { it.index == index })

    /** Swap two slots, tolerating either side being empty. */
    fun swap(a: Int, b: Int): Page {
        if (a == b) return this
        val first = buttonAt(a)
        val second = buttonAt(b)
        val rest = buttons.filterNot { it.index == a || it.index == b }
        val moved = buildList {
            first?.let { add(it.copy(index = b)) }
            second?.let { add(it.copy(index = a)) }
        }
        return copy(buttons = rest + moved)
    }
}

@Serializable
data class ProfileMatch(
    val os: String? = null,
    val hostname: String? = null,
)

@Serializable
data class Profile(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String = "Profile",
    /** Monotonic revision for last-write-wins sync with the host. */
    val rev: Int = 1,
    val match: ProfileMatch? = null,
    val pages: List<Page> = listOf(Page(id = "main", name = "Main")),
) {
    fun page(id: String): Page? = pages.firstOrNull { it.id == id }

    fun withPage(page: Page): Profile =
        copy(pages = pages.map { if (it.id == page.id) page else it }, rev = rev + 1)
}

/** How the phone reaches a host. */
enum class Transport {
    /** Over the cable: the host installs `adb reverse`, so this is always loopback. */
    USB,

    /** Over Wi-Fi to an IP address. */
    LAN,
}

/** A machine this deck can drive. The app can hold several at once. */
@Serializable
data class HostDef(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String = "Host",
    val transport: Transport = Transport.USB,
    val address: String = "127.0.0.1",
    val port: Int = 8765,
    val token: String = "",
    val enabled: Boolean = true,
    /** Keep a connection open even when this host is not the active one. */
    val autoConnect: Boolean = true,
    /** Accent colour used for the host chip. */
    val color: String? = null,
) {
    val url: String get() = "ws://$effectiveAddress:$port/deck"

    /** USB always means loopback, whatever is stored in [address]. */
    val effectiveAddress: String get() = if (transport == Transport.USB) "127.0.0.1" else address

    val summary: String
        get() = when (transport) {
            Transport.USB -> "USB · 127.0.0.1:$port"
            Transport.LAN -> "Wi-Fi · $address:$port"
        }
}

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, UNAUTHORIZED, ERROR }

/** Everything the UI needs to know about one host connection. */
data class HostStatus(
    val host: HostDef,
    val state: ConnectionState = ConnectionState.DISCONNECTED,
    val hostName: String? = null,
    val os: String? = null,
    val capabilities: Set<String> = emptySet(),
    val transportReported: String? = null,
    val lastError: String? = null,
    val latencyMs: Long? = null,
    val retryInSeconds: Int? = null,
) {
    val isUsable: Boolean get() = state == ConnectionState.CONNECTED
}
