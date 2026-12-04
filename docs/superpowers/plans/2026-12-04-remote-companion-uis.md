# Companion UIs (phone, tablet, watch) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the companion's minimal remote-access screens with the approved phone, tablet and Wear OS designs,
and let the owner turn remote access on and off, end a session and remove a linked computer on the device.

**Architecture:** `companion-core` gets a process-wide `RemoteStatus` (state from the running service, plus linked
computers, recent sessions and whether adbd is on 5555) and `RemoteActions` (turn on, turn off, end session,
remove a computer) that both apps call. All copy comes from pure functions in `companion-core`, unit-tested once.
The phone app restyles `RemoteSection` and adds a two-pane layout from 840 dp; the watch app moves from Android views
to Wear Compose Material 3 with two swipeable pages. Robolectric Compose tests cover each layout.

**Tech Stack:** Kotlin, Jetpack Compose (Material 3) for phone and tablet, Wear Compose Material 3 for the watch,
Robolectric + `ui-test-junit4` for UI tests, kotlinx.coroutines.

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md` sections 5.4 (device side) and 5.5. Approved
mockup: https://claude.ai/artifact/2moGPk9hEMXPmhkaHSXNHi, artboards Phone, Tablet and Watch.

**Branch:** `remote/companion-uis` into `feat/remote-access` (cut once #138 and #141 are merged).

## Decisions

- From the user: Turn off on the device (2026-12-04, "we should be able to turn the remote access off through the
  companion app"), the code countdown on both screens (5.4), sub-PR 6 deferred, so no "Stay reachable after
  restart" row yet, even though the Phone mockup shows one.
- My calls (flagged in the PR body):
  - The watch moves to Wear Compose Material 3. Swipe pages, the round countdown ring and round-screen padding are
    what it is built for; doing them with views would mean hand-made versions.
  - Spec 2 lists network capture on watches as a goal, and spike S2 passed, so the watch gets its Capture page.
  - The session line shows the device's network and how long the session has lasted ("Mobile data · 12:48"). The
    mockup's "Mirroring" and "2.1 Mbps" are left out: the companion only sees adb streams, so it can't tell
    mirroring from a shell.
  - "Recent sessions" (Tablet mockup) is a new store: the last 20 sessions, kept on the device. The phone shows it
    too, under the computers list, folded to the last 3.
  - The code card's text names the real path: "On the computer, open Scrcpy Vwr › Devices › Pair over Wi-Fi ›
    Remote and type:". The mockup's "Connect with a code" button was removed in sub-PR 5.
  - Removing a computer asks once ("Remove Studio MacBook? It won't be able to connect until you link it again.").
    If that computer is connected, its session ends first.
  - Turn off cannot send `usb:` yet (sub-PR 6 adds the companion's own adb connection). While 5555 still listens
    after Turn off, the card says "Remote debugging stays on until this phone restarts."
- Folds in three deferred minors from sub-PR 5: the watch shows no button after Unavailable, the phone card is empty
  while asking, and the watch reads `remote.json` every second.

## Global Constraints

- Applies to the companion apps: phone & tablet `:companion` (minSdk 29), watch `:companion-wear` (minSdk 30).
- Two panes only from 840 dp wide. Narrower, the tablet shows the phone layout (mockup note).
- Every state change animates: crossfades 200 ms in / 120 ms out (as `RemoteSection` today), height changes with
  `animateContentSize` on a spring, list rows enter and leave with `animateItem()`. Honor the system's animator scale.
- Never block the main thread: `adbListening()`, store reads and file writes run on `Dispatchers.IO`.
- Copy is in `companion-core` text functions; screens never build strings themselves.
- The Allow prompt keeps the match code and Allow/Deny (sub-PR 5); the screen stays on while a code or prompt is up
  (`keepsScreenOn`).
- Every `runBlocking` test declares `: Unit`.
- Gradle one run at a time: `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`, written
  inline. Android unit tests run with `testDebugUnitTest`.
- Never install, update or uninstall the companion through the MCP agent. Don't tap security prompts on the user's
  phone.
- Commits end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. The service dies or Android kills the app while a screen is open. Expected: the card falls back to Off (or
   Turning on, while the service restarts), never a stale "connected". Test: Task 1 `serviceGoneReadsOff`.
2. Turn off while a computer is connected. Expected: the session ends, the computer is told (`EndSession`), the card
   goes to Off with the "stays on until restart" line when 5555 still listens. Test: Task 1
   `turnOffEndsTheSessionFirst`, Task 2 `offWithAdbStillListeningSaysUntilRestart`.
3. Removing the computer that is connected right now. Expected: its session ends and its row leaves; other
   computers stay. Test: Task 1 `removingTheConnectedComputerEndsItsSession`.
4. Long names and a narrow phone or small round watch. Expected: names ellipsize in rows, wrap in titles, and the
   watch page scrolls rather than clipping. Test: Task 4 `longComputerNameFitsAt320dp`, Task 6
   `longNamesScrollOnASmallRoundWatch`.
5. Remote access unavailable (32-bit CPU, `AndroidIroh.available` false). Expected: one line saying so, no toggle,
   no Link button, on every layout. Test: Task 2 `unavailableHasNoActions`, Task 6 `unavailableShowsOnlyTheReason`.

---

### Task 1: RemoteStatus and RemoteActions in companion-core

**Files:**
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteStatus.kt`
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RecentSessions.kt`
- Modify: `.../remote/RemoteAccessService.kt` (publish state; end session and remove on request)
- Modify: `.../remote/RemoteAccessCore.kt` (record each session's end in `RecentSessions`; `endSessionWith(id)`)
- Test: `.../remote/RemoteStatusTest.kt`, `.../remote/RecentSessionsTest.kt`, `.../remote/RemoteAccessCoreTest.kt`

**Interfaces:**
- Produces:

```kotlin
/** One finished session, newest first in RecentSessions. */
@Serializable data class PastSession(val computer: String, val start: Long, val end: Long)

