# Bug Report Additions PR 2 (Timeline + What was running) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a Timeline section (every timed event on one strip with a filterable list) and a What was running section (focused app, task, notifications, and decoded view trees from `visible_windows.zip`).

**Architecture:** Parsers in `bugreport/sections/` read sources other sections already parse (`ReportLog` for the event log, `readCrashes`, `readMemory`, `readBattery`) plus `dumpsys dropbox`; the timeline is built from those, not by rescanning the main text. A new decoder in `bugreport/ViewHierarchy.kt` reads Android's `ViewHierarchyEncoder` binary format. Screens in `ui/bugreport/sections/`, wired like PR 1's sections.

**Tech Stack:** Kotlin, Compose Desktop (Material 3, `Canvas` for the strip), kotlinx.coroutines, kotlin.test scene tests.

**Spec:** `docs/superpowers/specs/2026-12-01-bugreport-additions-design.md` (sections Sidebar, Timeline, What was running, Adaptive and motion, Testing). Mockup: https://claude.ai/artifact/Q3L6dzELYzhHGMRuwt2dzE (Timeline and What was running pages).

## Global Constraints

- Branch `pr/additions-2-timeline-running` from `feat/bugreport-additions` (at c0484b4 or later); PR targets `feat/bugreport-additions`.
- Repo `CLAUDE.md` applies: narrow scene tests at 360, 520, 700, 1000 dp; `layoutSpring()` for size/position; `LocalReduceMotion` passed explicitly in tests; spring sizes `coerceAtLeast(0)`; window-sized content follows drags in the same frame; no `Cursor.MOVE_CURSOR` (use `PointerIcon.Hand`).
- `ReportSection` entries stay in group order (test enforces it). New: `Timeline("Timeline", ReportGroup.Report)` after Health; `Running("What was running", ReportGroup.Device)` first in Device.
- Timeline lane colors come from the theme; parsed sections hide nothing (no private addresses appear in these two sections).
- Never commit the sample reports or files cut from `visible_windows.zip`; decoder fixtures are built in tests by a small test-side encoder.
- Sample reports for probes: `~/Downloads/Scrcpy Vwr/Bug reports/bugreport-X6P_S-SP1A.210812.016-2026-12-01-04-06-31.zip` (NUU, Android 12) and `~/Downloads/Scrcpy Vwr/Bug reports/dumpstate-2026-11-30-17-28-24.zip` (Galaxy A15, Android 16).
- Gradle: `ANDROID_HOME=$HOME/Library/Android/sdk`; for real-report probes run `./gradlew :composeApp:jvmTest -PrealReport="<zip>" --tests '*RealReportProbeTest*'` without extra `-D` flags. One subagent at a time.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. A report whose event log is empty or missing (older or trimmed reports): Timeline still shows crashes, kills, battery and the report time; never a blank strip with no explanation.
2. `am_kill` and its matching `am_proc_died` for the same process within 2 s appear as one event, not two.
3. Events dated before the log starts (boot-time tombstones in dropbox) don't stretch the strip to hours of empty space; they go in the note under the strip.
4. A `visible_windows.zip` entry that is empty (ImageWallpaper is 0 bytes) or truncated decodes to a "Couldn't read this window" row, never a crash of the section.
5. Range drag on the strip while the window is narrow (360 dp): the selection still maps to the right times and the list filters; dragging never scrolls the page.

---

