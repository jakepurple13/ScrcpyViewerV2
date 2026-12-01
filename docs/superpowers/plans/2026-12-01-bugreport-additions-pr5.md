# Bug Report Additions PR 5 (More for existing screens) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extend the existing screens: more Overview facts and a link to Report health; why processes ended and the system health log on Crashes; decoded protobuf tombstones; jump to one specific crash; a page per app; the previous boot's kernel log; and readable trees for `proto/*.proto` and `visible_windows.zip` in Files.

**Architecture:** New parsers in `bugreport/sections/` (ExitInfo, protobuf tombstones), additions to Overview/Crashes/Apps/KernelLog/Files parsers and screens, and a per-app aggregator that reuses data other sections already parse (looked up through `ReportViewModel.settled(section)` so nothing is parsed twice). Protobuf via Wire (user's pick A1) with schemas vendored from AOSP.

**Tech Stack:** Kotlin 2.3.21, Compose Multiplatform 1.12.2, Wire (Square) Gradle plugin + runtime, kotlin.test.

**Spec:** `docs/superpowers/specs/2026-12-01-bugreport-additions-design.md` (section "More for existing screens (PR 5)", "Protobuf (A1)"). Mockup: https://claude.ai/artifact/Q3L6dzELYzhHGMRuwt2dzE (Overview, Crashes, Apps › app pages).

## Global Constraints

- Branch `pr/additions-5-screens` from `feat/bugreport-additions` after PR #117 merges; PR targets `feat/bugreport-additions`.
- These screens were reworked by the polish PR (#112). Keep its look and behavior: Overview grouped fact cards (Device, Software, Battery, This report) built on `FactCard`/`FactRow`; Crashes colors (`crashTypeColors`), filter chips, grouping by time/app, fold rules; Apps filter chips and letter tiles; Kernel log level colors and the shared wrap toggle.
- Values in several dumpsys priority blocks: the LAST block that has the value wins (latest snapshot).
- Private details stay hidden in parsed sections (account names, MAC/IP, phone numbers); a per-app page shows package names and app-level data only.
- Repo `CLAUDE.md`: task-screen pattern for list/detail (`AdaptiveListDetail`, two panes from 840 dp, push below with "Back to list"); narrow scene tests at 360/520/700/1000; NarrowWidthsTest entries; `layoutSpring()`; `LocalReduceMotion` in tests.
- Sample reports for probes: NUU `bugreport-X6P_S-SP1A.210812.016-2026-12-01-04-06-31.zip`, A15 `dumpstate-2026-11-30-17-28-24.zip` in `~/Downloads/Scrcpy Vwr/Bug reports/`. Never commit them or anything cut from their `.pb`/`proto/` files; protobuf fixtures are built in tests with Wire's generated encoders.
- One subagent at a time. Commit trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. A `.pb` tombstone that also has a text twin (`tombstone_05` and `tombstone_05.pb`) shows once, not twice.
2. A corrupt or truncated `.pb` / `.proto` file: a "Couldn't read this file" row, never a crash of the section.
3. An app with no data in any section: the app page says so plainly instead of empty cards.
4. Exit-info with hundreds of entries (NUU has 651): the Crashes screen stays responsive (summary bars, not 651 rows).
5. Jumping to a crash from Timeline or an app page when the crash filter is set to another type: the filter clears so the crash is visible, the list scrolls to it and it expands.

---

### Task 1: Overview additions

**Files:** `bugreport/sections/Overview.kt`, `ui/bugreport/sections/OverviewScreen.kt`, `ui/bugreport/ReportWindow.kt`; tests `OverviewTest.kt`, the Overview scene test.

**Interfaces:** `Overview` gains `fingerprint: String?`, `kernel: String?`, `baseband: String?`, `bootloader: String?`, `carrier: String?`, `verifiedBoot: String?` (e.g. "Green · locked"), `bootReason: String?`, `display: String?` ("720 × 1560 · 60 Hz"), `chip: String?` ("mt6761 · 8 cores"). `OverviewScreen` gains `missing: Int` and `onOpenHealth: () -> Unit`.
Sources: report header (`Build fingerprint:`, `Kernel: Linux version 4.19.191 …` → "4.19.191", `Radio:` → baseband, `Bootloader:` ("unknown" → null), `Network:` (empty → null)); kernel command line / bootconfig in the header (`androidboot.verifiedbootstate=green`, `androidboot.vbmeta.device_state=locked`, `androidboot.bootreason=reboot`, `androidboot.hardware=mt6761`, `maxcpus=8`) — also the props `ro.boot.verifiedbootstate`, `ro.boot.bootreason`/`sys.boot.reason`, `ro.boot.hardware`; display from `dumpsys display` (reuse Graphics' display parsing — don't duplicate); cores reuse CPU's core-count logic.
Placement: Software card gets Fingerprint (monospace, wraps), Kernel, Baseband, Bootloader, Verified boot; Device card gets Chip, Display, Carrier; This report card gets Last boot reason. A "N parts missing" pill under the found cards when Report health has problems, opening Report health.
- [ ] Tests: NUU header lines → kernel "4.19.191", baseband "MOLY.LR12A.R3.MP.V218.3.P16", bootloader null, carrier "Verizon Wireless", verified boot "Green · locked", boot reason "reboot", chip "mt6761 · 8 cores", display "720 × 1560 · 60 Hz"; A15 (bootconfig form `androidboot.verifiedbootstate = "green"`, `Network: ,` → null, `Bootloader: A156U1UESCEZG1`); scene at 4 widths (long fingerprint wraps, nothing squeezed); missing pill shows 5 for NUU-shaped health and opens Report health; hidden when 0.
- [ ] Commit `feat(bugreport): more device and build facts on Overview`.

### Task 2: Why processes ended + system health log (Crashes)

**Files:** create `bugreport/sections/ExitInfo.kt`; modify `CrashesScreen.kt` (two summary cards below the controls), `ReportViewModel.kt`, `ReportWindow.kt`; tests `ExitInfoTest.kt`, Crashes scene test.

**Interfaces:**
```kotlin
data class ProcessExit(val pkg: String, val process: String, val atMillis: Long?, val reason: String, val subreason: String?, val description: String?, val pssKb: Long?)
data class ExitSummary(val exits: List<ProcessExit>, val byReason: List<Pair<String, Int>>)
fun readExitInfo(file: BugReportFile, zone: ZoneId): ExitSummary?
```
Source: `dumpsys activity exit-info` blocks inside `dumpsys activity` (`  package: <pkg>` then `        ApplicationExitInfo #N:` with `timestamp=2026-11-30 17:22:47.580`, `process=…`, `reason=13 (OTHER KILLS BY SYSTEM)`, `subreason=4 (TRIM EMPTY)`, `description=empty for 2070s`, `pss=251MB`). Reason labels in plain words: EXIT_SELF "Exited itself", LOW_MEMORY "Low memory", SIGNALED "Killed by a signal", ANR "Not responding", CRASH "Crashed", CRASH_NATIVE "Native crash", USER_REQUESTED "Stopped by the user", OTHER KILLS BY SYSTEM "Trimmed by the system", others title-cased. Dropbox: reuse `readDropbox` and count by tag, newest time per tag.
Screen: below the crash list controls, two cards (collapsible, start collapsed when there are crashes, expanded when there are none): "Why processes ended" (bars by reason, total in the title) and "System health log" (bars by dropbox tag with the latest time). Clicking a reason bar filters nothing for now (YAGNI). Cards follow the polish spacing.
- [ ] Tests: NUU-shaped fixture with 3 packages and mixed reasons → counts; `reason=0 (UNKNOWN)` → "Other"; probe: NUU total ≈ 651 and ANR count 2, A15 parses; scene at 4 widths; collapsed/expanded defaults; motion test for expand (strictly between, then settled).
- [ ] Commit `feat(bugreport): why processes ended and the system health log`.

### Task 3: Protobuf tombstones (Wire)

**Files:** `gradle/libs.versions.toml`, `composeApp/build.gradle.kts` (Wire plugin + runtime for jvmMain; generate Kotlin into the jvm source set), create `composeApp/src/jvmMain/proto/tombstone.proto` (vendored from AOSP `system/core/debuggerd/proto/tombstone.proto`, with its license header), modify `bugreport/sections/Crashes.kt`; tests `ProtoTombstoneTest.kt`.

Use the newest stable Wire 5.x (check Maven Central; pick a release at least two weeks old). Generate only the needed messages. The packaged app must still build: run `./gradlew :composeApp:packageDistributionForCurrentOS` (or the project's equivalent from README "Releasing") once and confirm no new JVM module is needed.
Decode each `FS/data/tombstones/tombstone_NN.pb` whose text twin `tombstone_NN` is missing (or always decode `.pb` and drop the text one — builder's call, but each crash appears once) into a `CrashEvent(type = Native, pkg = command line / process name, message = "signal N (NAME), code …" from the signal info, trace = backtrace frames of the crashing thread formatted like the text tombstone `#00 pc 0000… /path (symbol+off)`, at = timestamp, source = ZipEntry(name))`. Corrupt `.pb` → skipped with a logged warning, never a thrown error.
- [ ] Tests: encode a Tombstone with Wire's generated adapter (signal SIGSEGV, 3 frames, timestamp) into a fixture zip → one Native CrashEvent with those values; text + pb twins → one event; corrupt bytes → no event, no throw; probe: NUU has 32 `.pb` with 32 text twins → still 32 native crashes total (no duplicates); A15 decodes.
- [ ] Commit `feat(bugreport): read protobuf tombstones`.

### Task 4: Jump to one crash

**Files:** `ReportViewModel.kt` (`var crashFocus: CrashEvent?`; `fun goCrash(e: CrashEvent)` clears `crashFilter` if it hides `e`, sets focus, goes to Crashes), `CrashesScreen.kt` (on a new focus: scroll to the row, expand it, flash its outline once like the existing `FlashOutline`, then clear focus), `ReportWindow.kt` (Timeline crash rows call `vm.goCrash(e)`; Overview found cards unchanged); tests in Crashes scene test and ReportViewModelTest.
- [ ] Tests: focus a crash far down the list at 360 and 1000 → it is on screen and expanded; focus with another type filter set → filter cleared; grouping by app still finds it; reduce motion → no flash animation, still expanded.
- [ ] Commit `feat(bugreport): open one crash from Timeline`.

### Task 5: A page per app

**Files:** create `bugreport/sections/AppDetail.kt` (aggregator), `ui/bugreport/sections/AppDetailScreen.kt`; modify `AppsScreen.kt` (wrap in `AdaptiveListDetail(listMinWidth = 300.dp, listPreferredWidth = 360.dp)`, row click pushes), `ReportViewModel.kt` (`fun appDetail(pkg): StateFlow<SectionState<AppDetail>>` built from `settled()` data of Graphics, Memory, Battery, KeptAwake, Network, Timeline crashes, ExitInfo, plus `dumpsys package` permissions and `dumpsys appops` for that package), `ReportWindow.kt`; tests `AppDetailTest.kt`, `AppDetailSceneTest.kt`, NarrowWidthsTest.

**Interfaces:**
```kotlin
data class AppPermission(val name: String, val granted: Boolean)
data class AppOp(val op: String, val mode: String)
data class AppDetail(val app: AppInfo, val crashes: List<CrashEvent>, val exits: List<ProcessExit>, val jank: AppJank?, val pssKb: Long?, val memoryKills: Int, val batteryPercent: Double?, val wakeLocks: List<WakeLock>, val alarms: Int?, val dataBytes: Long?, val permissions: List<AppPermission>, val appOps: List<AppOp>)
fun buildAppDetail(app: AppInfo, …sources…): AppDetail
```
Matching: package equals, or process starts with `"$pkg:"`; names resolved through UidNames already. Screen (mockup Apps › app): header (letter tile, package, version, Back to list when pushed), "found" cards (crashes · ANRs, janky %, last exit reason) that jump to Crashes (`goCrash`) / Graphics / Timeline, then cards "From the report" (exits, wake locks, alarms, data use, memory PSS, battery %), "Permissions" (granted/denied pills; runtime permissions first; collapsible after 12), "App ops" (non-default modes only). An app with nothing: "This report has no activity for <pkg>."
- [ ] Tests: aggregator with fixture data for `com.gabb.services` (jank 78/216, exit removed-with-task, 1 wake lock) → fields; process `pkg:remote` counted for `pkg`; permissions parse (`android.permission.ACCESS_FINE_LOCATION: granted=true`) and appops (`RUN_IN_BACKGROUND: mode=ignore`); scene: list → push → back at 360/520/700, two panes at 1000; empty app message; found card click calls goCrash; NarrowWidthsTest entry.
- [ ] Commit `feat(bugreport): a page per app`.

### Task 6: Previous boot kernel log + Files trees

**Files:** `KernelLog.kt`/`KernelLogScreen.kt` (tabs "This boot" / "Previous boot" from `LAST KMSG` — NUU `(/sys/fs/pstore/console-ramoops-0)`, A15 `(/proc/last_kmsg)`; segmented control, tab hidden when absent); `FilesScreen.kt` (`.proto` and `visible_windows.zip` get an "Open as tree" action instead of Reveal); create `ui/bugreport/sections/FileTreeScreen.kt` (a pushed detail inside Files using the same `AdaptiveListDetail` pattern, or a dialog-sized pane — builder's call following CLAUDE.md); proto decoding: Wire with vendored AOSP schemas for the dump protos present in the samples (`proto/activity*.proto`, `proto/window*.proto`, `proto/SurfaceFlinger*.proto`, `proto/input_method*.proto`, `proto/incident_report.proto`, A15 `statusbar.proto`, `netstats.proto`). If the import closure of those schemas grows past ~40 `.proto` files or Wire can't compile them, fall back for `proto/*` to a schema-less tree (field numbers + wire types + strings) and say so in the report; tombstones keep their schema. `visible_windows.zip` reuses `readVisibleWindows` and the Running tree rows.
- [ ] Tests: last-kmsg tab presence/absence; previous boot lines colored by level; tree for a small encoded proto fixture; corrupt proto → message row; Files action label per type; scene at 4 widths; NarrowWidthsTest entry.
- [ ] Commit `feat(bugreport): previous boot kernel log and readable proto files`.

### Task 7: Full check, hand check, PR

- [ ] Package tests + NarrowWidthsTest + both probes (skipped="0"); package build once (Wire).
- [ ] Hand check list for the user (Overview facts and missing pill, Crashes cards, a decoded tombstone, Timeline → crash jump, app pages for `com.gabb.services` and a system app, previous boot log, a proto tree, narrow window).
- [ ] After OK: PR into `feat/bugreport-additions`, merge on green CI.
