package com.coltstreamdeck.deck.defaults

import com.coltstreamdeck.deck.core.model.Action
import com.coltstreamdeck.deck.core.model.ButtonDef
import com.coltstreamdeck.deck.core.model.Page
import com.coltstreamdeck.deck.core.model.Profile

/**
 * The layout a fresh install starts with.
 *
 * Kept in code rather than an asset so it survives a failed profile read - the
 * deck should never boot to an empty grid. Anything here can be edited on the
 * phone and is then persisted as ordinary JSON.
 */
object DefaultProfiles {

    private object C {
        const val STOP = "#B3261E"
        const val GO = "#1B5E20"
        const val PROMPT = "#0B5394"
        const val MODE = "#4A3F8F"
        const val NEUTRAL = "#37474F"
        const val DARK = "#263238"
        const val WARM = "#5D4037"
        const val GREEN = "#33691E"
    }

    fun all(): List<Profile> = listOf(claudeCode())

    fun claudeCode(): Profile = Profile(
        id = "claude-code",
        name = "Claude Code",
        rev = 1,
        pages = listOf(controlPage(), gitPage(), promptsPage(), systemPage()),
    )

    private fun controlPage() = Page(
        id = "control",
        name = "Control",
        icon = "emoji:🎛",
        rows = 3,
        cols = 4,
        buttons = listOf(
            ButtonDef(
                id = "interrupt", index = 0, label = "Interrupt", icon = "emoji:⛔", color = C.STOP,
                tap = Action.ClaudeControl(control = "interrupt"),
                longPress = Action.ClaudeControl(control = "stop"),
            ),
            ButtonDef(
                id = "approve", index = 1, label = "Approve", icon = "emoji:✅", color = C.GO,
                tap = Action.ClaudeControl(control = "accept"),
            ),
            ButtonDef(
                id = "mode", index = 2, label = "Mode", sublabel = "shift+tab", icon = "emoji:🔁", color = C.MODE,
                tap = Action.ClaudeControl(control = "cycleMode"),
            ),
            ButtonDef(
                id = "transcript", index = 3, label = "Transcript", icon = "emoji:📜", color = C.NEUTRAL,
                tap = Action.ClaudeControl(control = "transcript"),
            ),
            ButtonDef(
                id = "continue", index = 4, label = "Continue", icon = "emoji:▶", color = C.PROMPT,
                tap = Action.ClaudePrompt(prompt = "continue", submit = true),
            ),
            ButtonDef(
                id = "plan", index = 5, label = "Plan it", icon = "emoji:🗺", color = C.PROMPT,
                tap = Action.ClaudePrompt(
                    prompt = "Before writing any code, lay out an implementation plan for this and wait for my go-ahead.",
                    submit = true,
                ),
            ),
            ButtonDef(
                id = "tests", index = 6, label = "Run tests", icon = "emoji:🧪", color = C.PROMPT,
                tap = Action.ClaudePrompt(
                    prompt = "Run the test suite and fix whatever fails. Report the final output.",
                    submit = true,
                ),
            ),
            ButtonDef(
                id = "review", index = 7, label = "Review", icon = "emoji:🔍", color = C.PROMPT,
                tap = Action.ClaudeSlash(command = "code-review", submit = true),
            ),
            ButtonDef(
                id = "clear", index = 8, label = "Clear", icon = "emoji:🧹", color = C.WARM, confirm = true,
                tap = Action.ClaudeControl(control = "clear"),
            ),
            ButtonDef(
                id = "compact", index = 9, label = "Compact", icon = "emoji:🗜", color = C.WARM,
                tap = Action.ClaudeControl(control = "compact"),
            ),
            ButtonDef(
                id = "todos", index = 10, label = "Todos", icon = "emoji:☑", color = C.NEUTRAL,
                tap = Action.ClaudeControl(control = "todo"),
            ),
            ButtonDef(
                id = "to-git", index = 11, label = "Git", sublabel = "page", icon = "emoji:🌿", color = C.DARK,
                tap = Action.SwitchPage(pageId = "git"),
            ),
        ),
    )

