# Live layout PR3: the Inspect UI — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.
> Execution chosen: native inline (superpowers:executing-plans), then one Opus whole-branch review.

**Goal:** Inspect › Layout shows where its tree comes from (Snapshot or Live), offers live layout in one click with a
sheet that explains it, installs or updates the companion when needed, handles a phone that blocks it, explains it
once in a hint card when a snapshot read fails mid-animation, and follows the screen on the phone's change notices.

**Architecture:** `:core:device` gets two small `LiveLayout` additions (resend Hello after the disconnect tick
changes; a rate-limited probe). `:feature:inspect` gets a narrow `LiveControl` seam (one phone's live layout, the
companion setup and the two settings), a plain state holder `LiveLayoutState` that owns every UI decision (sheet
variant, busy chip, waiting poll, hint), and composables for the source row, the sheet card, the Live menu and the
hint card. `InspectState` follows `changes` when live. `:feature:mirror`'s `QuickActions` builds it from Koin and
probes when the mirror window opens.

**Tech Stack:** Kotlin/JVM, coroutines, Compose Desktop (Material 3, `:core:ui` motion helpers), Koin.

**Spec:** `docs/superpowers/specs/2026-12-22-live-layout-design.md` (section "Inspect › Layout UI", decisions 1–4,
calls 1 and 3). Mockup (approved): `…/scratchpad/live-layout/index.html`, desktop side. PR2's plan:
`docs/superpowers/plans/2026-12-22-live-layout-pr2.md`.

## Global Constraints

- With the service off or no companion, Inspect works as today; the only new thing is the Snapshot chip and its
  "Make it live" link. Never show an error about the service on a phone that doesn't have it.
- Offered only in Inspect › Layout. Macros, agents and repros get no chip, no hint, no new UI.
- "Turn off when this phone disconnects" defaults on (`Settings.liveLayoutOffOnDisconnect = true`); the sheet's tick
  and the menu's tick read and write that one setting.
- `:feature:inspect` depends only on core modules: reach the installer through `CompanionSetup` (`:core:device`),
  never `:feature:network`.
- Every UI state change has motion: sizes/positions `layoutSpring()`, fades/colors short tweens (150 ms); under
  `LocalReduceMotion` they snap or fade. Clamp animated sizes `coerceAtLeast(0)`. Take `motion` as a parameter like
  `LayoutSegment` does.
- Works at 360, 520, 700 and 1000 dp sheet widths; wide (≥ 1000) layout of the existing Layout tool unchanged.
- Busy probes are cheap but adb-bound: at most one probe per phone per 10 s outside the waiting poll
  (`LIVE_PROBE_GAP_MS = 10_000`); the waiting poll runs every 1 s (`LIVE_WAIT_POLL_MS = 1_000`) and gives up after
  2 minutes (`LIVE_WAIT_LIMIT_MS = 120_000`, user's call 2026-12-22): the sheet turns to its NoAnswer variant with
  `Try again` (user picked a separate "didn't answer" card over the Blocked one; mockup
  https://claude.ai/artifact/AtFdAF232DLqaYJEWwiu8d section 3). The arrival probe and opening Inspect still pick the service up later.
- User's calls 2026-12-22: the sheet is an inline card under the chip (not the mockup's bottom overlay); the hint card
  is gone for good for that phone once either `Not now` or `See what it does` is pressed.
- Assumes PR2's review fixes have landed (timeout drops the connection → Off; probe checks the setting first;
  lazy computer name; malformed setting → Blocked; adb throw → Off).
- Tests pass `motion` explicitly; scene tests per width build a new scene.

### Exact copy (from the mockup unless marked *derived*)

