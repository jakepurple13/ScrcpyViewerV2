# Bug Report Viewer Polish Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Carry out the polish round picked from the mockup: Overview cards, shared Logcat wrap and error marks, colored and grouped Crashes, and D1 to D8 on the other sections.

**Architecture:** Pure parsing and model functions live beside the existing section parsers (`bugreport/sections`) and get unit tests. Compose screens in `ui/bugreport/sections` read them. Window-level state (crash filter, grouping, sidebar badges) lives in `ReportViewModel`. The shared wrap setting is a new `Settings` field reached through a composition local provided at the app root.

**Tech Stack:** Kotlin, Compose Multiplatform desktop (Material 3), kotlinx.serialization settings (`AppSettings`), Koin, kotlin.test with `ImageComposeScene` scene tests.

**Spec:** `docs/superpowers/specs/2026-12-01-bugreport-polish-design.md`

Paths: `M/` = `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/`, `T/` = `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/`.
Test command: `./gradlew :composeApp:jvmTest --tests '<fully.qualified.Class>'`. Run Gradle one task at a time (this machine OOMs with parallel Gradle).

## Global Constraints

- Every UI change follows the repo `CLAUDE.md`: check at 360, 520, 700, 1000 dp; only narrow layouts change; wide layouts not named in the spec stay as they are.
- Size and position changes use `layoutSpring()`; fades and colors use short tweens; read reduce motion only from `LocalReduceMotion.current`; under reduce motion changes snap or fade.
- Window-sized content follows a drag in the same frame: use `layoutFraction`/`layoutDp`, `resizing(width)` or `flipGliding(shape)` to turn placement springs off during drags. Clamp animated sizes with `coerceAtLeast(0)`.
- `PriorityBar` items hold no effects, focus requesters, menus or position callbacks.
- Scene tests pass `LocalReduceMotion` (or `motion`) explicitly; animation asserts are "strictly between, then settled".
- Crash type colors: Crash = `error`/`errorContainer`/`onErrorContainer`; ANR = accent `#8A5100`/`#FFB870`, container `#FFDDB8`/`#5A3B00`, on-container `#2C1600`/`#FFDDB8`; Native = accent `#7B3FA3`/`#DDB4FF`, container `#F2DAFF`/`#4E2A6B`, on-container `#2C0A45`/`#F2DAFF` (light/dark; dark when surface luminance < 0.5).
- Copy is user-facing and plain: "N months old", "This month", "Soft wrap", "Wrap lines", "N framework frames", "By time", "By app", "You installed", "Debuggable", "On battery", "Average drain", "Hottest", "Screen on".
- Commit after each task with a conventional message ending in `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. A report with no crashes, or only one type: filter chips with count 0 are hidden, "All" still shows, the empty message still shows. Test in Task 4.
2. Very long single logcat lines (stack-like 2,000-char messages) with wrap on at 360 dp: rows wrap inside the message column, no horizontal overflow. Test in Task 6.
3. Error marks on a filter that leaves 0 or 1 lines: no division by zero, 0 or 1 tick. Test in Task 7.
4. Older reports missing pieces (no `Free RAM` breakdown, no `temp=` in history, no thermal throttle points, no security patch): each new element hides or shows "—" instead of crashing. Tests in Tasks 2, 9, 10, 12.
5. Toggling wrap in the live Logcat tab while a report window is open updates the report at once, and the choice survives a restart. Test in Task 5.

---

### Task 1: Crash type colors and icons

**Files:**
- Create: `M/ui/bugreport/sections/CrashColors.kt`
- Test: `T/ui/bugreport/CrashColorsTest.kt`

**Interfaces:**
- Produces: `data class CrashTypeColors(val accent: Color, val container: Color, val onContainer: Color)`; `@Composable fun crashTypeColors(type: CrashType): CrashTypeColors`; `fun crashTypeColors(type: CrashType, scheme: ColorScheme): CrashTypeColors` (non-composable, picks dark by `scheme.surface.luminance() < 0.5f`); `val CrashType.icon: ImageVector` (Crash `Icons.Outlined.Bolt`, Anr `Icons.Outlined.HourglassTop`, Native `Icons.Outlined.Memory`).

- [ ] **Step 1: Write failing tests** `crashUsesErrorRoles` (equals `scheme.error`, `errorContainer`, `onErrorContainer` for `LightColors` and `DarkColors` in `ui/theme/Color.kt`), `anrUsesAmber` (light accent `Color(0xFF8A5100)`, dark container `Color(0xFF5A3B00)`), `nativeUsesPurple` (light container `Color(0xFFF2DAFF)`, dark accent `Color(0xFFDDB4FF)`).
- [ ] **Step 2: Run** `CrashColorsTest`. Expected: FAIL, unresolved `crashTypeColors`.
- [ ] **Step 3: Implement** in `CrashColors.kt`; move `TypeBadge` out of `CrashesScreen.kt` into this file as `internal fun TypeBadge(type: CrashType)` showing icon (13 dp) + `type.badge` in container colors.
- [ ] **Step 4: Run** `CrashColorsTest` and `ReportSectionsSceneTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): one color set and icon per crash type`.

### Task 2: Overview grouped cards (A1)

**Files:**
- Modify: `M/ui/bugreport/sections/OverviewScreen.kt`
- Modify: `M/ui/bugreport/ReportWindow.kt:320-328` (pass report info, filtered go)
- Modify: `M/ui/bugreport/ReportViewModel.kt` (crash filter, used again in Task 4)
- Create: `M/bugreport/sections/PatchAge.kt`
- Test: `T/bugreport/sections/PatchAgeTest.kt`, `T/ui/bugreport/ReportSectionsSceneTest.kt`

**Interfaces:**
- Produces: `fun patchAgeMonths(patch: String?, takenAt: LocalDateTime?): Int?` (patch `yyyy-MM-dd`; whole months between patch date and report date; null when either is missing or unparsable; never negative). `fun patchAgeLabel(months: Int): String` ("This month" for 0, "1 month old", "N months old").
- Produces: `data class ReportInfo(val takenAt: LocalDateTime?, val fileName: String, val sizeBytes: Long?)`.
- Produces in `ReportViewModel`: `var crashFilter: CrashType? by mutableStateOf(null)`; `fun goCrashes(type: CrashType?)` sets `crashFilter` then `go(ReportSection.Crashes)`.
- New `OverviewScreen` signature: `OverviewScreen(overview: Overview, info: ReportInfo, crashes: List<CrashEvent>, memoryKills: Int?, memoryLoading: Boolean, onGo: (ReportSection) -> Unit, onCrashes: (CrashType) -> Unit, modifier: Modifier = Modifier)`.

- [ ] **Step 1: Write failing tests** in `PatchAgeTest`: `("2026-10-01", 2026-11-30T14:20)` → 1; `("2026-11-15", 2026-11-30)` → 0; `("2025-11-30", 2026-11-30)` → 12; `("garbage", …)` → null; `(null, …)` → null; `("2026-12-05", 2026-11-30)` → 0; `patchAgeLabel(0) == "This month"`, `patchAgeLabel(1) == "1 month old"`, `patchAgeLabel(7) == "7 months old"`.
- [ ] **Step 2: Run** `PatchAgeTest`. Expected: FAIL.
- [ ] **Step 3: Implement** `PatchAge.kt` (use `ChronoUnit.MONTHS.between` on dates, `coerceAtLeast(0)`).
- [ ] **Step 4: Write failing scene tests** in `ReportSectionsSceneTest`: `overviewShowsFourCards` (texts "Device", "Software", "Battery", "This report" shown and inside the window at every width), `overviewCardsOneColumnAt360` ("Software" card's top is below "Device" card's bottom at 360; side by side at 1000), `patchChipShowsAge` (overview patch `2026-04-01`, taken 2026-11-30 → text "7 months old"), `crashCardOpensFilteredCrashes` (click "App crashes" card calls `onCrashes(CrashType.Crash)`).
- [ ] **Step 5: Implement** the four cards per spec §2 (`ReflowGrid`, one column under 460 dp of content, via the existing `factColumns` pattern), the age chip, tinted found cards using `crashTypeColors`, icon per card. `ReportWindow` builds `ReportInfo` from `state.file.header.takenAt`, the zip file name and `Files.size(zip)` (null on error), and passes `onCrashes = vm::goCrashes`.
- [ ] **Step 6: Run** `ReportSectionsSceneTest`, `PatchAgeTest`, `NarrowWidthsTest`. Expected: PASS.
- [ ] **Step 7: Commit** `feat(bugreport): overview facts as grouped cards`.

### Task 3: Trace blocks model

**Files:**
- Create: `M/bugreport/sections/TraceBlocks.kt`
- Test: `T/bugreport/sections/TraceBlocksTest.kt`

**Interfaces:**
- Consumes: `CrashEvent`, `CrashType`, `isOwnLine(line, pkg)` from `Crashes.kt`.
- Produces:
  - `enum class FrameKind { Own, Lock, Other }`
  - `data class TraceBlock(val label: String, val header: String, val message: String?, val frames: List<String>)`
  - `sealed interface FramePiece { data class Line(val text: String, val kind: FrameKind) : FramePiece; data class Fold(val id: Int, val lines: List<String>) : FramePiece }`
  - `fun traceBlocks(e: CrashEvent): List<TraceBlock>`
  - `fun frameKind(line: String, e: CrashEvent): FrameKind` (Own: `isOwnLine`, or for Native a line containing `/${e.pkg}/`; Lock: trimmed line starts with `- waiting to lock` or `- locked`)
  - `fun foldFrames(frames: List<String>, e: CrashEvent): List<FramePiece>` (runs of 3+ `Other` frames become one `Fold`; ids count up from 0 within the block)

- [ ] **Step 1: Write failing tests** using trace lists in the shapes shown in the mockup's sample data:
  - `crashSplitsAtCausedBy`: trace `[ "java.lang.RuntimeException: Unable to start activity", "at android.app.ActivityThread.performLaunchActivity(ActivityThread.java:4164)", "Caused by: java.lang.NullPointerException: Attempt to invoke…", "at com.example.notes.share.ShareIntentParser.parse(ShareIntentParser.kt:41)" ]` → 2 blocks, labels `"Exception"` and `"Caused by"`, headers `"java.lang.RuntimeException"` and `"java.lang.NullPointerException"`, messages after the first `": "`.
  - `crashDropsProcessLine`: a leading `Process: com.example.notes, PID: 8812` line is not a frame.
  - `anrUsesThreadLine`: trace starting `"main" prio=5 tid=1 Blocked` → label `"main" prio=5 tid=1 Blocked`; without it → label `"Main thread"`.
  - `nativeUsesSignalLine`: a `signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x10` line → label `"Signal"`, header that line; `#00 pc …` lines are frames.
  - `foldsRunsOfThree`: [own, other, other, other, own, other, other] → [Line(Own), Fold(0, 3 lines), Line(Own), Line(Other), Line(Other)].
  - `lockLinesAreLock`: `"  - waiting to lock <0x0a1b2c3d> held by thread 14"` → `FrameKind.Lock`.
  - `emptyTraceGivesOneBlock`: trace `[]`, message "boom" → one block, header from `e.message`, no frames.
