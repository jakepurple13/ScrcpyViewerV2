# Network conditions, and Off / Ask / Allow for agent tools

Date: 2026-12-21. Feature 10 of the December feature ideas (mockups: feature page
https://claude.ai/artifact/6mJQxCTesbgKNRz75ThfB1, placement https://claude.ai/artifact/8tPB2ffEmXWgP9GQZnkua6
proposal C, switches https://claude.ai/artifact/GNNfRBQKaieTomJZ8JpaMM).

## Why

People testing an app need to see how it behaves on a bad network: slow 3G, a lossy Wi-Fi, no connection. Today
they need a separate proxy or an emulator console for that. Scrcpy Vwr already carries every captured app's traffic
through the desktop, so it can slow that traffic down with one click, show the effect on each request, and let an
AI agent do the same while it tests.

While adding the agent tool, every agent tool that changes the phone moves from on/off plus a global "Ask me /
Allow" to its own Off / Ask / Allow, because every upcoming feature (sender, inspect, macros, repro) adds such tools
and the user wants most of them to just run.

## Goals

- A Conditions picker in the mirror window's Network tab: presets Normal, Slow 3G, Fast 3G, Lossy Wi-Fi, Offline,
  Custom (latency, download, upload, loss).
- Conditions apply to the apps that window captures, and only them.
- While a condition is on, the user can't miss it: an amber strip under the capture bar and a title-bar chip.
- Each request shows how much of its time the condition added.
- Agents can set and clear conditions through the MCP server, behind their own Settings › AI control.
- Every agent tool that changes the phone has Off / Ask / Allow.

## Non-goals

- Shaping apps that aren't captured (except Offline for the whole phone, below).
- Per-app conditions inside one window: one condition per phone.
- Remembering conditions across windows or app restarts.
- Changes to the companion app (`:companion`) or `:capture-protocol`.
- Packet-exact TCP loss.

## Anti-goals

- A condition left on that nobody notices. Anything that ends a window, an agent session, or the app ends the
  conditions it owns. The whole-phone radios always come back.
- Slowing the mirror video, adb, or the capture tunnel's own control traffic. Only the app's upstream traffic slows.
- Existing users finding their agent permissions changed.

## Decisions made with the user

| Decision | Choice |
|---|---|
| Placement | Proposal C: a Conditions button in the capture bar; the picker expands below the bar; an amber strip while any condition is on |
| Offline scope | Captured apps by default; Whole phone as an option, which turns off Wi-Fi and mobile data and needs USB |
| Start state | Every mirror window starts at Normal; nothing is remembered per phone |
| Agent ownership | Last one to set a condition wins; a condition an agent set ends when that agent's session ends (the user's own setting is untouched by agents leaving) |
| Agent control | Off / Ask / Allow per tool, for every tool that changes the phone (not only the new ones) |
| Defaults (new installs) | Allow for every change tool, except: Open, stop and reset apps → Ask; Watch every app → Off; Offline for the whole phone → Off |
| Existing installs | Keep their settings: each change tool that is on today takes the current global mode (Ask me or Allow), off stays Off |
| New tools on existing installs | Follow the install's mode: a tool added later whose default is Allow starts at Ask for an install that was on Ask me, at Allow for one that was on Allow. Default-Off tools stay Off. Applies to every later feature's tools too |
| Global mode | Becomes two buttons on Overview, "All ask" and "All allow", that set every change tool that isn't Off, with Undo |

## Approaches considered

1. **Shape in the desktop relay (chosen).** All captured traffic already runs phone VPN → `adb reverse` →
   `FlowRouter` on the computer → the internet. The delays and limits are applied there. No companion update;
   only captured apps are affected. TCP loss is emulated (TCP reaches the desktop as a stream, not packets).
2. Shape in the companion's VPN at the packet level. Real loss and exact TCP behaviour, but needs changes to the
   native tunnel (hev) and a companion update every user must install. Too costly for a difference few apps notice.
3. Android's own shaping (`tc`, netpolicy). Needs root or only works on emulators.

## Design

### Conditions model

`NetworkCondition` (in `:feature:network`, `capture` package):

| Preset | Latency | Down | Up | Loss |
|---|---|---|---|---|
| Normal | 0 | unlimited | unlimited | 0 |
| Slow 3G | 400 ms | 400 kbps | 400 kbps | 0 |
| Fast 3G | 150 ms | 1.6 Mbps | 750 kbps | 0 |
| Lossy Wi-Fi | 40 ms | 20 Mbps | 10 Mbps | 8% |
| Offline | – | – | – | – |
| Custom | 0–2000 ms | 50 kbps–20 Mbps | 50 kbps–20 Mbps | 0–50% |

Custom starts at 250 ms, 1 Mbps, 500 kbps, 2% and keeps the user's last Custom values for the app's run (not saved).
Offline carries a scope: `CapturedApps` or `WholePhone`.

