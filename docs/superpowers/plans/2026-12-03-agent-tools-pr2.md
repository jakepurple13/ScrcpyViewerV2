# Agent tools PR 2: read tools Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give agents read-only phone tools (logcat, bug reports, screen layout, apps, device state, quick actions) behind their own switches on a new Settings › AI › Phone tab.

**Architecture:** `AgentToolsImpl` gains a `PhoneDeps` bundle (adb shell through a small `AgentAdb` interface, attached devices, bug report jobs, the action store, mirror logcat buffers). Each tool group lives in its own file under `agent/tools/` as an extension on the existing `Registrar`. The Phone tab appears on its own once `AgentGroup`s point at `AgentTab.Phone` (`shownAgentTabs` is data-driven). None of these tools change the phone, so none meet the gate or need the mirror window.

**Tech Stack:** Kotlin, Compose Multiplatform Desktop, Kotlin MCP SDK, kotlinx.serialization, JDK DOM parser (`javax.xml.parsers`), ImageComposeScene tests.

**Spec:** `docs/superpowers/specs/2026-12-03-more-agent-tools-design.md` (sections 4.1, 4.2 `ui_tree`, 4.3 list/info, 4.5 `device_state`, 4.6 `list_actions`, 5 Phone tab, 7, 8 PR 2, 9, 10).

