# Network conditions — Implementation Plan (PR 2 of 3)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Conditions picker in the mirror window's Network tab slows, makes lossy or cuts off the phone's captured traffic in the desktop relay, shows it everywhere, and records the time it added.

**Architecture:** A per-phone `Shaper` (owned by the mirror window's `NetworkController`, outliving capture runs) is handed to `CaptureSession` → `CaptureProxy`. Every TCP flow's upstream streams are wrapped at `Upstream` creation (so HTTP, websocket, MQTT and raw are all shaped without knowing it), UDP is shaped in `UdpRelay`, and `FlowRouter` refuses new flows while Offline. Each flow carries a `FlowShape` whose added time lands in `Exchange.timing.addedMs`. Whole-phone Offline turns radios off through adb with a repair file in the data dir.

**Tech Stack:** Kotlin, java.net blocking sockets on virtual threads, Compose Desktop, Koin, kotlin.test.

**Spec:** `docs/superpowers/specs/2026-12-21-network-conditions-design.md` (Conditions model, Shaping, What gets recorded, Network tab UI, Calls made after the builder check). Mockups: https://claude.ai/artifact/6mJQxCTesbgKNRz75ThfB1 (feature 10) and https://claude.ai/artifact/8tPB2ffEmXWgP9GQZnkua6 (proposal C).

**Branch:** `feat/conditions` from `feat/network-conditions` (after PR 1 merges); PR into `feat/network-conditions`, merged on green CI.

## Global Constraints

- Presets (latency ms / down kbps / up kbps / loss %): Normal 0/∞/∞/0; Slow 3G 400/400/400/0; Fast 3G 150/1600/750/0; Lossy Wi-Fi 40/20000/10000/8; Offline; Custom 0–2000 / 50–20000 / 50–20000 / 0–50, starting 250/1000/500/2, last Custom values kept for the app's run only.
- Offline scope `CapturedApps` (default) or `WholePhone`. Whole phone only on USB (not `isTcp`); otherwise disabled with "Needs USB: turning off Wi-Fi would disconnect this phone."
- One condition per phone, shaping every flow `FlowRouter` relays for it (picked apps, agent lists, All apps).
- Lifetime = the mirror window: survives capture stop/start, starts at Normal, Normal on window close. Strip adds "Applies while capturing" when capture isn't running.
- Latency: connect delayed by `latency`; each direction's data delivered no earlier than `latency/2` after read. Bandwidth: one token bucket per direction per phone, chunks ≤ 16 KB. TCP loss: per chunk, stall `200 + latency` ms; at loss ≥ 5 %, 3 stalls in a row on one flow resets it. UDP loss drops datagrams both ways.
- Offline captured apps: new flows `RelayAck.Unreachable`, open flows closed, UDP (and DNS) dropped.
- Whole phone: read which of Wi-Fi/mobile data are on when set; `svc wifi disable` / `svc data disable`; restore (enable only those, never disable) on condition change, window close, app quit (shutdown hook), and on next launch from `network-radios.json` in the data dir when the phone is seen.
- `Timing.addedMs: Long?` for every kind; null at Normal. HAR `timings._throttled`. "Retried" is a list-only label.
- Never shape the mirror video, adb, the control socket, or the tunnel itself — only upstream app traffic.
- UI copy: button "Conditions" at Normal, else the preset name; strip "<name> · <numbers> · 5.5× slower · set by <tool>" with "Change" and "Turn off"; load line "Home screen loads in 3.3 s · 5.5× slower" / "Shows once the app makes requests."; amber while on, red for Offline.
- Motion and widths per repo CLAUDE.md: `layoutSpring()`, `LocalReduceMotion`, scene tests at 360/520/700/1000 dp. Button folds to icon only under `COMPACT_BAR_UNDER`.
- PR 3 (agent tools) consumes `NetworkController.setCondition(c, SetBy.Agent(session, tool))` and `condition` state; keep them public.

## Review Focus

1. A condition changed while a download is mid-flight → the open flow follows the new rate from its next chunk, and Normal stops all waiting at once (no thread left sleeping on an old bucket).
2. Window closed while Whole phone Offline → radios come back even though capture was stopped first; repair file entry removed.
3. App killed while Whole phone Offline → next launch, when that phone appears, Wi-Fi/data turn back on (only the ones turned off) and the entry is removed.
4. Offline then Normal → new flows connect again; UDP/DNS answers flow again.
5. Normal → zero overhead: `Shaper` at Normal adds no sleeps, no `addedMs`, and doesn't wrap streams.

---

### Task 1: Conditions model and the shaper core

**Files:**
- Create: `feature/network/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/capture/NetworkCondition.kt`, `.../capture/Shaper.kt`
- Test: `feature/network/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/capture/ShaperTest.kt`

**Interfaces:**
- Produces:
  - `enum class ConditionPreset { Normal, Slow3G, Fast3G, LossyWifi, Offline, Custom }` with `title` ("Normal", "Slow 3G", "Fast 3G", "Lossy Wi-Fi", "Offline", "Custom").
  - `enum class OfflineScope { CapturedApps, WholePhone }`
  - `data class NetworkCondition(val preset: ConditionPreset, val latencyMs: Int = 0, val downKbps: Int? = null, val upKbps: Int? = null, val lossPercent: Int = 0, val scope: OfflineScope = OfflineScope.CapturedApps)` with `companion { val Normal; fun of(preset): NetworkCondition; fun custom(latencyMs, downKbps, upKbps, lossPercent): NetworkCondition /* clamps to ranges */ }`, `val isOffline`, `val isNormal`, `fun summary(): String` ("400 ms · 400 kbps down · 400 kbps up", "+ 8% loss").
  - `sealed interface SetBy { data object User; data class Agent(val session: String, val tool: String) }`; `data class ConditionState(val condition: NetworkCondition, val setBy: SetBy, val at: Long)`.
  - `class Shaper(clock: () -> Long = System::nanoTime-based ms, sleep: (Long) -> Unit = Thread::sleep, random: () -> Double = Math::random)`:
    - `@Volatile var condition: NetworkCondition` (setter: rebuild buckets, wake waiters, close tracked flows when Offline).
    - `val active: Boolean` (not Normal).
    - `fun flow(): FlowShape` — per-flow handle; `FlowShape.connect()` (sleeps latency, adds to `addedMs`), `down(n: Int)` / `up(n: Int)` (bucket + latency/2 + loss stall; returns false when the flow must reset), `addedMs: Long`, `track(c: AutoCloseable)`/`close()`.
    - `fun dropDatagram(): Boolean` (Offline or loss roll), `fun datagramDelayMs(): Long` (latency/2).
    - `fun refuseNew(): Boolean` = Offline.
  - Waiting is interruptible: a condition change bumps a generation; waits re-check every ≤ 50 ms against the new condition (Review Focus 1).

- [ ] **Step 1: Write failing tests** (`ShaperTest`, fake clock + recording sleep):
  - `presetsHaveTheSpecNumbers`: `of(Slow3G) == NetworkCondition(Slow3G, 400, 400, 400, 0)`, Fast 3G 150/1600/750/0, Lossy Wi-Fi 40/20000/10000/8; `custom(5000, 10, 99999, 90)` clamps to 2000/50/20000/50.
  - `normalAddsNothing`: Normal → `flow().connect(); down(16384)` → no sleeps, `addedMs == 0`, `active == false`.
  - `latencyDelaysConnectOnceAndHalvesPerDirection`: Slow 3G → `connect()` sleeps 400; `down(1)` waits ≥ 200 total.
  - `bucketLimitsRate`: down 400 kbps → `down(50_000)` (split into 16 KB chunks) accumulates ≥ 1000 ms of waits (50 000 B × 8 / 400 000 b/s).
  - `bucketIsSharedAcrossFlows`: two flows each `down(25_000)` → total wait ≈ same as one 50 000.
  - `lossStallsAndResetsAfterThree`: loss 10 %, random always 0.0 → three `down` calls stall 200+latency each and the third returns false.
  - `changeWakesWaiters`: a `down` waiting on 50 kbps returns within 100 ms (fake clock) of switching to Normal.
  - `offlineClosesTrackedFlowsAndRefusesNew`: tracked closeable closed on switch to Offline; `refuseNew()` true; back to Normal false.
  - `summaryText`: Slow 3G → "400 ms · 400 kbps down · 400 kbps up"; Lossy Wi-Fi ends "· 8% loss"; 1600 → "1.6 Mbps".
- [ ] **Step 2: Run** `./gradlew :feature:network:jvmTest --tests '*ShaperTest*'` — Expected: FAIL (unresolved).
- [ ] **Step 3: Implement.** Token bucket: tokens in bytes, capacity one 16 KB chunk, refill at `kbps*125` B/s from the clock. Loss reset counter per flow, reset on a chunk without stall.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(network): network condition presets and the shaper`

### Task 2: Shaping in the relay, and addedMs

**Files:**
- Modify: `capture/Exchange.kt:51` (`Timing.addedMs: Long? = null`), `capture/CaptureProxy.kt` (ctor `shaper: Shaper = Shaper()`; `Upstream` wraps `socket` streams with the flow's shape when `shaper.active` at creation or later — wrap always, the wrapper is a pass-through at Normal; `pipe` unchanged), `capture/FlowRouter.kt` (refuse with `RelayAck.Unreachable` when `refuseNew()`, before `openRaw`; `connect()` before the RelayAck Ok; track the app socket and upstream), `capture/HttpRelay.kt`, `RawRelay.kt`, `MqttRelay.kt`, `UdpRelay.kt` (drop/delay datagrams both ways; DNS goes with it), `capture/CaptureSession.kt` (ctor `shaper: Shaper = Shaper()` passed to `CaptureProxy`), `capture/Exports.kt:332` (`_throttled`)
- Test: `capture/ShapedRelayTest.kt` (new, FlowRouterTest's loopback helpers), `capture/ExportsTest.kt` (or the HAR test that exists)

**Interfaces:**
- Consumes: Task 1 `Shaper`, `FlowShape`.
- Produces: `Timing.addedMs`; every recorder finish sets `addedMs = shape.addedMs.takeIf { it > 0 }`.

- [ ] **Step 1: Write failing tests** (real loopback, short numbers via `NetworkCondition.custom`):
  - `latencyIsAddedToTcpAndRecorded`: custom 300 ms → echo round trip ≥ 300 ms; exchange `timing.addedMs` ≥ 300.
  - `offlineRefusesNewFlowsAsUnreachable`: Offline → `open()` ack is `RelayAck.Unreachable`; back to Normal → Ok.
  - `offlineClosesAnOpenFlow`: open echo, set Offline → app socket reads EOF within 1 s.
  - `udpLossDropsDatagrams`: loss 50 % with `random = { 0.0 }` → echo datagram never comes back within 500 ms; Normal → it does.
  - `normalLeavesAddedMsNull`: Normal echo → `addedMs == null`.
  - `harCarriesThrottled`: an exchange with `addedMs = 544` → HAR entry `timings._throttled == 544`; null → key absent.
- [ ] **Step 2: Run** `./gradlew :feature:network:jvmTest --tests '*ShapedRelayTest*' --tests '*Export*'` — Expected: FAIL.
- [ ] **Step 3: Implement** per Files. The tunnel's own control socket and the relay handshake are never wrapped.
- [ ] **Step 4: Run** the same plus `--tests '*FlowRouterTest*' --tests '*UdpRelayTest*' --tests '*CaptureProxyTest*'` — Expected: PASS (existing tests untouched by Normal).
- [ ] **Step 5: Commit** `feat(network): shape captured traffic and record the added time`

### Task 3: The window's condition, and whole-phone radios

**Files:**
- Modify: `ui/mirror/network/NetworkController.kt` (ctor `shaper: Shaper = Shaper()`, `radios: PhoneRadios? = null`, `onUsb: () -> Boolean = { true }`; `val conditionState: StateFlow<ConditionState>`; `fun setCondition(c: NetworkCondition, by: SetBy = SetBy.User)`; `var lastCustom`; `close()` sets Normal and restores radios before cancelling scope, on `registry.scope`)
- Create: `capture/PhoneRadios.kt` — `interface PhoneRadios { suspend fun snapshot(): Radios; suspend fun off(r: Radios); suspend fun on(r: Radios) }`, `data class Radios(val wifi: Boolean, val data: Boolean)`, `class AdbPhoneRadios(serial, shell)` (`settings get global wifi_on`, `settings get global mobile_data`, `svc wifi|data enable|disable`); `class RadioRepair(file: Path)` (`JsonFile` map serial → Radios; `remember`, `forget`, `pending(serial)`)
- Modify: `feature/mirror/.../ui/mirror/QuickActions.kt:900` (build `Shaper`, `AdbPhoneRadios`, pass `onUsb = { !device.isTcp }` from the device list, and `shaper` into `CaptureSession`); `composeApp/.../di/AppModule.kt` (single `RadioRepair(dataDir.path.resolve("network-radios.json"))`; on each device that comes online with a pending entry, `on(radios)` then `forget`); a JVM shutdown hook that restores any window still Offline (best effort, blocking ≤ 3 s)
- Test: `ui/mirror/network/NetworkConditionsTest.kt` (NetRig + fake radios), `capture/RadioRepairTest.kt`

**Interfaces:**
- Consumes: Task 1, Task 2 (`CaptureSession(shaper=)`).
- Produces: `NetworkController.conditionState`, `setCondition`, `canWholePhone: Boolean`, `lastCustom` — PR 3 uses `setCondition(c, SetBy.Agent(...))`.

- [ ] **Step 1: Write failing tests:**
  - `startsAtNormalAndSurvivesCaptureStop`: rig → Normal; set Slow 3G; stop + start capture → still Slow 3G; `shaper.condition` follows.
  - `closeSetsNormalAndRestoresRadios`: Whole phone Offline with snapshot (wifi on, data off) → `off` called with wifi only; `close()` → `on(wifi only)`; repair entry removed.
  - `changingAwayFromWholePhoneRestores`: Whole phone → Slow 3G → radios on.
  - `wholePhoneNeedsUsb`: `onUsb = { false }` → `setCondition(offline whole phone)` throws/ignored and `canWholePhone == false`.
  - `RadioRepairTest.repairsOnlyWhatWasTurnedOff`: entry (wifi true, data false) → repair calls `on(Radios(true,false))` once, entry gone; `on` never disables.
- [ ] **Step 2: Run** `./gradlew :feature:network:jvmTest --tests '*NetworkConditionsTest*' --tests '*RadioRepairTest*'` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same, plus `:feature:mirror:jvmTest` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(network): one condition per mirror window, with whole-phone radios`

### Task 4: Conditions button, picker and strip

**Files:**
- Create: `ui/mirror/network/ConditionsPicker.kt` (button, picker, strip, load estimate)
- Modify: `ui/mirror/network/NetworkBars.kt:204` (button after `HttpsChip`; icon-only when compact), `ui/mirror/network/NetworkTab.kt:595-604` (picker and strip after `CaptureBar`/`AgentChips`, before `AppFilterRow`; Esc closes the picker)
- Test: `ui/mirror/network/ConditionsPickerTest.kt`, extend `NetworkNarrowTest.kt`

**Interfaces:**
- Consumes: Task 3 controller API.
- Produces: `fun loadEstimate(exchanges: List<Exchange>, now: Long): LoadEstimate?` (`data class LoadEstimate(val app: String, val normalMs: Long, val shapedMs: Long)`, `factor`), used by the strip and picker.

- [ ] **Step 1: Write failing tests:**
  - `buttonOpensPickerAndPickingSets`: click "Conditions" → six tiles; click "Slow 3G" → `conditionState` Slow 3G; button text "Slow 3G"; strip shows "Slow 3G" and "Turn off"; "Turn off" → Normal, strip gone after settle.
  - `customShowsSliders`: pick Custom → "Latency", "Download", "Upload", "Loss" with 250 ms / 1 Mbps / 500 kbps / 2 %.
  - `offlineShowsScopeAndUsbNote`: pick Offline with `onUsb = { false }` → "Whole phone" disabled and "Needs USB: turning off Wi-Fi would disconnect this phone." shown.
  - `stripSaysAppliesWhileCapturing`: capture stopped, Slow 3G → "Applies while capturing".
  - `loadEstimateText`: exchanges of one app spanning 600 ms at Normal with `addedMs` totalling 2700 → "loads in 3.3 s · 5.5× slower"; none → "Shows once the app makes requests."
  - Narrow (360/520/700/1000): button (or its icon) inside the bar, picker tiles reachable (row scrolls), strip's Turn off inside the window, no text under 40 px.
- [ ] **Step 2: Run** `./gradlew :feature:network:jvmTest --tests '*ConditionsPickerTest*' --tests '*NetworkNarrowTest*'` — Expected: FAIL.
- [ ] **Step 3: Implement.** Picker and strip use `AnimatedVisibility` with `expandVertically(layoutSpring())`/`shrinkVertically`, fades under reduce motion; tile check pops with a spring scale; amber/red containers animate with short color tweens.
- [ ] **Step 4: Run** the same plus `--tests '*NetworkTabTest*'` — Expected: PASS.
- [ ] **Step 5:** Screenshots: `./gradlew :feature:network:jvmTest -Pscreenshots --tests '*NetworkScreenshotTest*'`; look at 360 and 1000; wide renders without a condition match before.
- [ ] **Step 6: Commit** `feat(network): Conditions button, picker and strip in the Network tab`

### Task 5: Added time in rows and detail, and the title-bar chip

**Files:**
- Modify: `ui/mirror/network/NetworkList.kt:559` (`RowCells` time column: `"120 ms"` plus amber `"+544"` when `addedMs`; a "Retried" label when a loss condition is on and the same host+path came within 2 s after a failure), `ui/mirror/network/NetworkDetail.kt:661` (`TimingView`: an "Added by <condition>" hatched phase after the others; "Where the time went" header line "Server 120 ms · Slow 3G +544 ms")
- Modify: `feature/mirror/.../ui/mirror/MirrorTopStrip.kt:114` (`condition: ConditionChip? = null` slot, same `StripSlot` pattern and room reservation as the agent chip), `MirrorWindow.kt:531` (build it from `quickActions.network?.conditionState`)
- Test: `ui/mirror/network/NetworkFlowDetailTest.kt` (extend), `feature/mirror/src/jvmTest/.../MirrorTopStripTest` (or the existing top-strip test)

- [ ] **Step 1: Write failing tests:** row shows "+544" for `addedMs = 544` and nothing for null; detail shows "Slow 3G +544 ms"; title strip shows "Slow 3G" (amber) and "Offline" (red) chips and hides at Normal; `retriedLabel` true for a failed GET /a then GET /a within 2 s under loss.
- [ ] **Step 2: Run** `./gradlew :feature:network:jvmTest --tests '*NetworkFlowDetailTest*' :feature:mirror:jvmTest` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same — Expected: PASS.
- [ ] **Step 5: Commit** `feat(network): show the added time and a title-bar chip`

### Task 6: Full check and PR

- [ ] **Step 1:** `./gradlew jvmTest` — Expected: PASS.
- [ ] **Step 2:** README: a "Network conditions" paragraph in the Network capture section (presets, Offline scopes, USB note, strip and chip).
- [ ] **Step 3: Commit** `docs: network conditions in the README`; push `feat/conditions`, PR into `feat/network-conditions`, merge on green CI.