    private fun gitPage() = Page(
        id = "git",
        name = "Git",
        icon = "emoji:🌿",
        rows = 3,
        cols = 4,
        buttons = listOf(
            ButtonDef(
                id = "git-status", index = 0, label = "Status", icon = "emoji:📋", color = C.DARK,
                stateKey = "git.branch", tap = Action.Git(op = "status"),
            ),
            ButtonDef(id = "git-diff", index = 1, label = "Diff", icon = "emoji:📊", color = C.DARK, tap = Action.Git(op = "diff")),
            ButtonDef(id = "git-log", index = 2, label = "Log", icon = "emoji:🕘", color = C.DARK, tap = Action.Git(op = "log")),
            ButtonDef(id = "git-fetch", index = 3, label = "Fetch", icon = "emoji:⬇", color = C.DARK, tap = Action.Git(op = "fetch")),
            ButtonDef(
                id = "commit-ai", index = 4, label = "AI commit", icon = "emoji:✍", color = C.PROMPT,
                tap = Action.ClaudePrompt(
                    prompt = "Stage everything, write a commit message describing the change, and commit. Do not push.",
                    submit = true,
                ),
            ),
            ButtonDef(id = "git-add", index = 5, label = "Add all", icon = "emoji:➕", color = C.GREEN, tap = Action.Git(op = "addAll")),
            ButtonDef(
                id = "git-commit", index = 6, label = "Commit", sublabel = "wip", icon = "emoji:💾", color = C.GREEN,
                tap = Action.Git(op = "commit", message = "wip"),
            ),
            ButtonDef(
                id = "git-push", index = 7, label = "Push", icon = "emoji:🚀", color = C.STOP, confirm = true,
                tap = Action.Git(op = "push"),
            ),
            ButtonDef(id = "git-pull", index = 8, label = "Pull", icon = "emoji:⬆", color = C.GREEN, tap = Action.Git(op = "pull")),
            ButtonDef(
                id = "explain-diff", index = 9, label = "Explain", sublabel = "the diff", icon = "emoji:🧠", color = C.PROMPT,
                tap = Action.ClaudePrompt(
                    prompt = "Walk me through the current diff and flag anything that looks wrong.",
                    submit = true,
                ),
            ),
            ButtonDef(
                id = "git-back", index = 11, label = "Back", icon = "emoji:↩", color = C.NEUTRAL,
                tap = Action.SwitchPage(pageId = "control"),
            ),
        ),
    )