**Branch:** `agent-tools-pr2`, stacked on PR 1 (`worktree-more-mcp`, #135). Base: `391b3d96`.

## Global Constraints

- Every tool takes `serial`. Left out: the only device with a mirror window open, else the only attached device in state `Device`; otherwise refuse with the attached serials listed (spec 4).
- Every tool is refused when its switch is off, naming the switch: `"<title>" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on.` (existing `switchOff`).
- Every tool lands in the activity list with a short summary, never content (e.g. `serial · 200 lines`).
- Every tool description ends with the switch that governs it: `Switch: <title> (Settings › AI › <tab>).` This applies to the existing network tools too (moved here from PR 1).
- Tool calls run on the tool dispatcher (`Dispatchers.IO`), never the UI thread.
- Caps are fixed, each with a note saying what was cut (spec 7).
- Defaults: every new switch on (`default = true`). All new switches are `SwitchKind.Reads` (spec tables 4.1–4.6; logcat tagged Reads per user, description says logcat can hold tokens).
- No new tool needs the mirror window or the gate.
- UI rules from repo `CLAUDE.md`: `layoutSpring()`, `LocalReduceMotion`, narrow tests at 360/520/700/1000, `NarrowWidthsTest` entry, motion passed explicitly in tests.
- Gradle, one at a time: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :composeApp:jvmTest --tests '<pattern>'`
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Switches and groups (exact values)

| AgentGroup | title | icon (`Icons.Outlined.*`) |
|---|---|---|
| `Logs` | "Logs and bug reports" | `Article` |
| `Screen` | "Screen" | `Smartphone` |
| `Apps` | "Apps" | `Apps` |
| `Device` | "Device" | `Info` |
| `QuickActions` | "Quick actions" | `Bolt` |

Declare groups in this order (Phone tab shows them in enum order; `Files` arrives in PR 3 between Apps and Device).

| AgentSwitch | id | title | description | group |
|---|---|---|---|---|
| `LogcatRead` | `logcat_read` | "Read logcat" | "Search the phone's log and wait for a line. Logs can hold tokens." | Logs |
| `BugReports` | `bug_reports` | "Bug reports" | "Take a bug report and read its summary" | Logs |
| `ScreenLayout` | `ui_tree` | "Screen layout" | "Read the text, buttons and layout on screen" | Screen |
| `AppsList` | `apps_list` | "List apps" | "See installed apps, versions and permissions" | Apps |
| `DeviceState` | `device_state` | "Read device state" | "Battery, network, language, display and animation settings" | Device |
| `ActionsList` | `actions_list` | "See your quick actions" | "List the quick actions you've made" | QuickActions |

## Review Focus

1. Several phones attached, none mirrored, `serial` left out → refusal listing every attached serial, not a crash or a random pick. (Task 1 test `serialLeftOutWithTwoPhonesListsThem`.)
2. A `filter` with a bad term (`level:loud`) → `Reply.Error` carrying `LogcatQuery.error`, never a silently empty list. (Task 2 test `badFilterIsAnError`.)
3. `uiautomator dump` fails (secure window, "could not get idle state") → error that says so and suggests retrying, not a parse exception. (Task 4 test `dumpFailureIsExplained`.)
4. `bugreport_summary` given a path outside the bug report folder, or not a `.zip` → `BadArgs`; no arbitrary file reads. (Task 3 test `summaryRefusesPathsOutsideTheReportFolder`.)
5. A phone that is `unauthorized` or `offline` → error naming the state, not an adb exception string. (Task 1 test `unauthorizedPhoneIsExplained`.)

---

### Task 1: Groundwork — `PhoneDeps`, `AgentAdb`, `phoneSerial()`, switch names in descriptions, test harness

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/tools/PhoneDeps.kt`
- Modify: `agent/AgentToolsImpl.kt` (Registrar, Call, Reply, `ok`/`result`, schema builders → `internal`; descriptions; `TOOL_NAMES` stays the contract)
- Modify: `agent/AgentServer.kt:~520` (`WAIT_TOOL` → `WAIT_TOOLS: Set<String>`)
- Modify: `di/AppModule.kt:420-421`
- Create test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/AgentHarness.kt`, `agent/tools/FakeAgentAdb.kt`, `agent/tools/PhoneSerialTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  interface AgentAdb {
      suspend fun shell(serial: String, cmd: String): String
      fun stream(serial: String, cmd: String): Flow<String>
  }
  class AdbAgentAdb(private val client: AdbClient) : AgentAdb   // shell → client.shell, stream → client.shellStream

  class PhoneDeps(
      val adb: AgentAdb,
      val devices: () -> List<Device>,
      val bugReports: BugReportJobs?,
      val bugReportDir: () -> Path,
      val cacheDir: () -> Path,
      val actions: () -> List<CustomAction>,
      val logcat: LogcatBuffers,
  ) { companion object { val None: PhoneDeps } }   // None: adb throws "Phone tools aren't available", devices = empty, others empty

  fun interface LogcatBuffers { fun lines(serial: String): List<LogcatItem.Line>? }  // null = no mirror logcat with lines
  ```
  `AgentToolsImpl(..., phone: PhoneDeps = PhoneDeps.None)` as the last ctor param.
  In `Call`: `fun phoneSerial(): String` — validates like `serial()`, defaults per Global Constraints, sets `device`; throws `BadArgs` for a phone not in state `Device`: `"<serial> is <unauthorized|offline>. Ask the user to unlock it and allow USB debugging."`
  `AgentServer.WAIT_TOOLS = setOf("wait_for_request", "logcat_wait_for")`.
  Test harness: `class AgentHarness(phone: PhoneDeps = …, settings: AgentSettings = …)` with `suspend fun start(): Int`, `connect(name)`, `Client.call(...)`, `.text/.obj/.ok()/.error()` — lifted from `AgentToolsTest.kt:61-160` so tool-group tests reuse it. `AgentToolsTest` switches to it without changing its assertions.
  `FakeAgentAdb(vararg replies: Pair<String, String>)`: matches a command by `startsWith` key, records `commands: List<String>`, unknown command → throws `IllegalStateException("unexpected adb: $cmd")`; `streams: MutableMap<String, Flow<String>>`.

- [ ] **Step 1: Tests**
  - `serialLeftOutWithTwoPhonesListsThem`: two attached `Device`s, no window → error text contains both serials.
  - `serialLeftOutUsesTheOnlyAttachedPhone`: one attached phone, no window → `phoneSerial()` returns it (drive through a throwaway test tool registered only in the test, or through Task 2's first tool if you prefer to land this with it — keep the test either way).
  - `unauthorizedPhoneIsExplained`: phone in `DeviceState.Unauthorized` → error contains `"is unauthorized"`.
  - `everyToolDescriptionNamesItsSwitch`: for each tool with a switch, its description ends with `Switch: ${s.title} (Settings › AI › ${s.group.tab.title}).`
- [ ] **Step 2: Run, expect FAIL.** `--tests '*PhoneSerialTest' --tests '*AgentToolsTest'`
- [ ] **Step 3: Implement.** Registrar appends the switch line to the description itself (one place, from `switch`), so tool code never writes it. `set_apps`/`set_mode` (switch = null at the Registrar) pass an explicit `describesSwitch = AgentSwitch.CaptureControl` (add that optional param) so their descriptions still name it. Wire `PhoneDeps` in `AppModule` with `AdbAgentAdb(adbClient)`, `{ tracker.devices.value }`, the `BugReportJobs` singleton, its save dir, an app cache dir under the data dir, `{ actionStore.actions.value }`, and `LogcatBuffers { null }` (Task 2 replaces it).
- [ ] **Step 4: Run, expect PASS**, plus `--tests '*AgentEndToEndTest'`.
- [ ] **Step 5: Commit** `feat(agent): phone deps, serial defaulting for phone tools, switch named in every tool description`

### Task 2: Logcat — `logcat_query`, `logcat_wait_for`

**Files:**
- Create: `agent/tools/LogTools.kt`, `agent/tools/LogcatBufferRegistry.kt`
- Modify: `agent/AgentSwitches.kt` (group `Logs`, switch `LogcatRead`), `ui/settings/AgentToolGroups.kt:125` (icon branch), `ui/mirror/QuickActions.kt:~1023` (register the mirror's `LogcatController`), `AgentToolsImpl` (`TOOL_NAMES`, `ACTION_WORDS`, call `logTools()` in `register`)
- Test: `agent/tools/LogToolsTest.kt`

**Interfaces:**
- Consumes: `PhoneDeps`, `phoneSerial()`, `AgentHarness`, `FakeAgentAdb`.
- Produces: `class LogcatBufferRegistry : LogcatBuffers { fun register(serial: String, c: LogcatController); fun unregister(serial: String, c: LogcatController) }` (Koin singleton). `lines()` returns `c.items.filterIsInstance<LogcatItem.Line>()` or null when empty.
  `@Serializable data class LogLineDto(val time: String, val pid: Int, val pkg: String?, val level: String, val tag: String, val message: String)` — `time` is `LogcatLine.timestamp` (`MM-DD HH:MM:SS.mmm`), `level` the `LogLevel.word`.
  `@Serializable data class LogPageDto(val source: String /* "mirror" | "device" */, val lines: List<LogLineDto>, val note: String? = null)`
  `@Serializable data class LogWaitDto(val line: LogLineDto?, val timedOut: Boolean)`

Behavior:
- `logcat_query(serial?, filter?, since?, limit?)`: `limit` default 200, max 1000. Parse `filter` with `LogcatQuery.parse`; `error != null` → `Reply.Error(error)`. Source: `phone.logcat.lines(serial)` when non-null, else `adb.shell(serial, "logcat -d -v threadtime -t <n>")` (n = 5000, or `-T '<since>'` when `since` given) mapped through `parseThreadtime`, packages from `parsePs(adb.shell(serial, "ps -A -o PID,NAME"))` + `packageOf`. `since` keeps lines whose `timestamp` > `since` (string compare). Match each with `LogcatQuery.matches` (build `EntryInfo` as the Logcat tab does). Keep the newest `limit`, newest last. Messages over 2,000 chars are cut with `…`; when lines were dropped by `limit`, `note = "Showing the newest <limit> of <n> matching lines."`. Summary: `"$serial · ${lines.size} lines"`.
- `logcat_wait_for(serial?, filter, timeout_ms?)`: `filter` required; `timeout_ms` default 30,000, max 120,000. Streams `adb.stream(serial, "logcat -v threadtime -T 1")`, returns the first parsed line that matches (package from one `ps` read at start), or `timedOut = true`. Counts against wait slots (`WAIT_TOOLS`).
- Mirror registration: register where the `LogcatController` is created; unregister when that state is disposed (same place the controller's scope ends).

- [ ] **Step 1: Tests** (all through `AgentHarness` + `FakeAgentAdb`):
  - `queryReadsTheDeviceWhenNoMirrorLogcat`: adb `logcat -d` returns 3 threadtime lines, `ps` maps pid → `com.a`; `filter = "package:com.a level:warn"` → only the W/E lines, `source == "device"`, `pkg == "com.a"`.
  - `queryPrefersTheMirrorBuffer`: `LogcatBuffers` returns 2 lines → `source == "mirror"`, no adb command recorded.
  - `badFilterIsAnError`: `filter = "level:loud"` → error result with the parser's message.
  - `limitKeepsTheNewestAndSaysSo`: 5 lines, `limit = 2` → last 2, note `"Showing the newest 2 of 5 matching lines."`.
  - `sinceKeepsOnlyLaterLines`.
  - `waitReturnsTheFirstMatch` / `waitTimesOut` (`timeout_ms = 50`, empty stream that never ends → `timedOut == true`).
  - `logcatOffRefuses`: switch off → `"Read logcat" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on.`
- [ ] **Step 2: Run, expect FAIL.** `--tests '*LogToolsTest'`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run, expect PASS**, plus `*AgentToolsTest`, `*AgentSettingsPersistenceTest`, `*AgentSettingsNarrowTest`.
- [ ] **Step 5: Commit** `feat(agent): logcat_query and logcat_wait_for`

### Task 3: Bug reports — `bugreport_start`, `bugreport_status`, `bugreport_summary`

**Files:**
- Create: `agent/tools/BugReportTools.kt`
- Modify: `bugreport/BugReportJobs.kt:59` (`ReportOrigin.Agent`), wherever finished jobs open a viewer (an `Agent` report never opens a window; it still shows the normal "saved" notice), `AgentSwitches.kt` (`BugReports`), `TOOL_NAMES`, `ACTION_WORDS`
- Test: `agent/tools/BugReportToolsTest.kt`

**Interfaces:**
- Consumes: `PhoneDeps.bugReports`, `bugReportDir`, `cacheDir`, `devices`.
- Produces DTOs: `BugReportStatusDto(val state: String /* none|collecting|copying|opening|failed|done */, val fraction: Float?, val path: String?, val message: String?)`; `BugReportSummaryDto(val path: String, val device: String?, val model: String?, val android: String?, val build: String?, val takenAt: String?, val crashes: List<CrashDto>, val timeline: List<TimelineDto>, val note: String? = null)`; `CrashDto(val type: String, val at: String, val pkg: String, val message: String, val trace: List<String>)`; `TimelineDto(val at: String, val lane: String, val title: String, val detail: String?)`.

Behavior:
- `bugreport_start(serial?)`: `jobs.start(device, ReportOrigin.Agent)`; `StartResult.Refused` → `Reply.Error(message)`. Answer says it takes a few minutes and to poll `bugreport_status`.
- `bugreport_status(serial?)`: the job for `serial` mapped to the DTO; no job → `state = "none"` and `path` = newest `.zip` in `bugReportDir()` (or null).
- `bugreport_summary(path?)`: default newest `.zip` in `bugReportDir()`. A given path must resolve (after `toRealPath`) inside `bugReportDir()` and end in `.zip`, else `BadArgs("Pass a bug report from list in <dir>, or leave path out for the newest.")`. Open with `BugReportFile.open(zip, cacheDir())` on IO; `readProperties` → `readOverview`; `readCrashes(file, year of takenAt or now)`, newest first, at most 20, trace first 15 lines; timeline = `buildTimeline(log = null, crashes, kills = emptyList(), battery = emptyList(), dropbox = readDropbox(file, zone), takenAtMillis, zone).events`, `hot` first then newest, at most 30. If the encoded JSON exceeds 64 KB, drop timeline then crash traces until it fits and set `note`. Summary: `"${zip.fileName} · ${crashes.size} crashes"`.

- [ ] **Step 1: Tests**: start refused when one is running (fake `BugReportJobs` or a real one with a fake `AdbClient` — use whichever `BugReportJobs` tests already do); status maps `Collecting(0.4f)` → `collecting`, `0.4`; status with no job returns newest zip path; `summaryReadsTheNewestReport` against a fixture zip already used by bugreport tests (find one under `jvmTest/resources`); `summaryRefusesPathsOutsideTheReportFolder` (`/etc/passwd`, `../x.zip`, a `.txt` inside the folder); `agentReportOpensNoWindow` at the seam you changed.
- [ ] **Step 2: FAIL.** `--tests '*BugReportToolsTest'`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: PASS**, plus `*BugReport*` (the existing viewer and jobs tests must stay green).
- [ ] **Step 5: Commit** `feat(agent): bug report start, status and summary tools`

### Task 4: Screen layout — `ui_tree`

**Files:**
- Create: `agent/tools/ScreenTools.kt`, `agent/tools/UiTree.kt` (parser + pruning, pure)
- Modify: `AgentSwitches.kt` (`Screen`, `ScreenLayout`), icon branch, `TOOL_NAMES`, `ACTION_WORDS`
- Test: `agent/tools/UiTreeTest.kt` (pure parser), `agent/tools/ScreenToolsTest.kt`; fixture `jvmTest/resources/agent/window_dump.xml` (capture a real one from the attached phone with `adb shell uiautomator dump /data/local/tmp/d.xml` + `adb shell cat`; if no phone is attached, hand-write a small one)

**Interfaces:**
- Produces: `fun parseUiTree(xml: String, text: String? = null, pkg: String? = null, maxNodes: Int = 400): UiTreeDto`
  `@Serializable data class UiNodeDto(val text: String? = null, val desc: String? = null, val id: String? = null, val cls: String, val bounds: List<Int> /* l,t,r,b */, val clickable: Boolean? = null, val checked: Boolean? = null, val enabled: Boolean? = null, val children: List<UiNodeDto>? = null)`
  `@Serializable data class UiTreeDto(val nodes: List<UiNodeDto>, val count: Int, val note: String? = null)`

Behavior:
- Command: `uiautomator dump /data/local/tmp/svwr_ui.xml >/dev/null 2>&1; cat /data/local/tmp/svwr_ui.xml; rm -f /data/local/tmp/svwr_ui.xml`. Output without `<hierarchy` → `Reply.Error("The phone couldn't read the screen layout (a secure screen, or the screen kept animating). Try again in a moment.")`.
- Pruning: a node with no text, no content-desc, no resource-id and not clickable/checkable/scrollable is dropped and its children lifted into its parent. `cls` is the simple name (`android.widget.Button` → `Button`). `id` drops the `<package>:id/` prefix. Flags: `clickable` only when true, `checked` only when checkable, `enabled` only when false. Empty strings become null. Parse with the JDK DOM parser with external entities disabled.
- `text` filter (case-insensitive substring on text or desc) or `pkg` filter → return a flat list of matching nodes without children.
- Over `maxNodes` → keep breadth-first first 400, `note = "Showing 400 of <n> nodes. Pass text to narrow it."`. Summary `"$serial · ${count} nodes"`.

- [ ] **Step 1: Tests**: `wrappersAreDroppedAndChildrenLifted`, `boundsParse` (`[0,63][1080,210]` → `[0,63,1080,210]`), `textFilterReturnsFlatMatches`, `capSaysWhatWasCut`, `dumpFailureIsExplained` (adb returns `ERROR: could not get idle state.`), `xxeIsNotResolved` (a DOCTYPE with an external entity parses without reading it, or is refused).
- [ ] **Step 2: FAIL.** `--tests '*UiTreeTest' --tests '*ScreenToolsTest'`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: PASS.**
- [ ] **Step 5: Commit** `feat(agent): ui_tree reads the screen layout`

### Task 5: Apps, device state, quick actions — `list_apps`, `app_info`, `device_state`, `list_actions`

**Files:**
- Create: `agent/tools/AppTools.kt`, `agent/tools/DeviceTools.kt`, `agent/tools/ActionTools.kt`, `agent/tools/AppInfoParser.kt`, `agent/tools/DeviceStateParser.kt`
- Modify: `AgentSwitches.kt` (`Apps`/`AppsList`, `Device`/`DeviceState`, `QuickActions`/`ActionsList`), icon branches, `TOOL_NAMES`, `ACTION_WORDS`
- Test: `AppToolsTest.kt`, `DeviceToolsTest.kt`, `ActionToolsTest.kt`; fixtures under `jvmTest/resources/agent/` captured from the attached phone where possible (`dumpsys package <pkg>`, the device-state command output)

**Interfaces / behavior:**
- `list_apps(serial?, filter?, third_party_only = true)`: `cmd package list packages [-3]`, strip `package:`, substring `filter` (case-insensitive), sorted, at most 500 with a note. `AppListDto(val packages: List<String>, val note: String? = null)`.
- `app_info(serial?, package)` (`package` required, validated with the existing `PACKAGE` regex): `dumpsys package <pkg>` → `fun parseAppInfo(dump: String, pkg: String): AppInfoDto?` (null → `BadArgs("<pkg> isn't installed on <serial>.")`). `AppInfoDto(val pkg: String, val versionName: String?, val versionCode: Long?, val firstInstall: String?, val lastUpdate: String?, val debuggable: Boolean, val system: Boolean, val permissions: List<PermissionDto>)`, `PermissionDto(val name: String, val granted: Boolean)` — requested permissions, granted from the install and runtime permission sections (`granted=true`).
- `device_state(serial?)`: one shell call joining, with `echo '--- <key>'` separators: `dumpsys battery`, `cmd uimode night`, `settings get system font_scale`, `settings get global window_animation_scale`, `settings get global transition_animation_scale`, `settings get global animator_duration_scale`, `getprop persist.sys.locale`, `getprop ro.product.locale`, `wm size`, `wm density`, `getprop ro.build.version.release`, `getprop ro.build.version.sdk`, `dumpsys connectivity | grep -m1 -E 'Active default network|NetworkAgentInfo'`. `fun parseDeviceState(out: String): DeviceStateDto`. Reuse the battery parser in `info/DeviceInfoParsers.kt`. `DeviceStateDto(val battery: Int?, val charging: Boolean?, val network: String? /* wifi|mobile|ethernet|vpn|none */, val locale: String?, val darkMode: Boolean?, val fontScale: Float?, val animationScales: List<Float?>, val screen: String? /* "1080x2408" */, val density: Int?, val android: String?, val sdk: Int?)`. Unknown values stay null; no field ever fails the call.
- `list_actions()` (no serial): `ActionDto(val id: String, val name: String, val kind: String /* toggle|once */, val command: String?, val on: String?, val off: String?, val read: String?, val variables: List<String>)`. Summary `"${n} actions"`.

- [ ] **Step 1: Tests**: `thirdPartyOnlyByDefault` (adb command recorded is `cmd package list packages -3`), `filterAndCap`; `appInfoParsesVersionInstallAndPermissions` (fixture), `missingAppIsBadArgs`, `appInfoRejectsABadPackageName`; `deviceStateParsesTheFixture`, `unknownValuesStayNull` (empty sections); `listActionsShowsTogglesAndRunOnce`; one switch-off refusal per tool group.
- [ ] **Step 2: FAIL.** `--tests '*AppToolsTest' --tests '*DeviceToolsTest' --tests '*ActionToolsTest'`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: PASS**, plus `*AgentToolsTest`, `*AgentSettingsPersistenceTest`.
- [ ] **Step 5: Commit** `feat(agent): list_apps, app_info, device_state and list_actions`

### Task 6: Phone tab polish, server instructions, narrow and screenshot coverage

**Files:**
- Modify: `ui/settings/AgentTabs.kt` (Overview "Tools on" tile jumps to Phone, the first tab with groups; Phone tab shows the tag legend above its groups per spec 5: Reads, Private data, Asks first / Changes the phone, as small `KindTag`s with one line each), `agent/AgentServer.kt` `INSTRUCTIONS`, `resources/ai-skill/SKILL.md` (one short "Phone tools" paragraph: use these instead of adb while Scrcpy Vwr is connected)
- Test: `ui/settings/AgentSettingsNarrowTest.kt` (Phone tab at 360/520/700/1000: four tabs fit, only the selected label shows under 520, first Phone group open, no text squeezed under 40 px), `ui/NarrowWidthsTest.kt` (`openAgentTab("Phone", …)` entry), `AgentAccessSettingsTest` (Phone group switch flips its switches; count text "All 2 on" for Logs), settings screenshot test renders the Phone tab

**Behavior:**
- `INSTRUCTIONS`: list the Phone tools by group in one line each; keep "Use these tools rather than adb…"; say no Phone tool changes the phone yet.
- Legend copy: "Reads — only looks." / "Private data — can show private things." / "Asks first — changes the phone, after you allow it." (the third reads "Changes the phone — …" under Allow, crossfading like the tool-row tag).

- [ ] **Step 1: Tests** as listed.
- [ ] **Step 2: FAIL.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: PASS**, plus `-Pscreenshots --tests '*Settings*Screenshot*'`; wide renders of the other tabs unchanged.
- [ ] **Step 5: Commit** `feat(settings): Phone tab with its tool groups and tag legend`

### Task 7: Whole-branch check and PR

- [ ] Full `:composeApp:jvmTest` green.
- [ ] Dev run for the hand check: `./gradlew :composeApp:run -PdevLabel="Agent tools PR 2: read tools"`; installed app must not hold port 47321.
- [ ] PR against `worktree-more-mcp` while #135 is open, retargeted to `main` once #135 merges. Merge on green CI.