| Where | Text |
|---|---|
| Snapshot chip | `Snapshot` · meta `read {age}` · link `Make it live` |
| Snapshot failed (animating) | `Snapshot` · meta `couldn't read: the screen was animating` |
| Live chip | `Live` · meta `updated {age} · {ms} ms` (no reads yet: `updated just now`) |
| Busy chips | `Turning on…` · `Installing Scrcpy Vwr Capture…` · `Waiting for the phone` · *derived* `Updating Scrcpy Vwr Capture…` |
| Sheet, offer | title `Make the layout live` · `Today each read asks the phone for a fresh dump. Live layout keeps the tree ready in Scrcpy Vwr Capture instead.` |
| Five gains (title / line) | `Follows the screen` / `The tree and the pink bounds update as the screen changes. No Refresh, no 1 s wait.` · `About 30 ms a read` / `Instead of 1 to 2 s. Picking an element feels instant.` · `Works while it moves` / `Reads no longer fail while a list scrolls or a screen animates.` · `Leaves your tests alone` / `A UI test running on the phone isn't interrupted by a read.` · `Faster everywhere` / `Macros, agents and repros use it too, with nothing to set.` |
| Privacy line | `It turns on the accessibility service in Scrcpy Vwr Capture on {phone}. The service reads the screen only when Scrcpy Vwr asks, and sends it only to this computer.` |
| Tick | `Turn off when this phone disconnects` |
| Buttons | `Not now` / `Turn on` |
| Sheet, no companion | `Live layout needs Scrcpy Vwr Capture on {phone}, the small app the Network tab already installs. Snapshot keeps working without it.` + gains · `Not now` / `Install and turn on` |
| Sheet, outdated *derived* | `Live layout needs a newer Scrcpy Vwr Capture on {phone}. Updating keeps what the Network tab set up. Snapshot keeps working meanwhile.` + gains · `Not now` / `Update and turn on` |
| Install failed *derived* | note `Couldn't install Scrcpy Vwr Capture on {phone}. Snapshot keeps working.` (button stays, retries) |
| Sheet, blocked | title `{phone} didn't allow it over USB` · warn note `This phone blocks accessibility services set from a computer (often a work phone).` · `You can turn it on on the phone: Settings › Accessibility › Scrcpy Vwr Capture. Snapshot keeps working meanwhile.` · `Keep snapshot` / `Open the setting on the phone` |
| Sheet, no answer | title `{phone} didn't answer` · `We checked for 2 minutes and live layout didn't start. If you turned it on, it may need a moment; Inspect picks it up next time it opens.` · `Not now` · `Try again` (Try again = `openSettingsAndWait()` again) |
| Sheet, waiting | title `Waiting for the phone` · `Accessibility settings is open on {phone}. Turn on Scrcpy Vwr Capture there, then tap Allow.` · `Cancel` |
| Live menu | `Live layout is on` · `Last read {ms} ms · {reads} updates since it turned on. Macros, agents and repros are using it too.` (no reads yet: `No reads yet. Macros, agents and repros are using it too.`) · tick `Turn off when this phone disconnects` · red `Turn off live layout` |
| Hint card | title `Live layout reads while the screen moves` · `Snapshot reads fail while a screen animates and take 1 to 2 s. With live layout on, the tree follows the screen and reads take about 30 ms.` · `Not now` / `See what it does` |
| Layout header status, live *derived* | `On. Updates as the screen changes.` (snapshot keeps `On. Reads the screen when it changes, at most once a second.`) |
| Layout help line, live *derived* | `Hover the phone to see what's under the pointer. Click to pick. Reads the view and Compose tree live through Scrcpy Vwr Capture; Compose test tags show as IDs.` |

`{phone}` is `InspectState.deviceName()`. `{age}` from `ageText(ms)`: `< 1 s` → `just now`; `< 10 s` → one decimal
(`1.4 s ago`); `< 60 s` → whole seconds (`12 s ago`); else whole minutes (`3 min ago`).

## Review Focus

1. **Phone unplugged or live dropped while the sheet, menu or waiting poll is open** → the chip returns to Snapshot,
   the menu closes, the waiting poll stops on its own when the serial leaves (its probe fails silently); no error card
   about the service. Test in Task 2 (`state Off while menu open closes the menu`).
2. **Service turned on from the phone while Inspect is shown** → the next rate-limited probe (Layout turning on, mirror
   open) finds it and the chip goes Live with no click. Test in Task 2 (`probe on start finds a service turned on on the phone`).