    private fun promptsPage() = Page(
        id = "prompts",
        name = "Prompts",
        icon = "emoji:💬",
        rows = 3,
        cols = 4,
        buttons = listOf(
            ButtonDef(
                id = "explain", index = 0, label = "Explain", icon = "emoji:💡", color = C.PROMPT,
                tap = Action.ClaudePrompt(prompt = "Explain what this code does, briefly.", submit = true),
            ),
            ButtonDef(
                id = "why-fail", index = 1, label = "Why fail?", icon = "emoji:🐛", color = C.PROMPT,
                tap = Action.ClaudePrompt(
                    prompt = "Diagnose the failure above. Find the root cause before proposing a fix.",
                    submit = true,
                ),
            ),
            ButtonDef(
                id = "smaller", index = 2, label = "Simplify", icon = "emoji:✂", color = C.PROMPT,
                tap = Action.ClaudePrompt(prompt = "Simplify what you just wrote without changing behaviour.", submit = true),
            ),
            ButtonDef(
                id = "add-tests", index = 3, label = "Add tests", icon = "emoji:🧾", color = C.PROMPT,
                tap = Action.ClaudePrompt(prompt = "Add tests covering the change you just made, then run them.", submit = true),
            ),
            ButtonDef(
                id = "keep-going", index = 4, label = "Keep going", icon = "emoji:⏩", color = C.GO,
                tap = Action.ClaudePrompt(prompt = "Looks right. Keep going.", submit = true),
            ),
            ButtonDef(
                id = "undo-that", index = 5, label = "Undo that", icon = "emoji:↩", color = C.STOP,
                tap = Action.ClaudePrompt(prompt = "Revert that last change, it was wrong.", submit = true),
            ),
            ButtonDef(
                id = "no-comments", index = 6, label = "Less noise", icon = "emoji:🤫", color = C.NEUTRAL,
                tap = Action.ClaudePrompt(
                    prompt = "Too verbose. Drop the redundant comments and keep the code tight.",
                    submit = true,
                ),
            ),
            ButtonDef(
                id = "summarise", index = 7, label = "Recap", icon = "emoji:📝", color = C.NEUTRAL,
                tap = Action.ClaudePrompt(prompt = "Recap what you have changed so far in this session.", submit = true),
            ),
            ButtonDef(
                id = "yes", index = 8, label = "Yes", icon = "emoji:👍", color = C.GO,
                tap = Action.ClaudePrompt(prompt = "yes", submit = true),
            ),
            ButtonDef(
                id = "no", index = 9, label = "No", icon = "emoji:👎", color = C.STOP,
                tap = Action.ClaudePrompt(prompt = "no", submit = true),
            ),
            ButtonDef(
                id = "to-system", index = 11, label = "System", icon = "emoji:🖥", color = C.DARK,
                tap = Action.SwitchPage(pageId = "system"),
            ),
        ),
    )

    private fun systemPage() = Page(
        id = "system",
        name = "System",
        icon = "emoji:🖥",
        rows = 3,
        cols = 4,
        buttons = listOf(
            ButtonDef(
                id = "focus-term", index = 0, label = "Terminal", icon = "emoji:🖥", color = C.NEUTRAL,
                tap = Action.FocusWindow(
                    target = com.coltstreamdeck.deck.core.model.WindowTarget(app = "Terminal", match = "Terminal"),
                ),
            ),
            ButtonDef(id = "copy", index = 1, label = "Copy", icon = "emoji:📄", color = "#455A64", tap = Action.Hotkey(keys = "mod+c")),
            ButtonDef(id = "paste", index = 2, label = "Paste", icon = "emoji:📋", color = "#455A64", tap = Action.Hotkey(keys = "mod+v")),
            ButtonDef(id = "save", index = 3, label = "Save", icon = "emoji:💾", color = "#455A64", tap = Action.Hotkey(keys = "mod+s")),
            ButtonDef(
                id = "vol-down", index = 4, label = "Vol -", icon = "emoji:🔉", color = C.NEUTRAL,
                holdRepeat = true, tap = Action.Media(key = "voldown"),
            ),
            ButtonDef(
                id = "vol-up", index = 5, label = "Vol +", icon = "emoji:🔊", color = C.NEUTRAL,
                holdRepeat = true, tap = Action.Media(key = "volup"),
            ),
            ButtonDef(id = "playpause", index = 6, label = "Play", icon = "emoji:⏯", color = C.NEUTRAL, tap = Action.Media(key = "playpause")),
            ButtonDef(id = "mute", index = 7, label = "Mute", icon = "emoji:🔇", color = C.NEUTRAL, tap = Action.Media(key = "mute")),
            ButtonDef(
                id = "headless-lint", index = 8, label = "Lint job", sublabel = "headless", icon = "emoji:🤖", color = C.MODE,
                tap = Action.ClaudeHeadless(
                    prompt = "Run the project's linter and formatter, fix what they report, and summarise what changed.",
                    permissionMode = "acceptEdits",
                ),
                longPress = Action.ClaudeCancel(),
            ),
            ButtonDef(
                id = "to-control", index = 11, label = "Control", icon = "emoji:🎛", color = C.DARK,
                tap = Action.SwitchPage(pageId = "control"),
            ),
        ),
    )
}
