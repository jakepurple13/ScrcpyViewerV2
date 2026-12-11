# Run on many Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A "Run on many" main-window screen that runs one adb shell command, plain adb command, APK install, file push or quick action on many connected phones at once, with live per-phone output, plus a Devices-screen select mode that hands phones to it.

**Architecture:** A new `:feature:runmany` module. A UI-free `RunManyEngine` (Koin single, app scope) owns picks and the current run; it fans a `RunTask` out through a `PhoneJobs` interface (one `Flow<JobEvent>` per phone) so the engine is tested with fakes and the adb code is tested separately. The screen is look 3 "Console": phone list left, dark console on top, command card below. Shared pieces move down first (`LinkedDevice` → `:core:device`, the quick-action prepare step → `:feature:actions`, `DialogButton` → `:core:ui`, the request type → `:core:ui`).

**Tech Stack:** Kotlin, Compose Multiplatform (desktop), Koin annotations, kotlinx.serialization, coroutines/Flow, Gradle convention plugins `scrcpy.jvm` / `scrcpy.compose` / `scrcpy.koin`.

**Spec:** `docs/superpowers/specs/2026-12-11-run-on-many-design.md` (read it; it carries the UI details, copy and motion list that tasks refer to by section).

## Global Constraints

- Follow the repo `CLAUDE.md`: module rules, adaptive UI at 360/520/700/full, `layoutSpring()` for size/position, `LocalReduceMotion`, no `Cursor.MOVE_CURSOR`, scene tests pass `motion` explicitly.
- Packages don't change when files move between modules.
- No concurrency limit: "All at once" starts every picked phone together.
- A USB + Wi-Fi phone is one row and runs once, over `LinkedDevice.primary`.
- New and reconnecting phones join unticked.
- Long commands never time out on their own; only Stop ends them. Install has no timeout.
- Output kept per phone: last 5,000 lines, then a `… earlier output dropped` marker line.
- History lists (shell, adb, recent actions) keep 8 distinct entries, newest first.
- Wide/narrow breakpoint for this screen: 760 dp of content width. Phone list column 264 dp. Console minimum 150 dp.
  Mode tab labels drop below 640 dp. Find box and filters show only with more than 8 phones / tiles.
- Console colors (fixed in light and dark theme): background `#0F1716`, text `#D5E5E3`, prompt/OK `#4CDADA` /
  `#9CF1F0`, error `#FFB4AB`, amber `#F5BF48`, running `#A9C7FF`; 20 dp corners. Command card 24 dp corners.
- Telemetry never carries command text, file names or serials.
- Built from `main`; no Remote filter or group (added when `feat/remote-access` lands).
- Compile in-process if the Kotlin daemon runs out of memory (see memory note "Kotlin daemon OOM workaround"); run
  one Gradle build at a time.

## Review Focus

1. **A phone unplugged mid-run** → that phone ends `Failed("Disconnected")`, others carry on, the run finishes.
   Test: Task 6 `disconnectFailsOnlyThatPhone`.
2. **One phone floods output** (`logcat` on 20 phones) → per-phone cap holds, state updates are batched, UI stays
   responsive. Test: Task 6 `outputCapKeepsLast5000Lines` and `updatesAreBatched`.
3. **adb text with quotes or a `-s`** (`shell "echo a b"`, `-s X reverse …`) → split like a shell; `-s` refused
   with the spec's message. Test: Task 4 `splitsQuotedWords`, `refusesDeviceFlags`.
4. **A request from Devices arrives during a run** → picks don't change mid-run; the request applies when the run
   ends. Test: Task 6 `requestDuringRunWaits`.
5. **Wi-Fi off / Airplane on while picked phones are Wi-Fi only** → confirm lists exactly those phones; USB+Wi-Fi
   phones are not listed. Test: Task 5 `cutsWifiListsWifiOnlyPhones`.

---

### Task 1: Move `LinkedDevice` to `:core:device`

