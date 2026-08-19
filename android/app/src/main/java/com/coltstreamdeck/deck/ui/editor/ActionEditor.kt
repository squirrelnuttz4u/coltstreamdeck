package com.coltstreamdeck.deck.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coltstreamdeck.deck.core.model.Action
import com.coltstreamdeck.deck.core.model.WindowTarget

/** Action kinds offered in the picker, in the order they are worth reaching for. */
private val ACTION_KINDS = listOf(
    Action.ClaudePrompt.TYPE to "Claude prompt",
    Action.ClaudeControl.TYPE to "Claude control",
    Action.ClaudeSlash.TYPE to "Slash command",
    Action.ClaudeHeadless.TYPE to "Headless job",
    Action.ClaudeCancel.TYPE to "Cancel job",
    Action.Hotkey.TYPE to "Hotkey",
    Action.Text.TYPE to "Type text",
    Action.Shell.TYPE to "Shell command",
    Action.Git.TYPE to "Git",
    Action.Media.TYPE to "Media key",
    Action.FocusWindow.TYPE to "Focus window",
    Action.OpenUrl.TYPE to "Open URL",
    Action.OpenApp.TYPE to "Launch app",
    Action.Tmux.TYPE to "tmux keys",
    Action.Delay.TYPE to "Delay",
    Action.SwitchPage.TYPE to "Go to page",
    Action.SwitchProfile.TYPE to "Switch profile",
    Action.SwitchHost.TYPE to "Switch host",
    Action.Noop.TYPE to "Nothing",
)

val CLAUDE_CONTROLS = listOf(
    "interrupt", "stop", "accept", "acceptAlways", "reject", "cycleMode",
    "submit", "newline", "clear", "compact", "transcript", "todo",
    "resume", "model", "undo", "historyPrev", "historyNext",
)

val GIT_OPS = listOf("status", "addAll", "commit", "push", "pull", "fetch", "branch", "diff", "log")

val MEDIA_KEYS = listOf("playpause", "next", "prev", "volup", "voldown", "mute")

/**
 * Editor for one action slot.
 *
 * Switching kind preserves nothing deliberately: the fields differ enough that
 * carrying values across would produce surprising half-migrated actions. Macros
 * are intentionally not editable here - they are best authored as JSON, and the
 * editor keeps an existing macro intact rather than offering to flatten it.
 */