3. **Live reads failing mid-follow** (timeout → state Off per PR2 fix) → InspectState goes back to the 1 s
   screen-change loop and stops listening to `changes`; no read storm. Test in Task 3
   (`dropping to Off returns to the 1 s gap`).
4. **Change notices flooding** (a scrolling list sends ≤ 10/s) → reads stay one at a time, debounced 100 ms, never
   overlapping; Freeze screen still stops them. Test in Task 3 (`changes are debounced and frozen stops them`).
5. **Double clicks / two mirror windows on one phone** → a second Turn on or Install while one runs is ignored; two
   `LiveLayoutState`s on one serial both show Live from the shared `LiveLayout.states`. Test in Task 2
   (`turn on twice runs once`).

---

### Task 1: LiveLayout additions and the hint setting (`:core:device`, `:core:common`)

**Files:**
- Modify: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayout.kt`
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/state/AppSettings.kt`
- Test: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayoutTest.kt` (uses `FakeLayoutPhone`)

**Interfaces:**
- Produces:
  - `suspend fun LiveLayout.sendOffOnDisconnect(serial: String): Boolean` — writes a fresh `Hello(appVersion, computer(), offOnDisconnect())` on the open connection; false when not connected. The companion already handles a repeated Hello (`LayoutService.onMessage` updates `offOnDisconnect`).
  - `suspend fun LiveLayout.probeSoon(serial: String): Boolean` — returns true at once when On; otherwise calls `probe` unless the last probe for that serial started under `LIVE_PROBE_GAP_MS` ago (then false). `const val LIVE_PROBE_GAP_MS = 10_000L`; clock injectable via a new constructor param `clock: () -> Long = { System.nanoTime() / 1_000_000 }`.
  - `Settings.liveLayoutHintDismissed: Set<String> = emptySet()` (serials) with a KDoc line.

- [ ] **Step 1: Write the failing tests** in `LiveLayoutTest`:
  - `resending hello carries the new disconnect choice` — connect, flip the `offOnDisconnect` lambda's backing var to false, `sendOffOnDisconnect(serial)` → `true`; `phone.hellos.last().offOnDisconnect == false`, `phone.hellos.size == 2`, state still `On`.
  - `resending hello when not connected is false` — no probe → `false`, `phone.hellos` empty.
  - `probeSoon waits ten seconds between probes` — phone `sayHello = false`; fake clock 0: `probeSoon` → false (one forward); clock 9_999: false, no new forward; clock 10_000: probes again (second forward).
  - `probeSoon is true at once when on` — after a probe that succeeded, `probeSoon` → true with no new forward.
- [ ] **Step 2:** `./gradlew :core:device:jvmTest --tests '*LiveLayoutTest*'` → FAIL (unresolved references).
- [ ] **Step 3:** Implement both functions and the setting. `probeSoon` keeps `ConcurrentHashMap<String, Long>` of last probe start.
- [ ] **Step 4:** Same command → PASS. Also `./gradlew :core:common:jvmTest` → PASS (settings round trip).
- [ ] **Step 5: Commit** `Live layout: resend the disconnect choice; rate-limited probes; hint setting`.

### Task 2: `LiveControl` seam and `LiveLayoutState` (`:feature:inspect`, no UI)

**Files:**
- Create: `feature/inspect/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/inspect/live/LiveControl.kt`
- Create: `feature/inspect/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/inspect/live/LiveLayoutState.kt`
- Test: `feature/inspect/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/inspect/live/LiveLayoutStateTest.kt`, `FakeLiveControl.kt` (same folder)

**Interfaces:**
- Consumes: Task 1; `LiveLayout`, `LiveState`, `CompanionSetup`, `CompanionLayoutStatus`, `AppSettings`.
- Produces:
```kotlin
/** One phone's live layout as Inspect sees it. */
interface LiveControl {
    val state: StateFlow<LiveState>
    fun changes(): Flow<Long>
    suspend fun probeSoon(): Boolean
    suspend fun probeNow(): Boolean
    suspend fun turnOn(): LiveState
    suspend fun turnOff()
    suspend fun openSettingsOnPhone()
    suspend fun companionStatus(): CompanionLayoutStatus
    suspend fun installCompanion(): Boolean
    val offOnDisconnect: StateFlow<Boolean>
    suspend fun setOffOnDisconnect(on: Boolean)   // stores the setting, then LiveLayout.sendOffOnDisconnect
    val hintDismissed: StateFlow<Boolean>
    fun dismissHint()                             // adds serial to Settings.liveLayoutHintDismissed
}
fun liveControl(serial: String, live: LiveLayout, companion: CompanionSetup, settings: AppSettings): LiveControl
// state via live.states.mapState { it[serial] ?: LiveState.Off } (mapState from :core:ui)

