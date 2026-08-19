# Colt Stream Deck

Turn an old Android phone into a physical control surface for Claude Code.

A Galaxy S7 sitting in a stand next to your monitor becomes a grid of buttons:
interrupt the current turn, fire a canned prompt, cycle permission modes, run
git operations, and — the part a real Stream Deck cannot do — **approve or deny
Claude Code's tool permission prompts from the phone**, without reaching for the
keyboard.

It talks to a **Windows PC and a Mac**, over USB, using the same code on both.

```
┌─────────────────┐         USB (adb reverse)          ┌──────────────────────┐
│  Galaxy S7      │ ─────────────────────────────────► │  Windows PC          │
│  Colt Deck app  │   ws://127.0.0.1:8765/deck         │  coltdeck daemon     │
│                 │                                    │  → Claude Code       │
│  4x3 button grid│         Wi-Fi (optional)           └──────────────────────┘
│  page tabs      │ ─────────────────────────────────► ┌──────────────────────┐
│  permission     │   ws://192.168.x.x:8766/deck       │  Mac                 │
│  cards          │                                    │  coltdeck daemon     │
└─────────────────┘                                    │  → Claude Code       │
                                                       └──────────────────────┘
```

---

## Why USB works this way

There is no networking to configure. The host daemon watches `adb devices` and
installs a **reverse port forward** on every phone that appears:

```
adb reverse tcp:8765 tcp:8765
```

That makes `127.0.0.1:8765` **on the phone** resolve to `127.0.0.1:8765` **on the
computer**, tunnelled over the USB cable. The app always dials loopback; the
cable decides which machine that means. No IP addresses, no firewall rules, no
pairing over the air, and it behaves identically on Windows and macOS.

Because loopback means "whatever is on the cable", each machine gets **its own
port** so the deck can tell them apart — Windows on `8765`, the Mac on `8766` by
default. Whichever port answers is the machine you are plugged into. Wi-Fi is
supported too, and you can hold both connections at once: USB to the machine on
your desk, Wi-Fi to the other one, with individual buttons routed to a specific
host.

---

## What's in the box

| Path | What it is |
|---|---|
| `android/` | The deck app. Kotlin + Jetpack Compose, `minSdk 23`, built for the S7. |
| `host/` | The daemon. TypeScript on Node 18+, **zero native modules**. |
| `host/hooks/` | The Claude Code hook bridge script. |
| `docs/` | Setup guides, protocol reference, action catalogue, upgrade plan. |
| `tools/` | `verify-kotlin-core.sh`, `verify-hook-bridge.sh` — cross-language and hook contract tests. |

### No native modules, anywhere

Key injection is normally where these projects sprout a compiler dependency
(`robotjs`, `nut-js`). This one doesn't:

- **macOS** — AppleScript via `osascript` for keys and window activation,
  `pbcopy`/`pbpaste` for the clipboard.
- **Windows** — one long-lived PowerShell helper that owns a `SendInput`-based
  C# type. `Add-Type` compiles once at startup, so a button press costs a JSON
  round trip over a pipe instead of ~300 ms of PowerShell warm-up.
- **Linux** — `xdotool`, so the daemon is developable on a Linux box.

`npm install` never touches a C++ toolchain.

---

## Quick start

### 1. On each computer

```bash
cd host
npm install
npm run build
node dist/index.js doctor      # checks adb, tmux, claude, and input permissions
```

Then run it:

```bash
node dist/index.js             # Windows: port 8765 (default)
node dist/index.js --port 8766 # Mac: give the second machine its own port
```

It prints a **pairing token**. You'll need it on the phone.

> **macOS**: grant Accessibility permission to whichever app runs the daemon
> (Terminal, iTerm) under *System Settings → Privacy & Security → Accessibility*,
> or key injection silently does nothing. `doctor` warns you if it's missing.

### 2. Wire up Claude Code

```bash
node dist/index.js install-hooks
```

This merges hook entries into `~/.claude/settings.json`, leaving your existing
hooks alone. Session events now mirror to the phone, and tool permission
prompts can be answered there. Restart any running Claude Code session.

### 3. On the phone

1. Enable *Developer options → USB debugging*, plug in, accept the
   **Allow USB debugging** prompt. Check the computer sees it:
   `node dist/index.js devices`
2. Build and install the app — details in
   [docs/SETUP-ANDROID.md](docs/SETUP-ANDROID.md):
   ```bash
   cd android && ./gradlew :app:assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   cd ../host && node dist/index.js launch
   ```
   Note the debug build installs as `com.coltstreamdeck.deck.debug`.
3. Open **Hosts**, and for each machine set the **port** and paste its
   **pairing token**.

The dot next to each host turns green when it connects. That's it.

---

## What the buttons can do

The shipped profile has four pages — Control, Git, Prompts, System — and every
button is editable on the phone. The full action catalogue is in
[docs/ACTIONS.md](docs/ACTIONS.md); the highlights:

| Action | Does |
|---|---|
| `claude.prompt` | Sends text into the live session and presses enter. |
| `claude.control` | Interrupt, cycle mode (`shift+tab`), clear, compact, transcript… |
| `claude.slash` | Types a slash command like `/code-review`. |
| `claude.headless` | Runs `claude -p` as a background job, streaming progress to the deck. |
| `hotkey` / `text` | Any key combination or literal text, with `mod+` meaning ⌘ on Mac and Ctrl on Windows. |
| `shell` / `git` | Run a command or a git operation, with output on the phone. |
| `macro` / `toggle` | Compose the above. |

