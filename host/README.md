# coltdeck-host

The Colt Deck host daemon. Bridges a phone-based control surface to Claude Code
over USB (`adb reverse`) or LAN.

Full documentation lives in the [repository root](../README.md); this is the
short version for working inside `host/`.

## Install

```bash
npm install
npm run build
node dist/index.js doctor
```

No native modules — key injection uses `osascript` on macOS, a persistent
PowerShell `SendInput` helper on Windows, and `xdotool` on Linux. The only
runtime dependency is `ws`.

## Run

```bash
node dist/index.js                  # USB only, port from config
node dist/index.js --port 8766      # second machine needs its own port
node dist/index.js --lan --verbose  # also accept Wi-Fi clients
```

## Commands

| Command | Purpose |
|---|---|
| `start` (default) | Run the daemon |
| `pair` | Print the pairing token and URLs as JSON |
| `doctor` | Check adb, tmux, claude, git, and input permissions |
| `devices` | List phones adb can see and whether the deck app is installed |
| `launch` | Start the deck app on the connected phone (`--serial <id>` to pick one) |
| `install-hooks` | Wire Claude Code hooks into `settings.json` |
| `uninstall-hooks` | Remove them |
| `rotate-token` | Generate a new pairing token |
| `config` | Print the resolved configuration |

`install-hooks` takes `--project [dir]` for project scope and `--events-only`
to mirror session events without gating tool permissions on the phone.

## Layout

```
src/
  index.ts        CLI entry
  server.ts       WebSocket + HTTP, auth, broadcast
  adb.ts          device watcher, installs adb reverse
  discovery.ts    UDP responder for LAN discovery
  state.ts        coalesced button + host state
  profiles.ts     JSON profiles on disk
  protocol.ts     wire types (mirrored in Protocol.kt)
  actions/        dispatcher: keyboard, shell, git
  platform/       macos | windows | linux input backends
  claude/         tmux bridge, headless jobs, hook bridge, hook installer
  selftest.ts     end-to-end smoke test
scripts/
  win-input-agent.ps1   long-lived PowerShell SendInput helper
hooks/
  coltdeck-hook.mjs     Claude Code hook bridge (dependency-free)
profiles/
  claude-code.json      default layout, seeded on first run
```

## Tests

```bash
npm test
```

Starts a real server on port 8799 and exercises auth rejection, unauthenticated
commands, the handshake, profile delivery, action dispatch, macro failure
reporting, and the full permission round trip — allow, deny, allowlist bypass,
and timeout fallback.

## Config

`node dist/index.js config` prints the resolved settings and
`configPath()` tells you where they live:

- macOS `~/Library/Application Support/coltdeck/config.json`
- Windows `%APPDATA%\coltdeck\config.json`
- Linux `~/.config/coltdeck/config.json`

Environment overrides: `COLTDECK_HOME`, `COLTDECK_PORT`, `COLTDECK_BIND`,
`COLTDECK_TOKEN`, `COLTDECK_LOG`, `COLTDECK_POWERSHELL`.