sealed interface LiveSheet {
    data object Offer : LiveSheet
    data class NeedsCompanion(val outdated: Boolean, val installFailed: Boolean = false) : LiveSheet
    data object Blocked : LiveSheet
    data object Waiting : LiveSheet
    data object NoAnswer : LiveSheet
}
enum class LiveBusy(val label: String) {
    TurningOn("Turning on…"), Installing("Installing Scrcpy Vwr Capture…"),
    Updating("Updating Scrcpy Vwr Capture…"), Waiting("Waiting for the phone"),
}
class LiveLayoutState(val control: LiveControl, private val scope: CoroutineScope, private val pollMs: Long = LIVE_WAIT_POLL_MS) {
    val sheet: StateFlow<LiveSheet?>
    val busy: StateFlow<LiveBusy?>
    val menuOpen: MutableStateFlow<Boolean>
    val hintShown: StateFlow<Boolean>   // a snapshot animating-failure happened, not dismissed, not On
    fun onShown()                       // Layout turned on / chip shown: launch control.probeSoon()
    fun openSheet()                     // companionStatus(): Missing/Outdated → NeedsCompanion, Ready → Offer
    fun closeSheet()                    // also cancels the waiting poll
    fun turnOn()                        // Offer: TurningOn → turnOn(); Blocked → sheet Blocked; NoCompanion/Outdated → NeedsCompanion; On → sheet null
    fun installAndTurnOn()              // Installing/Updating → installCompanion(); false → NeedsCompanion(installFailed = true); true → turnOn()
    fun openSettingsAndWait()           // openSettingsOnPhone(); sheet Waiting, busy Waiting; every pollMs probeNow() until On → sheet null
    fun turnOff()                       // menu closes; control.turnOff()
    fun onSnapshotFailed(reason: String)// isAnimatingFailure(reason) → hint may show
    fun dismissHint()                   // hint hides; control.dismissHint()
    fun seeWhatItDoes()                 // dismissHint() then openSheet()
}
const val LIVE_WAIT_POLL_MS = 1_000L
const val LIVE_WAIT_LIMIT_MS = 120_000L
internal fun isAnimatingFailure(reason: String): Boolean  // "idle state" ignoring case
internal fun ageText(ms: Long): String                     // rules in Global Constraints
```
A running turnOn/install/wait job is kept in one `Job?`; a second call while it's active is ignored. Collect
`control.state`: leaving `On` closes the menu; reaching `On` clears sheet and busy.

- [ ] **Step 1: Write the failing tests** (`runTest`, `FakeLiveControl` with settable answers and call counters):
  - `make it live opens the offer when the companion is ready` → `sheet.value == LiveSheet.Offer`.
  - `missing and outdated companions get their sheet` → `NeedsCompanion(outdated = false)` / `(outdated = true)`.
  - `turn on goes live and closes the sheet` → busy `TurningOn` while `turnOn` is suspended, then `sheet == null`, `busy == null`.
  - `turn on twice runs once` → `fake.turnOns == 1`.
  - `blocked shows the blocked sheet` → `sheet == LiveSheet.Blocked`, `busy == null`.
  - `install then turn on` → busy `Installing` (or `Updating` for outdated), then `fake.turnOns == 1`.
  - `install failure keeps the sheet with the note` → `NeedsCompanion(outdated = false, installFailed = true)`, `turnOns == 0`.
  - `waiting polls every second until on` → after `openSettingsAndWait`, `advanceTimeBy(2_500)` → `fake.probes == 2`; fake flips On → `sheet == null`.
  - `cancel stops the waiting poll` → `closeSheet()`, `advanceTimeBy(5_000)` → probe count unchanged.
  - `waiting gives up after two minutes` → after `openSettingsAndWait`, `advanceTimeBy(LIVE_WAIT_LIMIT_MS + 1_500)` →
    `sheet is LiveSheet.NoAnswer`, busy null, and probe count unchanged over a further `advanceTimeBy(5_000)`.
  - `state Off while menu open closes the menu`.
  - `probe on start finds a service turned on on the phone` → `onShown()` calls `probeSoon` once; fake goes On.
  - `hint shows once for an animating failure` → `onSnapshotFailed("ERROR: could not get idle state.")` → `hintShown` true; `onSnapshotFailed("null root node")` alone → false; dismissed or On → false; `dismissHint()` → `fake.hintDismissed.value == true`.
  - `age text` → `ageText(400) == "just now"`, `ageText(1_400) == "1.4 s ago"`, `ageText(12_300) == "12 s ago"`, `ageText(185_000) == "3 min ago"`.
- [ ] **Step 2:** `./gradlew :feature:inspect:jvmTest --tests '*LiveLayoutStateTest*'` → FAIL.
- [ ] **Step 3:** Implement `LiveControl`, `liveControl(...)`, `LiveLayoutState`. No Compose state inside; StateFlows only.
- [ ] **Step 4:** Same command → PASS.
- [ ] **Step 5: Commit** `Inspect: live layout state — sheet, busy chip, waiting poll, hint`.

### Task 3: InspectState follows live changes

**Files:**
- Modify: `feature/inspect/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/inspect/InspectState.kt`
- Test: `feature/inspect/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/inspect/InspectStateTest.kt`

**Interfaces:**
- Consumes: Task 2 (`LiveLayoutState`, `LiveControl.state`, `changes()`).
- Produces: new constructor param `val live: LiveLayoutState? = null` (null in tests and phones without adb: today's behaviour); `val lastReadAt: StateFlow<Long?>` (wall clock ms of the last finished read, Ready or Failed); `LIVE_DEBOUNCE_MS = 100L`.

Behaviour: while Layout is on and `live.control.state` is `On`, a collector debounces `changes()` by 100 ms and wakes the
read loop; the loop's gap is 0 instead of `READ_GAP_MS`; `onScreenChanged(false)` does not wake (live notices
replace it), `onScreenChanged(true)` still marks the tree stale and wakes. Leaving `On` cancels the collector and
restores the 1 s gap. Turning Layout on calls `live.onShown()`. A `LayoutRead.Failed` from a snapshot read calls
`live.onSnapshotFailed(reason)`.

- [ ] **Step 1: Write the failing tests** (virtual time, `FakeLiveControl`, fake `TreeSource` counting reads):
  - `live changes trigger reads without the 1 s gap` — On; emit change at t=0 and t=200 → reads at ≈100 and ≈300 (two reads, second < 1 000 ms after the first ended).
  - `changes are debounced and frozen stops them` — 5 changes within 50 ms → one read; `setFrozen(true)` then a change → no read.
  - `mirror frame changes don't read while live` — On; `onScreenChanged(false)` ×3 → no extra read.
  - `dropping to Off returns to the 1 s gap` — On then state Off; `onScreenChanged(false)` twice 100 ms apart → second read ≥ 1 000 ms after the first ended; further `changes` emits read nothing.
  - `turning layout on probes` → `fake.probeSoons == 1`.
  - `an animating snapshot failure reaches the hint` → source throws `TreeReadException("ERROR: could not get idle state.")` → `live.hintShown.value == true`.
  - `lastReadAt is set after each read`.