**Files:**
- Create: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/LinkedDevice.kt` (package `com.programmersbox.scrcpyviewer.ui.devices`)
- Modify: `feature/devices/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceLinks.kt` (remove the moved code; keep `selectedPhoneKey` and the rest)
- Move test: the `linkDevices` / `linkOf` / `LinkedDevice` cases of `feature/devices/src/jvmTest/.../ui/devices/DeviceLinksTest.kt` → `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/LinkedDeviceTest.kt`

**Interfaces:**
- Produces: `data class LinkedDevice(usb: Device?, wifi: Device?)` with `both`, `primary`, `key`, `serials`, `has(serial)` (unchanged); `fun linkDevices(devices: List<Device>): List<LinkedDevice>` (now **public**); `fun linkOf(serial: String?, devices: List<Device>): LinkedDevice?`.

- [ ] **Step 1:** Check `isEmulatorSerial` is reachable from `:core:device` (it is in `:core:common`, which `:core:device` depends on). Move the code and tests. No behavior change.
- [ ] **Step 2:** Run `./gradlew :core:device:jvmTest :feature:devices:jvmTest` → PASS (moved tests pass in their new home; Devices tests unchanged).
- [ ] **Step 3:** Commit `refactor(device): move LinkedDevice to core:device`.

### Task 2: Shared pieces: run prep, danger button, request type

**Files:**
- Create: `feature/actions/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/actions/RunPrep.kt`
- Modify: `feature/mirror/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/QuickActions.kt` (`PendingRun` moves out; `startRun` uses `prepareRun`)
- Create: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/common/DialogButton.kt`
- Modify: `feature/files/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/files/FilesDialogs.kt` (use the moved `DialogButton`)
- Create: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/navigation/RunManyNavigation.kt`
- Test: `feature/actions/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/actions/RunPrepTest.kt`, `core/ui/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/navigation/RunManyNavigationTest.kt`

**Interfaces:**
- Produces:
  - `data class PendingRun(val action: RunOnceAction, val needsValues: Boolean, val needsConfirm: Boolean, val values: Map<String, String>)` (package `com.programmersbox.scrcpyviewer.actions`; same fields as today).
  - `fun prepareRun(action: RunOnceAction, remembered: (name: String) -> String?): PendingRun`: values = each variable's remembered value, else its default, else ""; `needsConfirm = action.confirm || action.source == ActionSource.Ai`.
    The mirror keeps its current behavior: it passes the result through and still uses its own `confirm` rule (`action.confirm` only), so `QuickActions` builds `prepareRun(...).copy(needsConfirm = action.confirm)`.
  - `@Composable fun DialogButton(label: String, danger: Boolean = false, initialFocus: Boolean = false, onClick: () -> Unit)` (signature as it is in `FilesDialogs.kt` today; move it unchanged, public).
  - `enum class RunMode { Shell, Adb, Install, Push, Action }`
  - `data class RunManyRequest(val serials: List<String>, val mode: RunMode? = null, val file: java.nio.file.Path? = null)`
  - `class RunManyNavigation { val requests: SharedFlow<RunManyRequest>; fun open(serials: List<String>, mode: RunMode? = null, file: Path? = null); val selectingCount: StateFlow<Int>; fun setSelectingCount(count: Int) }` (requests: `MutableSharedFlow(extraBufferCapacity = 8)`, like `ActionsNavigation`).

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun valuesUseRememberedThenDefault() {
    val a = RunOnceAction(/* id, name … */ command = "am start {pkg} {flag}",
        variables = mapOf("pkg" to Variable("App", default = "com.x"), "flag" to Variable("Flag")))
    val p = prepareRun(a) { if (it == "flag") "-W" else null }
    assertEquals(mapOf("pkg" to "com.x", "flag" to "-W"), p.values)
    assertTrue(p.needsValues)
}
@Test fun aiActionsAlwaysConfirm() { assertTrue(prepareRun(aiAction(confirm = false)) { null }.needsConfirm) }
@Test fun noVariablesNoPrompt() { assertFalse(prepareRun(action("ls")) { null }.needsValues) }
@Test fun openEmitsRequest() = runTest { /* nav.open(listOf("a","b"), RunMode.Install) → first request equals RunManyRequest(listOf("a","b"), RunMode.Install) */ }
```

- [ ] **Step 2:** `./gradlew :feature:actions:jvmTest --tests '*RunPrepTest' :core:ui:jvmTest --tests '*RunManyNavigationTest'` → FAIL (unresolved).
- [ ] **Step 3:** Implement as above. Bind `RunManyNavigation` as a Koin single in `composeApp/.../di/AppModule.kt` next to `ActionsNavigation`.
- [ ] **Step 4:** Run the two test classes plus `./gradlew :feature:mirror:jvmTest :feature:files:jvmTest` → PASS (mirror quick actions unchanged).
- [ ] **Step 5:** Commit `refactor: share run prep, DialogButton and run-on-many request`.

### Task 3: `:feature:runmany` module, model and store

