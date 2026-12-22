# Live layout PR1: companion service and protocol — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The companion app (Scrcpy Vwr Capture) gets an optional accessibility service that answers layout dumps
over a local socket, in `uiautomator dump`'s XML, and turns itself off after a disconnect when asked to.

**Architecture:** Everything that can be pure JVM is pure JVM and tested: the protocol and the uiautomator-format XML
writer live in `:capture-protocol` (so desktop tests can parse the writer's output in CI), the request handling,
change throttle and disconnect timer live in the companion as plain classes. The Android pieces
(`LayoutService`, the socket loop, the node adapter, the home-screen card) stay thin and are checked on the emulator.

**Tech Stack:** Kotlin, kotlinx.serialization (JSON lines, like `Control.kt`), Android AccessibilityService
(minSdk 29), Jetpack Compose Material 3 in the companion.

**Spec:** `docs/superpowers/specs/2026-12-22-live-layout-design.md`

## Global Constraints

- With the service off, or no companion, nothing changes from today.
- Socket name `scrcpyvwr_layout`; only peers with uid 2000 (shell) or 0 (root) are served (`isTrustedControlPeer`).
- One client at a time; a newer trusted client replaces the older one.
- Messages are newline-delimited JSON with a `type` discriminator, like `Control.kt`. Layout lines may be up to
  2 MiB (`MAX_LAYOUT_LINE = 2 * 1024 * 1024`), separate from `MAX_CONTROL_LINE`.
- XML is the document `uiautomator dump` writes: `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>`,
  `<hierarchy rotation="N">`, `<node>` with attributes in this order: `index text resource-id class package
  content-desc checkable checked clickable enabled focusable focused scrollable long-clickable password selected
  bounds`, bounds as `[l,t][r,b]`.
- `Changed` at most every 100 ms, only while a client is connected.
- Off on disconnect: 10 s after the client that set `offOnDisconnect` goes, and 10 s after `onServiceConnected` when
  the stored flag is true, unless a client connects in time; then `disableSelf()`.
- `minSdk` stays 29.
- Companion and `:capture-protocol` unit tests are not run by CI (`jvmTestUpper`/`jvmTestLower` cover `jvmTest`
  only): run `./gradlew :capture-protocol:test :companion:testDebugUnitTest` locally in every task that touches them.
- Gradle: one at a time, `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`.
- Device checks on `emulator-5554` only.
- No manual version bump: the companion's versionCode follows the app version (`companionVersionCode`). PR2 treats a
  companion that doesn't answer on `scrcpyvwr_layout` as Outdated.

## Review Focus

1. A dump of a screen with a secure window or a null root must answer `DumpFailed`, never crash the service or close
   the socket (pinned in Task 3: `aDumpThatThrowsAnswersDumpFailed`).
2. Text with `& < > " '`, newlines and emoji in `text`/`content-desc` must produce XML that `parseScreenTree` reads
   back unchanged (Task 1: `specialCharactersRoundTrip`).
3. An untrusted local app connecting to `scrcpyvwr_layout` must get nothing (Task 2 reuses `isTrustedControlPeer`;
   Task 3: `anUntrustedPeerIsNotServed` on the pure handler's gate).
4. A reconnect inside 10 s must cancel the pending `disableSelf()`, including a Reconnect right after a reboot
   (Task 4: `aClientInTimeCancelsTheTurnOff`, `afterARebootTheTimerArmsWhenTheFlagWasStored`).
5. A huge screen (thousands of nodes) must stay under `MAX_LAYOUT_LINE` or answer `DumpFailed("too large")`, not
   send a line the desktop rejects (Task 3: `anOversizedDumpAnswersDumpFailed`).

---

### Task 1: Layout protocol and the uiautomator-format writer

**Files:**
- Create: `capture-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/protocol/Layout.kt`
- Create: `capture-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/protocol/LayoutXml.kt`
- Test: `capture-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/protocol/LayoutTest.kt`
- Test: `capture-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/protocol/LayoutXmlTest.kt`
- Modify: `core/device/build.gradle.kts` (jvmTest dependency on `:capture-protocol`)
- Test: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/LayoutXmlContractTest.kt`

**Interfaces:**
- Produces:
  - `const val LAYOUT_SOCKET = "scrcpyvwr_layout"`, `const val MAX_LAYOUT_LINE = 2 * 1024 * 1024`,
    `const val LAYOUT_CHANGE_GAP_MS = 100L`, `const val LAYOUT_OFF_DELAY_MS = 10_000L`
  - `@Serializable sealed interface LayoutMessage` with `Hello(appVersion: String, computer: String = "",
    offOnDisconnect: Boolean = false)`, `Dump(id: Long)`, `DumpResult(id: Long, xml: String)`,
    `DumpFailed(id: Long, reason: String)`, `Changed(at: Long)`
  - `fun writeLayout(out: OutputStream, m: LayoutMessage)`, `fun readLayout(input: InputStream): LayoutMessage?`
    (same shape as `writeControl`/`readControl`, limit `MAX_LAYOUT_LINE`)
  - `data class LayoutNode(text: String?, resourceId: String?, cls: String?, pkg: String?, desc: String?,
    checkable: Boolean, checked: Boolean, clickable: Boolean, enabled: Boolean, focusable: Boolean, focused: Boolean,
    scrollable: Boolean, longClickable: Boolean, password: Boolean, selected: Boolean, left: Int, top: Int,
    right: Int, bottom: Int, children: List<LayoutNode> = emptyList())`
  - `fun uiAutomatorXml(roots: List<LayoutNode>, rotation: Int): String`

- [ ] **Step 1: Write failing tests**
  - `LayoutTest.everyMessageRoundTrips`: each `LayoutMessage` subtype through `writeLayout`/`readLayout` equals itself.
  - `LayoutTest.aLineOverTheLimitIsRefused`: a line of `MAX_LAYOUT_LINE + 1` bytes → `IOException`.
  - `LayoutTest.unknownFieldsAreIgnored`: `{"type":"Hello","appVersion":"1.35.0","later":1}` decodes.
  - `LayoutXmlTest.matchesUiAutomatorsShape`: one root with one child gives exactly the header, `<hierarchy
    rotation="0">`, nodes with `index` 0..n per parent, the attribute order from Global Constraints, `bounds="[0,0][1080,2340]"`, null strings as `""`.
  - `LayoutXmlTest.severalRootsAreSiblingsUnderHierarchy`: two roots both appear with `index="0"` and `index="1"`.
  - `LayoutXmlTest.specialCharactersEscaped`: text `a&b<c>"d'e\nf😀` is escaped as uiautomator does (`&amp; &lt; &gt; &quot; &apos;`, newline as `&#10;`).
  - `LayoutXmlContractTest.specialCharactersRoundTrip` (in `:core:device`): `parseScreenTree(uiAutomatorXml(...))`
    gives back the same text, resource id, class, package, description and bounds for every node, including the
    special-character text above.

- [ ] **Step 2: Run, expect FAIL** (unresolved references)
  Run: `./gradlew … :capture-protocol:test :core:device:jvmTest --tests '*LayoutXmlContract*'`

- [ ] **Step 3: Implement** `Layout.kt` mirroring `Control.kt` (own `Json { ignoreUnknownKeys = true }`), and
  `LayoutXml.kt` building the string with a `StringBuilder` (no XML library: Android and the JVM must give the same
  bytes).

- [ ] **Step 4: Run, expect PASS** (same command)

- [ ] **Step 5: Commit** `Layout protocol and uiautomator-format XML for live layout`

### Task 2: LayoutService skeleton, socket loop, node adapter, and the spike

**Files:**
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/layout/LayoutService.kt`
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/layout/LayoutLink.kt`
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/layout/NodeAdapter.kt`
- Create: `companion/src/main/res/xml/layout_service.xml`, `companion/src/main/res/values/strings.xml`
- Modify: `companion/src/main/AndroidManifest.xml`
- Record: `docs/superpowers/specs/2026-12-22-live-layout-spike.md`

**Interfaces:**
- Consumes: Task 1's `LayoutMessage`, `readLayout`/`writeLayout`, `LayoutNode`, `uiAutomatorXml`, `LAYOUT_SOCKET`;
  `isTrustedControlPeer(uid)` from `ControlLink.kt`.
- Produces:
  - `class LayoutLink(onMessage: (LayoutMessage) -> Unit, onConnect: () -> Unit, onDisconnect: () -> Unit)` with
    `start()`, `send(m)`, `close()`, `val connected: Boolean` — `ControlLink`'s accept/peer-check/replace pattern on
    `LAYOUT_SOCKET`.
  - `fun AccessibilityNodeInfo.toLayoutNode(): LayoutNode` (recursive, recycles children it obtains).
  - `LayoutService.dump(): String` — roots from `windows` (interactive windows, uiautomator's order) or
    `rootInActiveWindow`, per the spike result; `rotation` from the display.
- Manifest: `<service android:name=".layout.LayoutService" android:exported="true"
  android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">` with the
  `android.accessibilityservice.AccessibilityService` intent filter and meta-data `@xml/layout_service`.
- `layout_service.xml`: `canRetrieveWindowContent="true"`, `accessibilityFlags="flagReportViewIds|flagIncludeNotImportantViews|flagRetrieveInteractiveWindows"`, `accessibilityEventTypes="typeWindowStateChanged|typeWindowContentChanged|typeWindowsChanged"`, `notificationTimeout="100"`, `description="@string/layout_service_description"`.
- `layout_service_description`: "Lets Scrcpy Vwr on your computer read what's on screen, faster than over USB alone. Reads only when Scrcpy Vwr asks; sends only to the computer this phone is plugged into."

- [ ] **Step 1: Implement** the files above. `LayoutService` serves `Dump` by calling `dump()` on its own thread and
  answering `DumpResult`; nothing else yet (Task 3 replaces this with the tested handler).
- [ ] **Step 2: Build and install** `./gradlew … :companion:assembleDebug`, then `adb -s emulator-5554 install -r
  companion/build/outputs/apk/debug/*.apk`. Expected: installs.
- [ ] **Step 3: Spike on the emulator, record each answer in the spike file:**
  1. Turn on over adb, keeping others: `settings get secure enabled_accessibility_services`, append
     `com.programmersbox.scrcpyviewer.capture/.layout.LayoutService`, `settings put …`, `settings put secure
     accessibility_enabled 1`. Expected: `dumpsys accessibility` lists it as bound; no dialog on screen
     (`screencap`).
  2. Over `adb forward tcp:0 localabstract:scrcpyvwr_layout`, send `Dump` 20 times from a small JVM script or `nc`;
     time each answer. Compare with 20 `uiautomator dump` runs. Expected: live median under 100 ms.
  3. Windows parity: on home, Settings, a scrolling list, and with the keyboard open, save both dumps and diff the
     set of `package`s at depth 1 and the node count. Pick `windows` vs `rootInActiveWindow` (and the order) so the
     sets match; write the rule down.
  4. Turn off over adb by removing only our entry. Expected: service unbinds; other entries kept.
  5. `uiautomator dump` while the service is on still works (no interference the other way).
  If item 1 fails (prompt or refused), stop and bring it to the user: the design's one-click path depends on it.
- [ ] **Step 4: Commit** `Companion: LayoutService answers layout dumps on scrcpyvwr_layout (spike notes)`

### Task 3: Request handling and change notices

**Files:**
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/layout/LayoutRequests.kt`
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/layout/ChangeThrottle.kt`
- Modify: `LayoutService.kt` to use both
- Test: `companion/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/layout/LayoutRequestsTest.kt`, `ChangeThrottleTest.kt`

**Interfaces:**
- Produces:
  - `class LayoutRequests(dump: () -> String, send: (LayoutMessage) -> Unit)` with `fun handle(m: LayoutMessage)`;
    `Dump(id)` → `DumpResult(id, xml)`; a throwing `dump` → `DumpFailed(id, e.message ?: "couldn't read the screen")`;
    an xml whose JSON line would exceed `MAX_LAYOUT_LINE` → `DumpFailed(id, "too large")`.
  - `class ChangeThrottle(gapMs: Long = LAYOUT_CHANGE_GAP_MS, now: () -> Long)` with `fun shouldSend(): Boolean`.
  - `fun servePeer(uid: Int): Boolean = isTrustedControlPeer(uid)` (used by `LayoutLink`, testable).

- [ ] **Step 1: Failing tests:** `aDumpAnswersWithItsId`, `aDumpThatThrowsAnswersDumpFailed`,
  `anOversizedDumpAnswersDumpFailed`, `helloIsNotAnswered`, `anUntrustedPeerIsNotServed` (uid 10123 → false, 2000
  and 0 → true); `ChangeThrottleTest.atMostOnePer100Ms` (calls at 0, 50, 99, 100, 250 → true, false, false, true,
  true).
- [ ] **Step 2: Run, expect FAIL:** `./gradlew … :companion:testDebugUnitTest --tests '*layout*'`
- [ ] **Step 3: Implement;** `LayoutService.onAccessibilityEvent` sends `Changed(now)` when a client is connected and
  `shouldSend()`.
- [ ] **Step 4: Run, expect PASS;** reinstall and check on the emulator that scrolling Settings produces `Changed`
  lines no closer than 100 ms.
- [ ] **Step 5: Commit** `Companion: layout requests answer failures, change notices throttled`

### Task 4: Off on disconnect, across reboots

**Files:**
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/layout/OffOnDisconnect.kt`
- Modify: `LayoutService.kt`
- Test: `companion/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/layout/OffOnDisconnectTest.kt`

**Interfaces:**
- Produces:
  - `interface FlagStore { var offOnDisconnect: Boolean }` (the service backs it with `SharedPreferences`
    `"layout"`, key `"offOnDisconnect"`).
  - `class OffOnDisconnect(store: FlagStore, schedule: (delayMs: Long, action: () -> Unit) -> Cancel, turnOff: () -> Unit)`
    with `onServiceConnected()`, `onHello(offOnDisconnect: Boolean)`, `onClientGone()`, `onClientConnected()`;
    `fun interface Cancel { fun cancel() }`.
  - Rules: `onHello` stores the flag. `onClientGone` arms `LAYOUT_OFF_DELAY_MS` when the stored flag is true.
    `onServiceConnected` arms it when the stored flag is true. `onClientConnected` cancels a pending turn-off.
- [ ] **Step 1: Failing tests:** `goneWithTheFlagTurnsOffAfter10s`, `goneWithoutTheFlagStaysOn`,
  `aClientInTimeCancelsTheTurnOff`, `afterARebootTheTimerArmsWhenTheFlagWasStored`,
  `afterARebootWithoutTheFlagNothingArms`, `helloFalseClearsTheStoredFlag` (fake scheduler that records delays and
  runs actions on demand).
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement;** the service uses a `Handler(Looper.getMainLooper())` for `schedule` and `disableSelf()`
  for `turnOff`.
- [ ] **Step 4: Run, expect PASS;** on the emulator: send `Hello(offOnDisconnect=true)`, close the forward, wait 12 s,
  `dumpsys accessibility` shows the service no longer enabled; repeat with a reconnect at 5 s and see it stay on.
- [ ] **Step 5: Commit** `Companion: live layout turns itself off after a disconnect when asked`

### Task 5: The companion's Live layout card

**Files:**
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/layout/LayoutStatus.kt`
- Modify: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/ui/CaptureScreen.kt`,
  `MainActivity.kt`, `LayoutService.kt`
- Test: `companion/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/layout/LayoutStatusTest.kt`

**Interfaces:**
- Produces:
  - `sealed interface LayoutStatus { data object Off; data class On(computer: String, offOnDisconnect: Boolean) }`
    and `object LayoutStatusHolder { val status: StateFlow<LayoutStatus> }`, set by the service (On at connect with
    the last Hello's computer and flag; Off in `onUnbind`/`onDestroy`).
  - `fun layoutCardText(s: LayoutStatus): Pair<String, String>`:
    Off → `"Off"` / `"Scrcpy Vwr can read layouts faster with this on. Turn it on from Inspect in Scrcpy Vwr, or here."`;
    On → `"On"` / `"Reading the screen for Scrcpy Vwr on <computer> when it asks"` plus
    `" · turns off when the phone disconnects"` when the flag is set; computer blank → `"your computer"`.
- [ ] **Step 1: Failing tests** for `layoutCardText`: off, on with computer and flag, on without flag, blank computer.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** the card: `Section("Live layout")` above `Section("HTTPS")`, a `Card` with the two lines,
  a read-only switch showing the state, and when Off a button "Open accessibility settings" that starts
  `Settings.ACTION_ACCESSIBILITY_DETAILS_SETTINGS` with `Intent.EXTRA_COMPONENT_NAME` on the API levels where that action exists (check the SDK's `@RequiresApi`), else
  `Settings.ACTION_ACCESSIBILITY_SETTINGS`. The card animates between Off and On like the status card
  (`AnimatedContent`, the existing `stateTransition()`).
- [ ] **Step 4: Run, expect PASS;** on the emulator: open the app, see Off; turn on over adb; see On within a second
  without reopening; tap the button when Off and land on the right settings screen (`screencap`).
- [ ] **Step 5: Commit** `Companion: a Live layout card shows whether the service is on`

### Task 6: Finish

- [ ] Run `./gradlew … :capture-protocol:test :companion:testDebugUnitTest :core:device:jvmTest` → all pass.
- [ ] Add a README line under the companion section: the optional Live layout service, what it reads, and that it's
  off unless turned on (Inspect's switch comes in PR3).
- [ ] Commit `README: the companion's optional live layout service`.