- [ ] **Step 2: Run** `TraceBlocksTest`. Expected: FAIL.
- [ ] **Step 3: Implement** `TraceBlocks.kt`. Read the trace shapes `Crashes.kt` produces for each source (main text, ANR file, tombstone) and fixtures in `T/bugreport/sections/CrashesTest.kt` before writing the splitter.
- [ ] **Step 4: Run** `TraceBlocksTest`, `CrashesTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): split crash traces into blocks`.

### Task 4: Crashes screen: color, filter, grouping, blocks

**Files:**
- Modify: `M/ui/bugreport/sections/CrashesScreen.kt`
- Modify: `M/ui/bugreport/ReportViewModel.kt`, `M/ui/bugreport/ReportWindow.kt:329-339`
- Test: `T/ui/bugreport/ReportSectionsSceneTest.kt`, `T/ui/bugreport/ReportViewModelTest.kt`

**Interfaces:**
- Consumes: Task 1 `crashTypeColors`, `TypeBadge`, `CrashType.icon`; Task 2 `ReportViewModel.crashFilter`; Task 3 `traceBlocks`, `foldFrames`, `frameKind`.
- Produces: `enum class CrashGrouping { Time, App }`; in `ReportViewModel`: `var crashGrouping by mutableStateOf(CrashGrouping.Time)`.
- New signature: `CrashesScreen(crashes: List<CrashEvent>, search: String, filter: CrashType?, onFilter: (CrashType?) -> Unit, grouping: CrashGrouping, onGrouping: (CrashGrouping) -> Unit, onCopy: (CrashEvent) -> Unit, onShowInLogcat: () -> Unit, onOpen: (CrashEvent) -> Unit, modifier: Modifier = Modifier)`.
- Produces: `internal fun dayLabel(at: LocalDateTime): String` ("Mon, Nov 30", `EEE, MMM d`, `Locale.US`).