**Files:**
- Modify: `settings.gradle.kts` (`include(":feature:runmany")`), `composeApp/build.gradle.kts` (main + `testOutput` deps)
- Create: `feature/runmany/build.gradle.kts` (plugins `scrcpy.jvm`, `scrcpy.compose`, `scrcpy.koin`, kotlinSerialization; deps `:core:common`, `:core:device`, `:core:ui`, `:feature:actions`, `:feature:files`, serialization json, lifecycle viewmodel + runtime compose; jvmTest `:core:testing`)
- Create: `feature/runmany/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/runmany/RunModel.kt`
- Create: `feature/runmany/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/runmany/RunManyStore.kt`
- Create: `feature/runmany/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/runmany/RunManyModule.kt` (`@Module @ComponentScan("com.programmersbox.scrcpyviewer.runmany", "com.programmersbox.scrcpyviewer.ui.runmany") class RunManyModule`); include it in `AppModule`
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/state/AppSettings.kt` (`val runManyOneByOne: Boolean = false`)
- Test: `feature/runmany/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/runmany/RunManyStoreTest.kt`

**Interfaces:**
- Produces (`RunModel.kt`):
  ```kotlin
  enum class InstallFlag(val arg: String) { Replace("-r"), Grant("-g"), Downgrade("-d") }
  enum class RunOrder { AllAtOnce, OneByOne }
  sealed interface RunTask {
      data class Shell(val command: String) : RunTask
      data class Adb(val args: List<String>, val text: String) : RunTask
      data class Install(val apks: List<Path>, val flags: Set<InstallFlag>, val split: Boolean) : RunTask
      data class Push(val source: Path, val target: String) : RunTask
      data class Action(val name: String, val command: String) : RunTask   // already substituted
  }
  enum class Fix { Downgrade, PortTaken }
  data class Progress(val bytes: Long, val total: Long?)
  sealed interface PhoneStatus {
      data object Waiting : PhoneStatus
      data class Running(val progress: Progress? = null) : PhoneStatus
      data object Ok : PhoneStatus
      data class ExitNonZero(val code: Int) : PhoneStatus
      data class Failed(val reason: String, val fix: Fix? = null) : PhoneStatus
      data object Stopped : PhoneStatus
  }
  data class PhoneRun(val key: String, val serial: String, val name: String, val status: PhoneStatus,
                      val lines: List<String>, val dropped: Boolean, val millis: Long)
  data class RunState(val id: Long, val task: RunTask, val label: String, val order: RunOrder, val phones: List<PhoneRun>) {
      val finished: Boolean   // no phone Waiting or Running
  }
  sealed interface JobEvent {
      data class Output(val text: String) : JobEvent
      data class Progressed(val progress: Progress) : JobEvent
      data class Exit(val code: Int?) : JobEvent              // null = stopped
      data class Failure(val reason: String, val fix: Fix? = null) : JobEvent
  }
  fun interface PhoneJobs { fun start(task: RunTask, serial: String): Flow<JobEvent> }
  ```
- Produces (`RunManyStore.kt`): `@Serializable data class RunManyData(val shellHistory: List<String> = emptyList(), val adbHistory: List<String> = emptyList(), val recentActions: List<String> = emptyList(), val favoriteActions: List<String> = emptyList(), val lastMode: RunMode = RunMode.Shell, val pushTarget: String = DEFAULT_PUSH_TARGET)` (`RunMode` needs `@Serializable`; add it in Task 2's file).
  `class RunManyStore(file: Path) { val data: StateFlow<RunManyData>; fun remember(mode: RunMode, text: String); fun ranAction(id: String); fun toggleFavorite(id: String); fun setLastMode(mode: RunMode); fun setPushTarget(target: String); fun dropMissing(actionIds: Set<String>) }`. File `<dataDir>/run-many.json`; follow `ActionStore`'s atomic write.

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun historyKeepsEightDistinctNewestFirst() { repeat(10) { store.remember(RunMode.Shell, "c$it") }; store.remember(RunMode.Shell, "c5")
    assertEquals(listOf("c5","c9","c8","c7","c6","c4","c3","c2"), store.data.value.shellHistory) }
@Test fun adbHistorySeparate() { store.remember(RunMode.Adb, "root"); assertEquals(listOf("root"), store.data.value.adbHistory); assertTrue(store.data.value.shellHistory.isEmpty()) }
@Test fun favoritesToggle() { store.toggleFavorite("a"); store.toggleFavorite("builtin:WiFi"); store.toggleFavorite("a"); assertEquals(listOf("builtin:WiFi"), store.data.value.favoriteActions) }
@Test fun dropMissingKeepsBuiltIns() { store.ranAction("gone"); store.ranAction("builtin:DarkMode"); store.dropMissing(emptySet()); assertEquals(listOf("builtin:DarkMode"), store.data.value.recentActions) }
@Test fun survivesReload() { store.setLastMode(RunMode.Push); assertEquals(RunMode.Push, RunManyStore(file).data.value.lastMode) }
@Test fun corruptFileStartsEmpty() { Files.writeString(file, "{nope"); assertEquals(RunManyData(), RunManyStore(file).data.value) }
```

- [ ] **Step 2:** `./gradlew :feature:runmany:jvmTest --tests '*RunManyStoreTest'` → FAIL.
- [ ] **Step 3:** Implement. Provide `RunManyStore` in `RunManyModule` from `DataDir` (`@Provided` on the parameter, per CLAUDE.md).
- [ ] **Step 4:** Same command → PASS. Also `./gradlew :composeApp:jvmTest --tests '*FullGraphTest'` → PASS.
- [ ] **Step 5:** Commit `feat(runmany): module, run model and store`.

### Task 4: adb text splitting, refusals, risky words

**Files:**
- Create: `feature/runmany/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/runmany/CommandText.kt`
- Test: `feature/runmany/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/runmany/CommandTextTest.kt`

**Interfaces:**
- Produces:
  - `fun splitAdbArgs(text: String): List<String>?`: POSIX word splitting (single quotes literal, double quotes with `\"` `\\` escapes, backslash outside quotes); no expansion; null on an unclosed quote.
  - `sealed interface AdbCheck { data class Ok(val args: List<String>) : AdbCheck; data class Refused(val message: String) : AdbCheck; data class MoveToShell(val command: String) : AdbCheck }`
  - `fun checkAdb(text: String): AdbCheck`
  - `fun isRisky(text: String): Boolean`

- [ ] **Step 1: Write failing tests** (exact strings from the spec)