- [ ] **Step 2:** `./gradlew :feature:inspect:jvmTest --tests '*InspectStateTest*'` → new tests FAIL, old pass.
- [ ] **Step 3:** Implement. Keep the gap logic in one place (`gapMs()` = 0 when live On, else `READ_GAP_MS`).
- [ ] **Step 4:** Same command → PASS (all old tests too).
- [ ] **Step 5: Commit** `Inspect: follow the phone's change notices when live`.

### Task 4: Source row, sheet card, Live menu and hint card (UI)

**Files:**
- Create: `feature/inspect/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/inspect/live/LiveSourceRow.kt` (chip + meta + link + menu)
- Create: `feature/inspect/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/inspect/live/LiveSheetCard.kt` (all five sheet variants, the gains list)
- Create: `feature/inspect/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/inspect/live/LiveHintCard.kt`
- Modify: `LayoutSegment.kt` (row on top, then sheet card, hint card, Freeze screen, help line, failure card, tree), `InspectTab.kt` (live status line)
- Test: `feature/inspect/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/inspect/live/LiveUiTest.kt`

**Interfaces:**
- Consumes: Tasks 2–3; the copy table; `AdaptiveRow`, `layoutSpring`, `LocalReduceMotion` from `:core:ui`; theme `Checkbox`/`TextButton`/`Button` wrappers as `LayoutSegment` uses.
- Produces: `@Composable internal fun LiveSourceRow(state: LiveLayoutState, read: LayoutRead, lastReadAt: Long?, motion: Boolean)`, `LiveSheetCard(state, phone: String, motion)`, `LiveHintCard(state, motion)`. Test tags `LIVE_CHIP_TAG = "live-chip"`, `LIVE_SHEET_TAG = "live-sheet"`, `LIVE_HINT_TAG = "live-hint"`, `LIVE_MENU_TAG = "live-menu"`.

