# Live layout PR2: the desktop source switch — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every layout read on the desktop (Inspect, the accessibility check, Macros, agents, Repros) uses the
companion's live layout service when it's on for that phone and falls back to `uiautomator dump` otherwise, with
turn-on and turn-off over adb ready for PR3's UI.

**Architecture:** `:core:device` gets one seam, `ScreenDumper` (a phone's screen as uiautomator XML), with a
uiautomator implementation and `PreferLiveDumper`, which asks `LiveLayout` first. `LiveLayout` keeps one connection
per serial to `scrcpyvwr_layout` (adb forward + TCP), matches answers by id, and turns the service on or off with
`settings`. Koin binds one `ScreenDumper` for the app; every consumer takes it instead of building its own
uiautomator read. No UI in this PR: live is used only when the service is already on.

**Tech Stack:** Kotlin/JVM, coroutines, `:capture-protocol` (`LayoutMessage`, `readLayout`/`writeLayout`), Koin.

**Spec:** `docs/superpowers/specs/2026-12-22-live-layout-design.md` (PR1's spike notes: `…-live-layout-spike.md`)

## Global Constraints

- With the service off, or no companion, nothing changes from today: same commands, same messages, same timeouts.
- A read never waits more than 3 s on live before falling back (`LIVE_READ_TIMEOUT_MS = 3_000`).
- Live answers are untrusted (any app on the phone could own the socket name): use a `DumpResult` only when its xml
  starts with `<?xml` and contains `<hierarchy`; anything else falls back to uiautomator for that read.
- Turning on never drops other entries of `enabled_accessibility_services`; turning off removes only ours and
  leaves `accessibility_enabled` alone. Our entry: `com.programmersbox.scrcpyviewer.capture/.layout.LayoutService`
  (Android may store it fully qualified: `…/com.programmersbox.scrcpyviewer.capture.layout.LayoutService`; match both).
- State is keyed by adb serial, no merging. One connection per serial for as long as adb lists the device online.
- `Hello` carries `computer` (the computer's host name) and `offOnDisconnect` (`Settings.liveLayoutOffOnDisconnect`,
  default true).
- Opening the setting on the phone (for PR3's Blocked path) uses `am start -a android.settings.ACCESSIBILITY_SETTINGS`.
- `internal` stops at the module; public only what another module uses. No module depends on a higher one.
- Gradle one at a time: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`.
  Device checks on `emulator-5554` only.

## Review Focus

1. The phone is unplugged mid-read: the read falls back (or fails as today) within 3 s, the connection and forward
   are dropped, and the state goes Off (Task 2: `aConnectionThatDiesMidReadFallsBackWithin3s`).
2. Two reads at once on one phone (Inspect and an agent): each gets its own answer by id, never the other's
   (Task 2: `concurrentReadsGetTheirOwnAnswers`).
3. A phone whose companion answers with garbage or a non-uiautomator document: falls back, never shown
   (Task 3: `untrustedAnswersFallBack`).
4. `enabled_accessibility_services` holding `null`, an empty string, TalkBack, or our entry already (short or long
   form): turn-on adds ours once and keeps the rest; turn-off removes only ours (Task 1: the `AccessibilityList`
   tests).
5. A device that leaves adb while On: its forward is removed, nothing keeps retrying, and a device coming back is
   probed again (Task 4: `aDeviceThatLeavesIsClosedAndProbedWhenBack`).

---

### Task 1: ScreenDumper seam and the accessibility list helpers

**Files:**
- Create: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/ScreenDumper.kt`
- Modify: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/TreeSource.kt`
- Create: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/AccessibilityList.kt`
- Test: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/DumperSourceTest.kt`,
  `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/live/AccessibilityListTest.kt`

**Interfaces:**
- Produces:
  - `fun interface ScreenDumper { suspend fun dump(serial: String): String }` — the XML, or the phone's own words
    when it couldn't read (today's `uiDumpCommand` contract).
  - `class UiAutomatorDumper(shell: suspend (serial: String, cmd: String) -> String) : ScreenDumper`
  - `class DumperSource(dumper: ScreenDumper, timeoutMs: Long = 10_000) : TreeSource` — today's `UiAutomatorSource`
    body over a dumper; same timeout text.
  - `fun UiAutomatorSource(shell: suspend (String, String) -> String, timeoutMs: Long = 10_000): TreeSource =
    DumperSource(UiAutomatorDumper(shell), timeoutMs)` (keeps existing call sites and tests compiling).
  - `const val LAYOUT_SERVICE = "com.programmersbox.scrcpyviewer.capture/.layout.LayoutService"`,
    `fun withLayoutService(current: String?): String`, `fun withoutLayoutService(current: String?): String?`
    (null = delete the setting), `fun hasLayoutService(current: String?): Boolean`.

- [ ] **Step 1: Failing tests**
  - `DumperSourceTest.readsThroughTheDumper`, `timeoutKeepsTodaysText` ("The phone didn't finish reading the screen in
    10 s"), `phoneWordsBecomeTheReason` (dumper returns `ERROR: null root node…` → `TreeReadException` with it).
  - `AccessibilityListTest`: `nullOrEmptyGivesOursAlone` (`null`, `""`, `"null"`); `keepsTalkBack`
    (`"com.google.android.marvin.talkback/.TalkBackService"` → that `:` ours); `alreadyThereIsNotAddedTwice` (short
    and long form); `offRemovesOnlyOurs` (`"a/.A:" + long form + ":b/.B"` → `"a/.A:b/.B"`); `offWhenOnlyOursDeletes`
    (→ null); `hasFindsLongForm`.
- [ ] **Step 2: Run, expect FAIL:** `./gradlew … :core:device:jvmTest --tests '*DumperSource*' --tests '*AccessibilityList*'`
- [ ] **Step 3: Implement.** Delete the old `UiAutomatorSource` class; `UiAutomatorSourceTest` keeps passing through
  the factory function.
- [ ] **Step 4: Run, expect PASS** (same command plus `--tests '*UiAutomatorSource*'`).
- [ ] **Step 5: Commit** `Layout reads go through one ScreenDumper seam`

### Task 2: LiveLayout connection and reads

**Files:**
- Create: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayout.kt`,
  `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveState.kt`
- Modify: `core/device/build.gradle.kts` (`jvmMain` implementation of `:capture-protocol`; drop the jvmTest-only line)
- Test: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayoutTest.kt`,
  `…/live/FakeLayoutPhone.kt` (a `ServerSocket` on 127.0.0.1 speaking `LayoutMessage`, scriptable per Dump)

**Interfaces:**
- Consumes: `LayoutMessage`, `readLayout`, `writeLayout`, `LAYOUT_SOCKET` (PR1); Task 1's helpers.
- Produces:
  - `sealed interface LiveState { Off; TurningOn; On(lastReadMs: Long?, reads: Int); Blocked; NoCompanion; Outdated }`
    (data objects except `On`).
  - `interface LiveLayoutAdb { suspend fun shell(serial: String, cmd: String): String; suspend fun forward(serial:
    String, socket: String): Int?; suspend fun removeForward(serial: String, port: Int) }` and
    `class AdbClientLiveAdb(adb: AdbClient) : LiveLayoutAdb` (`exec("-s", serial, "forward", "tcp:0",
    "localabstract:$socket")`, port from stdout as `CaptureSession` does).
  - `class LiveLayout(adb: LiveLayoutAdb, scope: CoroutineScope, computer: () -> String, offOnDisconnect: () ->
    Boolean, connect: (port: Int) -> Socket = { Socket(InetAddress.getLoopbackAddress(), it) }, appVersion: String)`
    with `val states: StateFlow<Map<String, LiveState>>`, `fun state(serial): LiveState` (Off when absent),
    `suspend fun probe(serial: String): Boolean`, `suspend fun dump(serial: String): String?`,
    `fun changes(serial: String): Flow<Long>`, `fun close(serial: String)`.
  - Rules: `probe` = forward + connect + send `Hello(appVersion, computer(), offOnDisconnect())` + wait ≤ 3 s for the
    phone's Hello → `On(null, 0)`, else clean up and leave the state as it was (Off). `dump` returns null unless On;
    sends `Dump(nextId)`, waits ≤ `LIVE_READ_TIMEOUT_MS` for that id; `DumpFailed`, timeout or a closed socket →
    null (closed socket also → `close(serial)`). Success updates `On(ms, reads + 1)`. One reader coroutine per
    connection on `Dispatchers.IO` routes `DumpResult`/`DumpFailed` by id to a `CompletableDeferred` map and
    `Changed` to a `MutableSharedFlow` per serial.
- [ ] **Step 1: Failing tests:** `probeTurnsOnWhenThePhoneSaysHello`, `probeOfASilentSocketStaysOffWithin3s`,
  `helloCarriesComputerAndFlag`, `dumpReturnsTheXml`, `dumpFailedGivesNull`, `concurrentReadsGetTheirOwnAnswers`
  (two dumps, phone answers in reverse order), `aConnectionThatDiesMidReadFallsBackWithin3s` (null, state Off,
  `removeForward` called), `changesAreRouted`, `dumpWhenOffSendsNothing`. Use virtual time only where no real socket
  waits; otherwise assert durations under 4 s.
- [ ] **Step 2: Run, expect FAIL:** `./gradlew … :core:device:jvmTest --tests '*LiveLayout*'`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `LiveLayout: one connection per phone to the companion's layout service`

### Task 3: Turning on and off, and PreferLiveDumper

**Files:**
- Create: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/CompanionSetup.kt`,
  `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/PreferLiveDumper.kt`
- Modify: `LiveLayout.kt`
- Test: `LiveLayoutTurnOnTest.kt`, `PreferLiveDumperTest.kt` (same folder as Task 2's tests)

**Interfaces:**
- Produces:
  - `interface CompanionSetup { suspend fun status(serial: String): CompanionLayoutStatus; suspend fun install(serial:
    String): Boolean }`, `enum class CompanionLayoutStatus { Missing, Outdated, Ready }`.
  - `LiveLayout` gains `companion: CompanionSetup?` (constructor) and `suspend fun turnOn(serial: String): LiveState`,
    `suspend fun turnOff(serial: String)`, `suspend fun openSettingsOnPhone(serial: String)`.
  - `turnOn`: state `TurningOn`; companion Missing → `NoCompanion`, Outdated → `Outdated`; else
    `settings get secure enabled_accessibility_services` → `settings put … <withLayoutService>` →
    `settings put secure accessibility_enabled 1`; then `probe` every 500 ms up to 3 s; On, or `Blocked` (also when a
    re-read no longer has our entry). Quote the value for the shell (`'…'`).
  - `turnOff`: `close(serial)`, then `withoutLayoutService` → put, or `settings delete secure
    enabled_accessibility_services` when null; state Off.
  - `class PreferLiveDumper(live: LiveLayout, fallback: ScreenDumper) : ScreenDumper` — live when
    `state(serial) is On` and `dump` gives a trusted document (Global Constraints), else `fallback.dump(serial)`.
- [ ] **Step 1: Failing tests:** `turnOnKeepsOtherServices` (fake adb with TalkBack set; the put command keeps it),
  `turnOnWithNoCompanionSaysSo` (no settings command sent), `turnOnOutdated`, `turnOnThatNeverAnswersIsBlocked`
  (≤ 4 s), `turnOffRemovesOnlyOurs`, `turnOffWhenOnlyOursDeletes`; `PreferLiveDumperTest`: `offUsesUiautomator`,
  `onUsesLive`, `liveNullFallsBack`, `untrustedAnswersFallBack` (`"hello"`, `"<html>"`, an xml without `<hierarchy`).
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run, expect PASS:** `./gradlew … :core:device:jvmTest --tests '*live*'`
- [ ] **Step 5: Commit** `Live layout turns on and off over adb; reads prefer it when on`

### Task 4: App wiring — one dumper, probes as phones come and go

**Files:**
- Modify: `core/common/…/state/AppSettings.kt` (`liveLayoutOffOnDisconnect: Boolean = true`)
- Create: `feature/network/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/capture/InstallerCompanionSetup.kt`
- Create: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayoutDevices.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/di/AppModule.kt`
- Test: `…/live/LiveLayoutDevicesTest.kt`; `feature/network/src/jvmTest/…/capture/InstallerCompanionSetupTest.kt`;
  `FullGraphTest` (existing) must still pass.

**Interfaces:**
- Produces:
  - `fun CoroutineScope.followDevices(live: LiveLayout, online: Flow<Set<String>>)`: probes each serial when it
    appears, `close`s it when it leaves.
  - `class InstallerCompanionSetup(installer: (serial: String) -> CompanionInstaller) : CompanionSetup` — Missing →
    Missing, Outdated → Outdated, Current/Newer → Ready; `install` → `InstallResult` success.
  - Koin: `single { LiveLayout(…) }`, `single<ScreenDumper> { PreferLiveDumper(get(), UiAutomatorDumper(adb::shell)) }`,
    `single<CompanionSetup> { InstallerCompanionSetup { serial -> CompanionInstaller(…same arguments as
    QuickActions.kt:1032…) } }`; start `followDevices` in the app scope with the DeviceTracker's online serials.
    `computer` = `InetAddress.getLocalHost().hostName` read once, falling back to `""`.
- [ ] **Step 1: Failing tests:** `aDeviceThatLeavesIsClosedAndProbedWhenBack`, `anOfflineDeviceIsNotProbed`;
  `InstallerCompanionSetupTest.mapsStatuses`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** and wire.
- [ ] **Step 4: Run, expect PASS:** `./gradlew … :core:device:jvmTest --tests '*live*' :feature:network:jvmTest
  --tests '*InstallerCompanionSetup*' :composeApp:jvmTest --tests '*FullGraph*'`
- [ ] **Step 5: Commit** `Live layout: one app-wide dumper, phones probed as they come and go`

### Task 5: Every consumer reads through the dumper

**Files (modify):**
- `feature/actions/…/macros/MacroRunner.kt` (`dumper: ScreenDumper` replaces building `UiAutomatorSource(shell)`;
  `source = DumperSource(dumper)`), its construction in `AppModule.kt:510`.
- `feature/mirror/…/QuickActions.kt:983,1002` (`DumperSource(koin.get<ScreenDumper>())`).
- `feature/agent/…/tools/PhoneDeps.kt` (`val dumper: ScreenDumper? = null`, `fun PhoneDeps.screenDumper():
  ScreenDumper = dumper ?: UiAutomatorDumper(adb::shell)`), `InspectTools.kt:64`, `ScreenTools.kt:66`, the
  `PhoneDeps(...)` in `AppModule.kt:768` (`dumper = get()`).
- `feature/repro/…/ReproReads.kt` (`dump: suspend (serial: String) -> String` parameter, default
  `{ shell(it, uiDumpCommand()) }`; `layout` uses it), its construction in `AppModule.kt:405`.
- Test: one test per consumer that a fake dumper's XML is what it reads: `MacroRunnerTest.readsTheScreenThroughTheDumper`,
  `ReproReadsTest.layoutComesFromTheDumper`, agent `ScreenToolsTest.uiTreeComesFromTheDumper`,
  `InspectToolsTest.accessibilityCheckReadsThroughTheDumper` (add to the existing test files; create one where none
  exists).
- [ ] **Step 1: Failing tests** above.
- [ ] **Step 2: Run, expect FAIL:** each module's `jvmTest --tests` for those names.
- [ ] **Step 3: Implement.** `git grep -n "uiDumpCommand()\|UiAutomatorSource(" -- '*/jvmMain/*.kt'` afterwards lists
  only `TreeSource.kt`/`ScreenDumper.kt` and the defaults named above.
- [ ] **Step 4: Run, expect PASS;** then the whole suite once: `./gradlew … jvmTest --continue` → 0 failures.
- [ ] **Step 5: Commit** `Inspect, Macros, agents and Repros read the screen through the app's dumper`

### Task 6: Emulator check and docs

- [ ] Companion from PR1 on `emulator-5554`, service on. Run the app (`-PdevLabel="Live layout PR2: desktop switch"`),
  open the mirror, Inspect › Layout on the animated Santa screen: reads succeed in well under a second (uiautomator
  fails there). Turn the service off with `settings delete`; the next read falls back (slow, as today) with no error
  about live layout. Record both in the PR body.
- [ ] README: one sentence under Inspect: layout reads use the companion's live layout when it's on (turning it on
  from Inspect comes with PR3). Commit `README: Inspect reads live when the companion's service is on`.