One `ConditionState` per phone (per serial) holds the condition, who set it (`User` or an agent session id and its
tool name), and when. It lives with the phone's capture, next to `CaptureSession`.

### Shaping (desktop relay)

Applied to flows of the phone's capture, after the upstream connect and the `RelayAck`:

- **Latency.** Each TCP flow's first upstream connect is delayed by the latency (the RelayAck goes out after it), and
  each direction's data is delivered no earlier than `latency / 2` after it was read. One latency per flow, not per
  chunk, so long downloads aren't charged latency over and over.
- **Bandwidth.** One token bucket per direction per phone, shared by all flows of that phone, refilled at the set
  rate. Writes to the app (down) and to the upstream (up) take tokens; a chunk waits until enough are there. Chunks
  are split to at most 16 KB so one flow can't hold the bucket.
- **Loss.** TCP: per chunk, with the loss chance, stall the chunk by about one retransmit timeout (200 ms plus the
  latency); with loss of 5% or more, a request whose connection stalls three times in a row is reset, which the app
  sees as a failed request and usually retries (recorded as "Retried" when the same host and path come again within
  2 s). UDP (`UdpRelay`): drop the datagram with the loss chance, both directions.
- **Offline, captured apps.** New flows are refused at once (`RelayAck.Unreachable`); open flows are closed; UDP
  datagrams are dropped. DNS through the tunnel answers nothing.
- **Offline, whole phone.** `adb shell svc wifi disable` and `svc data disable`, plus the captured-apps behaviour.
  Turned back on (`svc wifi enable`, `svc data enable`, only those that were on before) when the condition changes,
  the window closes, the owning agent session ends, or the app quits (shutdown hook). Offered only when the phone is
  on USB; on Wi-Fi debugging the option is disabled with "Needs USB: turning off Wi-Fi would disconnect this phone."
- A change of condition applies to flows already open from their next chunk.

The shaping layer wraps the streams `FlowRouter` hands to `HttpRelay`, `MqttRelay` and `RawRelay`, so those stay
unaware of it. It is a no-op object at Normal.

### What gets recorded

`Exchange.timing` gains `addedMs: Long?`: time the shaping held this exchange (connect delay plus waits). Null at
Normal. Shown:

- In request rows: the timing bar's solid part is the time without shaping, the hatched part `addedMs`.
- In the detail pane: a "Where the time went" bar, "Server 120 ms" and "Slow 3G +544 ms".
- HAR export puts `addedMs` in `timings._throttled` (custom fields start with an underscore in HAR).
- Agents see it in `get_request` and `list_requests` as `added_ms`.

### Network tab UI (proposal C)

- **Conditions button** in the capture bar after the HTTPS chip (`NetworkBars.kt`, `CaptureBar`). Shows a signal
  icon and the condition name ("Conditions" at Normal). Amber container while a condition is on, red for Offline.
  Below `COMPACT_BAR_UNDER` it shows only the icon (same folding as the other bar items).
- **Picker** expands below the bar, above the filter row (expand and shrink with `layoutSpring()`; the list's height
  animates with it). Contents: six tiles with signal icons and their numbers (one row that scrolls sideways when
  narrow), the Custom sliders (expand when Custom is picked), the Offline scope choice (expands when Offline is
  picked), and the load-time line ("Home screen loads in 3.3 s · 5.5× slower" with two bars). Done or the button
  closes it; Esc too.
- The load-time line estimates from the captured app's requests of the last 30 s: their span at Normal versus with
  the condition's added time. Until there are requests it reads "Shows once the app makes requests."
- **Strip** under the bar while any condition is on: signal icon, name, numbers, "5.5× slower", "set by Claude Code"
  when an agent set it, Change (opens the picker) and Turn off. Amber, red for Offline. At narrow widths the numbers
  and the slow-down drop.
- **Title-bar chip** in the mirror window ("Slow 3G", amber; "Offline", red), so the condition shows on every tab.
- The phone's mirror window starts every time at Normal. Closing the window sets Normal (and brings back the radios).
- Motion: every appear, disappear and swap animates (expand, tile check pop, strip in and out, chip width, bar
  widths). Reduce motion snaps or fades. Sizes from the window follow drags directly.
- Narrow layouts follow `docs/superpowers/specs/2026-11-12-narrow-window-layouts-design.md`; scene tests at 360, 520,
  700 and 1000 dp, and the Network tab's narrow test covers the button, picker and strip.

### Agent tools (MCP)

New tools, in the Network capture area of the server:

- `set_network_conditions(serial?, preset, latency_ms?, down_kbps?, up_kbps?, loss_percent?, scope?)`: preset is one
  of `normal`, `slow_3g`, `fast_3g`, `lossy_wifi`, `offline`, `custom`; scope `captured_apps` (default) or
  `whole_phone`. Needs a capture running in the phone's mirror window. Answers the previous condition, so the agent
  can put it back.
