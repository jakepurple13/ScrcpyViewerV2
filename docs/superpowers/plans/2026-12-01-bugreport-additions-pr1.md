# Bug Report Additions PR 1 (All services + Report health) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add sidebar groups, a Report health section with a toolbar chip, and an All services section that lists every dumpsys output, report section and zip file and shows its text.

**Architecture:** Same as the viewer: parsers in `bugreport/sections/` run the first time their section opens (`ReportViewModel.parse`), screens in `ui/bugreport/sections/`. All services reuses `RawTextState` / `RawTextContent` from the raw text window for its text pane: one state over the main text per window (moved with `goTo`), and a small state per zip file entry.

**Tech Stack:** Kotlin, Compose Desktop (Material 3), kotlinx.coroutines, kotlin.test with `ImageComposeScene` scene tests.

**Spec:** `docs/superpowers/specs/2026-12-01-bugreport-additions-design.md` (sections "Sidebar", "Report health", "All services", "Adaptive and motion", "Testing").

## Global Constraints

- Work on branch `pr/additions-1-services-health` cut from `feat/bugreport-additions`; the PR targets `feat/bugreport-additions`, not `main`.
- Repo `CLAUDE.md` applies: narrow scene tests at 360, 520, 700, 1000 dp; `layoutSpring()` for size/position changes; `LocalReduceMotion` passed explicitly in tests; spring sizes `coerceAtLeast(0)`; no `Cursor.MOVE_CURSOR`.
- Task-screen list/detail uses `AdaptiveListDetail` (two panes from 840 dp, `TwoPaneMinWindowWidth`), list first and push below that. (The spec says 700; 840 is the app-wide rule, so use it. Builder's call recorded here.)
- Raw text is shown exactly as written: no masking in All services (spec, user pick A).
- Never commit either sample report. Fixtures are short trimmed text in `composeApp/src/jvmTest/resources/bugreport/`.
- Gradle under load: `-Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx4g`. One subagent at a time.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. A report with no `dumpstate_log.txt` (older or imported reports): Report health shows only what the main text and zip tell it, never "Not in this report" for the whole section; the toolbar chip hides when the count is 0.
2. A service dumped at two priorities (`activity` in CRITICAL and NORMAL): All services lists both, each opening its own block, labelled by priority.
3. Selecting entries quickly in All services: the text pane ends on the last one picked; earlier zip-file extractions never overwrite it.
4. A zip entry that is huge or binary (`visible_windows.zip`, `.pb`, `FS/proc/config.gz`): All services shows a "Binary file, N KB" message with Show in Finder instead of garbled text.
5. Search typed in the window's search field while All services shows: the list filters by the same text (no second index scan of the main text).

---

### Task 1: Report health parser

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/bugreport/sections/ReportHealth.kt`
- Create: `composeApp/src/jvmTest/resources/bugreport/dumpstate-log-sample.txt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/bugreport/sections/ReportHealthTest.kt`

**Interfaces:**
- Consumes: `BugReportFile.entryText(name)`, `BugReportFile.items`.
- Produces:
  ```kotlin
  enum class HealthLevel { Failed, Partial, Info }
  data class HealthItem(val level: HealthLevel, val title: String, val detail: String)
  data class ReportHealth(val items: List<HealthItem>, val slowest: Pair<String, Double>?) {
      val problems: Int get() = items.count { it.level != HealthLevel.Info }
  }
  fun readReportHealth(file: BugReportFile): ReportHealth   // never null
  internal fun parseDumpstateLog(text: String, hasBoardDump: Boolean): ReportHealth
  ```

- [ ] **Step 1: Write the fixture** `dumpstate-log-sample.txt` with exactly these lines (from the NUU and A15 reports):
  ```
  *** command 'perfetto --save-for-bugreport' failed: exit code 1
  logcat: Logcat read failure: No such file or directory
  *** command 'logcat -L -b all -v threadtime -v printable -v uid -d *:v' failed: exit code 1
  Failed to open oom_score_adj file: /proc/14926/oom_score_adj
  *** command '/system/xbin/su root librank' timed out after 10.006s (killing pid 15236)
  Error dumping service info status_t: FAILED_TRANSACTION android.os.UpdateEngineService
  Error dumping service info status_t: FAILED_TRANSACTION android.os.UpdateEngineStableService
  execvp on command 'iotop -n 1 -m 100' failed (error: No such file or directory)
  *** command 'iotop -n 1 -m 100' failed: exit code 1
  Warning: Skipping "android.hardware.gatekeeper@1.0::IGatekeeper/default": cannot be fetched from service manager (null)
  Warning: Skipping "android.hardware.radio@1.0::ISap/slot1": cannot be fetched from service manager (null)
  Duration of 'Wait for DUMP TRACES': 7.48s
  Duration of 'SYSTEM LOG': 1.14s
  ```

- [ ] **Step 2: Write the failing tests** in `ReportHealthTest`:
  ```kotlin
  @Test fun failedCommandsBecomePlainTitles() {
      val h = parseDumpstateLog(bugReportFixture("dumpstate-log-sample.txt"), hasBoardDump = false)
      val titles = h.items.map { it.title }
      assertEquals(HealthLevel.Failed, h.items.first { it.title == "Perfetto trace not saved" }.level)
      assertTrue("Previous boot's log missing" in titles)
      assertTrue("Disk activity (iotop) missing" in titles)
      assertEquals(HealthLevel.Partial, h.items.first { it.title == "Per-library memory (librank) cut off" }.level)
      assertEquals("2 services did not answer", h.items.single { it.title.endsWith("did not answer") }.title)
      assertTrue(h.items.single { it.title.endsWith("did not answer") }.detail.contains("UpdateEngineStableService"))
      assertEquals(HealthLevel.Partial, h.items.first { it.title == "No vendor board dump" }.level)
      assertEquals(HealthLevel.Info, h.items.first { it.title == "2 hardware services skipped" }.level)
  }
  @Test fun noiseLinesAreIgnored() =
      assertTrue(parseDumpstateLog(bugReportFixture("dumpstate-log-sample.txt"), true).items.none { "oom_score_adj" in it.detail })
  @Test fun problemCountSkipsInfo() =
      assertEquals(5, parseDumpstateLog(bugReportFixture("dumpstate-log-sample.txt"), hasBoardDump = true).problems)
      // perfetto, logcat -L, iotop, librank, services = 5; board present; HAL skips are Info
  @Test fun slowestStep() =
      assertEquals("Wait for DUMP TRACES" to 7.48, parseDumpstateLog(bugReportFixture("dumpstate-log-sample.txt"), true).slowest)
  @Test fun unknownCommandKeepsItsCommandLine() {
      val h = parseDumpstateLog("*** command 'dumpsys foo' timed out after 5.0s (killing pid 1)", true)
      assertEquals(HealthItem(HealthLevel.Partial, "dumpsys foo timed out", "Timed out after 5.0s."), h.items.single())
  }
  @Test fun reportWithoutLogUsesZipOnly() {
      // writeFixtureZip with main_entry.txt + a minimal main text, no dumpstate_log.txt, no dumpstate_board.txt
      val h = readReportHealth(openFixture(/* … */))
      assertEquals(listOf("No vendor board dump"), h.items.map { it.title })
  }
  ```
  Use the existing `BugReportFileTestSupport.kt` helpers to open a fixture zip.

- [ ] **Step 3: Run to see them fail**
  Run: `./gradlew :composeApp:jvmTest --tests '*ReportHealthTest*'`
  Expected: FAIL, unresolved `parseDumpstateLog`.

- [ ] **Step 4: Implement `ReportHealth.kt`.** Line rules:
  - `*** command '<cmd>' failed…` → Failed; `*** command '<cmd>' timed out after <s>` → Partial, detail `Timed out after <s>.`; failed detail is the rest of the line after `failed`, e.g. `Exit code 1.`
  - Title table keyed by a substring of `<cmd>`: `perfetto` → "Perfetto trace not saved", `logcat -L` → "Previous boot's log missing", `librank` → "Per-library memory (librank) cut off", `iotop` → "Disk activity (iotop) missing". Otherwise `"<cmd> failed"` / `"<cmd> timed out"`.
  - One item per title (a command that both `execvp`-fails and `*** command`-fails is one item).
  - All `Error dumping service info … <name>` → one Partial item `"N services did not answer"` (singular "1 service did not answer"), detail = short names (after the last `.`) joined by ", " plus ": FAILED_TRANSACTION."
  - All `Warning: Skipping "<hal>"` → one Info item `"N hardware services skipped"`.
  - `hasBoardDump == false` → Partial "No vendor board dump", detail "dumpstate_board.txt is not in this zip."
  - `Duration of '<step>': <s>s` → keep the largest as `slowest`.
  - `readReportHealth` reads `file.entryText("dumpstate_log.txt") ?: ""`, `hasBoardDump = file.items.any { it.name == "dumpstate_board.txt" }`.

- [ ] **Step 5: Run the tests** (same command). Expected: PASS.

- [ ] **Step 6: Commit** `feat(bugreport): read report health from dumpstate_log`.

---

### Task 2: Sidebar groups and section order

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/bugreport/BugReportWindows.kt:28-42` (`ReportSection`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/bugreport/ReportSidebar.kt` (`SectionList`)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/bugreport/ReportSidebarGroupsTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  enum class ReportGroup(val label: String) { Report("Report"), Problems("Problems"), Device("Device"), Everything("Everything") }
  enum class ReportSection(val label: String, val group: ReportGroup)
  ```
  Entry order after this task (later tasks insert their entries at the spec's spots):
  Overview (Report) · Crashes, Logcat, KernelLog (Problems) · Memory, Battery, KeptAwake, Heat, Network, Storage, Apps (Device) · Properties, Files (Everything).

- [ ] **Step 1: Write the failing tests:**
  ```kotlin
  @Test fun sectionsAreInGroupOrder() =
      assertEquals(ReportSection.entries.map { it.group }, ReportSection.entries.map { it.group }.sortedBy { it.ordinal })
  @Test fun fullSidebarShowsGroupHeaders()   // scene at 1000 dp: texts "Report", "Problems", "Device", "Everything" present
  @Test fun iconSidebarHidesGroupHeaders()   // scene at 360 dp: none of the four header texts in the semantics tree
  ```
  Scene setup as in `ReportWindowSceneTest` (provide `LocalReduceMotion`, build a new scene per width).

- [ ] **Step 2: Run to see them fail.** `./gradlew :composeApp:jvmTest --tests '*ReportSidebarGroupsTest*'` → FAIL.

- [ ] **Step 3: Add `ReportGroup` and `group` to `ReportSection`, reorder entries; in `SectionList` emit a header row (labelSmall, uppercase, letter-spacing, muted color, 8 dp top / 4 dp bottom padding, 10 dp start) before the first item of each group except the first.** `SectionIcons` is unchanged apart from order. Keep the selection highlight working across header rows.

- [ ] **Step 4: Run the new tests plus the existing sidebar and window tests.**
  Run: `./gradlew :composeApp:jvmTest --tests '*ReportSidebar*' --tests '*ReportWindow*' --tests '*ReportSearch*'`
  Expected: PASS (fix any test that relied on the old order).

- [ ] **Step 5: Commit** `feat(bugreport): group report sections in the sidebar`.

---

### Task 3: Report health section and toolbar chip

**Files:**
- Modify: `bugreport/BugReportWindows.kt` (add `Health("Report health", ReportGroup.Report)` after Overview)
- Modify: `ui/bugreport/ReportSidebar.kt` (icon `Icons.Outlined.MonitorHeart`; badge: Health shows `problems` in the warning container, like Crashes' count)
- Modify: `ui/bugreport/ReportViewModel.kt` (`parse`: `ReportSection.Health -> readReportHealth(f)`; expose `val health: StateFlow<ReportHealth?>` filled right after open, beside overview, so the chip and badge need no click)
- Modify: `bugreport/ReportSearch.kt` (Health counts matches in item titles and details)
- Modify: `ui/bugreport/ReportToolbar.kt` (chip)
- Modify: `ui/bugreport/ReportWindow.kt` (`ReadySection` → `ReportHealthScreen`)
- Create: `ui/bugreport/sections/ReportHealthScreen.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/bugreport/ReportHealthSceneTest.kt`

**Interfaces:**
- Consumes: `ReportHealth`, `HealthItem`, `HealthLevel` (Task 1); `ReportSection.group` (Task 2).
- Produces: `@Composable fun ReportHealthScreen(health: ReportHealth?, modifier: Modifier = Modifier)`; `const val HealthChipTag = "reportHealthChip"`.

- [ ] **Step 1: Write the failing scene tests:**
  ```kotlin
  @Test fun rowsShowTitleAndDetailAt360To1000()   // each width: "Perfetto trace not saved" and its detail visible, no text under 40 px wide
  @Test fun slowestStepRowShown()                 // "Slowest step: Wait for DUMP TRACES" and "7.48 s"
  @Test fun chipShowsProblemCountAndOpensHealth() // toolbar node HealthChipTag has text "5"; click → vm.selected == Health
  @Test fun chipHiddenWhenNoProblems()            // ReportHealth(emptyList(), null) → no HealthChipTag node
  @Test fun chipLabelDropsUnder420()              // at 360 dp the chip shows the icon and "5" only, not "missing"
  ```
- [ ] **Step 2: Run to see them fail.** `./gradlew :composeApp:jvmTest --tests '*ReportHealthSceneTest*'` → FAIL.
- [ ] **Step 3: Implement.** Screen: header "Report health" + sub "What dumpstate could not collect. Missing data is not the same as no problem." + one row per item (28 dp rounded icon tile: error container for Failed, warning container for Partial, secondary container for Info; title bodyMedium SemiBold; detail bodySmall muted), then the slowest-step row (Info style). When `items` is empty: one Info row "Everything was collected." Chip: amber pill (warning container) with warning icon, `problems` and " missing" (label hidden under 420 dp window width), click → `vm.go(ReportSection.Health)`; scales to 1.04 on hover with `layoutSpring()`, appears/disappears with a fade + scale under the same spring (snap/fade under reduce motion).
- [ ] **Step 4: Run** the new tests plus `--tests '*ReportWindow*' --tests '*ReportSearch*' --tests '*ReportViewModel*'`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): report health section and toolbar chip`.

---

### Task 4: Service index

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/bugreport/sections/ServiceIndex.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/bugreport/sections/ServiceIndexTest.kt`

**Interfaces:**
- Consumes: `BugReportFile.sections`, `BugReportFile.items`, `BugReportFile.mainName`.
- Produces:
  ```kotlin
  enum class EntryKind(val label: String) { Critical("Critical"), High("High"), Service("Services"), Section("Sections"), File("Files") }
  data class ReportEntry(val name: String, val kind: EntryKind, val section: Section?, val zipEntry: String?, val size: Long)
  fun readReportEntries(file: BugReportFile): List<ReportEntry>
  ```

- [ ] **Step 1: Write the failing tests** on a fixture zip whose main text has `DUMPSYS CRITICAL` with `activity`, `DUMPSYS` (NORMAL) with `activity` and `battery`, a `SYSTEM LOG` section and a `KERNEL LOG` section, plus zip entries `dumpstate_log.txt`, `proto/activity.proto`, `FS/data/anr/anr_1`:
  ```kotlin
  @Test fun servicesKeepTheirPriority() {
      val e = readReportEntries(file)
      assertEquals(listOf(EntryKind.Critical, EntryKind.Service), e.filter { it.name == "activity" }.map { it.kind })
      assertNotEquals(e.first { it.name == "activity" && it.kind == EntryKind.Critical }.section,
                      e.first { it.name == "activity" && it.kind == EntryKind.Service }.section)
  }
  @Test fun topLevelSectionsListedOnce()   // names include "SYSTEM LOG", "KERNEL LOG"; none named "DUMPSYS", "DUMPSYS CRITICAL", "DUMPSYS battery"
  @Test fun zipFilesListedExceptMainText() // File entries: dumpstate_log.txt, proto/activity.proto, FS/data/anr/anr_1; not file.mainName, not main_entry.txt
  @Test fun orderIsKindThenName()          // kinds in enum order; names sorted case-insensitively within a kind
  @Test fun sizesAreBytes()                // a Section entry's size == section.end - section.start; a File's == ZipItem.size
  ```
- [ ] **Step 2: Run to see them fail.** `./gradlew :composeApp:jvmTest --tests '*ServiceIndexTest*'` → FAIL.
- [ ] **Step 3: Implement.** A `DUMPSYS <name>` child's priority is the parent `DUMPSYS CRITICAL` / `DUMPSYS HIGH` / `DUMPSYS`/`DUMPSYS NORMAL` section whose byte range contains it. Top-level sections are those not titled `DUMPSYS`, `DUMPSYS CRITICAL|HIGH|NORMAL` and not `DUMPSYS <child>`. Duplicate top-level titles (e.g. one per process) all stay, each with its own range.
- [ ] **Step 4: Run** (same command). Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): index every service, section and file in a report`.

---

### Task 5: All services section

**Files:**
- Modify: `bugreport/BugReportWindows.kt` (add `Services("All services", ReportGroup.Everything)` first in Everything)
- Modify: `ui/bugreport/ReportSidebar.kt` (icon `Icons.Outlined.ListAlt`; badge = entry count when not searching)
- Modify: `ui/bugreport/ReportViewModel.kt` (`parse`: `Services -> readReportEntries(f)`; add `fun mainText(): RawTextState` created once per window over the cached main text (`RawSource(file.mainPath, file.sections)`), closed in `close()`; add `fun fileText(entry: String): RawTextState` that extracts with `extract(entry)` and returns a new state, the caller closes it)
- Modify: `bugreport/ReportSearch.kt` (Services counts entries whose name contains the query)
- Modify: `ui/bugreport/ReportWindow.kt`
- Create: `ui/bugreport/sections/AllServicesScreen.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/bugreport/AllServicesSceneTest.kt`
- Modify: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/NarrowWidthsTest.kt` (add the report window on All services)

**Interfaces:**
- Consumes: `ReportEntry`, `EntryKind`, `readReportEntries` (Task 4); `RawTextState`, `RawTextContent`, `RawTarget.Byte` (existing).
- Produces: `@Composable fun AllServicesScreen(entries: List<ReportEntry>, search: String, textFor: (ReportEntry) -> RawTextState?, onOpenRaw: (ReportEntry) -> Unit, onShowInFinder: (ReportEntry) -> Unit, modifier: Modifier = Modifier)`; `const val ServicesListTag = "servicesList"`.

- [ ] **Step 1: Write the failing scene tests** (a fixture report with the Task 4 layout; new scene per width; `LocalReduceMotion` provided):
  ```kotlin
  @Test fun chipsShowCountsAndFilter()           // chips "Critical 1", "High 0" hidden or disabled, "Services 2", "Sections 2", "Files 3"; tapping Files off removes File rows
  @Test fun findFieldFilters()                   // type "batt" → only "battery" row remains
  @Test fun windowSearchFilters()                // window search "anr" → only "FS/data/anr/anr_1"
  @Test fun selectingServiceShowsItsText()       // at 1000 dp click "battery" → text pane shows a line of the battery block
  @Test fun narrowPushesAndBackReturns()         // at 520 dp: click "battery" → detail shown with "Back to list"; Back → list again
  @Test fun binaryEntryShowsMessage()            // "proto/activity.proto" (bytes 0x00..) → "Binary file" text and "Show in Finder" button, no RawTextContent
  @Test fun lastPickWins()                       // pick two file entries in a row before extraction finishes (delayed fake) → pane shows the second
  @Test fun primaryActionInsideWindowAt360To1000()
  ```
- [ ] **Step 2: Run to see them fail.** `./gradlew :composeApp:jvmTest --tests '*AllServicesSceneTest*'` → FAIL.
- [ ] **Step 3: Implement.** Layout: header ("All services", sub "Every dumpsys output, report section and zip file."), find field (`searchf` style: pill, 34 dp), filter chips with check grow-in (`layoutSpring()`), then `AdaptiveListDetail(listMinWidth = 220.dp, listPreferredWidth = 260.dp)`. List: lazy, grouped by kind with a small uppercase header per kind, rows monospace name + size on the right; the window's `search` and the find field both filter (AND). Detail: for a Section entry, `RawTextContent(vm.mainText())` after `goTo(RawTarget.Byte(section.start))`; for a File entry, decide binary by reading the first 8 KB through `BugReportFile.entryText`-like zip access (any `0x00` byte, or extension in `zip gz pb proto png jpg`) → message "Binary file, N KB" + Show in Finder; else `vm.fileText(name)` (cancel the previous pick's job; close the previous file state). Detail header: entry name, kind pill, "Open in raw text window" (`windows.openRaw(zip, mainName, RawTarget.Byte(start))` for sections, `(zip, name, RawTarget.Top)` for files).
- [ ] **Step 4: Run** the new tests plus `--tests '*NarrowWidthsTest*' --tests '*ReportWindow*' --tests '*RawText*' --tests '*ReportViewModel*'`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): All services section`.

---

### Task 6: Full check, hand check, PR

- [ ] **Step 1:** `./gradlew :composeApp:jvmTest` → all pass. `./gradlew :composeApp:jvmTest -PrealReport="$HOME/Downloads/Scrcpy Vwr/Bug reports/bugreport-X6P_S-SP1A.210812.016-2026-12-01-04-06-31.zip" --tests '*RealReportProbeTest*'` and the same with `dumpstate-2026-11-30-17-28-24.zip` → pass.
- [ ] **Step 2:** Screenshot tests (`-Pscreenshots`) for the report window at 1000 dp: compare with `main`; only the sidebar headers, Health and Services items differ.
- [ ] **Step 3:** Push `feat/bugreport-additions` (first time) and `pr/additions-1-services-health`. Launch `./gradlew :composeApp:run`, open both sample reports, hand the user this list:
  1. NUU report: chip says 5 missing; Report health lists Perfetto, previous boot log, librank, 2 services, board dump.
  2. A15 report: Report health shows iotop and the skipped hardware services.
  3. All services: `battery` shows its text; `activity` appears under Critical and Services; Files › `dumpstate_board.txt` opens; `visible_windows.zip` shows the binary message.
  4. Drag the window from 1000 to 360: sidebar groups, chip label, list push all behave.
- [ ] **Step 4:** After the user's OK: `gh pr create --base feat/bugreport-additions`, watch CI, merge with `gh pr merge <n> --merge` when green.