/** `sessions.json` beside linked.json; keeps the last 20. Same atomic write and keep-aside rules as LinkedComputers. */
class RecentSessions(dir: File) {
    val all: StateFlow<List<PastSession>>
    fun add(session: PastSession)
}
fun sharedRecentSessions(dir: File): RecentSessions

/** What the screens show, from the service (or Off when it isn't running). */
data class RemoteView(
    val state: RemoteState,
    val enabled: Boolean,
    val adbReady: Boolean,
    val network: String?,            // "Wi-Fi", "Mobile data", "Ethernet", or null
    val computers: List<LinkedComputer>,
    val recent: List<PastSession>,
    val available: Boolean,          // AndroidIroh.available
)

object RemoteStatus {
    /** Set by RemoteAccessService; Off after onDestroy. */
    val state: StateFlow<RemoteState>
    internal fun publish(state: RemoteState)
    /** Combines state, prefs, linked computers, recent sessions; probes adbd and the network on IO every 5 s. */
    fun view(context: Context, scope: CoroutineScope): StateFlow<RemoteView>
}

object RemoteActions {
    fun turnOn(context: Context)     // prefs.enabled = true (IO), then startForegroundService(ACTION_START)
    fun turnOff(context: Context)    // startService(ACTION_STOP): ends any session with EndSession, then stops
    fun endSession(context: Context) // startService(ACTION_END_SESSION)
    fun remove(context: Context, id: PeerId) // startService(ACTION_REMOVE, extra id); service ends that session, then linked.remove
}
const val ACTION_REMOVE = "com.programmersbox.scrcpyviewer.capture.remote.REMOVE"
fun networkLabel(transports: Set<Int>): String?  // NetworkCapabilities.TRANSPORT_* → label
```

The device's own `RemoteAccessService` is protected by `DUMP` for other apps; the app's own uid may start it.

- [ ] **Step 1: Write the failing tests:**
  - `RecentSessionsTest.keepsTheLastTwenty`, `newestFirst`, `unreadableFileIsKeptAside` (as `RemoteStoresTest` does
    for `linked.json`).
  - `RemoteAccessCoreTest.sessionEndIsRecorded` (fake transport, as the existing tests: link, close, one
    `PastSession` with the computer's name and `end >= start`).
  - `RemoteAccessCoreTest.turnOffEndsTheSessionFirst` (`stop()` with a session sends `EndSession` on the control
    stream before closing the link).
  - `RemoteAccessCoreTest.removingTheConnectedComputerEndsItsSession` (`endSessionWith(id)` ends it; a session with
    another id stays).
  - `RemoteStatusTest.serviceGoneReadsOff` (publish `InSession`, then the service's teardown publishes `Off`).
  - `RemoteStatusTest.networkLabels` (`TRANSPORT_WIFI` → "Wi-Fi", `TRANSPORT_CELLULAR` → "Mobile data",
    `TRANSPORT_ETHERNET` → "Ethernet", empty → null; Wi-Fi wins over cellular).
- [ ] **Step 2: Run, expect FAIL** (`./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :companion-core:testDebugUnitTest --tests '*RecentSessions*' --tests '*RemoteAccessCoreTest*' --tests '*RemoteStatus*'`).
- [ ] **Step 3: Implement.** `RemoteAccessCore` takes a `recent: RecentSessions?` (null in old tests) and adds it in
  the session job's completion handler. `stop()` sends `EndSession("remote access off")` with a 2 s cap before
  closing. The service publishes every core state to `RemoteStatus` and publishes `Off` in `onDestroy`; it handles
  `ACTION_REMOVE` by `core?.endSessionWith(id)` then `linked.remove(id)` on IO.
- [ ] **Step 4: Run, expect PASS; then the whole `:companion-core:testDebugUnitTest`, expect PASS.**
- [ ] **Step 5: Commit** `feat(companion): remote status, actions and recent sessions for the screens`.

### Task 2: The copy for every state

**Files:**
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteText.kt`
- Modify: `.../remote/CodeLinkText.kt` (code card text)
- Test: `.../remote/RemoteTextTest.kt`, `.../remote/CodeLinkTextTest.kt`