- [ ] **Step 1: Write failing tests**:
  - `ReportViewModelTest.goCrashesSetsFilter`: `vm.goCrashes(CrashType.Anr)` → `vm.selected == ReportSection.Crashes`, `vm.crashFilter == CrashType.Anr`.
  - Scene `crashChipsShowCounts`: 3 crashes + 1 ANR → chips "All 4", "Crash 3", "ANR 1"; no "Native" chip; at 360 the type chips show counts without words and stay inside the window.
  - Scene `crashFilterHidesOtherTypes`: `filter = CrashType.Anr` → only the ANR card's package text shows.
  - Scene `noCrashesKeepsMessage`: empty list → "No crashes, ANRs or native crashes in this report." still shows.
  - Scene `byTimeShowsDayHeaders`: events on Nov 29 and Nov 30 → texts "Mon, Nov 30" above "Sun, Nov 29".
  - Scene `byAppGroupsUnderHeader`: two apps → each package text appears once as a header and its cards sit below it, newest app first.
  - Scene `expandedTraceShowsBlocks`: a crash with `Caused by` opened → texts "Exception", "Caused by", and "N framework frames" for a 3+ run; clicking the fold shows its frames.
  - Scene `repeatsStaySeparate`: two crashes with the same exception and top frame → two cards.