Decisions:
- The "sheet" is a card inline under the source row (pushes the hint and tree down), not a popup: it opens with
  `expandVertically(layoutSpring()) + fadeIn(tween(150))`, its variants swap with `AnimatedContent` (fade + container
  height via `layoutSpring`), closes the reverse way. Reduce motion: fade only.
- Chip: grey `Snapshot`, green `Live` with a pulsing dot (infinite alpha/scale tween; static under reduce motion), busy
  chips with a small spinner. Chip colour and label cross-fade (`animateColorAsState` 150 ms + `AnimatedContent`).
  Only the Live chip is clickable; it opens a `DropdownMenu` with the menu copy (kept outside any `PriorityBar`).
- Row: chip, meta and link on one line from 520 dp; narrower, the link wraps under (`FlowRow`, or `AdaptiveRow` when
  the meta gets under 40 px). Meta ages tick once a second while shown (`LaunchedEffect` + `delay(1_000)`).
- Gains list: title over line, one column at every width (each line wraps).
- Sheet buttons: `FlowRow`, end-aligned; at 360 dp they wrap to two lines rather than squeeze.
- Hint card: above the tree, never over it; `expandVertically(layoutSpring())` + fade; tonal surface (not error).
- Layout header status: `On. Updates as the screen changes.` while live; help line swaps to the live wording.
- `LAYOUT_PHONE_COSTS` (shown while off) stays as is: it describes the default snapshot.

- [ ] **Step 1: Write the failing scene tests** (`ImageComposeScene`, new scene per width, `motion = false` unless named, `FakeLiveControl`), each at 360, 520, 700, 1000 dp:
  - `snapshot chip shows its age and the link` → text `Snapshot`, `read 1.4 s ago`, `Make it live` present and inside the sheet width; nothing under 40 px wide.
  - `offer sheet shows the five gains, the privacy line and the ticked box` → all five gain titles, `Turn off when this phone disconnects` checked, `Turn on` inside the window.
  - `each sheet variant has its primary button inside the window` → `Install and turn on`, `Update and turn on`, `Open the setting on the phone`, `Cancel`, `Try again`.
  - `live chip and menu` → `Live`, `updated just now · 28 ms`; click chip → `Live layout is on`, `Last read 28 ms · 214 updates since it turned on. Macros, agents and repros are using it too.`, `Turn off live layout`.
  - `hint card sits above the tree` → hint's bottom ≤ tree's top (`INSPECT_TREE_TAG`).
  - `sheet opens with motion` (`motion = true`, 1 width) → sheet height strictly between 0 and settled after a few frames, then settled (`framesUntilStill(150)`).
  - `sheet snaps under reduce motion` (`motion = false`) → settled height on the first frame after opening.
  - `wide Layout render unchanged with live absent` → `InspectTab` with `live = null` at 1000 dp shows no `live-chip` tag.