```kotlin
@Test fun splitsQuotedWords() = assertEquals(listOf("shell", "echo a b", "it's"), splitAdbArgs("""shell "echo a b" 'it'"'"'s'"""))
@Test fun unclosedQuoteIsNull() = assertNull(splitAdbArgs("reverse 'tcp"))
@Test fun refusesDeviceFlags() { listOf("-s X reverse tcp:1 tcp:1", "-t 3 root", "-d root", "-e root", "-H h root", "-P 1 root", "-L x root")
    .forEach { assertEquals(AdbCheck.Refused("Scrcpy Vwr fills in each phone. Leave out -s."), checkAdb(it)) } }
@Test fun refusesHostCommands() { listOf("devices", "connect 1.2.3.4", "disconnect", "pair 1.2.3.4:5 123456", "start-server", "kill-server", "reconnect offline", "version", "help", "mdns check", "host-features")
    .forEach { assertTrue(checkAdb(it) is AdbCheck.Refused, it) } }
@Test fun allowsPerPhone() { listOf("reverse tcp:8081 tcp:8081", "root", "logcat -c", "reconnect", "wait-for-device", "forward tcp:9222 localabstract:chrome_devtools_remote")
    .forEach { assertTrue(checkAdb(it) is AdbCheck.Ok, it) } }
@Test fun shellMovesOver() = assertEquals(AdbCheck.MoveToShell("ls /sdcard"), checkAdb("shell ls /sdcard"))
@Test fun riskyWords() { listOf("rm -rf /sdcard/x", "pm clear com.a", "pm uninstall com.a", "uninstall com.a", "reboot", "wipe data", "format", "dd if=/dev/zero", "setprop persist.x 1", "settings delete global x")
    .forEach { assertTrue(isRisky(it), it) }
    listOf("getprop ro.build.version.release", "pm list packages", "ls /sdcard/rmdir_notes", "logcat -c").forEach { assertFalse(isRisky(it), it) } }
```

- [ ] **Step 2:** `./gradlew :feature:runmany:jvmTest --tests '*CommandTextTest'` → FAIL.
- [ ] **Step 3:** Implement. Refusal message for host commands: `"This adb command isn't for one phone."`; unclosed quote: `"A quote isn't closed."`. Risky matching is by whole word (`\b`), with `pm clear` / `pm uninstall` / `setprop persist.` / `settings delete` as phrases.
- [ ] **Step 4:** Same command → PASS.
- [ ] **Step 5:** Commit `feat(runmany): adb argument checks and risky commands`.

### Task 5: Quick-action tiles

**Files:**
- Create: `feature/runmany/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/runmany/ActionTiles.kt`
- Test: `feature/runmany/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/runmany/ActionTilesTest.kt`

**Interfaces:**
- Consumes: `CustomAction`, `ToggleAction`, `RunOnceAction`, `ActionSource`, `CommandTemplate`, `QuickToggle` (`:feature:actions`); `LinkedDevice` (Task 1).
- Produces:
  ```kotlin
  sealed interface ActionTile { val id: String; val name: String; val isToggle: Boolean; val builtIn: Boolean
      data class Custom(val action: CustomAction) : ActionTile
      data class BuiltIn(val toggle: QuickToggle) : ActionTile   // id = "builtin:${toggle.name}"
  }
  enum class TileFilter(val label: String) { All("All"), Favorites("Favorites"), Recent("Recent"), Toggles("Toggles"), RunOnce("Run once"), BuiltIn("Built-in") }
  fun actionTiles(actions: List<CustomAction>): List<ActionTile>          // user's actions in store order, then QuickToggle.entries
  fun filterTiles(tiles: List<ActionTile>, query: String, filter: TileFilter, favorites: List<String>, recents: List<String>): List<ActionTile>
  fun ActionTile.task(on: Boolean, values: Map<String, String>): RunTask.Action?   // null when substituteForShell refuses
  fun ActionTile.cutsWifi(on: Boolean): Boolean                           // BuiltIn WiFi && !on, or AirplaneMode && on
  fun ActionTile.alwaysConfirm(): Boolean                                 // RunOnce confirm, or source Ai
  fun wifiOnly(phones: List<LinkedDevice>): List<LinkedDevice>            // wifi != null && usb == null
  ```
  Query matches name or command text (toggle: `on` and `off` commands; built-in: `setCommand(true/false)`), case-insensitive. Recent filter keeps `recents` order.

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun builtInsFollowUserActions() { val t = actionTiles(listOf(toggle("taps"), runOnce("clear")))
    assertEquals(listOf("taps","clear","builtin:DarkMode","builtin:WiFi","builtin:AirplaneMode","builtin:ShowTaps","builtin:AutoRotate"), t.map { it.id }) }
@Test fun queryMatchesCommand() = assertEquals(listOf("builtin:WiFi"), filterTiles(actionTiles(emptyList()), "svc wifi", TileFilter.All, emptyList(), emptyList()).map { it.id })
@Test fun recentKeepsOrder() = assertEquals(listOf("b","a"), filterTiles(tiles("a","b"), "", TileFilter.Recent, emptyList(), listOf("b","a")).map { it.id })
@Test fun toggleTaskUsesOnOrOff() = assertEquals("svc wifi disable", ActionTile.BuiltIn(QuickToggle.WiFi).task(on = false, values = emptyMap())!!.command)
@Test fun refusedSubstitutionIsNull() = assertNull(ActionTile.Custom(runOnce("x", command = "sh -c {v}")).task(true, mapOf("v" to "a")))
@Test fun cutsWifi() { assertTrue(ActionTile.BuiltIn(QuickToggle.WiFi).cutsWifi(false)); assertFalse(ActionTile.BuiltIn(QuickToggle.WiFi).cutsWifi(true))
    assertTrue(ActionTile.BuiltIn(QuickToggle.AirplaneMode).cutsWifi(true)) }
@Test fun cutsWifiListsWifiOnlyPhones() { val both = LinkedDevice(usb("u1"), wifi("w1")); val w = LinkedDevice(null, wifi("w2"))
    assertEquals(listOf(w), wifiOnly(listOf(both, w, LinkedDevice(usb("u3"), null)))) }