@Composable
fun ActionEditor(
    title: String,
    action: Action?,
    pageIds: List<Pair<String, String>>,
    profileIds: List<Pair<String, String>>,
    hostIds: List<Pair<String, String>>,
    onChange: (Action?) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val kindLabel = ACTION_KINDS.firstOrNull { it.first == action?.type }?.second
        ?: action?.type?.takeIf { it.isNotBlank() }
        ?: "None"

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row {
                    TextButton(onClick = { menuOpen = true }) { Text(kindLabel, fontSize = 12.sp) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("None") },
                            onClick = {
                                menuOpen = false
                                onChange(null)
                            },
                        )
                        ACTION_KINDS.forEach { (type, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    menuOpen = false
                                    onChange(blankAction(type))
                                },
                            )
                        }
                    }
                }
            }

            when (action) {
                null -> Text("No action", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                is Action.ClaudePrompt -> {
                    Field("Prompt", action.prompt, singleLine = false) { onChange(action.copy(prompt = it)) }
                    Toggle("Press enter", action.submit ?: true) { onChange(action.copy(submit = it)) }
                }

                is Action.ClaudeControl -> ChipPicker(CLAUDE_CONTROLS, action.control) {
                    onChange(action.copy(control = it))
                }

                is Action.ClaudeSlash -> {
                    Field("Command (without /)", action.command) { onChange(action.copy(command = it)) }
                    Field("Arguments", action.args.orEmpty()) { onChange(action.copy(args = it.ifBlank { null })) }
                }

                is Action.ClaudeHeadless -> {
                    Field("Prompt", action.prompt, singleLine = false) { onChange(action.copy(prompt = it)) }
                    Field("Working dir", action.cwd.orEmpty()) { onChange(action.copy(cwd = it.ifBlank { null })) }
                    Field("Model", action.model.orEmpty()) { onChange(action.copy(model = it.ifBlank { null })) }
                    ChipPicker(
                        listOf("default", "acceptEdits", "plan", "bypassPermissions"),
                        action.permissionMode ?: "default",
                    ) { onChange(action.copy(permissionMode = it)) }
                }

                is Action.ClaudeCancel ->
                    Field("Job id (blank = all)", action.jobId.orEmpty()) {
                        onChange(action.copy(jobId = it.ifBlank { null }))
                    }

                is Action.Hotkey -> {
                    Field("Keys, e.g. mod+shift+p", action.keys) { onChange(action.copy(keys = it)) }
                    Field("Repeat", (action.repeat ?: 1).toString()) {
                        onChange(action.copy(repeat = it.toIntOrNull()))
                    }
                    TargetFields(action.target) { onChange(action.copy(target = it)) }
                }

                is Action.Text -> {
                    Field("Text", action.text, singleLine = false) { onChange(action.copy(text = it)) }
                    ChipPicker(listOf("paste", "type"), action.mode ?: "paste") { onChange(action.copy(mode = it)) }
                    Toggle("Press enter", action.submit ?: false) { onChange(action.copy(submit = it)) }
                }

                is Action.Shell -> {
                    Field("Command", action.command, singleLine = false) { onChange(action.copy(command = it)) }
                    Field("Working dir", action.cwd.orEmpty()) { onChange(action.copy(cwd = it.ifBlank { null })) }
                    Toggle("Show result toast", action.toast ?: false) { onChange(action.copy(toast = it)) }
                }

                is Action.Git -> {
                    ChipPicker(GIT_OPS, action.op) { onChange(action.copy(op = it)) }
                    if (action.op == "commit") {
                        Field("Message", action.message.orEmpty()) {
                            onChange(action.copy(message = it.ifBlank { null }))
                        }
                    }
                    Field("Working dir", action.cwd.orEmpty()) { onChange(action.copy(cwd = it.ifBlank { null })) }
                }

                is Action.Media -> ChipPicker(MEDIA_KEYS, action.key) { onChange(action.copy(key = it)) }

                is Action.FocusWindow -> TargetFields(action.target) {
                    onChange(action.copy(target = it ?: WindowTarget()))
                }

                is Action.OpenUrl -> Field("URL", action.url) { onChange(action.copy(url = it)) }

                is Action.OpenApp -> Field("Application", action.app) { onChange(action.copy(app = it)) }

                is Action.Tmux -> {
                    Field("Session/target", action.session.orEmpty()) {
                        onChange(action.copy(session = it.ifBlank { null }))
                    }
                    Field("Literal text", action.literal.orEmpty()) {
                        onChange(action.copy(literal = it.ifBlank { null }))
                    }
                    Field("Keys (space separated)", action.keys?.joinToString(" ").orEmpty()) { raw ->
                        onChange(action.copy(keys = raw.split(' ').filter { it.isNotBlank() }.ifEmpty { null }))
                    }
                    Toggle("Press enter", action.enter ?: false) { onChange(action.copy(enter = it)) }
                }

                is Action.Delay -> Field("Milliseconds", action.ms.toString()) {
                    onChange(action.copy(ms = it.toIntOrNull() ?: 0))
                }

                is Action.SwitchPage -> ChipPicker(
                    pageIds.map { it.first },
                    action.pageId,
                    labels = pageIds.toMap(),
                ) { onChange(action.copy(pageId = it)) }

                is Action.SwitchProfile -> ChipPicker(
                    profileIds.map { it.first },
                    action.profileId,
                    labels = profileIds.toMap(),
                ) { onChange(action.copy(profileId = it)) }

                is Action.SwitchHost -> ChipPicker(
                    hostIds.map { it.first },
                    action.hostId,
                    labels = hostIds.toMap(),
                ) { onChange(action.copy(hostId = it)) }

                is Action.Macro -> Text(
                    "Macro with ${action.steps.size} steps. Edit macros by importing profile JSON.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                is Action.Toggle -> Text(
                    "Toggle action. Edit by importing profile JSON.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                is Action.SetState, is Action.Noop -> Text(
                    "No options.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                is Action.Unknown -> Text(
                    "\"${action.type}\" comes from a newer host. It is preserved but not editable here.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    singleLine: Boolean = true,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 11.sp) },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 5,
        textStyle = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
    )
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChipPicker(
    options: List<String>,
    selected: String,
    labels: Map<String, String> = emptyMap(),
    onSelect: (String) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 6.dp),
    ) {
        items(options.size) { i ->
            val option = options[i]
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(labels[option] ?: option, fontSize = 11.sp) },
            )
        }
    }
}

@Composable
private fun TargetFields(target: WindowTarget?, onChange: (WindowTarget?) -> Unit) {
    val current = target ?: WindowTarget()
    Field("Window app (optional)", current.app.orEmpty()) {
        onChange(normalise(current.copy(app = it.ifBlank { null })))
    }
    Field("Window title contains", current.match.orEmpty()) {
        onChange(normalise(current.copy(match = it.ifBlank { null })))
    }
}

private fun normalise(t: WindowTarget): WindowTarget? =
    if (t.app == null && t.match == null && t.focus == null) null else t

/** A freshly created action of the given kind, with sensible starting values. */
fun blankAction(type: String): Action = when (type) {
    Action.ClaudePrompt.TYPE -> Action.ClaudePrompt(prompt = "", submit = true)
    Action.ClaudeControl.TYPE -> Action.ClaudeControl(control = "interrupt")
    Action.ClaudeSlash.TYPE -> Action.ClaudeSlash(command = "")
    Action.ClaudeHeadless.TYPE -> Action.ClaudeHeadless(prompt = "")
    Action.ClaudeCancel.TYPE -> Action.ClaudeCancel()
    Action.Hotkey.TYPE -> Action.Hotkey(keys = "mod+s")
    Action.Text.TYPE -> Action.Text(text = "")
    Action.Shell.TYPE -> Action.Shell(command = "")
    Action.Git.TYPE -> Action.Git(op = "status")
    Action.Media.TYPE -> Action.Media(key = "playpause")
    Action.FocusWindow.TYPE -> Action.FocusWindow(target = WindowTarget(app = "Terminal"))
    Action.OpenUrl.TYPE -> Action.OpenUrl(url = "https://")
    Action.OpenApp.TYPE -> Action.OpenApp(app = "")
    Action.Tmux.TYPE -> Action.Tmux()
    Action.Delay.TYPE -> Action.Delay(ms = 250)
    Action.SwitchPage.TYPE -> Action.SwitchPage(pageId = "")
    Action.SwitchProfile.TYPE -> Action.SwitchProfile(profileId = "")
    Action.SwitchHost.TYPE -> Action.SwitchHost(hostId = "")
    else -> Action.Noop()
}
