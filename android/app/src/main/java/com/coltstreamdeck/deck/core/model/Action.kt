package com.coltstreamdeck.deck.core.model

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Where an input action should be delivered on the host.
 */
@Serializable
data class WindowTarget(
    val match: String? = null,
    val app: String? = null,
    val focus: Boolean? = null,
)

/**
 * One thing a button does.
 *
 * The wire format is the host's `Action` union (see host/src/protocol.ts): a
 * flat object with a `type` discriminator. Each subclass carries `type` as a
 * real property so encoding round-trips without polymorphic wrappers, and an
 * unrecognised type decodes to [Unknown] rather than throwing - a newer host
 * profile must never brick an older phone.
 */
@Serializable(with = ActionSerializer::class)
sealed class Action {
    abstract val type: String

    /** True when the phone executes this itself instead of forwarding it. */
    open val isLocal: Boolean get() = false

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Hotkey(
        val keys: String,
        val repeat: Int? = null,
        val delayMs: Int? = null,
        val target: WindowTarget? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "hotkey" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Text(
        val text: String,
        val mode: String? = null,
        val submit: Boolean? = null,
        val target: WindowTarget? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "text" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Shell(
        val command: String,
        val cwd: String? = null,
        val timeoutMs: Int? = null,
        val capture: Boolean? = null,
        val toast: Boolean? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "shell" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("claude.prompt")
    data class ClaudePrompt(
        val prompt: String,
        val submit: Boolean? = null,
        val route: String? = null,
        val session: String? = null,
        val cwd: String? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "claude.prompt" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("claude.slash")
    data class ClaudeSlash(
        val command: String,
        val args: String? = null,
        val submit: Boolean? = null,
        val route: String? = null,
        val session: String? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "claude.slash" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("claude.control")
    data class ClaudeControl(
        val control: String,
        val route: String? = null,
        val session: String? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "claude.control" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("claude.headless")
    data class ClaudeHeadless(
        val prompt: String,
        val cwd: String? = null,
        val model: String? = null,
        val allowedTools: List<String>? = null,
        val permissionMode: String? = null,
        val jobId: String? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "claude.headless" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("claude.cancel")
    data class ClaudeCancel(
        val jobId: String? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "claude.cancel" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Tmux(
        val session: String? = null,
        val keys: List<String>? = null,
        val literal: String? = null,
        val enter: Boolean? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "tmux" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Git(
        val op: String,
        val message: String? = null,
        val cwd: String? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "git" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("openUrl")
    data class OpenUrl(
        val url: String,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "openUrl" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("openApp")
    data class OpenApp(
        val app: String,
        val args: List<String>? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "openApp" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("focusWindow")
    data class FocusWindow(
        val target: WindowTarget,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "focusWindow" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Media(
        val key: String,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "media" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Delay(
        val ms: Int,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "delay" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Macro(
        val steps: List<Action>,
        val continueOnError: Boolean? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "macro" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Toggle(
        val on: List<Action>,
        val off: List<Action>,
        val stateKey: String? = null,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "toggle" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("setState")
    data class SetState(
        val buttonId: String,
        val state: ButtonState,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        companion object { const val TYPE = "setState" }
    }

    /* ---- device-local actions: never sent to the host ---- */

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("switchPage")
    data class SwitchPage(
        val pageId: String,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        override val isLocal: Boolean get() = true
        companion object { const val TYPE = "switchPage" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("switchProfile")
    data class SwitchProfile(
        val profileId: String,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        override val isLocal: Boolean get() = true
        companion object { const val TYPE = "switchProfile" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("switchHost")
    data class SwitchHost(
        val hostId: String,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        override val isLocal: Boolean get() = true
        companion object { const val TYPE = "switchHost" }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Noop(
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = TYPE,
    ) : Action() {
        override val isLocal: Boolean get() = true
        companion object { const val TYPE = "noop" }
    }

    /**
     * An action type this build does not know about. Kept so editing and
     * re-saving a profile written by a newer host does not silently drop
     * buttons; pressing one reports "unsupported on this app version".
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Unknown(
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) override val type: String = "unknown",
    ) : Action() {
        override val isLocal: Boolean get() = true
    }
}

/**
 * Dispatches on the `type` field, falling back to [Action.Unknown].
 *
 * Encoding uses each subclass's own serializer, which writes `type` because it
 * is declared with [EncodeDefault].
 */
object ActionSerializer : JsonContentPolymorphicSerializer<Action>(Action::class) {
    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<Action> {
        val type = element.jsonObject["type"]?.jsonPrimitive?.contentOrNull
        return when (type) {
            Action.Hotkey.TYPE -> Action.Hotkey.serializer()
            Action.Text.TYPE -> Action.Text.serializer()
            Action.Shell.TYPE -> Action.Shell.serializer()
            Action.ClaudePrompt.TYPE -> Action.ClaudePrompt.serializer()
            Action.ClaudeSlash.TYPE -> Action.ClaudeSlash.serializer()
            Action.ClaudeControl.TYPE -> Action.ClaudeControl.serializer()
            Action.ClaudeHeadless.TYPE -> Action.ClaudeHeadless.serializer()
            Action.ClaudeCancel.TYPE -> Action.ClaudeCancel.serializer()
            Action.Tmux.TYPE -> Action.Tmux.serializer()
            Action.Git.TYPE -> Action.Git.serializer()
            Action.OpenUrl.TYPE -> Action.OpenUrl.serializer()
            Action.OpenApp.TYPE -> Action.OpenApp.serializer()
            Action.FocusWindow.TYPE -> Action.FocusWindow.serializer()
            Action.Media.TYPE -> Action.Media.serializer()
            Action.Delay.TYPE -> Action.Delay.serializer()
            Action.Macro.TYPE -> Action.Macro.serializer()
            Action.Toggle.TYPE -> Action.Toggle.serializer()
            Action.SetState.TYPE -> Action.SetState.serializer()
            Action.SwitchPage.TYPE -> Action.SwitchPage.serializer()
            Action.SwitchProfile.TYPE -> Action.SwitchProfile.serializer()
            Action.SwitchHost.TYPE -> Action.SwitchHost.serializer()
            Action.Noop.TYPE -> Action.Noop.serializer()
            else -> Action.Unknown.serializer()
        }
    }
}

/** Short human label for an action, used in the editor and long-press hints. */
fun Action.describe(): String = when (this) {
    is Action.Hotkey -> "Key: $keys"
    is Action.Text -> "Type: ${text.take(28)}"
    is Action.Shell -> "Shell: ${command.take(28)}"
    is Action.ClaudePrompt -> "Prompt: ${prompt.take(28)}"
    is Action.ClaudeSlash -> "/$command"
    is Action.ClaudeControl -> "Claude: $control"
    is Action.ClaudeHeadless -> "Job: ${prompt.take(24)}"
    is Action.ClaudeCancel -> "Cancel job"
    is Action.Tmux -> "tmux: ${literal ?: keys?.joinToString(" ") ?: ""}"
    is Action.Git -> "git $op"
    is Action.OpenUrl -> "Open $url"
    is Action.OpenApp -> "Launch $app"
    is Action.FocusWindow -> "Focus ${target.app ?: target.match ?: "window"}"
    is Action.Media -> "Media: $key"
    is Action.Delay -> "Wait ${ms}ms"
    is Action.Macro -> "Macro (${steps.size} steps)"
    is Action.Toggle -> "Toggle"
    is Action.SetState -> "Set state of $buttonId"
    is Action.SwitchPage -> "Go to page"
    is Action.SwitchProfile -> "Switch profile"
    is Action.SwitchHost -> "Switch host"
    is Action.Noop -> "Nothing"
    is Action.Unknown -> "Unsupported ($type)"
}