@Test fun aiActionAlwaysConfirms() = assertTrue(ActionTile.Custom(runOnce("x", source = ActionSource.Ai)).alwaysConfirm())
```

- [ ] **Step 2:** `./gradlew :feature:runmany:jvmTest --tests '*ActionTilesTest'` → FAIL.
- [ ] **Step 3:** Implement. Toggle custom actions run their `on`/`off` text through `substituteForShell(cmd, values)`.
- [ ] **Step 4:** Same command → PASS.
- [ ] **Step 5:** Commit `feat(runmany): quick-action tiles with built-in toggles`.

### Task 6: `RunManyEngine`

**Files:**
- Create: `feature/runmany/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/runmany/RunManyEngine.kt`
- Test: `feature/runmany/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/runmany/RunManyEngineTest.kt` (with a `FakeJobs : PhoneJobs` in the test sources, made public for later tasks: per serial a `Channel<JobEvent>` the test feeds)

**Interfaces:**
- Consumes: `RunModel.kt` (Task 3), `linkDevices` (Task 1), `RunManyRequest` (Task 2).
- Produces:
  ```kotlin
  class RunManyEngine(devices: StateFlow<List<Device>>, hidden: StateFlow<Set<String>>, jobs: PhoneJobs,
                      scope: CoroutineScope, clock: () -> Long = System::currentTimeMillis, frameMs: Long = 16) {
      val phones: StateFlow<List<LinkedDevice>>     // linked, hidden (booting emulators) removed, ready first in group order
      val picks: StateFlow<Set<String>>             // LinkedDevice.key
      val gone: StateFlow<Set<String>>              // keys of picked phones that disconnected: shown dimmed, unticked, until close()
      fun close()                                   // the screen left: clears gone
      val run: StateFlow<RunState?>
      val running: Boolean
      fun open()                                    // first call of the session, or picks empty: pick all ready
      fun setPicked(keys: Set<String>)              // ignored while running (returns false)
      fun toggle(key: String): Boolean              // false while running or not ready
      fun request(r: RunManyRequest)                // applies now, or after the run ends
      fun start(task: RunTask, label: String, order: RunOrder): Boolean
      fun stop()
      fun retryFailed()
      fun retryWithDowngrade(key: String)           // Install only: adds InstallFlag.Downgrade for that phone
  }
  ```
  Bound in `RunManyModule` as a single with the `DeviceTracker`'s `devices`, the booting-emulator `hidden` set (find where the Devices screen gets it and expose that flow if it is private), the real `PhoneJobs` (Task 7) and an app-lifetime scope.
  `hidden` handling and `name` (model / `DeviceInfo.model` / serial) follow the Devices screen.

- [ ] **Step 1: Write failing tests** (use `runTest` + `StandardTestDispatcher`; drive `FakeJobs`)

```kotlin
@Test fun openPicksAllReadyOnce()            // ready a,b + unauthorized c → picks {a,b}; setPicked({a}); open() again → still {a}
@Test fun usbAndWifiPhoneRunsOnce()          // devices usb "U" + tcp "1.2.3.4:5555" same optionsKey → one phone, start() → FakeJobs saw only "U"
@Test fun newPhonesJoinUnticked()            // after open(), device d connects → phones has d, picks lacks d
@Test fun allAtOnceStartsEveryPhone()        // 20 phones → after start, FakeJobs.started.size == 20 before any Exit
@Test fun oneByOneWaitsForEach()             // order OneByOne → only first started until its Exit(0)
@Test fun exitCodesMapToStatus()             // Exit(0)→Ok, Exit(2)→ExitNonZero(2), Failure("x")→Failed("x"), Exit(null)→Stopped
@Test fun stopMarksUnfinishedStopped()       // stop() → running ones Stopped, finished ones unchanged, jobs cancelled
@Test fun retryFailedRerunsOnlyFailed()      // a Ok, b Failed → retryFailed() → FakeJobs restarted only b, same run id
@Test fun retryWithDowngradeAddsFlag()       // Install task → retryWithDowngrade(b) → b's task.flags contains Downgrade
@Test fun disconnectFailsOnlyThatPhone()     // b removed from devices mid-run → b Failed("Disconnected"), a keeps running
@Test fun outputCapKeepsLast5000Lines()      // 6000 lines → lines.size == 5000, dropped == true, last line is "line5999"
@Test fun updatesAreBatched()                // 1000 Output events within one frameMs → run emits ≤ 2 times (collect with a counter)
@Test fun requestDuringRunWaits()            // running; request(RunManyRequest(listOf("c"))) → picks unchanged; finish → picks {c}
@Test fun disconnectedPickStaysDimmed()      // picked b disconnects (no run) → b in gone, not in picks; b reconnects → out of gone, still unticked
@Test fun picksFrozenWhileRunning()          // toggle() returns false and picks unchanged while running
```

- [ ] **Step 2:** `./gradlew :feature:runmany:jvmTest --tests '*RunManyEngineTest'` → FAIL.
- [ ] **Step 3:** Implement. One coroutine per phone in a `SupervisorJob` child of `scope`; OneByOne runs them sequentially in list order. Output chunks split on `\n` (keep a partial last line until the next chunk or Exit). Batching: write into a mutable per-run buffer and publish `run.value` at most once per `frameMs` (a ticker that only emits when dirty). Disconnect: watch `devices`; a running phone whose serial vanishes gets its job cancelled and `Failed("Disconnected")`. Fix detection is done by `PhoneJobs` (Task 7) via `JobEvent.Failure.fix`.
- [ ] **Step 4:** Same command → PASS.
- [ ] **Step 5:** Commit `feat(runmany): run engine`.

### Task 7: Real `PhoneJobs` (adb)

**Files:**
- Create: `feature/runmany/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/runmany/AdbPhoneJobs.kt`
- Modify: `feature/files/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/files/FileTransfer.kt` (add the two arg builders below next to `installArgs`; make the media-scan command used by `DeviceFiles`'s `scanFile` reachable, e.g. a public `fun mediaScanCommand(path: String): String`)
- Test: `feature/runmany/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/runmany/AdbPhoneJobsTest.kt`, `feature/files/src/jvmTest/.../files/FileTransferTest.kt` (new cases)

**Interfaces:**
- Consumes: `AdbClient`, `ShellRunner`, `adbErrorLine`, `pushArgs`, `RunModel.kt`.
- Produces:
  - `fun installArgs(serial: String, apks: List<Path>, flags: List<String>, split: Boolean): List<String>` → `-s serial install <flags> a.apk` or `-s serial install-multiple <flags> base.apk split_*.apk`.
  - `fun splitApks(folder: Path): List<Path>` → every `*.apk` in the folder, `base.apk` first, rest sorted by name; empty when none.
  - `class AdbPhoneJobs(adb: AdbClient, pollMs: Long = 500) : PhoneJobs`

- [ ] **Step 1: Write failing tests** (`FakeAdb` from `:core:testing`; extend it in the test if it can't script `startProcess` output)

```kotlin
@Test fun installMultipleForSplitFolder() = assertEquals(listOf("-s","S","install-multiple","-r","-g","/f/base.apk","/f/split_a.apk"),
    installArgs("S", listOf(Path("/f/base.apk"), Path("/f/split_a.apk")), listOf("-r","-g"), split = true))