### Task 1: Timeline parser

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/bugreport/sections/Timeline.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/bugreport/sections/TimelineTest.kt`

**Interfaces:**
- Consumes: `ReportLog` (`size`, `buffer(i)`, `tag(i)`, `timeMillis(i)`, `entry(i)` for the message, `takenAtMillis`), `CrashEvent` list, `MemoryData.kills: List<MemoryKill(atMillis, process, freedKb)>`, `BatteryData.history: List<BatteryLevelPoint(atMillis, level, charging)>`, `BugReportFile.dumpsys("dropbox")`, `BugReportFile.header.takenAt`.
- Produces:
  ```kotlin
  enum class TimelineLane(val label: String) { Screen("Screen"), AppsEnded("App processes ended"), Crashes("Crashes & ANRs"), Warnings("System warnings"), Battery("Battery"), Report("Report") }
  data class TimelineEvent(val atMillis: Long, val lane: TimelineLane, val title: String, val detail: String, val hot: Boolean = false, val crash: CrashEvent? = null)
  data class TimelineData(val events: List<TimelineEvent>, val startMillis: Long, val endMillis: Long, val before: List<TimelineEvent>)
  fun buildTimeline(log: ReportLog?, crashes: List<CrashEvent>, kills: List<MemoryKill>, battery: List<BatteryLevelPoint>, dropbox: List<DropboxEntry>, takenAtMillis: Long?, zone: ZoneId): TimelineData
  data class DropboxEntry(val atMillis: Long, val tag: String, val detail: String)
  fun readDropbox(file: BugReportFile, zone: ZoneId): List<DropboxEntry>
  ```
  `ReportViewModel` (Task 2) calls these; `readDropbox` is reused by PR 5's crash sources.

- [ ] **Step 1: Write the failing tests** with small in-test inputs (build a `ReportLog` from a fixture report whose EVENT LOG holds the lines below, as `ReportLogTest` does):
  ```
  11-30 18:47:55.772  1000  1202 10623 I am_kill : [0,448,com.life360.android.safetymapd:service,985,empty for 4402s]
  11-30 18:47:55.900  1000  1202 10624 I am_proc_died: [0,448,com.life360.android.safetymapd:service,985,19]
  12-01 03:53:45.546  1000  1202  4154 I am_proc_died: [0,3099,com.gabb.services,250,8]
  12-01 03:42:01.000  1000  1202  4154 I screen_toggled: 1
  12-01 03:49:47.000  1000  1202  4154 I screen_toggled: 0
  ```
  dropbox lines `2026-11-30 06:46:35 SYSTEM_TOMBSTONE_PROTO (compressed data, 96554 bytes)`, `2026-12-01 03:06:33 system_server_wtf (text, 945 bytes)`, `2026-12-01 03:33:18 system_app_strictmode (text, 120 bytes)`, report taken `2026-12-01 04:06:31`.
  ```kotlin
  @Test fun killAndDeathMergeIntoOneEvent()     // one AppsEnded event at 18:47:55 titled "com.life360.android.safetymapd:service", detail "Cached app trimmed (empty for 4402s)"
  @Test fun deathWithoutKillKeepsItsReason()    // 03:53:45 com.gabb.services, detail "Process ended"
  @Test fun screenToggles()                     // Screen lane: "Screen on" 03:42:01, "Screen off" 03:49:47
  @Test fun warningsSkipStrictMode()            // Warnings lane has system_server_wtf; no strictmode event
  @Test fun eventsBeforeLogStartGoToBefore()     // the 11-30 06:46 tombstone is in `before`, not `events`; startMillis == first log event (18:47:55)
  @Test fun reportTimeIsLastEvent()             // Report lane "Report taken" at 04:06:31; endMillis == that
  @Test fun crashesAreHotAndCarryTheirEvent()   // a CrashEvent at 03:10 → Crashes lane, hot = true, crash != null
  @Test fun noLogStillHasCrashesAndReport()     // log = null: events from crashes, kills, battery, report; startMillis = earliest of them
  @Test fun batteryKeepsOnlyLevelChanges()      // history 74,74,73,73,72 → 3 Battery events
  @Test fun dropboxParsesTimesAndTags()         // readDropbox on a fixture with the 3 lines above
  ```
- [ ] **Step 2: Run to see them fail.** `--tests '*TimelineTest*'` → FAIL (unresolved).
- [ ] **Step 3: Implement.** Event-log tags read: `am_kill`, `am_proc_died`, `am_crash`, `am_anr`, `am_low_memory`, `screen_toggled`, `boot_progress_start` (only `buffer(i) == LogBuffer.Events`). `am_kill` fields `[user,pid,process,adj,reason]`: title = process, detail = `"Cached app trimmed (<reason>)"` when reason starts with `empty`, else `"Killed (<reason>)"`. `am_proc_died` within 2000 ms after an `am_kill` of the same pid is dropped; otherwise detail "Process ended". `am_crash` / `am_anr` events are skipped when a `CrashEvent` for the same package exists within 5 s (crashes already cover them). `boot_progress_start` → Report lane "Phone started". Memory kills → AppsEnded, detail `"Low memory kill"` + `" · freed N MB"` when known. Dropbox: tags ending `_wtf`, `watchdog`, `SYSTEM_TOMBSTONE*`, `SYSTEM_LAST_KMSG`, `SYSTEM_BOOT` → Warnings (tombstones/boot hot = false), title = tag, detail = the parenthesised part. `startMillis` = first event in the log window (earliest log entry, or earliest event when there is no log); events earlier than that go to `before`. `zone` = the zone `ReportLog` uses (reuse its helper; don't invent a second one).
- [ ] **Step 4: Run** the tests. PASS.
- [ ] **Step 5: Commit** `feat(bugreport): build the report timeline`.

---

### Task 2: Timeline section

**Files:**
- Modify: `bugreport/BugReportWindows.kt` (`Timeline` entry), `ui/bugreport/ReportSidebar.kt` (icon `Icons.Outlined.Timeline`), `ui/bugreport/ReportViewModel.kt` (`parse(Timeline)`: `buildTimeline(log(), crashes, memory kills, battery history, readDropbox, …)` — reuse the section states/caches already built for Memory and Battery rather than reparsing), `bugreport/ReportSearch.kt` (Timeline counts events whose title or detail contains the query), `ui/bugreport/ReportWindow.kt`
- Create: `ui/bugreport/sections/TimelineScreen.kt`, `ui/bugreport/sections/TimelineStrip.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/bugreport/TimelineSceneTest.kt`; add to `ui/NarrowWidthsTest.kt`

**Interfaces:**
- Consumes: Task 1 types.
- Produces: `@Composable fun TimelineScreen(data: TimelineData?, search: String, onOpenCrash: (CrashEvent) -> Unit, modifier: Modifier = Modifier)`; tags `TimelineStripTag = "timelineStrip"`, `TimelineListTag = "timelineList"`.

Layout (mockup): header "Timeline" + sub `"<start> to <end> · everything with a time, on one strip. Drag across the strip to zoom the list."`; the strip (`Canvas`, lane labels at start, hour ticks, one dot per event, hot dots in error color, selected range as a translucent primary rect); lane chips with counts (toggle lanes, check grows in with `layoutSpring()`); the list newest first with `"N of M events"` header and "Clear range" when a range is set; the `before` note under the strip: `"Before the log starts: <count> <tag> at <time>"` grouped by tag. Lane label column collapses to lane color dots under 520 dp (window width) so the plot keeps ≥ 200 dp.

- [ ] **Step 1: Write the failing scene tests:**
  ```kotlin
  @Test fun stripAndListAt360To1000()            // each width: strip node inside window, list shows newest event first, no text under 40 px
  @Test fun laneChipHidesItsEvents()             // tap "Screen" chip → no "Screen on" rows; tap again → back
  @Test fun dragSelectsRangeAndFiltersList()     // drag across the middle third of the strip → header "k of M events", Clear range shown; rows outside the range gone
  @Test fun dragAt360MapsToTimes()               // same at 360 dp, selected events are those inside the dragged x-range
  @Test fun hoverDotHighlightsRow()              // hover over a dot → its row has the highlight semantics state
  @Test fun crashRowOpensCrashes()               // click a hot row → onOpenCrash with that CrashEvent
  @Test fun beforeNoteShown()                    // TimelineData with `before` → "Before the log starts: 1 SYSTEM_TOMBSTONE_PROTO at Nov 30 06:46"
  @Test fun emptyTimelineExplains()              // TimelineData(events = [Report taken], …) → "Only the report time is known…" message, no empty strip
  ```
- [ ] **Step 2: Run to see them fail.**
- [ ] **Step 3: Implement.** Rows fade in/out on filter (short tween), list placement springs off while `resizing(width)`. Strip redraws on window drag in the same frame (it is sized by the window; no `animateContentSize`). Pointer: drag on the strip consumes horizontal drags only; hover uses `PointerIcon.Hand` over dots. Reduce motion: no row fades.
- [ ] **Step 4: Run** new tests + `--tests '*NarrowWidthsTest*' --tests '*ReportWindow*' --tests '*ReportSearch*' --tests '*ReportViewModel*' --tests '*ReportSidebar*'`. PASS.
- [ ] **Step 5: Commit** `feat(bugreport): Timeline section`.

---

### Task 3: View hierarchy decoder

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/bugreport/ViewHierarchy.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/bugreport/ViewHierarchyTest.kt` (with a test-side `encode(…)` helper that writes the same format)
- Modify: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/bugreport/RealReportProbeTest.kt` (decode every `visible_windows.zip` window of the real report)

**Interfaces:**
- Produces:
  ```kotlin
  data class ViewNode(val className: String, val id: String?, val width: Int?, val height: Int?, val visibility: String?, val properties: Map<String, String>, val children: List<ViewNode>)
  data class WindowDump(val name: String, val root: ViewNode?, val error: String?)   // name = entry name inside visible_windows.zip
  fun decodeViewHierarchy(bytes: ByteArray): ViewNode            // throws IllegalArgumentException("…") on malformed input
  fun readVisibleWindows(file: BugReportFile): List<WindowDump>  // names only + lazy decode is Task 4's job; this decodes all (they are ≤ 300 KB each)
  ```

Format (AOSP `android.view.ViewHierarchyEncoder`, big-endian): a stream of tagged values. Tags: `Z` boolean (1 byte), `B` byte, `S` short (2), `I` int (4), `J` long (8), `F` float (4), `D` double (8), `R` string (2-byte length + UTF-8), `M` start of map, `0x00` end of map. Inside a map, entries are `S <property id>` followed by a tagged value. Property names are not inline: the stream ends with a table of `S <id> R <name>` pairs (e.g. `meta:__name__`, `meta:__hash__`, `layout:bottom`, `drawing:rotationX`, `misc:activated`, `focus:focusable`), terminated by `S 0x0000`. The sample files begin with top-level `S id` + value pairs before the first `M`. Children are nested maps; confirm how the encoder links them (e.g. `meta:__child__N` keys) against the sample files before relying on it.
Derive: `className` from `meta:__name__`; `id` from the id property (e.g. `id:` or `layout:id`, "NO_IDS" → null); width/height from `layout:width`/`layout:height` or `layout:right-left`, `layout:bottom-top`; visibility from `misc:visibility` mapped 0/4/8 → visible/invisible/gone. Everything else goes into `properties` as text.

- [ ] **Step 0: Study the format.** Unzip `visible_windows.zip` from both sample reports into a temp dir outside the repo and inspect a small window (A15 `184eb6f RecentsTransitionOverlay`, 5 KB) with `xxd`. Note the child-link rule and any tags not listed above in the report.
- [ ] **Step 1: Write the failing tests** using the test encoder:
  ```kotlin
  @Test fun decodesNestedViews()        // root FrameLayout 720x1560 with 2 children (TextView id "title", ImageView gone) → tree matches
  @Test fun propertyTableNamesKeys()    // properties map uses names from the trailing table, not numbers
  @Test fun unknownIdsStayNumbered()    // an id missing from the table → key "#<n>"
  @Test fun truncatedInputThrows()      // cut the bytes in half → IllegalArgumentException
  @Test fun emptyEntryIsAnError()       // readVisibleWindows with a 0-byte entry → WindowDump(root = null, error = "Empty window dump")
  ```
  Real-report probe: every window of both sample reports decodes; each non-empty one has a non-blank root `className`.
- [ ] **Step 2: Run to see them fail.**
- [ ] **Step 3: Implement** a single-pass reader over a `ByteBuffer`; resolve names after reading the table (read the whole buffer first, it is small). Cap depth at 200 and node count at 50,000 (throw beyond).
- [ ] **Step 4: Run** unit tests and the probe on both reports. PASS.
- [ ] **Step 5: Commit** `feat(bugreport): decode visible window view trees`.

---

### Task 4: What was running section

**Files:**
- Create: `bugreport/sections/Running.kt`, `ui/bugreport/sections/RunningScreen.kt`
- Modify: `bugreport/BugReportWindows.kt` (`Running` entry), `ui/bugreport/ReportSidebar.kt` (icon `Icons.Outlined.Monitor` or nearest), `ui/bugreport/ReportViewModel.kt`, `bugreport/ReportSearch.kt` (counts matches in facts and window names), `ui/bugreport/ReportWindow.kt`
- Test: `bugreport/sections/RunningTest.kt`, `ui/bugreport/RunningSceneTest.kt`; add to `ui/NarrowWidthsTest.kt`

**Interfaces:**
- Consumes: Task 3 `WindowDump`, `ViewNode`, `readVisibleWindows`.
- Produces:
  ```kotlin
  data class RunningData(val focusedPackage: String?, val activity: String?, val taskId: Int?, val resumed: Boolean, val notifications: Int?, val windows: List<WindowDump>)
  fun readRunning(file: BugReportFile): RunningData?   // null only when none of the sources exist
  @Composable fun RunningScreen(data: RunningData?, modifier: Modifier = Modifier)
  ```

- [ ] **Step 1: Write the failing parser tests** with fixture lines from the NUU report:
  - `dumpsys activity`: `    mResumedActivity: ActivityRecord{721ea7c u0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher t9}` → package `com.gabb.launcherphone`, activity `app.lawnchair.LawnchairLauncher`, task 9, resumed.
  - Android 10+ form `topResumedActivity=ActivityRecord{… u0 pkg/.Main t12}` also parses (`.Main` expands to `pkg.Main`).
  - `dumpsys window`: `  mCurrentFocus=Window{d7780d0 u0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher}` used when no activity line exists.
  - `dumpsys notification`: count of lines containing `NotificationRecord(` → 0 in the fixture.
- [ ] **Step 2: Write the failing scene tests:**
  ```kotlin
  @Test fun factsAt360To1000()                 // "Focused app" com.gabb.launcherphone, "Activity", "Task" #9 · resumed, "Notifications posted" 0; no squeeze
  @Test fun windowExpandsToItsTree()           // click "LawnchairLauncher" → child rows shown (class names), id shown in primary color
  @Test fun nestedExpandCollapse()             // expand a child, collapse the window → child rows gone; height animates (strictly between, then settled) with motion on
  @Test fun failedWindowShowsMessage()         // WindowDump(error = "Empty window dump") → row text "Couldn't read this window (Empty window dump)"
  @Test fun propertiesOnRowExpand()            // expanding a node shows its other properties as key: value lines
  ```
- [ ] **Step 3: Run to see them fail.**
- [ ] **Step 4: Implement.** Windows list: one card per window (name = text after the first space in the entry name, size in KB). Tree: lazy rows indented 14 dp per depth, chevron rotates on expand (`layoutSpring()`), row shows class simple name, `id` in primary, `W×H`, and `gone`/`invisible` as a muted pill. Decode happens in `readRunning` (off the UI thread via `vm.section`). Under 520 dp the size column hides; rows scroll horizontally inside the tree card for deep trees (no page-wide scroll).
- [ ] **Step 5: Run** new tests + NarrowWidthsTest + report window/search/view model/sidebar tests. PASS.
- [ ] **Step 6: Commit** `feat(bugreport): What was running section`.

---

### Task 5: Full check, hand check, PR

- [ ] **Step 1:** `ANDROID_HOME=… ./gradlew :composeApp:jvmTest --tests 'com.programmersbox.scrcpyviewer.bugreport.*' --tests 'com.programmersbox.scrcpyviewer.ui.bugreport.*' --tests '*NarrowWidthsTest*'` → pass; real-report probe on both sample reports → pass (check the XML shows the probe ran, not skipped).
- [ ] **Step 2:** Push the branch, launch `./gradlew :composeApp:run`, hand the user:
  1. NUU report › Timeline: ~39 app exits between 18:43 and 04:06, 3 screen toggles near 03:42–03:49, 3 WTFs, the before-the-log note about 32 tombstones at 06:46. Drag a range; the list filters.
  2. A15 report › Timeline: events show; lanes with no events hide their chip.
  3. What was running (both): focused app and task; expand the launcher window and a few levels; the wallpaper window says it couldn't be read.
  4. Drag the window to 360: strip labels become dots, drag still selects, tree rows scroll sideways.
- [ ] **Step 3:** After the user's OK: `gh pr create --base feat/bugreport-additions`, watch CI, `gh pr merge <n> --merge` when green.
