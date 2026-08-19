package com.coltstreamdeck.deck.core.net

import com.coltstreamdeck.deck.core.proto.Ack
import com.coltstreamdeck.deck.core.proto.ClaudeEvent
import com.coltstreamdeck.deck.core.proto.HostLogLine
import com.coltstreamdeck.deck.core.proto.PermissionRequest
import com.coltstreamdeck.deck.core.proto.PermissionResolved
import com.coltstreamdeck.deck.core.proto.ProfileData
import com.coltstreamdeck.deck.core.proto.StatePatch
import com.coltstreamdeck.deck.core.proto.Toast
import com.coltstreamdeck.deck.core.proto.Welcome

/** Anything a host connection can tell the rest of the app about. */
sealed interface DeckEvent {
    val hostId: String

    data class Connected(override val hostId: String, val welcome: Welcome) : DeckEvent
    data class Disconnected(override val hostId: String, val reason: String?) : DeckEvent
    data class Failed(override val hostId: String, val message: String, val fatal: Boolean) : DeckEvent
    data class Profiles(override val hostId: String, val data: ProfileData) : DeckEvent
    data class State(override val hostId: String, val patch: StatePatch) : DeckEvent
    data class Claude(override val hostId: String, val event: ClaudeEvent) : DeckEvent
    data class Permission(override val hostId: String, val request: PermissionRequest) : DeckEvent
    data class PermissionDone(override val hostId: String, val resolved: PermissionResolved) : DeckEvent
    data class Notice(override val hostId: String, val toast: Toast) : DeckEvent
    data class Log(override val hostId: String, val line: HostLogLine) : DeckEvent
    data class Acked(override val hostId: String, val id: String?, val ack: Ack) : DeckEvent
}