- [ ] **Step 2: Run** those tests. Expected: FAIL.
- [ ] **Step 3: Implement** spec §4: stripe (`drawBehind` 4 dp accent at start), badge, line 2 with simple exception name in accent, chips row + `AdaptiveSegmentedButtons` ("By time", "By app"), day headers and app headers as `LazyColumn` items with stable keys (`"day:$date"`, `"app:$pkg"`, cards keep index keys from the full list), connector line for By app, blocks + folds in the expanded body (fold open state in a `mutableStateMapOf` keyed by card index and fold id; a search match inside a fold opens it). Keep Copy / Show in Logcat / Open bar. Item motion: `animateItem` with `layoutSpring()` placement unless reduce or `resizing(maxWidth)`, fades 150 ms. `ReportWindow` passes `vm.crashFilter`, `vm.crashGrouping` and setters.
- [ ] **Step 4: Run** `ReportSectionsSceneTest`, `ReportViewModelTest`, `NarrowWidthsTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): colored crash cards with filter, grouping and trace blocks`.

### Task 5: Shared wrap setting

**Files:**
- Modify: `M/state/AppSettings.kt` (add `val logcatWrap: Boolean = false` to `Settings`)
- Create: `M/ui/mirror/logcat/LogcatWrap.kt`
- Modify: `M/ui/mirror/logcat/LogcatController.kt:177` (remove `wrap`), `LogcatList.kt:274`, `LogcatStatusBar.kt:108,152`
- Modify: `M/Main.kt` (provide the local around the application content)
- Test: `T/ui/mirror/logcat/LogcatWrapTest.kt`; update tests that set `controller.wrap`

**Interfaces:**
- Produces: `interface LogcatWrap { val wrap: Boolean; fun toggle() }`; `class SettingsLogcatWrap(settings: AppSettings) : LogcatWrap` (reads `settings.settings` into Compose state, `toggle()` calls `settings.update { it.copy(logcatWrap = !it.logcatWrap) }`); `class MemoryLogcatWrap(initial: Boolean = false) : LogcatWrap`; `val LocalLogcatWrap = staticCompositionLocalOf<LogcatWrap> { MemoryLogcatWrap() }`.