- `clear_network_conditions(serial?)`: back to Normal.
- `capture_status` gains `conditions` (preset, numbers, scope, set by).

Switches: "Set network conditions" (default Allow) and "Offline for the whole phone" (default Off) in a new
"Network conditions" group on the Network tab. `whole_phone` needs both. The Ask prompt reads "Let Claude Code
throttle Pixel 8?" with the condition in its text.

When an agent sets a condition, the strip names it. When that agent's session ends (`AgentServer` session
`onClose`), its condition goes back to Normal if it is still the agent's. A condition the user set is never cleared
by an agent leaving. The server instructions and `list_devices` capabilities mention the new tools.

### Off / Ask / Allow for agent tools

- `AgentSettings` gains `changeLevels: Map<String, ChangeLevel>?` (`ChangeLevel { Off, Ask, Allow }`) for every
  `SwitchKind.Changes` switch. Reads and Private data switches keep `switches`.
- New installs (no settings file, or no agent settings): each change switch takes its new default.
- Existing files (`changeLevels` missing): migrate once in `normalized()`: a change switch that is on (stored, or its
  old default) becomes `Ask` or `Allow` from the file's `changeMode`; off becomes `Off`. `changeMode` is then kept
  only to read old files, like the existing legacy fields, and never written.
- `AgentSettings` also gains `newToolLevel: ChangeLevel` (Ask or Allow): Allow on new installs, the old `changeMode`
  on migrated ones. A change switch with no entry in `changeLevels` (one added in this or a later release) whose
  default is Allow starts at `newToolLevel`; a default of Ask or Off is used as is. So the new "Set network
  conditions" starts at Ask for an install that was on Ask me. All ask and All allow don't change `newToolLevel`.
- `AgentSwitch` gets `defaultLevel` for change switches. Defaults: Allow, except AppControl → Ask, AllApps → Off, the
  new WholePhoneOffline → Off.
- `PermissionGate` asks per tool from its level instead of the global mode. Ask keeps today's behaviour: one prompt
  the first time a tool acts on a phone. The prompt gets a third button, "Always allow", which sets that tool to
  Allow.
- Settings › AI: each change row shows an `AdaptiveSegmentedButtons` Off / Ask / Allow (`Full`, `Icons`, `Menu` as the
  row narrows); the group header counts "3 allowed · 1 asks · 1 off"; Overview's card becomes "Set every change tool
  at once" with All ask and All allow (they skip tools that are Off) and a snackbar with Undo. The "Tools on" tile
  counts tools not Off.
- Quick actions that confirm, or that an agent made, still ask every time (unchanged).

## Pull requests

One branch, `feat/network-conditions`, three PRs into it, each merged on green CI, then the branch into `main`
after the user's hand check:

1. Off / Ask / Allow: settings model and migration, `PermissionGate`, the prompt's Always allow, Settings › AI rows
   and Overview card, tests.
2. Network conditions: the model, the shaping layer, `addedMs`, the Network tab button, picker, strip and row bars,
   the detail pane bar, the title-bar chip, whole-phone radios with their restore paths, HAR field, tests.
3. Agent tools: `set_network_conditions`, `clear_network_conditions`, `capture_status`, the two switches, ending an
   agent's condition with its session, `added_ms` in request tools, server instructions.

## Calls made after the builder check (designer's calls)

- **Which flows.** A condition shapes every flow `FlowRouter` relays for that phone: the user's picked apps, an
  agent's watch list, and All apps mode alike. "One condition per phone" means exactly that.
- **Lifetime.** The condition belongs to the phone's mirror window, not to `CaptureSession`. Stopping or restarting
  capture keeps it; closing the window ends it. The picker works with capture stopped; the strip then adds "Applies
  while capturing". Radio restore never depends on a capture session existing.
- **Whole phone.** The capture tunnel stays up (it runs over USB `adb reverse`). Which radios were on is read when
  Offline is set. The serial and the radios turned off are also written to a small file in the data dir, removed on
  restore; on the next launch, when that phone connects, the app turns those radios back on and deletes the entry
  (repair after a crash). If the user turns a radio back on meanwhile, the restore only enables, never disables.
- **Retried.** A label the list derives while a loss condition is on; not a field on `Exchange`, not in HAR or MCP.
- **addedMs for every kind.** HTTP, websocket, MQTT, raw TCP, UDP and DNS exchanges all carry `addedMs`; every row
  kind shows the hatched part. The shaping wrapper reports into the flow's exchange record, whatever relay owns it.

## Left to the builder

- Where exactly the shaping wraps the streams in `FlowRouter`, and the token bucket's implementation.
- The exact retransmit stall and the reset rule for high loss, within the behaviour above.
- How the load-time estimate picks its 30 s window and which app it names when several are captured (the one with
  the most requests).
- The icon for the Conditions button.
