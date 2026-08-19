# Troubleshooting

Start here:

```bash
node dist/index.js doctor
```

It reports the adb path, connected devices, tmux, the `claude` binary, git, and
whether input injection actually works.

---

## The deck will not connect

### Dot stays grey, "No host listening"

Check in this order:

```bash
adb devices -l            # phone present and in state "device"?
adb reverse --list        # does it list tcp:8765 tcp:8765?
curl http://127.0.0.1:8765/health   # is the daemon actually up?
```

- **`unauthorized`** — the *Allow USB debugging* prompt was never accepted.
  Unplug, replug, look at the phone. If no prompt appears, revoke authorisations
  under *Developer options → Revoke USB debugging authorisations* and retry.
- **No devices at all** — usually a charge-only cable. Try another. On Windows,
  confirm the Samsung driver is installed (see [SETUP-WINDOWS.md](SETUP-WINDOWS.md)).
- **`adb reverse` empty** — the daemon installs it within its poll interval
  (2 s). If it never appears, run the command by hand and read the error:
  `adb reverse tcp:8765 tcp:8765`.
- **Port mismatch** — the single most common cause with two machines. The port
  in the app's host entry must equal the daemon's `port`. Windows `8765`, Mac
  `8766` by convention.

### Dot is pink, "token rejected"

The app's token does not match. Get the current one:

```bash
node dist/index.js pair
```

Paste it into *Hosts → that host → Pairing token*. Tokens are per machine.

The client stops retrying after an auth failure on purpose — it will not
reconnect until you edit the host entry.

### "protocol mismatch"

The app and daemon are different versions. Update whichever is older; the
protocol version is printed by `/health` and in the app's *Settings → About*.

### Connects, then drops every few seconds

Two daemons on the same port, or two `adb reverse` mappings fighting. Check for
a stray process:

```bash
# macOS/Linux
lsof -i :8765
# Windows
netstat -ano | findstr :8765
```

---

## Buttons do nothing

### Nothing happens at all, no error

The action is reaching a host but going nowhere visible. Turn on the log:
*Settings → Show host log*, then press the button. Also run the daemon with
`--verbose`.

### macOS: keys are silently ignored

Almost always Accessibility permission. macOS lets `osascript` succeed while
discarding the events.

1. *System Settings → Privacy & Security → Accessibility*
2. Add and enable the app that **launches** the daemon — Terminal, iTerm, or
   whatever spawns node. Not `node` itself.
3. **Quit and reopen** that app.

The daemon logs a specific error the first time an injection is refused.

### Windows: input agent fails to start

`doctor` shows `input backend FAILED`.

- Check PowerShell runs the script at all:
  `powershell -NoProfile -ExecutionPolicy Bypass -File host\scripts\win-input-agent.ps1`
  It should print `{"id":0,"ok":true,"value":"ready"}` and then wait.
- If execution policy blocks it despite `-ExecutionPolicy Bypass`, a group
  policy is overriding you; ask for a `RemoteSigned` exception.
- Point at a different PowerShell with `COLTDECK_POWERSHELL=pwsh.exe`.

### Windows: keys go to the wrong window

Windows blocks focus stealing. The agent uses the `AttachThreadInput` trick,
which works in most cases but not all. Either click the target window once
first, or switch to the `tmux` route under WSL, which does not depend on focus.

### Prompts land in the wrong application

The `keyboard` route types wherever focus happens to be. Set `claude.terminal`
so the daemon focuses deliberately:

```jsonc
"terminal": { "app": "Terminal" }              // macOS
"terminal": { "app": "WindowsTerminal" }       // Windows
```

Better: use tmux. `tmux send-keys` addresses a pane directly and cannot
mis-deliver.

### "tmux target not found"

```bash
tmux ls
```

The daemon looks for `claude.tmuxTarget` (default `claude`). Start Claude Code
inside it:

```bash
tmux new -s claude claude
```

Or point the config at an existing session, optionally a specific pane:
`"tmuxTarget": "work:0.1"`.

### Long text is truncated or scrambled

Force clipboard mode: `"mode": "paste"` on the `text` action. Synthesised
keystrokes are fragile with non-ASCII text and IMEs. Paste restores your
previous clipboard contents afterwards.

---

## Permission cards

### They never appear

1. Hooks installed? Look for `coltdeck-hook` in `~/.claude/settings.json`.
2. Claude Code restarted since installing? Hooks load at session start.
3. `claude.remotePermissions` still `true` in `config.json`?
4. Is the tool on `permissionAllowlist`? `Read`, `Glob`, `Grep` and `TodoWrite`
   never prompt by default.
5. Is a deck actually connected? With zero decks the daemon returns immediately
   rather than making you wait.

Verify the plumbing directly:

```bash
curl -X POST http://127.0.0.1:8765/hook \
  -H 'content-type: application/json' \
  -d '{"event":"PreToolUse","payload":{"tool_name":"Bash","tool_input":{"command":"echo hi"}}}'
```

With a deck connected, a card should appear and this command should block until
you answer.

### They appear but time out before I can answer

Raise `claude.permissionTimeoutMs`, then **re-run `install-hooks`** — the hook's
own timeout is derived from it, and a stale hook entry will be killed by Claude
Code before the daemon replies.

### Claude Code hangs waiting on a hook

It should not — every path fails open. If it does, remove the hooks and open an
issue with `~/.claude/settings.json` attached:

```bash
node dist/index.js uninstall-hooks
```

---

## Profiles

### Edits on the phone do not reach the machine

Sync is last-write-wins on `rev`, and only pushes to the **active** host. Check
the right host is selected, then look for `saved profile` in the daemon log.

### A profile disappeared

The store never leaves you with nothing: deleting the last profile restores the
built-in default. Your file is still at:

- macOS `~/Library/Application Support/coltdeck/profiles/`
- Windows `%APPDATA%\coltdeck\profiles\`
- Linux `~/.config/coltdeck/profiles/`

### A button vanished after editing on the phone

Two buttons cannot share a slot — saving one into an occupied index replaces the
occupant. The contract tests enforce this invariant for shipped profiles.

---

## Performance

### The deck feels sluggish on the S7

- Turn off **Show host log** — rendering a long log on an Exynos 8890 is the
  most expensive thing in the app.
- Reduce grid size; 4×3 is the sweet spot for a 5.1″ screen.
- Prefer emoji or `text:` icons over `mi:` vectors; they avoid vector rendering
  per cell.
- Check *Developer options → Animator duration scale* is not turned up.

### Presses feel laggy on Windows

Confirm the input agent is persistent, not restarting per press: with
`--verbose` you should see `input agent ready` exactly once at startup. Repeated
occurrences mean it is crashing and being respawned.

---

## Battery and charging

Charging over the same cable that carries adb is fine and is the intended setup.
On the S7, disable adaptive battery for the app (*Settings → Apps → Colt Deck →
Battery → Unrestricted*) so Android does not throttle the foreground service.

If the phone still sleeps, confirm **Keep screen on** is enabled in the app's
settings.

---

## Collecting a good bug report

```bash
node dist/index.js doctor            # environment
node dist/index.js --verbose         # reproduce with debug logging
adb logcat -s DeckConnection:* DeckRepository:* DeckStore:*
cd host && npm test                  # host self-test
tools/verify-hook-bridge.sh          # hook script + installer
tools/verify-kotlin-core.sh          # protocol contract
```