Prompts reach Claude Code by one of three routes, chosen automatically:

1. **tmux** (`tmux send-keys`) — most reliable. Start Claude with
   `tmux new -s claude claude`.
2. **keyboard** — focuses your terminal and synthesises keystrokes. No tmux
   needed.
3. **headless** — `claude -p`, for jobs that don't need the interactive TUI.

---

## Remote permission approval

This is the feature that justifies the whole thing.

With hooks installed, Claude Code's `PreToolUse` hook calls the daemon before
each tool runs. The daemon pushes a card to the phone showing the tool and what
it's about to do, and **blocks** until you tap Allow / Always / Deny — then
returns that decision to Claude Code.

```
PreToolUse hook ──► daemon ──► phone shows "Bash: rm -rf build"
                      ▲                    │
                      └──── allow/deny ◄───┘
```

If nobody answers within the timeout (25 s by default), the hook returns an
empty response and Claude Code falls back to its normal in-terminal prompt. It
**fails open** in every failure mode — daemon down, phone asleep, hook script
crashed — so installing this can never wedge a session.

Read-only tools (`Read`, `Glob`, `Grep`, `TodoWrite`) skip the round trip; the
allowlist is configurable.

---

## Configuration

`coltdeck config` prints the resolved config and its path:

- macOS — `~/Library/Application Support/coltdeck/config.json`
- Windows — `%APPDATA%\coltdeck\config.json`
- Linux — `~/.config/coltdeck/config.json`

Worth knowing:

| Key | Meaning |
|---|---|
| `port` | Must be unique per machine; the phone identifies hosts by port over USB. |
| `bind` | `127.0.0.1` is USB-only. `--lan` switches to `0.0.0.0`. |
| `claude.route` | `auto` (tmux → keyboard), or pin one. |
| `claude.tmuxTarget` | tmux session running Claude Code. Default `claude`. |
| `claude.terminal` | App/window title for the keyboard route. |
| `claude.remotePermissions` | Turn phone approval off without uninstalling hooks. |
| `claude.permissionAllowlist` | Tools that never prompt. |

---

## Commands

```
coltdeck [start]          Run the daemon
  --port <n>              Override the port
  --lan                   Also accept Wi-Fi clients and answer discovery
  --verbose               Debug logging
coltdeck pair             Print token + connection details as JSON
coltdeck doctor           Check adb, tmux, claude, and input permissions
coltdeck devices          List phones adb can see, and whether the app is installed
coltdeck launch           Start the deck app on the connected phone
coltdeck install-hooks    Wire hooks into Claude Code settings
  --project [dir]         Project scope instead of user scope
  --events-only           Mirror events but never gate on the phone
coltdeck uninstall-hooks  Remove them again
coltdeck rotate-token     New pairing token
coltdeck config           Print resolved configuration
```

---

## Security

- Every deck must present the **pairing token** in its `hello`; the comparison
  is constant-time and a mismatch closes the socket.
- The hook endpoint accepts **loopback connections only**.
- The daemon binds `127.0.0.1` unless you pass `--lan`.
- Traffic is plain `ws://` **on purpose** — see the reasoning in
  [`network_security_config.xml`](android/app/src/main/res/xml/network_security_config.xml).
  Over USB it never leaves the cable; over Wi-Fi it is confined to private
  ranges, and the app refuses cleartext anywhere else.
- Pairing tokens are **excluded from Android backups**, so a restored backup on
  a different phone cannot authenticate to your machines.

The daemon executes arbitrary shell commands by design — that is what a deck is
for. Treat the pairing token like an SSH key, and don't run it bound to a
network you don't control.

---

## Tests

```bash
cd host && npm test            # 16 checks: auth, dispatch, permission round trip
tools/verify-hook-bridge.sh    # 15 checks: hook script, installer, fail-open paths
tools/verify-kotlin-core.sh    # 47 checks: wire-format contract, both directions
```

The Kotlin script needs only a JVM and Maven Central — no Android SDK, no access
to Google's Maven — so the protocol contract stays verifiable in CI.

---

## Upgrading the hardware later

The S7 is a starting point, not a commitment. The protocol is deliberately
plain JSON over WebSocket with no Android-specific assumptions, and the client's
model layer has no Android dependencies at all, so it lifts into Kotlin
Multiplatform or is re-implemented in Swift in a few hundred lines.

[docs/UPGRADE-PLAN.md](docs/UPGRADE-PLAN.md) covers moving to a newer Galaxy
(drop-in), to an iPhone or iPad (USB works differently — the plan explains
exactly how), and running several decks at once.

---

## Documentation

- [docs/SETUP-WINDOWS.md](docs/SETUP-WINDOWS.md)
- [docs/SETUP-MACOS.md](docs/SETUP-MACOS.md)
- [docs/SETUP-ANDROID.md](docs/SETUP-ANDROID.md)
- [docs/ACTIONS.md](docs/ACTIONS.md)
- [docs/PROTOCOL.md](docs/PROTOCOL.md)
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- [docs/UPGRADE-PLAN.md](docs/UPGRADE-PLAN.md)
- [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md)

## Licence

MIT.
