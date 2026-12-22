# Repros tab Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Repros destination on the navigation rail that lists the saved `.vwrrepro` files, shows one's details, and
copies dropped or picked repros from elsewhere into Downloads › Scrcpy Vwr.

**Architecture:** `ReproLibrary` (`:feature:repro`, `repro/library/`) reads the folder and each zip's summary
(manifest, screenshot, crash flag, part counts), caching by path and modified time; `importRepro` copies a file in.
`ReprosScreen` is a task screen on `AdaptiveListDetail`, hosted in `App.kt` like Traces. The drop and the picker
from PR3 go through `importRepro` before `ReproWindows.open`.

**Tech Stack:** Kotlin, Compose Desktop, Koin, kotlinx.serialization, java.util.zip.

**Spec:** `docs/superpowers/specs/2026-12-21-repros-tab-design.md` (short design; mockup linked there). Branch
`feat/repros-tab` off `feat/repro` once PR3 is merged into it.

## Global Constraints

- Repros folder: `~/Downloads/Scrcpy Vwr` (`BugReportSaveDir.path.parent`, as `ReproSaver` uses).
- Rail order: Devices, Presets, Actions, RunMany, Agents, Reports, Traces, **Repros**, Settings. Label "Repros".
- Task screen pattern: `AdaptiveListDetail`; two panes from 840 dp only; Back arrow, Esc, ⌘[.
- Copy: "No repros yet" / "Repros you save from a mirror window show here. Drop a .vwrrepro file to add one.";
  "No repro matches “<q>”"; delete snackbar "Moved <file> to the Trash" with Undo; copy-in toast
  "Copied to Downloads › Scrcpy Vwr".
- UI at 360/520/700/1000 dp; `layoutSpring()`; `LocalReduceMotion`; `ui.theme` wrappers; `SelectionHighlight` rows.

## Review Focus

1. A damaged or non-repro `.vwrrepro` in the folder: it is listed with "Can't read this repro" and Delete, never
   throws, and never blocks the other rows. Test in Task 1.
2. Dropping a file whose name is taken in the folder by a different file: the copy gets " (2)", the original stays.
   Dropping a file that is already in the folder: no copy. Test in Task 1.
3. A repro deleted in Finder while the screen shows: the next refresh drops the row; a selected row that vanished
   clears the selection without a crash. Test in Task 2.
4. Delete then Undo before the snackbar ends: the file is untouched; Delete then leaving the screen commits it.
   Test in Task 2.
5. Hundreds of repros: summaries load off the main thread, the list shows rows before pictures arrive. Test in Task 1
   (the read runs on the given dispatcher; pictures are lazy).

---

### Task 1: ReproLibrary and import

**Files:**
- Create: `feature/repro/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/repro/library/ReproLibrary.kt`,
  `.../repro/library/ReproImport.kt`
- Modify: `composeApp/.../di/AppModule.kt` (bind `ReproLibrary`)
- Test: `feature/repro/src/jvmTest/.../repro/library/ReproLibraryTest.kt`, `ReproImportTest.kt`

**Interfaces:**
- Produces:
  - `data class ReproSummary(file: Path, modified: Instant, bytes: Long, phone: String?, savedAtMs: Long?,
    lengthMs: Long?, note: String?, parts: List<String>, crash: Boolean, hasScreenshot: Boolean,
    marks: List<TimelineMark>, unreadable: Boolean)` — `parts` like `"Video"`, `"Steps 14"`, `"Network 38"`.
  - `class ReproLibrary(dir: Path, scope: CoroutineScope, io: CoroutineDispatcher = Dispatchers.IO, trash: TraceTrash
    = TraceTrash.System)`: `val entries: StateFlow<List<ReproSummary>>` (newest first by `savedAtMs`, else modified);
    `fun refresh()`; `suspend fun screenshot(file: Path, heightPx: Int): ImageBitmap?`; `fun delete(file: Path)`.
  - `fun importRepro(file: Path, dir: Path): Path` in `ReproImport.kt`: returns `file` itself when already in `dir`,
    else copies to `dir/<name>` or `dir/<stem> (2).vwrrepro`, `(3)`, … .

- [ ] **Step 1: Failing tests.** `ReproLibraryTest`: `listsNewestFirstWithSummary` (two repros written with
  `ReproWriter` from PR2's test fixtures; phone, note, length, parts and `hasScreenshot` read back);
  `crashFlagFromLog` (logcat.txt containing `FATAL EXCEPTION` → `crash`); `damagedFileIsListedUnreadable` (a text
  file named `x.vwrrepro` → `unreadable = true`, others still listed); `unchangedFileIsNotReadAgain` (a counting
  reader is called once across two refreshes); `deleteRemovesTheRow`.
  `ReproImportTest`: `fileInTheFolderIsNotCopied`; `takenNameGetsANumber`; `copyKeepsTheOriginal`.
- [ ] **Step 2: Run** `:feature:repro:jvmTest --tests '*ReproLibrary*' --tests '*ReproImport*'`. Expected: compile
  failure.
- [ ] **Step 3: Implement.** Read with `ZipFile`: `manifest.json` (ignoreUnknownKeys), `steps.json` count,
  `network.har` entry count, `logcat.txt` streamed for the crash strings; marks from `ReproTimeline`'s rules
  (steps, crash, failed requests). Cache `Map<Path, Pair<FileTime, ReproSummary>>`. Bind in `AppModule` with
  `BugReportSaveDir.path.parent`.
- [ ] **Step 4: Run** the same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(repro): the repro library`.

### Task 2: ReprosScreen

**Files:**
- Create: `feature/repro/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/repro/library/ReprosScreen.kt`,
  `ReprosState.kt`
- Test: `feature/repro/src/jvmTest/.../repro/library/ReprosScreenTest.kt`

**Interfaces:**
- Consumes: `ReproLibrary`, `ReproWindows.open`, `MacroDrafts` (through PR3's `rememberOpenAsMacro`, made internal
  to the module), `revealInFolder`, `rememberShareLauncher`.
- Produces: `@Composable fun ReprosScreen(state: ReprosState, entries: List<ReproSummary>, panes: ListDetailPanes,
  onOpen: (Path) -> Unit, onOpenFile: () -> Unit, motion: Boolean)`; `class ReprosState` (selection, query, pending
  delete with Undo).

- [ ] **Step 1: Failing tests** (scene tests, `motion = false`): `rowsShowPhoneNoteAndChips` (Crash chip, "+2");
  `groupsByDay` ("Today", "Yesterday", "Dec 18" with a fixed clock); `searchFilters` and the no-match line;
  `emptyStateSaysHowToAdd`; `narrowPushesTheDetail` (at 520 a row click shows "Back to list" and the detail title;
  Back returns); `wideShowsBoth` (1000: list and detail side by side); `deleteHidesThenUndoKeeps`;
  `vanishedSelectionClears`; `nothingIsSqueezed` at 360/520/700/1000 (primary action "Open…" inside the window).
- [ ] **Step 2: Run** `:feature:repro:jvmTest --tests '*ReprosScreen*'`. Expected: compile failure.
- [ ] **Step 3: Implement** per the mockup: picture rows (96 px tall screenshot, plain tile while loading or
  without one), `SelectionHighlight`, day headers, search field + Open… (icon only under 400 dp list width), detail
  with screenshot + play button (opens), note, a timeline strip (marks only), parts grid, and the action row in a
  `FlowRow` (Open, Open as macro, Show in folder, Share, Delete).
- [ ] **Step 4: Run** the same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(repro): the Repros screen`.

### Task 3: Rail, drop and picker copy in

**Files:**
- Modify: `core/ui/.../navigation/TopLevelRoute.kt` (`Repros` after `Traces`), `composeApp/.../ui/App.kt` (label,
  icon, host `ReprosScreen`, refresh on show, `reprosPanes`), `repro/open/ReproFileDrop.kt` and App's Open repro…
  picker (both call `importRepro` then `library.refresh()` then `reproWindows.open`, with the copy-in toast when a
  copy was made), `ReproSaver` callers (refresh after a save).
- Test: `composeApp/src/jvmTest/.../ui/AppNavigationTest.kt` (rail order), `ui/NarrowWidthsTest.kt` (Repros row),
  `ReproFileDropTest` (a drop from elsewhere is copied in, then opened).

- [ ] **Step 1: Failing tests** as listed; `RailDirectionTest` and `TopLevelNavigatorTest` updated for the new order.
- [ ] **Step 2: Run** `:composeApp:jvmTest --tests '*AppNavigation*' --tests '*NarrowWidths*' --tests '*RailDirection*'
  --tests '*TopLevelNavigator*' :feature:repro:jvmTest --tests '*ReproFileDrop*'`. Expected: failures.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(repro): Repros on the rail; dropped repros are copied in`.

### Task 4: Docs, suite, hand check

- [ ] **Step 1:** README "### Repros": a paragraph on the Repros tab and copy-in.
- [ ] **Step 2: Run** full `jvmTest`, then `:composeApp:jvmTest -Pscreenshots --tests '*Screenshot*'`. Expected: all
  pass (xml counts).
- [ ] **Step 3: Commit** `docs(repro): the Repros tab`; launch
  `./gradlew :composeApp:run -PdevLabel="Repro: Repros tab"` for the user's hand check.