@Test fun splitApksBaseFirst()                // folder with split_b.apk, base.apk, split_a.apk, notes.txt → [base, split_a, split_b]
@Test fun shellStreamsAndExits()              // Shell("echo hi") → [Output("hi\n"), Exit(0)]
@Test fun adbPassesSerialFirst()              // Adb(["reverse","tcp:1","tcp:1"]) → startProcess args == ["-s","S","reverse","tcp:1","tcp:1"]
@Test fun installFailureCarriesReason()       // process output "adb: failed to install x.apk: Failure [INSTALL_FAILED_VERSION_DOWNGRADE: …]", exit 1
                                              //  → last event Failure(reason starts with "INSTALL_FAILED_VERSION_DOWNGRADE", fix = Fix.Downgrade)
@Test fun forwardPortTakenGetsFix()           // Adb forward, output contains "Address already in use", exit 1 → Failure(fix = Fix.PortTaken)
@Test fun pushReportsProgressThenScans()      // Push file 46 bytes → at least one Progressed(bytes ≤ 46, total = 46), then the media-scan shell command, then Exit(0)
@Test fun cancelDestroysProcess()             // cancel collection mid-adb → fake process destroyed
```

- [ ] **Step 2:** `./gradlew :feature:runmany:jvmTest --tests '*AdbPhoneJobsTest' :feature:files:jvmTest --tests '*FileTransferTest'` → FAIL.
- [ ] **Step 3:** Implement. Shell and Action: `ShellRunner(adb, serial).stream(cmd)` mapped to `Output` / `Exit`. Adb/Install/Push: `adb.startProcess(*args)`, read stdout on `Dispatchers.IO` as text chunks → `Output`; on exit 0 → `Exit(0)` (Shell-like modes) or `Exit(0)` (install/push are Ok); nonzero: Install/Push → `Failure(adbErrorLine-style reason, fix)`, Adb → `Failure` when output has `error:` / `Address already in use`, else `Exit(code)`. Push progress: single file only, poll `stat -c %s <target>/<name>` every `pollMs` → `Progressed`. Destroy the process in `finally` on cancel.
- [ ] **Step 4:** Same command → PASS.
- [ ] **Step 5:** Commit `feat(runmany): adb phone jobs`.

### Task 8: View model and telemetry

**Files:**
- Create: `feature/runmany/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/runmany/RunManyViewModel.kt`
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/telemetry/TelemetryEvent.kt` (`RunMany`)
- Test: `feature/runmany/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/runmany/RunManyViewModelTest.kt`

