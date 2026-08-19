# Wire protocol v1

JSON over WebSocket, one object per text frame. The endpoint is
`ws://<host>:<port>/deck`.

Two implementations must agree on this file:

- `host/src/protocol.ts`
- `android/app/src/main/java/com/coltstreamdeck/deck/core/proto/Protocol.kt`

`tools/verify-kotlin-core.sh` checks that they do, by decoding the host's
shipped profile with the client's model.

---

## Envelope

```jsonc
{
  "v": 1,                    // protocol version
  "type": "press",           // message type
  "id": "a1b2c3d4",          // optional; replies echo it in "re"
  "re": "a1b2c3d4",          // set on a reply
  "ts": 1735689600000,       // epoch millis, advisory
  "payload": { }
}
```

Frames are capped at 512 KB. A frame that fails to parse is logged and dropped,
never fatal.

---

## Handshake

```
deck                                host
 │                                    │
 ├── hello {token, deviceId, ...} ───►│
 │                                    │ constant-time token compare
 │◄────────── welcome ────────────────┤
 │◄────────── profile.data ───────────┤
 │◄────────── state.patch ────────────┤
 │◄────────── permission.request* ────┤ any still-pending cards
 │                                    │
```

The deck must send `hello` within **10 seconds** or the socket closes with
`4001`. Any other message before `hello` gets an `unauthenticated` error.

### `hello` (deck → host)

```json
{
  "token": "ece5000d07ae73618801024db7f19f54",
  "deviceId": "9a3f...",
  "deviceName": "samsung SM-G930F",
  "appVersion": "1.0.0",
  "androidRelease": "8.0.0"
}
```

Failure modes, all terminal — the client stops retrying rather than hammering
the host:

| Close code | `error.code` | Cause |
|---|---|---|
| 4001 | — | No `hello` in time |
| 4002 | `protocolMismatch` | `v` differs from the host's `PROTOCOL_VERSION` |
| 4003 | `badToken` | Token rejected |

### `welcome` (host → deck)

```json
{
  "serverId": "746b93ad-...",
  "hostId": "746b93ad-...",
  "hostName": "colt-mbp",
  "os": "darwin",
  "hostVersion": "1.0.0",
  "protocol": 1,
  "capabilities": ["hotkey", "text.paste", "shell", "git", "media",
                   "focusWindow", "claude.headless", "permissions",
                   "claude.hooks", "tmux"],
  "activeProfileId": "claude-code",
  "transport": "usb"
}
```

`transport` is the host's view of how you arrived: `usb` for a loopback peer
(which over `adb reverse` means the cable), otherwise `lan`.

**`capabilities` is the extension point.** Feature detection belongs here, not
in version checks — see [UPGRADE-PLAN.md](UPGRADE-PLAN.md).

---

## Deck → host

| Type | Payload | Notes |
|---|---|---|
| `ping` | — | Replies `pong`. Also used for latency. |
| `press` | `{buttonId, profileId, pageId, gesture, action}` | `gesture` is `tap`/`long`/`double`/`repeat`. |
| `run` | `{action}` | Ad-hoc action, not tied to a button. |
| `text.send` | `{text, submit, route}` | Shorthand for `claude.prompt`. |
| `profile.list` | — | Replies `profile.data`. |
| `profile.save` | `{profile}` | Last-write-wins on `rev`; broadcast to all decks. |
| `profile.activate` | `{id}` | |
| `permission.respond` | `{requestId, decision}` | `allow`, `allowAlways`, `deny`. |
| `state.sync` | — | Replies with a full `state.patch`. |

### Why `press` carries the whole action

`press` inlines the resolved action rather than sending only a `buttonId`. The
host therefore never needs its profile copy to match the phone's — you can edit
a button on the deck and press it immediately, and a host that has never seen
that profile still does the right thing. Profile sync becomes a convenience
rather than a correctness requirement.

---

## Host → deck

