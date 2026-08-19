package com.coltstreamdeck.deck.core.proto

import com.coltstreamdeck.deck.core.model.Action
import com.coltstreamdeck.deck.core.model.ButtonState
import com.coltstreamdeck.deck.core.model.Profile
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Kotlin mirror of host/src/protocol.ts. Bump [PROTOCOL_VERSION] on both sides
 * together; the host closes the socket on a mismatch rather than guessing.
 */
const val PROTOCOL_VERSION = 1

/** Shared JSON codec. Lenient so a newer host cannot break an older phone. */
val DeckJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
    explicitNulls = false
    isLenient = true
}

@Serializable
data class Envelope(
    val v: Int = PROTOCOL_VERSION,
    val type: String,
    val id: String? = null,
    val re: String? = null,
    val ts: Long? = null,
    val payload: JsonElement? = null,
)

/* ------------------------------------------------------------------ */
/* Client -> host                                                      */
/* ------------------------------------------------------------------ */

@Serializable
data class Hello(
    val token: String,
    val deviceId: String,
    val deviceName: String,
    val appVersion: String,
    val androidRelease: String? = null,
    val screen: Screen? = null,
) {
    @Serializable
    data class Screen(val widthDp: Int, val heightDp: Int)
}

@Serializable
data class Press(
    val buttonId: String,
    val profileId: String,
    val pageId: String,
    val gesture: String,
    val action: Action? = null,
)

@Serializable
data class Run(val action: Action)

@Serializable
data class PermissionRespond(
    val requestId: String,
    val decision: String,
    val reason: String? = null,
)

@Serializable
data class TextSend(
    val text: String,
    val submit: Boolean = true,
    val route: String? = null,
)

@Serializable
data class ProfileActivate(val id: String)

@Serializable
data class ProfileSave(val profile: Profile)

/* ------------------------------------------------------------------ */
/* Host -> client                                                      */
/* ------------------------------------------------------------------ */

@Serializable
data class Welcome(
    val serverId: String = "",
    val hostId: String = "",
    val hostName: String = "",
    val os: String = "",
    val hostVersion: String = "",
    val protocol: Int = PROTOCOL_VERSION,
    val capabilities: List<String> = emptyList(),
    val activeProfileId: String = "",
    val transport: String = "unknown",
)

@Serializable
data class ProfileData(
    val profiles: List<Profile> = emptyList(),
    val activeProfileId: String = "",
)

@Serializable
data class StatePatch(
    val buttons: Map<String, ButtonState>? = null,
    val host: Map<String, JsonElement>? = null,
)

@Serializable
data class ClaudeEvent(
    val kind: String = "",
    val sessionId: String? = null,
    val cwd: String? = null,
    val tool: String? = null,
    val summary: String? = null,
    val detail: String? = null,
    val jobId: String? = null,
    val exitCode: Int? = null,
    val ok: Boolean? = null,
)

@Serializable
data class PermissionRequest(
    val requestId: String,
    val tool: String = "",
    val summary: String = "",
    val detail: String? = null,
    val cwd: String? = null,
    val sessionId: String? = null,
    val expiresAt: Long = 0L,
)

@Serializable
data class PermissionResolved(
    val requestId: String,
    val decision: String = "",
    val by: String? = null,
)

@Serializable
data class Toast(
    val level: String = "info",
    val text: String = "",
    val durationMs: Int? = null,
)

@Serializable
data class HostLogLine(
    val stream: String = "stdout",
    val line: String = "",
    val jobId: String? = null,
)

@Serializable
data class ProtocolError(
    @SerialName("code") val code: String = "",
    @SerialName("message") val message: String = "",
)

@Serializable
data class Ack(
    val ok: Boolean = true,
    val error: String? = null,
    val output: String? = null,
)

/** Message type constants, kept in one place so typos surface at compile time. */
object MsgType {
    const val HELLO = "hello"
    const val PING = "ping"
    const val PONG = "pong"
    const val PRESS = "press"
    const val RUN = "run"
    const val TEXT_SEND = "text.send"
    const val PROFILE_LIST = "profile.list"
    const val PROFILE_SAVE = "profile.save"
    const val PROFILE_ACTIVATE = "profile.activate"
    const val PROFILE_DATA = "profile.data"
    const val PERMISSION_RESPOND = "permission.respond"
    const val PERMISSION_REQUEST = "permission.request"
    const val PERMISSION_RESOLVED = "permission.resolved"
    const val STATE_SYNC = "state.sync"
    const val STATE_PATCH = "state.patch"
    const val CLAUDE_EVENT = "claude.event"
    const val WELCOME = "welcome"
    const val TOAST = "toast"
    const val LOG = "log"
    const val ERROR = "error"
    const val ACK = "ack"
}

/** Flatten a host telemetry map to displayable strings. */
fun Map<String, JsonElement>.asDisplayMap(): Map<String, String> = mapValues { (_, v) ->
    when (v) {
        is JsonPrimitive -> v.content
        is JsonObject -> v.toString()
        else -> v.toString()
    }
}
