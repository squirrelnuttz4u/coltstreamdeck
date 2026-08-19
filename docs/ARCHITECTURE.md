# Architecture

## Shape

```
┌─────────────────────────── Android app ───────────────────────────┐
│  ui/          Compose: deck grid, editor, hosts, settings         │
│  ui/deck/     DeckViewModel — one snapshot of everything on screen│
│      ▲ StateFlow                                                  │
│  core/DeckRepository   single source of truth (process singleton) │
│      ├─ store/DeckStore        profiles + hosts as JSON on disk   │
│      ├─ store/SettingsStore    DataStore preferences              │
│      └─ net/ConnectionManager  one DeckConnection per host        │
│              └─ DeckConnection OkHttp socket + reconnect          │
│  core/model, core/proto        NO Android imports (portable)      │
│  service/DeckService           foreground service, keeps sockets  │
└───────────────────────────────────────────────────────────────────┘
                      │ ws://127.0.0.1:<port>/deck
                      │ (adb reverse over USB, or LAN)
┌─────────────────────────── Host daemon ───────────────────────────┐
│  server.ts     WebSocket + HTTP, auth, broadcast                  │
│  adb.ts        device watcher, installs `adb reverse`             │
│  actions/      dispatcher → keyboard | shell | git | claude       │
│  platform/     macos (osascript) | windows (PS agent) | linux     │
│  claude/       bridge (tmux/keyboard) | headless | hooks | install│
│  state.ts      coalesced button + host state                      │
│  profiles.ts   JSON profiles on disk                              │
└───────────────────────────────────────────────────────────────────┘
                      │
              Claude Code (hooks in, keys/tmux out)
```

## Decisions worth explaining

### `adb reverse`, not USB accessory mode

Android offers AOA accessory mode for host-to-phone USB, but it needs libusb on
the computer, has awkward driver stories on Windows, and cannot coexist with
normal phone use. `adb reverse` needs only platform-tools, behaves identically
on Windows and macOS, and reduces the whole transport question to "connect to
localhost". The cost is USB debugging must be on, which for a dedicated deck
phone is not a real cost.

The consequence is that over USB **every host is `127.0.0.1`**. That is why each
machine needs its own port — the port is the only thing distinguishing them.

### No native modules

Key injection normally drags in `robotjs` or `nut-js` and therefore a C++
toolchain, which is the single most common reason a project like this fails to
install on someone's Windows box. Instead:

- **macOS** — `osascript`. Always present. Needs Accessibility permission.
- **Windows** — a long-lived PowerShell process (`scripts/win-input-agent.ps1`)
  that `Add-Type`s a `SendInput` wrapper once and then serves JSON commands over
  stdin. Compiling the C# costs ~300 ms, but only at startup; a press afterwards
  is a pipe round trip.
- **Linux** — `xdotool`, for development.

`npm install` is pure JavaScript: `ws` and nothing else.

### Why the Windows agent is a persistent process

The obvious implementation — shell out to PowerShell per press — costs 200–400 ms
of process start and JIT for *every button*, which is exactly the latency that
makes a control surface feel broken. Keeping one process alive amortises it to
zero. The agent restarts automatically if it dies, and pending commands fail
cleanly rather than hanging.

### Presses carry their action

The phone sends the resolved action inside the `press` message. This means the
host never needs a synchronised copy of your profile: edit a button and press it
in the same second and it works. Profile sync is then a convenience feature
(so a fresh phone picks up your layout) rather than a correctness requirement.

### Feedback on touch-down

`DeckButton` fires haptics and the press animation from `onPress`, not `onTap`.
A surface that only acknowledges you on release feels laggy even when the
underlying action is instant.

Long-press and double-tap handlers are attached **only when the button defines
them**, because `detectTapGestures` delays `onTap` while waiting to see whether a
second tap arrives. Paying that on every button would make the deck sluggish.

### A hand-rolled grid

`UniformGrid` is a custom `Layout` rather than `LazyVerticalGrid`. A deck page is
always fully visible, so laziness buys nothing, and computing one cell size from
the incoming constraints avoids the rounding drift you get from nested weighted
rows — every key ends up pixel-identical.

### State coalescing

`StateStore` batches updates on a 40 ms timer. During a burst of tool calls the
host would otherwise emit dozens of frames a second, which on an S7 means
dozens of recompositions. One frame per 40 ms is imperceptible and costs
almost nothing.