| Type | Payload |
|---|---|
| `welcome` | See above |
| `pong` | `{t}` |
| `profile.data` | `{profiles[], activeProfileId}` |
| `state.patch` | `{buttons?, host?}` |
| `claude.event` | `{kind, sessionId, cwd, tool, summary, jobId, ok, exitCode}` |
| `permission.request` | `{requestId, tool, summary, detail, cwd, sessionId, expiresAt}` |
| `permission.resolved` | `{requestId, decision, by}` |
| `toast` | `{level, text, durationMs}` |
| `log` | `{stream, line, jobId}` |
| `ack` | `{ok, error, output}` — reply to `press` / `run` |
| `error` | `{code, message}` |

### `state.patch`

Partial. Only changed keys are sent, and updates are coalesced with a 40 ms
window so a burst of tool calls costs one frame rather than twenty.

```json
{
  "buttons": { "git-status": { "badge": "main", "active": true } },
  "host": { "claude.status": "working", "git.branch": "main" }
}
```

`buttons` values merge field-by-field on the client; `null` clears a field.
Keys in `host` are documented in [ACTIONS.md](ACTIONS.md#host-state-keys).

### `claude.event`

`kind` is one of `sessionStart` `sessionEnd` `userPrompt` `preTool` `postTool`
`notification` `stop` `subagentStop` `compact` `headlessOutput` `headlessDone`.

---

## Permission flow

The only place the protocol is genuinely synchronous — a Claude Code hook is
blocked on the far end.

```
Claude Code          hook script         daemon              deck
     │                    │                 │                  │
     ├─ PreToolUse ──────►│                 │                  │
     │   (blocking)       ├─ POST /hook ───►│                  │
     │                    │                 ├─ permission.request ─►│
     │                    │                 │                  │ card
     │                    │                 │◄─ permission.respond ─┤
     │                    │◄─ {allow|deny} ─┤                  │
     │◄─ decision ────────┤                 │                  │
```

Guarantees, in order of importance:

1. **It fails open.** Daemon down, phone asleep, hook crashed, timeout reached —
   the hook prints `{}` and Claude Code behaves as if no hook were installed,
   falling back to its normal terminal prompt. Installing this cannot wedge a
   session.
2. **The daemon times out before Claude Code does.** The installed hook's
   `timeout` is `permissionTimeoutMs + 5 s`, so the daemon is always the one
   that gives up first and can return a clean answer.
3. **No decks connected means no gating.** The daemon returns immediately rather
   than making you wait 25 seconds for a phone that isn't there.
4. **Allowlisted tools never round-trip.** `Read`, `Glob`, `Grep`, `TodoWrite`
   by default.
5. **`allowAlways` is per daemon run**, held in memory and cleared on restart —
   it never edits your settings.

Reconnecting decks are re-sent all still-pending cards, so unplugging the cable
mid-decision does not strand a request.

---

## HTTP endpoints

Served on the same port.

### `GET /health`

```json
{ "ok": true, "host": "colt-mbp", "os": "darwin", "protocol": 1, "decks": 1, "jobs": [] }
```

### `POST /hook`

**Loopback only** — a non-local peer gets `403`.

```json
{ "event": "PreToolUse", "payload": { /* Claude Code hook JSON */ } }
```

Returns either `{}` (proceed normally) or a `hookSpecificOutput` block carrying
the permission decision. A handler that throws still returns `{}` — never a 500,
because a 500 would be a bug of ours blocking someone's session.

---

## Discovery (LAN only)

With `discovery` enabled (implied by `--lan`), the daemon answers UDP probes on
port 8767:

```
→ "COLTDECK-DISCOVER-V1"
← {"service":"coltdeck","hostId":"...","hostName":"colt-mbp","os":"darwin",
   "port":8766,"protocol":1,"addresses":["192.168.1.24"]}
```

The reply deliberately omits the token: discovery tells you where a host is, not
how to command it.

---

## Compatibility rules

`PROTOCOL_VERSION` is a hard gate — a mismatch closes the socket. So keep
changes additive, which the design already tolerates:

- **New action types** decode to `Action.Unknown` on older clients and are
  reported as unsupported when pressed, rather than throwing.
- **New fields** on existing messages are ignored (`ignoreUnknownKeys`).
- **New message types** hit the `default` branch and produce an `unknownType`
  error, which is non-fatal.
- **New capabilities** appear in `welcome.capabilities`; clients should
  feature-detect rather than infer from `hostVersion`.

Only bump the version for a change that would make an old client behave
*incorrectly* rather than merely miss out.