- [ ] **Step 1: Write failing tests**: `toggleWritesSetting` (temp-file `AppSettings`, `SettingsLogcatWrap.toggle()` → `settings.settings.value.logcatWrap == true`); `settingSurvivesReload` (new `AppSettings` on the same file reads `true`); `twoReadersSeeOneChange` (two `SettingsLogcatWrap` on one `AppSettings`: toggling one flips the other's `wrap` after `Snapshot.sendApplyNotifications()` / a settled scene frame); `oldSettingsFileDefaultsOff` (settings JSON without the key → `false`).
- [ ] **Step 2: Run** `LogcatWrapTest`. Expected: FAIL.
- [ ] **Step 3: Implement**; live tab reads `LocalLogcatWrap.current.wrap` and toggles through it. Confirm the local reaches mirror and report windows (Nucleus bridges outer locals; if a window doesn't receive it, provide it again in `AppWindow` from Koin's `AppSettings`).
- [ ] **Step 4: Run** `LogcatWrapTest` and the existing `ui.mirror.logcat` tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat(logcat): one saved wrap setting for every logcat view`.

### Task 6: Report Logcat wrap button

**Files:**
- Modify: `M/ui/bugreport/ReportLogcatScreen.kt:381-456, 614-641`
- Test: `T/ui/bugreport/ReportLogcatSceneTest.kt`

**Interfaces:**
- Consumes: Task 5 `LocalLogcatWrap`.

- [ ] **Step 1: Write failing scene tests**: `wrapButtonShownWide` (content description "Soft wrap" at 520/700/1000 inside the window); `wrapFoldsIntoMenuAt360` (no "Soft wrap" button at 360; "More status options" opens a menu with "Wrap lines"); `wrapGrowsLongRow` (a 2,000-char message row: height with wrap on > height off; at 360 no node extends past the window's right edge); `wrapAnimatesHeight` (with motion on, a frame after toggling the row height is strictly between off and on heights, then settles).
- [ ] **Step 2: Run** `ReportLogcatSceneTest`. Expected: FAIL.
- [ ] **Step 3: Implement**: reuse the live tab's `StatusIcon`, `Fold` and menu pattern (make them `internal` in `LogcatStatusBar.kt` if private); pass `LocalLogcatWrap.current.wrap` to `LogcatLineRow`; row height change on `layoutSpring()` (the live list's existing wrap handling is the reference), none while `resizing(sectionWidth)`.
- [ ] **Step 4: Run** `ReportLogcatSceneTest`, `NarrowWidthsTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): wrap lines in the report's logcat`.

### Task 7: Error marks beside the scrollbar (B2)

**Files:**
- Create: `M/ui/bugreport/LogcatMarks.kt`
- Modify: `M/ui/bugreport/ReportLogcatScreen.kt` (`ReportLogList`), `ReportLogcatState` (expose marks)
- Test: `T/ui/bugreport/LogcatMarksTest.kt`, `T/ui/bugreport/ReportLogcatSceneTest.kt`

**Interfaces:**
- Produces: `enum class MarkKind { Error, Warn }`; `data class LogcatMark(val bucket: Int, val kind: MarkKind, val firstRow: Int)` (`firstRow` = position in `shown`); `fun logcatMarks(shown: IntArray, buckets: Int, kindOf: (Int) -> MarkKind?): List<LogcatMark>` (bucket = `row * buckets / shown.size`; Error wins over Warn in a bucket; `firstRow` is the first row of the winning kind; empty for `shown.isEmpty()` or `buckets <= 0`).
- In `ReportLogcatState`: `internal fun markKind(i: Int): MarkKind?` (Error for `LogLevel.Error`/`Assert` or a crash-buffer entry, Warn for `LogLevel.Warn`, else null; reads only the index, never disk).

