# Hardware upgrade plan

The Galaxy S7 is the starting point, not the design constraint. This document
is the plan for replacing it later — with a newer Galaxy, an iPhone or iPad, or
several devices at once — and the decisions already taken to make that cheap.

---

## What was built to survive the swap

Three decisions do most of the work:

**1. The protocol is device-agnostic.** Plain JSON over WebSocket
([PROTOCOL.md](PROTOCOL.md)). Nothing in it mentions Android, `adb`, screen
sizes, or Compose. A new client that speaks it works with the existing daemon
on day one, with no host changes.

**2. The client's brain has no Android in it.** `core/model/` and `core/proto/`
import only `kotlinx.serialization` and `java.util.UUID`. That is why
`tools/verify-kotlin-core.sh` can compile and test them on a bare JVM. Those
files are the part that would move to Kotlin Multiplatform or be ported to
Swift — and they are already isolated.

**3. Layouts are portable data.** A profile is a JSON file with the same schema
on the phone and on both machines. Moving to new hardware never means rebuilding
your deck; you copy one file.

```
┌──────────────────────────────────────────────────────┐
│  Layer                        Portability            │
├──────────────────────────────────────────────────────┤
│  Profile JSON                 universal              │
│  Wire protocol                universal              │
│  core/model + core/proto      JVM today, KMP-ready   │
│  ConnectionManager            OkHttp → swappable     │
│  Compose UI                   Android only           │
│  Transport (adb reverse)      Android only ← the one │
│                                 real iOS problem     │
└──────────────────────────────────────────────────────┘
```

---

## Path A: a newer Galaxy (S21, S23, S24, a Tab)

**Effort: install the APK.** Genuinely nothing else.

- `minSdk 23` / `targetSdk 34` already covers every shipping Galaxy.
- USB-C changes nothing: `adb reverse` is identical.
- Export the profile from the S7 (*Settings → Profile → Export*) and import it,
  or let the host push it — the host has its own copy either way.

Worth doing once you're on newer hardware:

| Opportunity | Why it wasn't done for the S7 |
|---|---|
| Bigger grids (5×3, 6×4) | Already supported per page — the S7's 5.1″ screen is the limit, not the code. |
| Dynamic colour (Material You) | Needs API 31+. The theme is a single file to change. |
| Predictive-back gestures | API 33+. |
| A tablet two-pane layout: grid + live transcript | Wasted on a 5″ screen. |
| Higher-resolution haptics (`VibrationEffect.Composition`) | API 30+; the S7 gets a one-shot buzz. |

**Repurposing the S7 afterwards:** don't retire it — run it as a *second* deck.
The daemon accepts multiple decks simultaneously (`deck.count` in host state),
each authenticating with the same token. Put the S7 on the Mac and the new phone
on the PC.

---

## Path B: iPhone or iPad

Everything above the transport layer ports cleanly. The transport does not, and
it is worth being precise about why rather than discovering it halfway through.

### The actual problem

`adb reverse` has no iOS equivalent. iOS gives you three options, and only one
of them is a real USB tunnel:

| Option | Verdict |
|---|---|
| **Wi-Fi (Bonjour + WebSocket)** | Works today, unchanged. Start the daemon with `--lan`. This is the pragmatic answer. |
| **USB via `usbmuxd`** | A real USB tunnel, and the closest analogue to `adb reverse`. Needs a helper on the computer. |
| **MFi / External Accessory** | Requires enrolment in Apple's MFi programme and custom hardware. Not viable. |

### B1: Wi-Fi first (recommended)

The LAN path already exists and is tested — the UDP discovery responder in
`host/src/discovery.ts` was written for exactly this. An iOS client needs:

- `NWBrowser`/Bonjour or the existing UDP probe to find hosts
- `URLSessionWebSocketTask` for the socket
- The same `hello` → token → `welcome` handshake

Latency on a quiet 5 GHz network is a handful of milliseconds — indistinguishable
from USB in use. The real costs are that the phone needs charging separately and
the deck stops working if the network does.

### B2: USB via usbmuxd, if you want the cable

iOS multiplexes USB through `usbmuxd` (installed with iTunes on Windows, built
into macOS). A device-side app can listen on a TCP port, and the computer
connects to it *through* `usbmuxd` — note the direction is **inverted** from
adb: on Android the phone dials the host; over usbmuxd the host dials the phone.

That inversion is the only structural change:

```
Android:  phone ──dials──► 127.0.0.1:8765 ──adb reverse──► host daemon
iOS:      host ──dials──► usbmuxd ──► port 8765 on the phone ──► deck app
```

Concretely:

