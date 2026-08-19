# Action catalogue

Every button slot (`tap`, `longPress`, `doubleTap`) holds one action. Actions
are JSON objects with a `type` discriminator, and are identical on the phone and
in host-side profile files.

Actions marked **local** are executed by the phone and never sent to a host.

---

## Claude Code

### `claude.prompt`

Send text into the live session.

```json
{ "type": "claude.prompt", "prompt": "run the tests and fix what fails", "submit": true }
```

| Field | Default | Notes |
|---|---|---|
| `prompt` | — | The text. Multi-line is fine. |
| `submit` | `true` | Press enter afterwards. |
| `route` | config | `tmux`, `keyboard`, `headless`, `auto`. |
| `session` | config | tmux target override, e.g. `"work:0.1"`. |

Long prompts are delivered by clipboard paste rather than synthesised
keystrokes — one keypress regardless of length, and immune to keyboard-layout
quirks. The previous clipboard contents are restored afterwards.

### `claude.control`

Semantic control keys for the TUI.

```json
{ "type": "claude.control", "control": "interrupt" }
```

| Control | tmux keys | Keyboard | Effect |
|---|---|---|---|
| `interrupt` | `Escape` | `escape` | Stop the current turn |
| `stop` | `Escape Escape` | `escape escape` | Stop and rewind the prompt |
| `submit` | `Enter` | `enter` | Send the composer |
| `newline` | `S-Enter` | `shift+enter` | Newline without sending |
| `accept` | `Enter` | `enter` | Confirm the highlighted prompt option |
| `acceptAlways` | `2 Enter` | `2 enter` | "Yes, and don't ask again" |
| `reject` | `Escape` | `escape` | Decline |
| `cycleMode` | `BTab` | `shift+tab` | normal → auto-accept → plan |
| `transcript` | `C-r` | `ctrl+r` | Expand the transcript |
| `undo` | `C-z` | `ctrl+z` | Undo in the composer |
| `historyPrev` / `historyNext` | `Up` / `Down` | `up` / `down` | Prompt history |
| `clear`, `compact`, `todo`, `resume`, `model` | typed | typed | Sends the slash command |

