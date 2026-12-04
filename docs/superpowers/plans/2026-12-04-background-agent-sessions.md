# Background Agent Sessions Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let an agent run a phone's scrcpy session with no mirror window, ask for it through a system notification, and show every agent-controlled phone in a new Agents rail destination.

**Architecture:** `MirrorController` keeps a set of serials whose session has no window; `Main.kt` composes `MirrorWindow` only for the rest. A `BackgroundSession` implements the gate's `DeviceWindow` (its prompt is a notification), and the gate sees mirror windows and background sessions through one `DeviceWindows`. An `AgentBoard` state feeds the new `TopLevelRoute.Agents` task screen.

**Tech Stack:** Kotlin, Compose Multiplatform Desktop, Koin, Kotlin MCP SDK 0.16, Nucleus 3.0.2 notifications.

**Spec:** `docs/superpowers/specs/2026-12-04-background-agent-sessions-design.md`

## Global Constraints

- Branch from `main` after PR #135 merges; one PR for this plan.
- Background sessions add `no-audio-playback` to the user's options; audio is still read for recordings.
- Background prompt copy: title "Let <agent> control <phone> in the background?", body "No window opens. You can watch it and take it back in Agents.", buttons "Don't allow", "Allow". No answer in `PermissionGate.ANSWER_TIMEOUT_MS` (60 s) = "No answer from the user".
- Agents is a task screen: `AdaptiveListDetail`, two panes from `TwoPaneMinWindowWidth` (840 dp); `BackArrowRow` "Back to list", Esc, ⌘[ / Ctrl+[.
- Agents rail item sits between Actions and Reports and shows only while `AgentSettings.enabled`.
- Empty state copy: "When an agent controls a phone, in a window or in the background, it shows here."
- Chip labels "Background" and "Window"; detail buttons "Show window" (background only), "Take back", "End session" (background only).
- Every size or position change uses `layoutSpring()`; read `LocalReduceMotion.current`; clamp animated sizes at 0. Tests pass `motion`/`LocalReduceMotion` explicitly.
- Narrow scene tests at 360, 520, 700 and 1000 dp; add Agents to `ui/NarrowWidthsTest.kt`.
- Gradle: one run at a time, `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :composeApp:jvmTest --tests '<pattern>'`.
- Commits end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

- The phone is unplugged while a background session runs: the session ends, its recording is saved, the gate ends control as `WindowClosed` (no notice), and the Agents row folds away. (Task 2 test `unpluggingEndsTheBackgroundSession`.)
- Show window pressed while the background prompt is still open: the prompt's answer still lands on the same gate key; no second prompt shows in the new window. (Task 2 test `showWindowWhileAskingKeepsTheQuestion`.)
- Two agents on one background phone: Take back on one leaves the other's control and the session running; End session ends both. (Task 2 test `takeBackOneOfTwoAgentsKeepsTheSession`.)
- App quit with a background recording running: the recording is finished and saved before exit, as for windows. (Task 1 test `closeAllStopsBackgroundRecordings`.)
- An agent calls `start_session(window: false)` while that phone already has a window: no second session, the answer says the window is open. (Task 4 test `startSessionWithAWindowOpenSaysSo`.)

---

### Task 1: Sessions without a window

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/MirrorController.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/Main.kt` (the `for ((serial, session) in mirrors)` loop)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/MirrorControllerTest.kt`

**Interfaces:**
- Produces: `MirrorController.open(serial: String, window: Boolean = true)`, `val background: StateFlow<Set<String>>`, `fun showWindow(serial: String)`; `close(serial)` and `closeAll()` cover background sessions.

- [ ] **Step 1: Failing tests** in `MirrorControllerTest`:
  - `openWithoutAWindowIsBackground`: `open("s", window = false)` → `"s" in open.value` and `background.value == setOf("s")`; the session's options contain `no-audio-playback`.
  - `showWindowKeepsTheSession`: after background open, capture the session; `showWindow("s")` → `background.value` empty and `open.value["s"]` is the same instance.
  - `openWithAWindowWhileBackgroundShowsIt`: background open then `open("s")` → window shown, same session, no new session started.
  - `closeAllStopsBackgroundRecordings`: background session recording → `closeAll()` finishes the recording (a `RecordResult` is emitted) and empties `background`.
- [ ] **Step 2: Run** `--tests '*MirrorControllerTest'`; expect the new tests to fail (no `window` parameter).
- [ ] **Step 3: Implement.** Background serials live in a `MutableStateFlow<Set<String>>` updated under the controller's `lock`; `start()` adds `no-audio-playback` to the values when `window = false`; `close`, `reconnect` (keeps background), session end and device loss remove the serial. `Main.kt` composes `MirrorWindow` only for `mirrors - background`.
- [ ] **Step 4: Run** `--tests '*MirrorController*'` and `--tests '*Main*'`; expect PASS.
- [ ] **Step 5: Commit** `feat(mirror): scrcpy sessions without a window`.

### Task 2: Background sessions in the permission gate

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/BackgroundSessions.kt`
- Modify: `agent/DeviceWindow.kt` (add `fun DeviceWindows.plus(other: DeviceWindows): DeviceWindows`), `agent/ControlNotices.kt` (`Notifier` gains `ask`), `agent/NucleusNotifier.kt`, `agent/AgentToolsImpl.kt` (the `noteAgentCall` line ~371 goes through the combined windows), `di/AppModule.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/BackgroundSessionsTest.kt`

**Interfaces:**
- Consumes: Task 1's `background`, `showWindow`, `close`.
- Produces:
  - `class BackgroundSession(serial: String, deviceName: () -> String, notifier: Notifier, onShowAgents: (String) -> Unit) : DeviceWindow`, with `val activity: StateFlow<SessionActivity>`.
  - `data class SessionActivity(val agents: List<String>, val lastAction: Map<String, String>, val recording: AgentRecordingNote?, val asking: Boolean)`.
  - `class BackgroundSessions(mirrors: MirrorController, deviceName: (String) -> String, notifier: Notifier, onShowAgents: (String) -> Unit, scope: CoroutineScope) : DeviceWindows`, with `val sessions: StateFlow<Map<String, BackgroundSession>>` (follows `MirrorController.background`) and `fun end(serial: String)`.
  - `fun DeviceWindows.plus(other: DeviceWindows): DeviceWindows`: the first non-null `window(serial)`; `onClosed` registers on both.
  - `interface Notifier { fun ask(notice: Notice, onAnswer: (Boolean) -> Unit): (() -> Unit)? }`: buttons "Don't allow" → false, "Allow" → true; returns dismiss.

- [ ] **Step 1: Failing tests** in `BackgroundSessionsTest` (fake `Notifier` records notices and exposes the button handlers):
  - `askShowsTheBackgroundNotice`: `askAgentChange("Claude Code", "tap", null)` sends a notice titled "Let Claude Code control Galaxy A15 in the background?" with body "No window opens. You can watch it and take it back in Agents." and buttons `["Don't allow", "Allow"]`; pressing Allow returns `AgentAnswer.Allowed`; Don't allow returns `AgentAnswer.Denied`; `activity.value.asking` is true while waiting.
  - `clickingTheNoticeOpensAgents`: the notice's `onClick` calls `onShowAgents("s")` and the question stays open.
  - `gateSeesBackgroundSessions`: a `PermissionGate` over `registry + backgroundSessions` allows a change on a background serial after Allow, with no mirror window.
  - `unpluggingEndsTheBackgroundSession`: the session ends → `onClosed` fires for the serial → the gate reports `ControlEnd.WindowClosed`, and `sessions` drops it.
  - `showWindowWhileAskingKeepsTheQuestion`: Show window during the question → the answer from the notice still completes the same `askAgentChange`; the new window is not asked.
  - `takeBackOneOfTwoAgentsKeepsTheSession`: two agents granted; take back one → session still in `sessions`; `end("s")` → both get `ControlEnd.WindowClosed`.
- [ ] **Step 2: Run** `--tests '*BackgroundSessionsTest'`; expect FAIL.
- [ ] **Step 3: Implement.** `NucleusNotifier.ask` sends the two buttons and dismisses the notice when answered. `ControlNotices` treats an Allow from a background notice as the user's own action: `windowInFront(serial)` returns true for a serial in `BackgroundSessions` that answered within the last 5 s. The `ControlNotices.takeBack` for a background serial ends the session (`BackgroundSessions.end`) after saving the agent's recording. Koin: the gate gets `registry + backgroundSessions`.
- [ ] **Step 4: Run** `--tests '*BackgroundSessions*' --tests '*PermissionGate*' --tests '*ControlNotices*'`; expect PASS.
- [ ] **Step 5: Commit** `feat(agent): background sessions answer the permission gate through a notification`.

### Task 3: Keep notification buttons on macOS

**Files:**
- Modify: `agent/NucleusNotifier.kt`
- Create: `docs/nucleus-notification-categories-issue.md` (the upstream report: repro, cause in `MacOsDispatcher.registerAllCategories`, proposed fix of caching `NotificationCategory` objects instead of ids)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/NucleusNotifierTest.kt`

**Interfaces:**
- Produces: `internal fun macCategories(order: List<List<String>>): Set<NotificationCategory>`: one category per button set, in the order this run first sent it, with id `ncm_<index>` (the id `MacOsDispatcher.registerCategoryForButtons` gives: `"ncm_${categoryCache.size}"`), actions `btn_0`, `btn_1`… titled by the set with `ActionOption.FOREGROUND`, and `CategoryOption.CUSTOM_DISMISS_ACTION`. No notice passes `onDismissed`, so the dispatcher's `ncm_dismiss` category never exists.

- [ ] **Step 1: Failing test** `everyButtonSetKeepsItsActions`: `macCategories(listOf(listOf("Show window", "Take back"), listOf("Don't allow", "Allow")))` gives `ncm_0` with action titles `["Show window", "Take back"]` and `ncm_1` with `["Don't allow", "Allow"]`, each action `FOREGROUND`.
- [ ] **Step 2: Run** `--tests '*NucleusNotifierTest'`; expect FAIL.
- [ ] **Step 3: Implement.** `NucleusNotifier` records each new button set (by titles) in first-send order. On macOS, after a `send()` that used a new set, call `NotificationCenter.setNotificationCategories(macCategories(order))`, which puts back the actions the dispatcher just stripped. Write the upstream report in `docs/nucleus-notification-categories-issue.md`.
- [ ] **Step 4: Run** the test; expect PASS. Hand check later: on macOS, after a background prompt, a new "controlling" notice still shows Show window and Take back.
- [ ] **Step 5: Commit** `fix(agent): keep notification buttons on macOS after a second button set`.

### Task 4: start_session and stop_session

**Files:**
- Modify: `agent/AgentSwitches.kt` (new switch), `agent/AgentToolsImpl.kt`, `agent/AgentCaptures.kt` + `agent/AgentDto.kt` (`DeviceDto.session`), `agent/AgentServer.kt` (`INSTRUCTIONS`), `composeApp/src/jvmMain/resources/ai-skill/SKILL.md`, `AiSkill.VERSION` (bump by one)
- Create: `agent/tools/SessionTools.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/tools/SessionToolsTest.kt`; update switch-count tests under `ui/settings/`

**Interfaces:**
- Consumes: Task 1 (`open`, `background`), Task 2 (`BackgroundSessions.end`).
- Produces: `AgentSwitch.Sessions("sessions", "Start and end sessions", "Run a phone in the background or open its mirror window", SwitchKind.Changes, AgentGroup.Screen, true, "start a session on")`; tools `start_session { serial, window: boolean }`, `stop_session { serial }`; `DeviceDto.session: String?` = `"window"`, `"background"` or null.

- [ ] **Step 1: Failing tests** in `SessionToolsTest`:
  - `startInTheBackground`: no session, `start_session(window=false)` under Ask me → the gate asks through the background notice; Allow → answer "Running in the background on Galaxy A15." and `background` holds the serial.
  - `startWithAWindow`: `window=true` → `MirrorController.open(serial)`, answer "Opened a mirror window on Galaxy A15."
  - `startSessionWithAWindowOpenSaysSo`: window open, `window=false` → "Galaxy A15 already has a mirror window; use it." and no new session.
  - `stopEndsOnlyItsOwnBackgroundSession`: an agent's `stop_session` on a background session it started ends it; on a window → refused "Close the mirror window from the app."; never asks the gate.
  - `listDevicesSaysHowEachPhoneRuns`: `session` is `window`, `background` or absent.
  - `toolsWithoutASessionSayToStartOne`: `tap` on a phone with no session answers "No session on <serial>. Ask the user whether to run it in the background or open a window, then call start_session."
- [ ] **Step 2: Run** `--tests '*SessionToolsTest'`; expect FAIL.
- [ ] **Step 3: Implement.** `start_session` with `window=false` opens the background session first, then calls `Call.change(AgentSwitch.Sessions, ...)`; a refusal or no answer closes the session it opened. INSTRUCTIONS and SKILL.md add: before a tool that needs scrcpy on a phone with no session, ask the user in chat "background or a window?", then call `start_session`.
- [ ] **Step 4: Run** `--tests '*SessionTools*' --tests '*Agent*' --tests '*Settings*' --tests '*AiSkill*' --tests '*ToolNames*'`; expect PASS.
- [ ] **Step 5: Commit** `feat(agent): start_session and stop_session for background or window sessions`.

### Task 5: AgentBoard

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentBoard.kt`
- Modify: `di/AppModule.kt`, `agent/ControlNotices.kt` (the board also listens to `ControlEvents`; combine with a `ControlEvents.plus`)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/AgentBoardTest.kt`

**Interfaces:**
- Consumes: `ControlEvents`, `AgentServer.sessions`, `CaptureRegistry` (`agentLast`, `agentRecording`), `BackgroundSessions.sessions`.
- Produces: `class AgentBoard : ControlEvents` with `val state: StateFlow<BoardState>`; `data class BoardState(val controlling: List<ControlRow>, val connected: List<AgentSession>, val asking: Set<String>)`; `data class ControlRow(val serial: String, val phone: String, val tool: String, val agent: String, val mode: RunMode, val lastAction: String?, val recordingSince: Long?)`; `enum class RunMode { Window, Background }`; `operator fun ControlEvents.plus(other: ControlEvents): ControlEvents`.

- [ ] **Step 1: Failing tests:** `aStartAddsARowAndAnEndRemovesIt`; `rowsSayWindowOrBackgroundAndFollowShowWindow` (mode flips to Window after `showWindow`); `lastActionAndRecordingFollowTheSession`; `connectedListsSessionsByConnectTime`; `askingHoldsSerialsWithAnOpenBackgroundQuestion`.
- [ ] **Step 2: Run** `--tests '*AgentBoardTest'`; expect FAIL.
- [ ] **Step 3: Implement** as a pure combine of the inputs; rows sorted by start time, newest first.
- [ ] **Step 4: Run**; expect PASS.
- [ ] **Step 5: Commit** `feat(agent): AgentBoard, what every agent controls right now`.

### Task 6: The Agents destination

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/agents/AgentsScreen.kt` (list, detail, live preview)
- Modify: `ui/navigation/TopLevelNavigation.kt` (`TopLevelRoute.Agents`, in `all` after `Actions`, filtered by `AgentSettings.enabled`), `ui/App.kt` (label "Agents", icon `Icons.Filled.AutoAwesome`, badge while `BoardState.asking` is not empty, screen route), notice body click → select Agents with the serial
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/agents/AgentsScreenTest.kt`, `ui/NarrowWidthsTest.kt`, `ui/AppNavigationTest.kt`

**Interfaces:**
- Consumes: `AgentBoard.state`, `MirrorController.showWindow`, `MirrorController.open`'s session frames (`ScrcpySession.frames`), `NetworkController.requestTakeBack` / `PermissionGate.takeBack`, `BackgroundSessions.end`.
- Produces: `@Composable fun AgentsScreen(state: BoardState, frames: (String) -> StateFlow<VideoFrame?>?, actions: AgentsActions, panes: ListDetailPanes)`; `data class AgentsActions(val showWindow: (String) -> Unit, val takeBack: (serial: String, tool: String) -> Unit, val endSession: (String) -> Unit)`.

- [ ] **Step 1: Failing tests** in `AgentsScreenTest` (pass `LocalReduceMotion` explicitly):
  - `emptyStateText`: no rows → "When an agent controls a phone, in a window or in the background, it shows here."
  - `rowsShowPhoneAgentAndChip`: a background row shows "Galaxy A15", "Claude Code · tapped “Search”", chip "Background"; a window row's chip "Window".
  - `detailButtonsFollowTheMode`: background → "Show window", "Take back", "End session"; window → only "Take back".
  - `narrowListFirstThenDetail`: at 360 dp the list shows; clicking a row shows "Back to list"; Esc returns.
  - `chipCrossFades`: mode change → chip alpha strictly between 0 and 1 a few frames in, then settled.
  - `railShowsAgentsOnlyWhileAccessIsOn` (in `AppNavigationTest`) and the badge while asking.
  - `NarrowWidthsTest`: Agents at 360/520/700/1000 with "Take back" inside the window and no text under 40 px.
- [ ] **Step 2: Run** `--tests '*AgentsScreen*' --tests '*NarrowWidths*' --tests '*AppNavigation*'`; expect FAIL.
- [ ] **Step 3: Implement.** Rows enter and leave with `AnimatedVisibility(expandVertically(layoutSpring()) + fadeIn)`, reduce motion fades only; the preview samples `frames` at most every 500 ms into an `ImageBitmap` scaled to 150 dp wide; Take back on a background row also ends the session.
- [ ] **Step 4: Run** the same tests, then `-Pscreenshots --tests '*Screenshot*'` and compare wide renders of the other screens (unchanged).
- [ ] **Step 5: Commit** `feat(ui): Agents destination for every agent-controlled phone`.

### Task 7: Whole-branch check

- [ ] Full `:composeApp:jvmTest`; expect 0 failures.
- [ ] Hand check (packaged app, `runDistributable`): background session from an agent prompt, notice Allow, Agents preview and actions, Show window, Take back, unplug, notification buttons still on later notices (macOS).
- [ ] Commit any doc updates; open the PR with the spec and mockup links.