- [ ] **Step 1: Write failing tests** in `LogcatMarksTest`: `emptyShownGivesNoMarks`; `oneLineOneMark` (1 error row, 100 buckets → one mark at bucket 0); `errorBeatsWarnInBucket`; `bucketsSpreadAcrossHeight` (rows 0 and 999 of 1,000 with 100 buckets → buckets 0 and 99); `zeroBucketsGivesNoMarks`.
- [ ] **Step 2: Run** `LogcatMarksTest`. Expected: FAIL.
- [ ] **Step 3: Implement** `logcatMarks`, then the strip: 12 dp wide at the list's end, left of the `VerticalScrollbar`, `surfaceContainerLow` with a 1 dp `outlineVariant` start border; buckets = strip height in dp; tick 3 dp tall, 2 dp side inset, Error = `LogcatColors` error level color, Warn = warn level color; compute off the UI thread when `shown` changes (`produceState` on `Dispatchers.Default`); ticks fade in 150 ms; click → `listState.animateScrollToItem(firstRow)` (`scrollToItem` under reduce motion). Tooltip "Jump to error" / "Jump to warning".
- [ ] **Step 4: Write and run scene test** `marksJumpToError`: 500 lines with one error at row 400; clicking its tick makes row 400's text visible. Run `ReportLogcatSceneTest`, `LogcatMarksTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): error and warning marks beside the logcat scrollbar`.

### Task 8: Sidebar badges (D1)

**Files:**
- Modify: `M/ui/bugreport/ReportSidebar.kt:108-160`, `M/ui/bugreport/ReportViewModel.kt`, `M/ui/bugreport/ReportWindow.kt:270-300`
- Test: `T/ui/bugreport/ReportWindowSceneTest.kt`, `T/ui/bugreport/ReportViewModelTest.kt`

**Interfaces:**
- Consumes: Task 1 colors.
- Produces: `sealed interface SectionBadge { data class Count(val n: Int, val alert: Boolean) : SectionBadge; data object Dot : SectionBadge }`; in `ReportViewModel`: `val badges: StateFlow<Map<ReportSection, SectionBadge>>` (Crashes → `Count(crashes.size, alert = true)` when > 0; Memory → `Count(kills, alert = false)` when > 0 once parsed; Heat → `Dot` when status is not `"none"` once parsed). The view model starts `section(Memory)` and `section(Heat)` after the report is Ready.
- `ReportSidebar(selected, counts, badges: Map<ReportSection, SectionBadge>, onSelect, width, modifier, parsing)` replaces `crashBadge`.

- [ ] **Step 1: Write failing tests**: `ReportViewModelTest.badgesIncludeMemoryAndHeat` (fixture report with 2 kills and thermal status `light` → Memory `Count(2, false)`, Heat `Dot`); scene `sidebarShowsBadges` at 1000 (texts "2" beside Memory) and 360 (icon form, badge inside the window); `searchCountsReplaceBadges`.
- [ ] **Step 2: Run** them. Expected: FAIL.
- [ ] **Step 3: Implement**: Count with `alert` uses error container colors, otherwise `surfaceContainerHighest`/`onSurfaceVariant`; Dot is 8 dp `warnColor()`; badges fade/scale in (150 ms) when they appear.
- [ ] **Step 4: Run** `ReportWindowSceneTest`, `ReportViewModelTest`, `NarrowWidthsTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): sidebar badges for memory and heat`.

### Task 9: Memory RAM bar (D2)

**Files:**
- Modify: `M/bugreport/sections/Memory.kt`, `M/ui/bugreport/sections/MemoryScreen.kt`
- Test: `T/bugreport/sections/BatteryMemoryAwakeTest.kt`, `T/ui/bugreport/ReportSystemSectionsSceneTest.kt`

**Interfaces:**
- `MemoryData` gains `val usedKb: Long?, val cachedKb: Long?, val freeOnlyKb: Long?` (defaults null).