### Auth failures are terminal

`DeckConnection` treats `badToken` and `protocolMismatch` as permanent and stops
the retry loop. Retrying a rejected token forever just drains the battery and
fills the host log; the UI parks in `UNAUTHORIZED` and tells you to fix the host
entry.

Everything else — connection refused, cable pulled, daemon restarted — retries
with capped exponential backoff (0.5 s → 15 s, jittered). Backoff resets the
moment a `welcome` lands, so a flaky cable never escalates to minute-long gaps.

### Hooks fail open, always

Every failure path in `hooks/coltdeck-hook.mjs` prints `{}` and exits 0: no
daemon, malformed JSON, HTTP error, timeout, unparseable response. A hook that
can block Claude Code is a hook that will eventually block Claude Code at the
worst possible moment.

The daemon reinforces this — a handler that throws still returns `{}` rather
than a 500 — and the installed hook `timeout` is deliberately 5 s longer than
the daemon's decision window, so the daemon always gives up first and returns a
clean answer instead of being killed mid-decision.

## Data flow: pressing a button

1. `DeckButton` detects a tap, fires haptics on touch-down.
2. `DeckViewModel.onButtonGesture` checks whether confirmation is required.
3. `DeckRepository.press` picks the action for the gesture.
   - **Local** (`switchPage`, `switchProfile`, `switchHost`) → applied on-device,
     works with nothing connected.
   - Otherwise → `ConnectionManager.resolve(button.hostId)` chooses the socket:
     the button's pinned host, else the active host, else — if exactly one host
     is up — that one.
4. `DeckConnection.sendPress` frames it and writes.
5. Host `DeckServer` authenticates, dispatches through `actions/index.ts`.
6. Result comes back as `ack`; failures also surface as a `toast`.
7. Side effects (`git.branch`, `claude.status`) arrive as a coalesced
   `state.patch` and re-render any button bound to that key.

## Data flow: a permission request

1. Claude Code runs the `PreToolUse` hook.
2. The hook POSTs to `http://127.0.0.1:<port>/hook` and blocks.
3. `HookBridge` checks the allowlist and whether any deck is connected. If
   either says no, it returns `{}` immediately.
4. Otherwise it creates a pending request, broadcasts `permission.request`, and
   awaits an answer or the timeout.
5. The deck shows a card. Tapping sends `permission.respond`.
6. `HookBridge.resolve` completes the promise; the HTTP response carries the
   decision back; the hook prints it; Claude Code proceeds or refuses.
7. On timeout, `{}` — Claude Code shows its normal prompt.

## Threading

**Host** — single-threaded Node. All platform work is async subprocess I/O.
The only genuinely concurrent thing is the Windows agent, and access to it is
serialised through a pending-request map keyed by id.

**App** — `DeckRepository` owns a `SupervisorJob` scope on `Dispatchers.Default`.
Disk I/O in `DeckStore` moves to `Dispatchers.IO` and is guarded by a `Mutex`
so concurrent saves cannot interleave. Writes go through temp-file + rename, so
a kill mid-save cannot truncate a profile. UI state is exposed as `StateFlow`
and collected on the main dispatcher.

## Testing

| Suite | Runs | Covers |
|---|---|---|
| `host/src/selftest.ts` | `cd host && npm test` | Real server on an ephemeral port: bad-token rejection, unauthenticated commands, welcome/profile delivery, shell dispatch, macro failure reporting, and the full permission round trip including allow, deny, allowlist bypass and timeout fallback. 16 checks. |
| `verify-hook-bridge.sh` | `tools/verify-hook-bridge.sh` | The script Claude Code actually runs: installer idempotency, that existing user hooks and settings survive install and uninstall, allow and deny reaching Claude Code through a connected deck, and the fail-open paths — no daemon, no deck, malformed stdin, missing event name. 15 checks. |
| `ProtocolContract` | `tools/verify-kotlin-core.sh` or `./gradlew test` | Every action type round-trips; the discriminator is written literally; unknown actions and fields degrade; the host's shipped profile decodes with the client model; page edit helpers preserve slots. 47 checks. |

The Kotlin suite needs only a JVM and Maven Central — no Android SDK, no access
to Google's Maven — so the cross-language contract stays verifiable anywhere.