- [ ] **Step 2:** `./gradlew :feature:inspect:jvmTest --tests '*LiveUiTest*'` → FAIL.
- [ ] **Step 3:** Implement the three composables and the `LayoutSegment`/`InspectTab` changes (all live UI absent when `state.live == null`).
- [ ] **Step 4:** `./gradlew :feature:inspect:jvmTest` → PASS (InspectTabTest and the rest unchanged).
- [ ] **Step 5: Commit** `Inspect: Snapshot/Live chip, Make it live sheet, Live menu and hint card`.

### Task 5: Wiring, narrow-width checks, docs

**Files:**
- Modify: `feature/mirror/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/QuickActions.kt:982` (InspectState construction)
- Modify: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/NarrowWidthsTest.kt` (next to `Inspect - Layout off and on at every sheet width`)
- Modify: `README.md` (the "Live layout (optional)" bullet, ~line 135), `feature/actions/src/jvmMain/resources/ai-skill/SKILL.md` (one note near `ui_tree`)

**Interfaces:**
- Consumes: `liveControl(serial, koin.get<LiveLayout>(), koin.get<CompanionSetup>(), koin.get<AppSettings>())`, `LiveLayoutState(control, scope)`.
- Produces: nothing new.

- [ ] **Step 1: Write the failing test** in `NarrowWidthsTest`: `Inspect - live layout chip and sheet at every sheet width` — for 360/520/700/1000: Layout on with a `FakeLiveControl` (reuse via `testOutput` of `:feature:inspect`, add `implementation(project(":feature:inspect", "testOutput"))` to `composeApp` jvmTest if not there), `openSheet()` → `check(scene, "Turn on", width, …)`; state On → `check(scene, "Live", width, …)`.
- [ ] **Step 2:** `./gradlew :composeApp:jvmTest --tests '*NarrowWidthsTest*Inspect*'` → FAIL (fake missing / not wired).
- [ ] **Step 3:** In `QuickActions`, pass `live = LiveLayoutState(liveControl(...), scope)` to `InspectState` and call `control.probeSoon()` once when the window's Inspect state is built (= mirror open; spec call 1). Make `FakeLiveControl` public. README: one paragraph on the Snapshot/Live chip, "Make it live", the sheet's disconnect tick, the Blocked path, and that macros, agents and repros use it quietly. SKILL.md: one line, "`ui_tree` answers in tens of ms when live layout is on for the phone (Inspect › Layout › Make it live); nothing to change in calls."
- [ ] **Step 4:** `./gradlew :composeApp:jvmTest --tests '*NarrowWidthsTest*' --tests '*FullGraphTest*'` and `./gradlew :feature:inspect:jvmTest :feature:mirror:jvmTest :core:device:jvmTest` → PASS.
- [ ] **Step 5: Hand-test run** (no commit needed for this step): `./gradlew :composeApp:run -PdevLabel="Live layout: Inspect chip and sheet"` on the emulator with the PR1 companion: Snapshot → Make it live → Turn on → Live follows a scrolling list; menu Turn off → Snapshot; uninstall companion → Install and turn on.
- [ ] **Step 6: Commit** `Live layout: Inspect wiring, narrow checks, README and skill notes`.

---

## Self-review notes

- Spec coverage: chip + busy states (T4), sheet + variants incl. outdated (T2/T4), menu (T4), hint once per phone in
  settings (T1/T2/T4), live following debounced 100 ms + help text (T3/T4), probe on mirror open and while Inspect
  shows, rate-limited (T1/T2/T5), waiting poll every second (T2), install/update via `CompanionSetup` (T2),
  README + AI skill notes (T5), narrow widths and motion (T4/T5).
- `offOnDisconnect` changes mid-connection reach the phone through a repeated Hello (T1); no protocol change.