- [ ] **Step 1: Write failing tests**: parse `" Free RAM: 1,444,928K (  994,708K cached pss +   398,164K cached kernel +    52,056K free)"` and `" Used RAM: 1,522,294K (1,052,402K used pss +   469,892K kernel)"` → `usedKb = 1522294`, `cachedKb = 1392872`, `freeOnlyKb = 52056`; a meminfo without the breakdown → all three null. Scene `ramBarShowsLegend` ("Used 1.5 GB", "Cached 1.4 GB", "Free 52 MB" via `formatKb`) and `ramBarHiddenWithoutBreakdown`.
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement** the parse and a stacked bar (14 dp tall, 6 dp corners, 2 dp gaps; Used `primary`, Cached `primary` 45% over `surfaceContainerHighest`, Free `surfaceContainerHighest`) with legend; segments grow from 0 on first show with `layoutSpring()`, snap under reduce motion; width follows the window in the same frame.
- [ ] **Step 4: Run** both test classes. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): used, cached and free RAM bar`.

### Task 10: Heat throttle bars (D3)

**Files:**
- Modify: `M/ui/bugreport/sections/HeatScreen.kt`
- Test: `T/ui/bugreport/ReportSystemSectionsSceneTest.kt`, new pure test in `T/bugreport/sections/SystemSectionsTest.kt`

**Interfaces:**
- Produces: `enum class HeatLevel { Ok, Near, Over }`; `fun heatLevel(celsius: Double, throttleAt: Double?): HeatLevel` (with throttle: Over when ≥ throttle, Near when ≥ throttle − 5; without: Near at ≥ 45, never Over); `fun heatFill(celsius: Double, throttleAt: Double?): Float` (throttle sits at 0.85 of the track; no throttle: `celsius / 60`; clamped 0..1).

- [ ] **Step 1: Write failing tests**: `heatLevel(36.8, 41.0) == Near`, `heatLevel(41.2, 55.0) == Ok`, `heatLevel(56.0, 55.0) == Over`, `heatLevel(46.0, null) == Near`; `heatFill(55.0, 55.0) == 0.85f`, `heatFill(90.0, null) == 1f`. Scene `heatRowsShowBars` at 360 and 1000 (sensor names and values inside the window).
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement** bar per spec §5 D3 (green `#2F6B2B`/`#9DD893`, amber `warnColor()`, red `error`; tick 2 dp `onSurfaceVariant`); bar grows from 0 on first show; color tweens 150 ms.
- [ ] **Step 4: Run**. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): heat bars up to each sensor's throttling point`.

### Task 11: Properties grouped by prefix (D4)

**Files:**
- Modify: `M/ui/bugreport/sections/PropertiesScreen.kt`
- Create: `M/bugreport/sections/PropertyGroups.kt`
- Test: `T/bugreport/sections/PropertyGroupsTest.kt`, `T/ui/bugreport/ReportSectionsSceneTest.kt`

**Interfaces:**
- Produces: `data class PropertyGroup(val prefix: String, val rows: List<Pair<String, String>>)`; `fun groupProperties(props: List<Pair<String, String>>): List<PropertyGroup>` (prefix = first two dot segments; groups under 3 rows merge into prefix `"Other"`, which sorts last; others by prefix); `val DefaultOpenGroups = setOf("ro.build", "ro.product")`.