**Interfaces:**
- Consumes: Task 1 `RemoteView`, `PastSession`, `LinkedComputer`.
- Produces:

```kotlin
enum class RemoteAction { TurnOn, Cancel, TurnOff, EndSession }
/** [kind] "phone", "tablet" or "watch" (from deviceKind). [now] for durations. */
data class RemoteCard(val title: String, val body: String, val session: String?, val primary: RemoteAction?, val toggleOn: Boolean)
fun remoteCard(view: RemoteView, kind: String, now: Long): RemoteCard
fun watchCard(view: RemoteView, now: Long): RemoteCard     // shorter copy, one primary button
fun computerLine(c: LinkedComputer, now: Long): String    // "Linked over USB · today", "Linked with a code · just now"
fun sessionLine(s: PastSession, now: Long): Pair<String, String> // ("Yesterday 4:12 PM", "38 min")
fun duration(millis: Long): String                         // "0:42", "12:48", "1:05:10"
```

Exact copy (phone/tablet; `<kind>` from the device):
- Off: "Off" / "Turn on to reach this <kind> from anywhere." / primary TurnOn. When off and `adbReady`: body adds
  " Remote debugging stays on until this <kind> restarts."
- Starting: "Turning on…" / "Starting the secure link." / primary Cancel (the mockup's "Turning on wireless
  debugging and linking" describes setup over USB, which the device doesn't do).
- Online: "Online" / "Your computer can connect over Wi-Fi or mobile data." When `!adbReady`: "Online" / "Remote
  debugging is off on this <kind>. Plug it into Scrcpy Vwr once and choose Set up remote access." Primary TurnOff.
- InSession: "<computer> is connected" / "It can see and control this <kind>." / session "<network> · <duration>"
  (network left out when null) / primary EndSession.
- Unavailable (`!available`): "Remote access isn't available" / `REMOTE_UNAVAILABLE` / no primary, toggle hidden.
- Watch: Off "Remote access off" / "Reach this watch from your computer, anywhere." / TurnOn; Starting "Turning
  on…" / "" / Cancel; Online "Online" / "Over Wi-Fi or LTE. <n> computer(s) can connect." / TurnOff; InSession
  "Computer connected" / "<computer> is connected." / EndSession.
- Button labels: TurnOn "Turn on", Cancel "Cancel", TurnOff "Turn off", EndSession "End session now" (watch: "End
  session").
- Code card: "On the computer, open Scrcpy Vwr › Devices › Pair over Wi-Fi › Remote and type:", then the code, then
  "New code in m:ss · you'll be asked to allow the computer". Watch: "Type it in Scrcpy Vwr · m:ss".
- Footer: "Version <v> · while remote access is on, only computers you linked can connect".

- [ ] **Step 1: Write the failing tests:** one per state above in `RemoteTextTest` (`offSaysTurnOn`,
  `offWithAdbStillListeningSaysUntilRestart`, `startingCanBeCancelled`, `onlineWithoutAdbSaysHowToFixIt`,
  `connectedShowsNetworkAndDuration`, `unavailableHasNoActions`, `watchCopyIsShort`, `computerLines`,
  `sessionLines`, `durations`), and `CodeLinkTextTest.codeCardNamesTheRealPath`.
- [ ] **Step 2: Run, expect FAIL** (`--tests '*RemoteTextTest*' --tests '*CodeLinkTextTest*'`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(companion): copy for the remote access screens`.

### Task 3: UI test setup for the companion apps

**Files:**
- Modify: `gradle/libs.versions.toml` (`robolectric`, `androidx-compose-ui-test-junit4`, `androidx-compose-ui-test-manifest`, `androidx-wear-compose-material3`, `androidx-wear-compose-foundation`)
- Modify: `companion/build.gradle.kts`, `companion-wear/build.gradle.kts` (`testOptions.unitTests.isIncludeAndroidResources = true`; test deps; Compose for the watch)
- Create: `companion/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/ui/SmokeTest.kt`

- [ ] **Step 1: Write `SmokeTest.remoteSectionRenders`** (Robolectric, `createComposeRule()`, set `RemoteSection`
  with a fixed `RemoteView` Off, assert "Turn on" is displayed).
- [ ] **Step 2: Run, expect FAIL at compile** (`:companion:testDebugUnitTest --tests '*SmokeTest*'`), then add the
  dependencies.
- [ ] **Step 3: Run, expect PASS.** If `RemoteSection`'s current signature doesn't take a `RemoteView` yet, the test
  uses the Task 4 signature and stays red until Task 4; then this step moves to Task 4 Step 4. Record that as a
  ruling.
- [ ] **Step 4: Commit** `test(companion): Robolectric Compose tests`.

### Task 4: Phone layout

**Files:**
- Modify: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/ui/RemoteSection.kt` (rewrite)
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/ui/RemoteCards.kt` (status card,
  computers card, code card, recent sessions card; reused by Task 5)
- Modify: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/MainActivity.kt` (`RemoteStatus.view`
  instead of `remoteOn`; header "Linked to <first computer>"; footer line)
- Modify: `.../ui/CaptureScreen.kt` (`CaptureHome` section order as the Phone mockup: Remote access, Computers that
  can connect, Link a computer, Network capture, HTTPS certificate, footer)
- Test: `companion/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/ui/PhoneRemoteTest.kt`

**Interfaces:**
- Consumes: Task 1 `RemoteView`, `RemoteActions`; Task 2 `remoteCard`, `computerLine`, `sessionLine`; sub-PR 5
  `CodeLinker`, `codeLinkLines`, `keepsScreenOn`.
- Produces: `@Composable fun RemoteStatusCard(card: RemoteCard, onAction: (RemoteAction) -> Unit, onToggle: (Boolean) -> Unit)`,
  `@Composable fun ComputersCard(computers: List<LinkedComputer>, now: Long, onRemove: (LinkedComputer) -> Unit)`,
  `@Composable fun LinkCodeCard(linker: CodeLinker?)`,
  `@Composable fun RecentSessionsCard(recent: List<PastSession>, now: Long, limit: Int)`,
  `@Composable fun RemoteSection(view: RemoteView, linker: CodeLinker?, actions: RemoteSectionActions)`, where
  `data class RemoteSectionActions(val onAction: (RemoteAction) -> Unit, val onToggle: (Boolean) -> Unit, val onRemove: (LinkedComputer) -> Unit)`.

Look: the mockup's Phone artboard (Material 3, the existing `Card`/`Section` helpers in `CaptureScreen.kt`). The
status card has the toggle at the right of the title row and the primary button under the body; the session line is
a tonal chip. The code card shows six digit boxes, a countdown bar, and Cancel. While the Allow prompt is up the
code card keeps its code under the dialog (fixes the empty card).

Motion: the status card crossfades title and body and springs its height; computers and sessions rows use
`animateItem()`; the code card expands from the Link button (`AnimatedVisibility` expand + fade) and its countdown
bar animates smoothly between seconds.

- [ ] **Step 1: Write the failing tests:** `offShowsTurnOn` (click → `onAction(TurnOn)`), `connectedShowsEndSession`
  (session line "Mobile data · 12:48" displayed), `removeAsksFirst` (click Remove → dialog text "Remove Studio
  MacBook? It won't be able to connect until you link it again." → confirm → `onRemove`), `askingKeepsTheCode`
  (state Asking: the code card still shows its digits), `unavailableHasNoToggle`, `longComputerNameFitsAt320dp`
  (`@Config(qualifiers = "w320dp-h640dp")`, a 60-character name: the Remove button is displayed and inside the root).
- [ ] **Step 2: Run, expect FAIL** (`:companion:testDebugUnitTest --tests '*PhoneRemoteTest*'`).
- [ ] **Step 3: Implement the cards, the section and the activity wiring.**
- [ ] **Step 4: Run, expect PASS** (and Task 3's smoke test).
- [ ] **Step 5: Commit** `feat(companion): phone remote access screen`.

### Task 5: Tablet two panes from 840 dp

**Files:**
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/ui/TwoPane.kt`
- Modify: `.../MainActivity.kt` (choose phone or two-pane by window width)
- Test: `companion/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/ui/TabletTest.kt`

**Interfaces:**
- Consumes: Task 4 cards; `CaptureHome`'s capture and certificate pieces (split out of `CaptureHome` into
  `CapturePane` and `AboutPane` if they aren't separable yet).
- Produces: `enum class CompanionPane { Remote, Capture, About }`,
  `@Composable fun TwoPaneHome(selected: CompanionPane, onSelect: (CompanionPane) -> Unit, …)`,
  `const val TWO_PANE_MIN_WIDTH_DP = 840`.

Look: the Tablet artboard. Left: app name, "Linked to <computer>", three nav rows (icon tile, label, status line:
Remote access "Connected"/"Online"/"Off", Network capture "Watching N apps"/"Ready", About "Version <v>"). Right:
the selected pane. Remote pane: status card, "Recent sessions" (all 20), computers card, Link a computer. About
pane: "Scrcpy Vwr on your computer uses this app to reach this tablet from anywhere and to show an app's network
requests. Only computers you linked can connect." and Uninstall. The selected pane survives rotation
(`rememberSaveable`). Narrower than 840 dp: the phone layout, unchanged.

Motion: switching panes crossfades with a short slide (`pageTransition` style); the nav highlight slides between rows
(`animateDpAsState` on its offset, spring); crossing 840 dp while resizing (split screen) swaps layouts with a fade.

- [ ] **Step 1: Write the failing tests:** `twoPanesFrom840dp` (`w900dp-h700dp`: nav rows and the Remote pane both
  displayed), `phoneLayoutBelow840dp` (`w800dp-h1200dp`: no nav rows), `navSwitchesPanes` (click "Network capture"
  → "Stop watching" or "Ready" shown), `recentSessionsListed` (three sessions → three rows).
- [ ] **Step 2: Run, expect FAIL** (`--tests '*TabletTest*'`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run, expect PASS; then all `:companion:testDebugUnitTest`.**
- [ ] **Step 5: Commit** `feat(companion): two panes on tablets`.

### Task 6: Watch on Wear Compose

**Files:**
- Delete: `companion-wear/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/wear/StatusActivity.kt` (views)
- Create: `companion-wear/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/wear/WearActivity.kt`
  (`ComponentActivity`; keeps the manifest's launcher entry, renamed)
- Create: `.../wear/RemotePage.kt`, `.../wear/CapturePage.kt`, `.../wear/WearHome.kt`
- Modify: `companion-wear/src/main/AndroidManifest.xml`
- Test: `companion-wear/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/wear/WearHomeTest.kt`

**Interfaces:**
- Consumes: Task 1 `RemoteStatus`, `RemoteActions`; Task 2 `watchCard`; sub-PR 5 `CodeLinker`, `codeLinkLines`;
  `CaptureStateHolder` and `stopIntent` (capture).
- Produces: `@Composable fun WearHome(view: RemoteView, link: CodeLinkState, capture: CaptureState, …)`.

Look: the Watch artboard. A horizontal pager with two pages and a page indicator. Remote page: a status ring around
the title (Off grey, Starting animated sweep, Online primary, InSession tertiary with a slow pulse), the body line,
one large button (`watchCard().primary`), and "Link a computer" under it. While a code shows, the page shows the six
digits large inside a countdown ring that drains over the code's 2 minutes, "Type it in Scrcpy Vwr · m:ss", and
Cancel. The Allow prompt is a Wear `AlertDialog` with the match code, Allow and Deny. Capture page: "NETWORK
CAPTURE", "Watching N apps" or "Ready", the apps with their request counts, and Stop watching. Both pages are
`ScalingLazyColumn`s inside `ScreenScaffold`, so long text scrolls with the crown. After Unavailable, an OK button
returns to Idle (fixes the missing button). State comes from flows, no per-second file reads; the countdown ticks
from the code's `expiresAt`.

Motion: the ring's color and sweep animate between states; the code expands in with a scale + fade; the countdown
ring drains continuously; pages swipe with the pager.

- [ ] **Step 1: Write the failing tests** (Robolectric, `@Config(qualifiers = "w227dp-h227dp-round-watch")`):
  `offShowsTurnOn`, `codeShowsDigitsAndCountdown` ("Type it in Scrcpy Vwr · 1:59"), `askingShowsMatchCodeAndAllow`,
  `unavailableShowsOnlyTheReason` (then OK returns to Idle), `capturePageListsApps`,
  `longNamesScrollOnASmallRoundWatch` (`w192dp-h192dp-round-watch`, a 60-character computer name: "End session"
  reachable with `performScrollToNode`).
- [ ] **Step 2: Run, expect FAIL** (`:companion-wear:testDebugUnitTest --tests '*WearHomeTest*'`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run, expect PASS; `:companion-wear:assembleDebug`, expect BUILD SUCCESSFUL.**
- [ ] **Step 5: Commit** `feat(companion-wear): round-screen remote and capture pages`.

### Task 7: About text, device checks, full suites

**Files:**
- Modify: spec 5.5 (Turn off's "stays on until restart" line; recent sessions store; the watch on Wear Compose)
- Modify: `README.md` (companion section: Turn off and Remove on the device), if it has one

- [ ] **Step 1: Write the doc lines.**
- [ ] **Step 2: Device check on an emulator** (phone API 34, a tablet-size AVD or resizable emulator, the Wear
  emulator): turn on, link from the desktop, see "<computer> is connected" with network and duration, End session
  now, Remove, Turn off; screenshots of each layout for the user. On the user's Galaxy and watch, ask them to run it.
- [ ] **Step 3: Full suites, one at a time:** `:companion-core:testDebugUnitTest`, `:companion:testDebugUnitTest`,
  `:companion-wear:testDebugUnitTest`, `:composeApp:jvmTest` (desktop untouched; should match). 0 failures.
- [ ] **Step 4: Commit** `docs(remote): companion screens` and open the PR into `feat/remote-access`.