> `accept` and `acceptAlways` only make sense while a permission prompt is
> actually on screen — `acceptAlways` types a literal `2`, which would otherwise
> land in the composer. Prefer the [remote permission cards](../README.md#remote-permission-approval),
> which don't depend on TUI state at all.

### `claude.slash`

```json
{ "type": "claude.slash", "command": "code-review", "args": "--fix" }
```

A leading `/` is added if you omit it. Short, so it is typed rather than pasted.

### `claude.headless`

Run `claude -p` as a background job. Progress streams back to the deck and the
button can show it.

```json
{
  "type": "claude.headless",
  "prompt": "Run the linter and fix what it reports.",
  "cwd": "/Users/me/project",
  "permissionMode": "acceptEdits",
  "allowedTools": ["Read", "Edit", "Bash"]
}
```

Needs no terminal and no tmux. Pair it with `claude.cancel` on long-press.

### `claude.cancel`

```json
{ "type": "claude.cancel" }
```

Cancels the named `jobId`, or every running job when omitted.

---

## Input

### `hotkey`

```json
{ "type": "hotkey", "keys": "mod+shift+p", "repeat": 1 }
```

Modifiers: `cmd`/`command`/`meta`/`super`/`win`, `ctrl`, `alt`/`option`,
`shift`, and **`mod`** — which resolves to ⌘ on macOS and Ctrl elsewhere, so one
profile works on both machines.

Keys: any single character, or `escape` `enter` `tab` `space` `backspace`
`delete` `insert` `up` `down` `left` `right` `pageup` `pagedown` `home` `end`
`capslock` `f1`–`f20`.

Space-separate for a sequence: `"escape escape"`, `"ctrl+a k"`.
A literal plus is `plus` or a trailing `+` (`"ctrl++"`).

Add a `target` to focus a window first:

```json
{ "type": "hotkey", "keys": "mod+s", "target": { "app": "Code" } }
```

### `text`

```json
{ "type": "text", "text": "console.log()", "mode": "paste", "submit": false }
```

`mode` is `paste` (clipboard, fast, restores the previous contents) or `type`
(synthesised keystrokes). Defaults to `paste` for anything over 24 characters or
containing a newline.

### `media`

```json
{ "type": "media", "key": "volup" }
```

`playpause` `next` `prev` `volup` `voldown` `mute`. Pair with `holdRepeat` on the
button for volume.

### `focusWindow`

```json
{ "type": "focusWindow", "target": { "app": "Terminal", "match": "claude" } }
```

`app` is a process name on Windows and an application name on macOS; `match` is
a window-title substring. `app` is tried first, then `match`.

---

## System

### `shell`

```json
{ "type": "shell", "command": "npm test", "cwd": "/work/app", "toast": true }
```

Runs through a login shell (`$SHELL -lc` on Unix, PowerShell on Windows) so it
sees the same `PATH` you do — which matters for nvm- and Homebrew-installed
tools. Output streams to the deck's log; `toast` shows the first line as a
notification. Default timeout 60 s.

### `git`

```json
{ "type": "git", "op": "commit", "message": "wip", "cwd": "/work/app" }
```

Ops: `status` `addAll` `commit` `push` `pull` `fetch` `branch` `diff` `log`.
`status` and `branch` also publish `git.branch` and `git.dirty` into host state,
which a button can display as a badge via `stateKey`.

### `openUrl` / `openApp`

```json
{ "type": "openUrl", "url": "https://github.com/notifications" }
{ "type": "openApp", "app": "Visual Studio Code", "args": ["/work/app"] }
```

### `tmux`

Raw escape hatch.

```json
{ "type": "tmux", "session": "claude", "literal": "npm run dev", "enter": true }
{ "type": "tmux", "keys": ["C-c"] }
```

---

## Composition

### `macro`

```json
{
  "type": "macro",
  "steps": [
    { "type": "git", "op": "addAll" },
    { "type": "git", "op": "commit", "message": "checkpoint" },
    { "type": "delay", "ms": 200 },
    { "type": "git", "op": "push" }
  ]
}
```

Stops at the first failing step and reports which one, unless
`continueOnError` is set. Nesting is capped at 8 levels.

### `toggle`

```json
{
  "type": "toggle",
  "stateKey": "dnd",
  "on":  [{ "type": "shell", "command": "do-not-disturb on" }],
  "off": [{ "type": "shell", "command": "do-not-disturb off" }]
}
```

The toggle bit lives in host state and is shared by every deck.

### `delay`

```json
{ "type": "delay", "ms": 250 }
```

Capped at 60 s.

### `setState`

Overwrite another button's live appearance.

```json
{ "type": "setState", "buttonId": "recording", "state": { "active": true, "badge": "REC" } }
```

---

## Local actions

Handled on the phone, never sent to a host — so they still work with nothing
connected.

```json
{ "type": "switchPage",    "pageId": "git" }
{ "type": "switchProfile", "profileId": "claude-code" }
{ "type": "switchHost",    "hostId": "mac" }
{ "type": "noop" }
```

---

## Button-level options

Not actions, but they shape how actions fire:

| Field | Effect |
|---|---|
| `confirm` | Ask on the phone before dispatching. |
| `holdRepeat` | Re-fire the tap action while held (420 ms delay, then every `holdRepeatMs`). Suppresses long-press. |
| `hostId` | Route this button to a specific machine regardless of which is active. |
| `stateKey` | Show a host state value as the button's badge, e.g. `git.branch`, `claude.status`. |

## Host state keys

Published by the daemon, readable via `stateKey` and shown in the status strip:

| Key | Value |
|---|---|
| `claude.status` | `idle`, `working`, `waiting`, `ended` |
| `claude.project` | Basename of the session's cwd |
| `claude.cwd` | Full working directory |
| `claude.lastTool` | Most recent tool name |
| `claude.model` | Model in use, when the hook reports it |
| `claude.pendingPermissions` | Count of unanswered permission cards |
| `claude.job` / `claude.jobState` | Headless job id and state |
| `git.branch` / `git.dirty` | After a `git status` or `git branch` action |
| `usb.connected` / `usb.device` | Whether a phone is on the cable |
| `deck.count` | Number of connected decks |
| `host.name` / `host.os` / `host.version` | Identity |