- [ ] **Step 1: Write failing tests**: 3 × `ro.build.*`, 2 × `sys.usb.*`, 1 × `debug` → groups `ro.build` (3) and `Other` (3); keys inside keep their order. Scene `groupsCollapseAndOpen` (`persist.sys` rows hidden until its header is clicked), `searchOpensMatchingGroups` (search "timezone" shows `persist.sys.timezone`'s value), `copyButtonOnHover`.
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement**: group headers and rows as `LazyColumn` items (open/close via `animateItem` + `layoutSpring()` placement, fades 150 ms; chevron turns 200 ms); prefix text in `onSurfaceVariant` at 70% alpha; hover copy `IconButton` with "Copy value" description uses the window's copy action and toast.
- [ ] **Step 4: Run**. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): properties grouped by prefix`.

### Task 12: Apps chips (D5) and Battery tiles (D6)

**Files:**
- Modify: `M/ui/bugreport/sections/AppsScreen.kt`, `M/ui/bugreport/sections/BatteryScreen.kt`, `M/bugreport/sections/Battery.kt`
- Test: `T/bugreport/sections/BatteryMemoryAwakeTest.kt`, `T/ui/bugreport/ReportSystemSectionsSceneTest.kt`

**Interfaces:**
- Produces: `enum class AppFilter { All, User, System, Debuggable }`; `fun AppInfo.matches(f: AppFilter): Boolean` (User: `system == false`; System: `system == true`; Debuggable: `debuggable == true`).
- `BatteryData` gains `val maxTempC: Double? = null, val screenOnMillis: Long? = null`.
- Produces: `data class BatterySummary(val onBatteryMillis: Long?, val drainPerHour: Double?, val maxTempC: Double?, val screenOnMillis: Long?)`; `fun batterySummary(data: BatteryData, takenAtMillis: Long?): BatterySummary` (drain null under 15 minutes on battery or without level points after unplug).

- [ ] **Step 1: Write failing tests**: history lines `+17m08s003ms (3) 100 a4001a18 temp=252 volt=4274` and `temp=312` → `maxTempC == 31.2`; `+screen` at +10m and `-screen` at +40m → `screenOnMillis == 1_800_000`; no `temp=` → null; `batterySummary` for unplug at T, levels 100 → 90 over 2 h → `drainPerHour == 5.0`; 10 minutes on battery → `drainPerHour == null`. `AppInfo(system = null).matches(User) == false`. Scenes `appChipsFilter` ("You installed 1" chip; clicking it hides a system app) and `batteryTilesShow` ("On battery", "Average drain", "Hottest", "Screen on"; 2 × 2 at 360, one row at 1000; missing value shows "—").
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement** parse additions in the existing history loop; summary; tiles (`surfaceContainer`, 10 dp corners, number `titleMedium` tabular, label `labelSmall`) with a `ReflowGrid` and `glideOnFlip`; app chips as `FilterChip`s in a `FlowRow` (Debuggable hidden at 0), letter tiles 28 dp `primaryContainer`; filter keeps chosen chip in `remember`, rows animate with `animateItem`.
- [ ] **Step 4: Run**. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): app filter chips and battery summary tiles`.

### Task 13: Network timeline (D7) and kernel log colors and wrap (D8)

**Files:**
- Modify: `M/ui/bugreport/sections/NetworkScreen.kt`, `M/ui/bugreport/sections/KernelLogScreen.kt`
- Create: `M/bugreport/sections/NetworkEventKind.kt`
- Test: `T/bugreport/sections/SystemSectionsTest.kt`, `T/ui/bugreport/ReportSystemSectionsSceneTest.kt`

**Interfaces:**
- Consumes: Task 5 `LocalLogcatWrap`; existing `kernelPriority(line)`.
- Produces: `enum class NetEventKind { Up, Down, Other }`; `fun netEventKind(text: String): NetEventKind` (case-insensitive; Down for DISCONNECTED, LOST, LOSING, UNVALIDATED; else Up for CONNECTED, VALIDATED, AVAILABLE; else Other).

- [ ] **Step 1: Write failing tests**: `netEventKind("CONNECTED wifi validated") == Up`, `("DISCONNECTED wifi") == Down`, `("NETWORK_LOST 102") == Down`, `("PRIVATE_DNS_FAIL") == Other`. Scenes `networkTimelineDots` (times and texts inside the window at 360 and 1000), `kernelWrapButton` ("Soft wrap" in the title row toggles `LocalLogcatWrap`; with wrap off a 400-char line stays one line, on it wraps), `kernelErrorLineColored` (priority-3 line's text color is `colorScheme.error`).
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement**: timeline rows (time column 62 dp tabular, 14 dp dot column drawing the 2 dp `outlineVariant` line and 10 dp dot; colors per spec D7); kernel log text colors replace the row tints; Wrap `StatusIcon` in the title row; without wrap the list scrolls sideways (`horizontalScroll` on a shared state); wrap change animates row heights on `layoutSpring()`.
- [ ] **Step 4: Run** both test classes and `NarrowWidthsTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(bugreport): network timeline and kernel log colors with wrap`.

### Task 14: Full check

- [ ] **Step 1: Run** `./gradlew :composeApp:jvmTest`. Expected: PASS.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest -Pscreenshots` on `main` and on this branch; compare wide renders. Expected: only the screens this spec changes differ.
- [ ] **Step 3: Launch** the app, open a saved report from `~/Downloads/Scrcpy Vwr/Bug reports/`, and check each changed screen at 360, 520, 700 and full width, with and without reduce motion. Toggle wrap in a mirror window's Logcat and see the report follow.
- [ ] **Step 4: Commit** any fixes `fix(bugreport): polish follow-ups from the full check`.