1. Add a `usbmux` transport module to the daemon
   (`go-ios`, `pymobiledevice3`, or the `usbmux` npm package) that enumerates
   attached devices and opens a tunnelled TCP connection to a port on the phone.
2. Add a *listen* mode to `DeckServer`: today it only accepts inbound sockets.
   The protocol itself is symmetric after the handshake, so this is a transport
   change, not a protocol change — `hello` still comes from the deck.
3. The iOS app runs a small `NWListener` on that port.

Budget a few days. Do B1 first; treat B2 as an optimisation.

### The iOS client itself

Two routes:

**Kotlin Multiplatform (recommended).** Move `core/model`, `core/proto`, and
`ConnectionManager` into a `shared` KMP module and write only the UI in SwiftUI.
The model layer is already dependency-free; the work is:

- `kotlinx-serialization` — already multiplatform, no change
- OkHttp → Ktor client WebSockets (`ktor-client-darwin` on iOS,
  `ktor-client-okhttp` on Android)
- `java.util.UUID` → `kotlin.uuid` or a tiny expect/actual
- DataStore → expect/actual over `UserDefaults` / DataStore
- File I/O in `DeckStore` → `okio`, which is multiplatform

The payoff: one implementation of the protocol, reconnect logic, and state
merging, so the two clients cannot drift.

**Or: a standalone Swift client.** The protocol is small enough that a clean
SwiftUI implementation is a few hundred lines and avoids the KMP build
complexity. Keep [PROTOCOL.md](PROTOCOL.md) as the contract and port
`host/src/selftest.ts` to exercise the Swift client the same way.

Either way, `tools/verify-kotlin-core.sh` becomes the model for a Swift contract
test: decode `host/profiles/claude-code.json` with the Swift types and assert no
action is unrecognised.

### iOS platform realities to plan around

- **Background execution.** iOS will suspend the app. Android's foreground
  service has no iOS equivalent. Realistically the deck must be the foreground
  app — which is exactly how a deck is used, but it means no permission-approval
  notifications while the phone is on another screen. Mitigate with a
  Live Activity or a push from the daemon.
- **Guided Access** (*Settings → Accessibility*) is the iOS answer to kiosk mode,
  and pins the app on-screen.
- **Idle timer.** `UIApplication.shared.isIdleTimerDisabled = true` is the
  equivalent of `FLAG_KEEP_SCREEN_ON`.
- **Distribution.** Sideloading needs a paid developer account for a
  year-long profile; a free account re-signs every 7 days. TestFlight is the
  civilised option.
- **An old iPad is arguably the best deck of all** — a 9.7″ screen fits a 6×4
  grid with room for a live transcript pane, and it sits on a desk properly.

---

## Path C: several decks at once

Already supported, no work needed:

- The daemon accepts multiple authenticated decks and broadcasts state to all of
  them, so they stay in sync.
- A permission card appears on every deck; the first answer wins and the others
  clear.
- Each deck keeps its own active page and profile locally.

Useful arrangements: phone for Claude controls plus a tablet for a live
transcript; or one deck per machine with each pinned to a single host.

---

## Sequencing

| Stage | Work | Outcome |
|---|---|---|
| **0. Today** | — | S7 over USB to both machines. |
| **1. Newer Galaxy** | Install the APK. | Bigger grid, better haptics. Keep the S7 as a second deck. |
| **2. Extract `shared/`** | Move model + proto + connection into a KMP module; Ktor for the socket. Android app keeps working throughout. | One protocol implementation. |
| **3. iOS over Wi-Fi** | SwiftUI shell on the shared module. Daemon needs `--lan` and nothing else. | Working iPhone/iPad deck. |
| **4. iOS over USB** | `usbmux` transport + listen mode in the daemon. | Cable parity with Android. |

Stages 2–4 are independent of each other and none of them require touching the
action layer, the hook bridge, or your profiles.

---

## Things that would break the plan

Worth stating so they can be avoided:

- **Putting device-specific logic into the protocol.** If a message ever grows
  an `androidVersion` branch, the iOS port inherits it. Keep capability
  negotiation in `welcome.capabilities`, which is already the mechanism.
- **Letting the host depend on adb.** It already degrades gracefully: no adb
  means USB is unavailable and LAN still works. Keep it that way.
- **Encoding layout in the app.** Profiles must stay data. `DefaultProfiles.kt`
  exists only as a fallback so the deck never boots to an empty grid.
- **Bumping `PROTOCOL_VERSION` casually.** The host closes the socket on a
  mismatch. Additive changes — new action types, new state keys — need no bump,
  because unknown actions decode to `Unknown` and unknown fields are ignored on
  both sides. That tolerance is what lets a new host and an old phone coexist
  while you migrate.