**Interfaces:**
- Consumes: `RunManyEngine`, `RunManyStore`, `ActionStore`, `AppSettings`, `RunManyNavigation`, tiles/checks from Tasks 4–5.
- Produces:
  ```kotlin
  data class RunManyUiState(
      val phones: List<LinkedDevice>, val picks: Set<String>, val find: String, val linkFilter: Set<Connection>,
      val mode: RunMode, val shellText: String, val adbText: String, val adbProblem: String?,
      val apks: List<Path>, val split: Boolean, val flags: Set<InstallFlag>, val pushSource: Path?, val pushTarget: String,
      val tiles: List<ActionTile>, val tileQuery: String, val tileFilter: TileFilter, val tileId: String?, val toggleOn: Boolean,
      val favorites: List<String>, val shellHistory: List<String>, val adbHistory: List<String>,
      val order: RunOrder, val run: RunState?, val focus: String?, /* null = All phones */
      val statusFilter: StatusFilter, val grouped: Boolean, val confirm: Confirm?, val variables: PendingRun?, val message: String?,
  ) { val canRun: Boolean; val risky: Boolean; val runLabel: String /* "Run on 4", "Install on 4", "Push to 4", "Pick phones" */ }
  enum class Connection { Usb, Wifi, Emulator }
  enum class StatusFilter { All, Running, Ok, Failed, ExitNonZero }
  sealed interface Confirm { data class Risky(val command: String, val phones: List<String>) : Confirm
      data class CutsWifi(val phones: List<String>) : Confirm; data class Action(val name: String, val phones: List<String>) : Confirm }
  sealed interface RunManyEvent { /* one per user action in the spec's Phone list, Command card, Console sections:
      Find, ToggleLink, ToggleAllShown, TogglePhone, Focus, SetMode, SetShell, SetAdb, PickApk(path), PickPush(path),
      SetTarget, ToggleFlag, TileQuery, TileFilter, PickTile, ToggleFavorite, SetToggleOn, SetOrder, Run, ConfirmRun,
      DismissConfirm, Values(map), Stop, RetryFailed, RetryDowngrade(key), FilterStatus, ToggleGroup, Copy(all|key) */ }
  @KoinViewModel class RunManyViewModel(...) : ViewModel { val state: StateFlow<RunManyUiState>; fun on(e: RunManyEvent) }
  fun groupByOutput(run: RunState): List<Pair<String, List<PhoneRun>>>   // last output line, "(no output)" when empty; largest first
  fun copyText(run: RunState, key: String?): String                       // all: "== Name · serial ==\n<lines>\n" per phone
  ```
  `TelemetryEvent.RunMany(mode: String, phones: Int, order: String, ok: Int, failed: Int, nonZero: Int)` → name `run_many`, props snake_case, phones bucketed like other counts. Sent once when a run finishes.

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun requestFromDevicesSetsPicksAndMode()   // nav.open(listOf(serialA), RunMode.Install) → picks {keyA}, mode Install
@Test fun shellPrefixInAdbMovesToShell()          // SetAdb("shell ls") + Run → mode Shell, shellText "ls", message "Moved to the Shell tab."
@Test fun riskyAsksFirst()                        // SetShell("reboot") + Run → confirm is Risky; engine not started; ConfirmRun → started
@Test fun cutsWifiAsksForWifiOnly()               // pick BuiltIn WiFi, toggleOn false, phones: usb+wifi pair and wifi-only → Confirm.CutsWifi(["wifi-only name"])
@Test fun variablesPromptOnce()                   // run-once with {pkg} → variables != null; Values(map) → engine task command filled
@Test fun runRemembersHistoryAndRecent()          // Run shell "id" → store.shellHistory[0] == "id"; run tile → recentActions[0] == tile id
@Test fun orderPersists()                         // SetOrder(OneByOne) → settings.runManyOneByOne == true
@Test fun allShownOnlyTouchesFiltered()           // linkFilter {Wifi}, ToggleAllShown → only Wi-Fi keys change
@Test fun groupByOutputLargestFirst()             // outputs 15,14,15 → [("15",2), ("14",1)]
@Test fun copyAllLabelsPhones()                   // copyText(run, null) contains "== Pixel 8 Pro · 3825… ==" blocks in run order
@Test fun telemetryHasNoCommandText()             // finish a run of "rm secret" → the RunMany event's props values contain no "secret"
@Test fun runLabelCopy()                          // Shell 4 picks → "Run on 4"; Install → "Install on 4"; Push → "Push to 4"; 0 picks → "Pick phones"
```

- [ ] **Step 2:** `./gradlew :feature:runmany:jvmTest --tests '*RunManyViewModelTest'` → FAIL.
- [ ] **Step 3:** Implement. App-kind variables list packages from the first picked phone (reuse how `QuickActions` loads packages).
- [ ] **Step 4:** Same command → PASS.
- [ ] **Step 5:** Commit `feat(runmany): view model and telemetry`.

### Task 9: Screen UI (phone list, command card, console)

**Files:**
- Create in `feature/runmany/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/runmany/`: `RunManyScreen.kt` (layout + breakpoint), `PhoneList.kt` (column and narrow phones-chip menu), `CommandCard.kt` (mode tabs + bodies + footer), `ActionGrid.kt`, `RunConsole.kt` (tabs, bar, All view, phone view), `RunDialogs.kt` (Risky / CutsWifi / Action confirms using `DialogButton(danger = true)`; reuse `VariablesDialog`)
- Test: `feature/runmany/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/runmany/RunManyNarrowTest.kt`, `RunManyScreenTest.kt`

**Interfaces:**
- Consumes: `RunManyUiState`, `RunManyEvent` (Task 8).
- Produces: `@Composable fun RunManyScreen(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, modifier: Modifier = Modifier)` and `@Composable fun RunManyRoute(modifier: Modifier = Modifier)` (gets the view model with `koinViewModel()`).

Build exactly the spec's "Screen layout", "Phone list", "Command card", "Console" sections and every line of "Motion" that belongs to this screen. Console colors and sizes from Global Constraints.

- [ ] **Step 1: Write failing scene tests** (new `ImageComposeScene` per width; pass `motion` explicitly; fake state)

```kotlin
@Test fun wideShowsPhoneListColumn()        // 1000 dp: node "Phones" header visible; phones chip absent
@Test fun narrowUsesPhonesChip()            // 700, 520, 360 dp: phone list column absent; chip "All phones" visible inside the card
@Test fun runButtonInsideWindowAtEveryWidth() // 360/520/700/1000: "Run on 4" bounds inside the window; no text squeezed under 40 px
@Test fun modeLabelsDropBelow640()          // 520 dp: tab "Quick action" has no text, has a tooltip; 700 dp: text shown
@Test fun findAppearsOnlyPastEight()        // 5 phones: no "Find a phone or serial"; 24 phones: present
@Test fun riskyTurnsRunRed()                // risky state → Run button container color == colorScheme.error
@Test fun consoleAboveCard()                // console top < card top at every width
@Test fun statusFilterHidesZeroChips()      // run with 0 failed → no "Failed" chip; 2 failed → "Failed 2"
@Test fun reduceMotionSnaps()               // LocalReduceMotion true: switching mode tab shows target body on the next frame
@Test fun tabSwitchAnimates()               // reduce motion off: indicator x strictly between old and new mid-way, then settled
```

- [ ] **Step 2:** `./gradlew :feature:runmany:jvmTest --tests '*RunMany*Test'` → FAIL.
- [ ] **Step 3:** Implement the composables. Use `layoutSpring()`, `glideOnFlip` / FLIP for grid filtering and grouping, `coerceAtLeast(0)` on animated sizes, follow-bottom `LazyColumn` with `SelectionContainer` for the phone view.
- [ ] **Step 4:** Same command → PASS. Run with `-Pscreenshots` once and look at 360 / 1000 renders.
- [ ] **Step 5:** Commit `feat(runmany): Run on many screen`.

### Task 10: Rail route, Devices select mode, drop target

**Files:**
- Modify: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/navigation/TopLevelRoute.kt` (`data object RunMany`, after `Actions` in `all`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/App.kt` (label "Run on many", icon, screen case → `RunManyRoute`, collect `RunManyNavigation.requests` → `engine.request(...)` + `navigator.select(TopLevelRoute.RunMany)`, rail badge from `selectingCount`, extend `mainWindowDropTarget` per spec "Drag and drop")
- Modify: `feature/devices/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DevicesScreen.kt` (+ `DevicesViewModel.kt`): select mode modeled on `ActionsScreen`'s `exportSelection`
- Modify: `composeApp/src/jvmTest/.../ui/NarrowWidthsTest.kt`; `AppNavigationTest`, `TopLevelNavigatorTest`, `RailDirectionTest` as needed
- Test: `feature/devices/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DevicesSelectModeTest.kt`

**Interfaces:**
- Consumes: `RunManyNavigation` (Task 2), `RunManyRoute` (Task 9), `RunManyEngine.request` (Task 6).
- Produces: `DevicesUiState.selection: Set<String>?` (phone keys; null = not selecting); events `DevicesEvent.StartSelect`, `ToggleSelect(key)`, `SelectAll`, `EndSelect`, `RunOn(mode: RunMode?)`.

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun selectModeShowsCheckboxes()       // StartSelect → rows have checkboxes; header "0 selected"
@Test fun notReadyRowsCannotBeTicked()      // ToggleSelect(unauthorized key) → selection unchanged
@Test fun clickTogglesInSelectMode()        // row click in select mode → selection has key; detail pane not opened
@Test fun barAppearsWithTicks()             // 1 tick → "Run on 1 phone" visible and inside the window at 360 dp
@Test fun runOnSendsRequest()               // RunOn(RunMode.Install) → nav request == RunManyRequest(primary serials, Install); selection null
@Test fun escapeEndsSelect()                // Esc → selection null
@Test fun selectingCountFeedsBadge()        // 3 ticks → nav.selectingCount == 3; EndSelect → 0
// composeApp: NarrowWidthsTest gains RunMany (primary action "Run on N" visible and inside, no squeezed text);
// AppNavigationTest: rail has "Run on many" after "Actions"; dropping an .apk on Devices opens RunMany in Install with the file.
```

- [ ] **Step 2:** `./gradlew :feature:devices:jvmTest --tests '*DevicesSelectModeTest'` → FAIL.
- [ ] **Step 3:** Implement select mode (checkbox width animation, header cross-fade, bottom bar slide, count bump), the route, badge, request wiring and drop zones per spec.
- [ ] **Step 4:** `./gradlew :feature:devices:jvmTest :feature:runmany:jvmTest :composeApp:jvmTest` → PASS.
- [ ] **Step 5:** Commit `feat: Run on many rail item and Devices select mode`.

### Task 11: Whole check and hand-test launch

- [ ] **Step 1:** `./gradlew jvmTest` → BUILD SUCCESSFUL (fix any flake per CLAUDE.md "Flaky tests"; don't mark new tests `@Flaky`).
- [ ] **Step 2:** Spec coverage pass: walk each spec section against the running app on an emulator (`./gradlew :composeApp:run -PdevLabel="Run on many"`): Shell `getprop ro.build.version.release`, adb `reverse tcp:8081 tcp:8081`, install an older APK (downgrade fix), push a file, a built-in toggle (Show taps), a risky command confirm, Stop mid-`logcat`, 360/520/700/full widths, reduce motion on.
- [ ] **Step 3:** Commit any fixes; leave the app running for the user's hand check with the dev label above.
