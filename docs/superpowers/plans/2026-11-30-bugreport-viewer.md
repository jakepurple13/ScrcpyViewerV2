# Bug Report Viewer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Take Android bug reports from connected devices or open `.zip` reports from disk, and read each one in its own window with readable sections, the Android Studio style Logcat filter, and a raw text window.

**Architecture:** A non-UI `bugreport` package opens the zip, extracts the main text file to a cache folder, and builds a byte-offset section index in one pass; each section parser reads only its own byte range on demand. A `BugReportJobs` singleton runs `bugreportz -p` + `adb pull` per device. A `BugReportWindows` singleton owns the open report windows (hosted in `Main.kt` like mirror windows), raw text windows and the Recent list. UI lives in `ui/bugreport`, reusing the Logcat filter field, parser and suggestions.

**Tech Stack:** Kotlin, Compose Multiplatform Desktop (Nucleus / Tao windows), Koin annotations (`@Singleton`, `@KoinViewModel`), kotlinx.coroutines, `java.util.zip`, `RandomAccessFile`, JUnit + `ImageComposeScene` scene tests.

**Spec:** `docs/superpowers/specs/2026-11-30-bugreport-viewer-design.md` (approved 2026-11-30). Mockup: https://claude.ai/artifact/Tea9zp4HpuvgnarAnScJPp. Read both before any UI task.

## Global Constraints

- Repo `CLAUDE.md` applies to every UI task: test at 360, 520, 700 and 1000 dp; `layoutSpring()` for size/position; `LocalReduceMotion.current` (never `systemReducesMotion()` outside a window root); clamp animated sizes with `coerceAtLeast(0)`; no `Cursor.MOVE_CURSOR`; pass `motion` / `LocalReduceMotion` explicitly in tests.
- Android 7 (SDK 24) and newer only. Disabled reason copy: "Bug reports need Android 7 or newer."
- Save folder: `~/Downloads/Scrcpy Vwr/Bug reports/`, file name = the zip name the device reported.
- Report window: 1000 × 700 dp at open, minimum 360 × 400, each new one +32 dp right and down from the last. Raw text window: 900 × 640 dp, minimum 360 × 360. Nothing about either is saved.
- One window per report file; one raw text window per (report, file). Re-opening focuses and flashes.
- Recent: last 10 report paths, newest first, missing files dropped.
- Sidebar order: Overview, Crashes & ANRs, Logcat, Battery, Memory, Properties, Files, Apps, Kept awake, Network, Storage, Heat, Kernel log.
- Parsers never throw on unknown text: unknown lines are skipped; a missing source gives `null`, shown as "Not in this report".
- The live Logcat tab's behavior and suggestions must not change (no `buffer:` there).
- All copy is verbatim from the spec where the spec gives it.
- The main window closing quits the app (`shutdown::request`); report and raw text windows close with it. (The spec's "closing the main window doesn't close report windows" does not apply: the app has no such state.)
- One Gradle run at a time on this machine (parallel Gradle OOMs). Test command: `./gradlew :composeApp:jvmTest --tests '<pattern>'` from the worktree root.

## Review Focus

1. **A zip that isn't a bug report, or a truncated/corrupt one.** Expect the "This file isn't a bug report Scrcpy Vwr can read." error and no window, never a crash. Test in Task 1.
2. **Device unplugged mid-collection, and Cancel during the pull.** Expect the disconnect message, no partial file left in the save folder, and the device free for a new job. Tests in Task 7.
3. **OEM and version format drift** (Samsung adds sections, logcat lines with `-v uid` carry an extra uid column, missing dumpsys services). Expect sections to fall back to "Not in this report", logs to parse both with and without uid. Tests in Tasks 2, 4, 5 and 6.
4. **Huge files:** a 150 MB main file and 300,000+ log lines. Expect the window shown within about a second (index pass only), filtering off the UI thread and cancellable, memory per window well under 100 MB. Test in Task 4 (synthetic 300,000-line index stays under 16 MB of arrays).
5. **Two jobs at once:** a second request for the same device is refused with "A bug report is already running on <device>"; a second device runs in parallel. Test in Task 7.

---

## File Structure

Non-UI (`composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/bugreport/`):
- `BugReportFile.kt` — open zip, validate, extract main text to cache, header, entry list, section index, byte-range reads.
- `SectionIndex.kt` — `Section`, index builder (one streaming pass).
- `sections/Overview.kt`, `sections/Properties.kt` — header + properties + battery when taken.
- `sections/Crashes.kt` — crash, ANR, tombstone events.
- `sections/Battery.kt`, `sections/Memory.kt`, `sections/KeptAwake.kt` — batterystats / meminfo / alarm parsers.
- `sections/Apps.kt`, `sections/Network.kt`, `sections/Storage.kt`, `sections/Heat.kt`, `sections/KernelLog.kt`.
- `ReportLog.kt` — compact logcat index, pid→package map, line reads, filter pass.
- `ReportSearch.kt` — whole-report search counts.
- `BugReportCapture.kt` — `bugreportz` output parsing.
- `BugReportJobs.kt` — per-device job runner (`@Singleton`).
- `BugReportWindows.kt` — open report/raw windows, focus requests, Recent (`@Singleton`).
- `TextLineIndex.kt` — line-offset index for the raw text window.

Logcat (existing, `logcat/`): `LogcatQuery.kt`, `QuerySuggestions.kt` gain an opt-in `buffer:` key.

UI (`ui/bugreport/`): `ReportWindow.kt`, `ReportSidebar.kt`, `ReportToolbar.kt`, `sections/*Screen.kt`, `ReportLogcatScreen.kt`, `RawTextWindow.kt`, `ReportsScreen.kt`, `TakeReportDialog.kt`, `ReportEntryPoints.kt`.

Modified: `Main.kt`, `ui/App.kt`, `ui/navigation/TopLevelNavigation.kt`, `ui/mirror/logcat/LogcatFilterField.kt`, `ui/mirror/logcat/LogcatController.kt`, `ui/mirror/ActionTiles.kt`, `ui/mirror/QuickActions.kt`, tray popup files, `ui/devices/*` detail pane, `state/AppSettings.kt`.

Tests mirror these under `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/bugreport/` and `.../ui/bugreport/`. Fixtures: `composeApp/src/jvmTest/resources/bugreport/` (trimmed text snippets, no personal data). Tests build fixture zips at runtime with `ZipOutputStream` via a shared helper `bugreport/FixtureZip.kt` (Task 1).

---

### Task 1: Open a report zip and index its sections

**Files:**
- Create: `bugreport/BugReportFile.kt`, `bugreport/SectionIndex.kt`
- Test: `jvmTest/.../bugreport/BugReportFileTest.kt`, `jvmTest/.../bugreport/FixtureZip.kt`, `jvmTest/resources/bugreport/main-small.txt`

**Interfaces:**
- Produces:
  - `class NotABugReport(message: String) : Exception(message)` with message "This file isn't a bug report Scrcpy Vwr can read."
  - `data class Section(val title: String, val command: String?, val start: Long, val end: Long)` (byte offsets in the main text, header line excluded).
  - `data class ReportHeader(val takenAt: LocalDateTime?, val build: String?, val fingerprint: String?, val uptime: String?)`
  - `data class ZipItem(val name: String, val size: Long)`
  - `class BugReportFile private constructor(...) : AutoCloseable` with `val zipPath: Path`, `val mainName: String`, `val header: ReportHeader`, `val sections: List<Section>`, `val items: List<ZipItem>`, `fun section(title: String): Section?` (prefix match on title, case-insensitive), `fun dumpsys(service: String): Section?`, `fun lines(s: Section): Sequence<String>`, `fun text(s: Section): String`, `fun entryText(name: String): String?` (small zip entries like ANR/tombstone), `fun extract(name: String, dir: Path): Path`, `companion suspend fun open(zip: Path, cacheDir: Path): BugReportFile` (runs on `Dispatchers.IO`).
  - `fun buildSectionIndex(input: InputStream): Pair<ReportHeader, List<Section>>`

- [ ] **Step 1: Write the failing tests** in `BugReportFileTest`:
  - `opensFixtureAndFindsSections`: a zip with `main_entry.txt` = `bugreport-x.txt`, `version.txt` = `2.0`, and `bugreport-x.txt` from `main-small.txt`. `header.takenAt == LocalDateTime.of(2026,11,30,11,42,7)`; `section("SYSTEM PROPERTIES")!!.command == "getprop"`; `dumpsys("batterystats")` non-null; `lines(section("SYSTEM PROPERTIES")!!).first() == "[ro.product.model]: [SM-A156U1]"`.
  - `dumpsysSplitsOnDumpOfService`: `text(dumpsys("meminfo")!!)` contains `Total PSS by process` and not `DUMP OF SERVICE`.
  - `rejectsZipWithoutMainEntry`: zip with only `foo.txt` → `assertFailsWith<NotABugReport>`.
  - `rejectsTruncatedZip`: first 200 bytes of a valid fixture zip → `NotABugReport`.
  - `rejectsPlainTextFile`: a `.txt` path → `NotABugReport`.
  `main-small.txt` holds a `== dumpstate: 2026-11-30 11:42:07` header, `Build:`, `Build fingerprint:`, `Uptime:` lines, then `------ SYSTEM PROPERTIES (getprop) ------`, a `------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------` with 6 lines across `--------- beginning of main` / `system` / `crash`, `------ KERNEL LOG (dmesg) ------`, and `------ DUMPSYS (/system/bin/dumpsys) ------` containing `DUMP OF SERVICE batterystats:`, `DUMP OF SERVICE meminfo:` blocks separated by the 79-dash line. Each section ends with `------ 0.012s was the duration of '<TITLE>' ------`.

- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*BugReportFileTest'` → FAIL (unresolved references).

- [ ] **Step 3: Implement.** One streaming pass over the main entry counting bytes (read with a `BufferedInputStream`, split on `\n` yourself so offsets stay exact). A line matching `^------ (.+?) \((.*)\) ------$` opens a section; a line matching `^------ .* was the duration of '.*' ------$` closes it; inside DUMPSYS, `^DUMP OF SERVICE (\S+?):$` opens a child section titled `DUMPSYS <name>`. Extract the main entry to `cacheDir/<sha1 of zip path + mtime>/<mainName>` once (reuse if present) and read ranges with `RandomAccessFile`. Wrap every `ZipException`/`EOFException`/missing entry in `NotABugReport`. Cache dir: `DataDir.path.resolve("bugreports-cache")` (wired in Task 8).

- [ ] **Step 4: Run** the same command → PASS.

- [ ] **Step 5: Commit** `feat(bugreport): open report zips and index sections`

---

### Task 2: Overview, Properties and Files data

**Files:**
- Create: `bugreport/sections/Properties.kt`, `bugreport/sections/Overview.kt`
- Test: `jvmTest/.../bugreport/sections/OverviewTest.kt`

**Interfaces:**
- Consumes: `BugReportFile` (Task 1).
- Produces:
  - `fun parseProperties(lines: Sequence<String>): Map<String, String>` (`[key]: [value]`, multi-line values joined with `\n`).
  - `data class Overview(val deviceName: String, val model: String?, val software: String?, val build: String?, val securityPatch: String?, val uptime: String?, val batteryLevel: Int?, val batteryTempC: Double?, val sdk: Int?)`
  - `fun readOverview(file: BugReportFile, props: Map<String, String>): Overview` — `deviceName` = `ro.product.marketname` ?: `ro.product.model` ?: "Android device"; software = "Android <release>" plus " · One UI x.y" when `ro.build.version.oneui` is set (format 60100 → "6.1"); battery from `dumpsys battery` (`level:`, `temperature:` tenths °C).

- [ ] **Step 1: Write the failing tests**: properties fixture → `props["ro.build.version.sdk"] == "34"`; a multi-line value parses whole; `readOverview` on the Task 1 fixture gives `software == "Android 14 · One UI 6.1"`, `batteryLevel == 62`, `batteryTempC == 31.0`; with no `DUMPSYS battery` section, `batteryLevel == null`; garbage lines in getprop are skipped.
- [ ] **Step 2: Run** `--tests '*OverviewTest'` → FAIL.
- [ ] **Step 3: Implement** both functions.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): overview and properties parsing`

---

### Task 3: Crashes & ANRs

**Files:**
- Create: `bugreport/sections/Crashes.kt`
- Test: `jvmTest/.../bugreport/sections/CrashesTest.kt`, resources `anr-sample.txt`, `tombstone-sample.txt`

**Interfaces:**
- Consumes: `BugReportFile`, `parseThreadtime`/`TraceFolder` from `logcat/`.
- Produces:
  - `enum class CrashType { Crash, Anr, Native }`
  - `data class CrashEvent(val type: CrashType, val at: LocalDateTime, val pkg: String, val message: String, val trace: List<String>, val source: CrashSource)`
  - `sealed interface CrashSource { data class MainText(val byteOffset: Long) : CrashSource; data class ZipEntry(val name: String) : CrashSource }` (used by "Open in raw text" to land on the right line).
  - `fun readCrashes(file: BugReportFile, year: Int): List<CrashEvent>` newest first.
  - `fun isOwnLine(line: String, pkg: String): Boolean` (frame's class starts with the package; reuse `isOwnFrame` logic).

- [ ] **Step 1: Write the failing tests**: crash buffer with one FATAL EXCEPTION → one `Crash` with `pkg == "com.example.shop"`, message `IllegalStateException: Fragment CartFragment not attached to a context.`, trace has the `CartFragment.kt:141` line, source is `MainText` at the header line's offset; `FS/data/anr/anr_2026-11-30-11-40-15-412` → one `Anr` (pkg from `Cmd line:`, message from `Subject:`); `FS/data/tombstones/tombstone_03` (text) → `Native` with `signal 11 (SIGSEGV)` message; `.pb` tombstones ignored; result sorted newest first; a report without any → empty list.
- [ ] **Step 2: Run** `--tests '*CrashesTest'` → FAIL.
- [ ] **Step 3: Implement.** Crashes from the `crash` buffer part of SYSTEM LOG (fold with `TraceFolder`); ANRs from `FS/data/anr/*` text entries; native from `FS/data/tombstones/tombstone_*` without `.pb`.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): crash, ANR and tombstone parsing`

---

### Task 4: Report log index and `buffer:` filter key

**Files:**
- Create: `bugreport/ReportLog.kt`
- Modify: `logcat/LogcatQuery.kt`, `logcat/QuerySuggestions.kt`
- Test: `jvmTest/.../bugreport/ReportLogTest.kt`; extend `jvmTest/.../logcat/LogcatQueryTest.kt`, `QuerySuggestionsTest.kt`

**Interfaces:**
- Consumes: `BugReportFile`, `LogcatLine`, `LogLevel`.
- Produces:
  - `enum class LogBuffer(val word: String) { Main("main"), System("system"), Crash("crash"), Events("events"), Radio("radio") }`
  - `class ReportLog` with `val size: Int`, `fun level(i: Int): LogLevel`, `fun pid(i: Int): Int`, `fun tid(i: Int): Int`, `fun timeMillis(i: Int): Long`, `fun tag(i: Int): String`, `fun pkg(i: Int): String?`, `fun buffer(i: Int): LogBuffer`, `fun line(i: Int): LogcatLine` (reads the message from disk), `fun entry(i: Int): LogcatEntry` (with folded trace, `receivedAtMillis = timeMillis(i)`), `val packages: Set<String>`, `val tags: Map<String, Int>`, `val takenAtMillis: Long`, `suspend fun filter(query: LogcatQuery, mine: String?, search: String): IntArray` (indexes passing, off the UI thread, cooperative cancel every 4,096 lines), `companion suspend fun build(file: BugReportFile): ReportLog`.
  - `LogcatQuery.parse(text: String, reportKeys: Boolean = false)`: with `reportKeys`, `buffer` is a valid key (bad value hint: "buffer: expects main, system, crash, events or radio."); unknown-key hint then lists "tag:, package:, message:, level:, age:, is: or buffer:". Without it, behavior is unchanged.
  - `EntryInfo(pkg, process, buffer: String? = null)`; a `buffer` term matches `info.buffer == value`.
  - `SuggestionContext(..., buffers: Set<String>? = null)`: non-null adds key `buffer:` ("main, system, crash, events or radio") and its values.

- [ ] **Step 1: Write the failing tests**:
  - `LogcatQueryTest.bufferKeyOnlyInReports`: `parse("buffer:crash").error` starts with "Unknown key"; `parse("buffer:crash", reportKeys = true).error == null` and it matches an entry with `EntryInfo(..., buffer = "crash")` only; `parse("buffer:nope", true).error == "buffer: expects main, system, crash, events or radio."`.
  - `QuerySuggestionsTest.bufferSuggestedOnlyWithBuffers`: `suggest("buf", 3, ctx)` empty for a ctx without buffers, has `buffer:` with buffers.
  - `ReportLogTest`: fixture lines with and without the uid column both parse; `--------- beginning of crash` sets `buffer(i) == Crash`; EVENT LOG lines are `Events`; `pkg` comes from `Start proc 18402:com.example.shop/u0a231` and from the `PROCESSES AND THREADS` `ps` table, unknown pid → null; `filter(parse("age:2m"), …)` counts back from `takenAtMillis`; `filter` with `package:mine` uses `mine`.
  - `ReportLogTest.compactIndex`: build from a synthetic 300,000-line SYSTEM LOG; assert `size == 300_000` and the index's retained arrays sum to < 16 MB (expose `internal val indexBytes: Long`).
- [ ] **Step 2: Run** `--tests '*ReportLogTest' --tests '*LogcatQueryTest' --tests '*QuerySuggestionsTest'` → new tests FAIL.
- [ ] **Step 3: Implement.** Parallel primitive arrays (`LongArray` offsets, `ByteArray` level/buffer, `IntArray` pid/tid/tag id/pkg id, `LongArray` time); interned tag and package tables. Messages are re-read from the extracted file by offset; `filter` reads a message only when a term or `search` needs it. Year for timestamps from `header.takenAt`.
- [ ] **Step 4: Run** → PASS, and the full `--tests '*Logcat*'` still passes.
- [ ] **Step 5: Commit** `feat(bugreport): compact report log index and buffer: key`

---

### Task 5: Battery, Memory and Kept awake data

**Files:**
- Create: `bugreport/sections/Battery.kt`, `Memory.kt`, `KeptAwake.kt`
- Test: `jvmTest/.../bugreport/sections/BatteryMemoryAwakeTest.kt` (+ trimmed `batterystats-sample.txt`, `meminfo-sample.txt`, `alarm-sample.txt`)

**Interfaces:**
- Produces:
  - `data class BatteryLevelPoint(val atMillis: Long, val level: Int, val charging: Boolean)`; `data class BatteryUse(val name: String, val percent: Double)`; `data class BatteryData(val history: List<BatteryLevelPoint>, val unpluggedAtMillis: Long?, val use: List<BatteryUse>)`; `fun readBattery(file: BugReportFile): BatteryData?`
  - `data class ProcessMemory(val process: String, val pssKb: Long)`; `data class MemoryKill(val atMillis: Long, val process: String, val freedKb: Long?)`; `data class MemoryData(val totalKb: Long?, val freeKb: Long?, val top: List<ProcessMemory>, val kills: List<MemoryKill>)`; `fun readMemory(file: BugReportFile, log: ReportLog): MemoryData?` (kills from lmkd lines in the log).
  - `data class WakeLock(val app: String, val name: String, val heldMillis: Long)`; `data class AlarmWakeups(val app: String, val wakeups: Int)`; `data class KeptAwakeData(val sinceUnplugMillis: Long?, val wakeLocks: List<WakeLock>, val alarms: List<AlarmWakeups>)`; `fun readKeptAwake(file: BugReportFile): KeptAwakeData?`. `WakeLock.name` keeps the full name, never shortened.
- [ ] **Step 1: Write the failing tests**: fixture values parse (battery history has the charging→unplugged change, `use` sorted descending); memory top sorted by PSS with `system_server` first; lmkd kill line → `MemoryKill(freedKb = 241*1024)`; a full wake lock name over 80 chars survives intact; each reader returns `null` when its dumpsys section is missing.
- [ ] **Step 2: Run** `--tests '*BatteryMemoryAwakeTest'` → FAIL.
- [ ] **Step 3: Implement** the three readers (text `dumpsys batterystats`, `dumpsys meminfo` "Total PSS by process", `dumpsys alarm` wakeup stats).
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): battery, memory and kept awake parsing`

---

### Task 6: Apps, Network, Storage, Heat and Kernel log data

**Files:**
- Create: `bugreport/sections/Apps.kt`, `Network.kt`, `Storage.kt`, `Heat.kt`, `KernelLog.kt`
- Test: `jvmTest/.../bugreport/sections/SystemSectionsTest.kt` (+ trimmed samples)

**Interfaces:**
- Produces:
  - `data class AppInfo(val pkg: String, val versionName: String?, val versionCode: Long?, val lastUpdate: String?, val targetSdk: Int?, val debuggable: Boolean, val system: Boolean)`; `fun readApps(file): List<AppInfo>?` (user apps first, then system, each by package).
  - `data class NetworkData(val current: String?, val privateDns: String?, val events: List<Pair<String, String>>, val dataUse: List<Pair<String, Long>>)`; `fun readNetwork(file): NetworkData?`
  - `data class StorageData(val usedBytes: Long?, val totalBytes: Long?, val categories: List<Pair<String, Long>>, val largestApps: List<Pair<String, Long>>)`; `fun readStorage(file): StorageData?`
  - `data class ThermalSensor(val name: String, val celsius: Double, val throttleAt: Double?)`; `data class HeatData(val status: String, val sensors: List<ThermalSensor>, val history: List<String>)`; `fun readHeat(file): HeatData?`
  - `fun readKernelLog(file): Section?` (the KERNEL LOG section, shown line by line).
- [ ] **Step 1: Write the failing tests**: one assertion per reader on fixture values (e.g. `com.example.shop` is `debuggable`, version `4.12.0 (4120)`; Wi-Fi current connection string; diskstats `Data-Free`; thermal status "none" and CPU 41.2 °C); each returns `null` without its section; unknown lines skipped.
- [ ] **Step 2: Run** `--tests '*SystemSectionsTest'` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): apps, network, storage, heat and kernel log parsing`

---

### Task 7: Taking a report (jobs)

**Files:**
- Create: `bugreport/BugReportCapture.kt`, `bugreport/BugReportJobs.kt`
- Test: `jvmTest/.../bugreport/BugReportJobsTest.kt`, `jvmTest/.../bugreport/BugReportCaptureDeviceTest.kt`

**Interfaces:**
- Consumes: `AdbClient.shellStream`, `AdbClient.exec`, `Device`.
- Produces:
  - `sealed interface BugreportzLine { data class Begin(val path: String); data class Progress(val done: Int, val total: Int); data class Ok(val path: String); data class Fail(val reason: String) }`, `fun parseBugreportzLine(line: String): BugreportzLine?`
  - `sealed interface JobState { data class Collecting(val fraction: Float?) ; data class Copying(val bytes: Long?) ; data object Opening ; data class Failed(val message: String) ; data class Done(val zip: Path) }`
  - `data class BugReportJob(val serial: String, val deviceName: String, val state: JobState)`
  - `@Singleton class BugReportJobs(adb: AdbClient, scope: AppScope, saveDir: BugReportSaveDir)` with `val jobs: StateFlow<Map<String, BugReportJob>>`, `fun start(device: Device): StartResult`, `fun cancel(serial: String)`, `val finished: SharedFlow<BugReportJob>` (Done or Failed, consumed by Task 8/12).
  - `sealed interface StartResult { data object Started; data class Refused(val message: String) }`
  - `@JvmInline value class BugReportSaveDir(val path: Path)` provided in `StorageModule` as `~/Downloads/Scrcpy Vwr/Bug reports`.
- [ ] **Step 1: Write the failing tests** with a fake `AdbClient` (it is `open`):
  - `parsesBugreportzLines`: `PROGRESS:42/100` → `Progress(42,100)`; `OK:/bugreports/x.zip`; `FAIL:dumpstate failed` ; junk → null.
  - `progressThenPullThenDone`: fake stream emits BEGIN, PROGRESS 10/100, PROGRESS 100/100, OK → states pass through `Collecting(0.1f)`, `Copying`, `Opening`/`Done(saveDir/x.zip)`; `adb pull` and `rm` called with that path.
  - `noProgressLinesIsIndeterminate`: only BEGIN/OK → `Collecting(null)`.
  - `secondStartSameDeviceRefused`: `Refused("A bug report is already running on Galaxy A15 5G")`; another serial → `Started`.
  - `failLine`: `Failed("The phone couldn't make a bug report: dumpstate failed")`.
  - `disconnectStops`: stream ends without OK → `Failed("Galaxy A15 5G disconnected. The bug report stopped.")`.
  - `cancelDeletesPartial`: cancel during Copying → no file in save dir, job removed, `start` works again.
  - `oldDeviceRefused`: `info.sdk == 23` → `Refused("Bug reports need Android 7 or newer.")`.
  - Device test (`-PdeviceTests -PdeviceSerials=R5CX12GDWPZ`): real `start` reaches `Done` within 15 minutes (a Samsung SM-A156U1 takes about 10.5) and the zip opens with `BugReportFile.open`.
- [ ] **Step 2: Run** `--tests '*BugReportJobsTest'` → FAIL.
- [ ] **Step 3: Implement.** `bugreportz -p` via `shellStream`; pull via `adb -s <serial> pull <path> <dest.part>` then rename; delete device file with `shell rm`. Pull failure message: "Couldn't copy the bug report to this computer: <reason>". Copying bytes: poll the `.part` file size.
- [ ] **Step 4: Run** → PASS. Then `./gradlew :composeApp:jvmTest -PdeviceTests -PdeviceSerials=R5CX12GDWPZ --tests '*BugReportCaptureDeviceTest'` with the Samsung attached (hold it with `cdm --device R5CX12GDWPZ`); record the result in the commit message if the device isn't available.
- [ ] **Step 5: Commit** `feat(bugreport): take bug reports with bugreportz progress`

---

### Task 8: Report windows registry, Recent, and the window shell

**Files:**
- Create: `bugreport/BugReportWindows.kt`, `ui/bugreport/ReportWindow.kt`, `ui/bugreport/ReportSidebar.kt`, `ui/bugreport/ReportToolbar.kt`, `ui/bugreport/ReportViewModel.kt`
- Modify: `Main.kt` (host windows after mirror windows), `state/AppSettings.kt` (`recentBugReports: List<String> = emptyList()`), `di/AppModule.kt` (cache dir, save dir)
- Test: `jvmTest/.../bugreport/BugReportWindowsTest.kt`, `jvmTest/.../ui/bugreport/ReportWindowSceneTest.kt`

**Interfaces:**
- Consumes: `BugReportFile.open`, `BugReportJobs.finished`, `AppSettings`.
- Produces:
  - `enum class ReportSection(val label: String) { Overview("Overview"), Crashes("Crashes & ANRs"), Logcat("Logcat"), Battery("Battery"), Memory("Memory"), Properties("Properties"), Files("Files"), Apps("Apps"), KeptAwake("Kept awake"), Network("Network"), Storage("Storage"), Heat("Heat"), KernelLog("Kernel log") }`
  - `data class OpenReport(val zip: Path, val source: ReportSource, val start: ReportSection, val logcatQuery: String?)`, `enum class ReportSource { FromDevice, Imported }`
  - `@Singleton class BugReportWindows(settings: AppSettings, jobs: BugReportJobs, scope: AppScope)`: `val open: StateFlow<List<OpenReport>>`, `fun open(zip: Path, source: ReportSource = Imported, start: ReportSection = Overview, logcatQuery: String? = null)` (existing → `focusRequests` emits it), `fun close(zip: Path)`, `val focusRequests: SharedFlow<Path>`, `val recent: StateFlow<List<Path>>`, `val raw: StateFlow<List<RawRequest>>`, `fun openRaw(zip: Path, entry: String, at: RawTarget)`, `fun closeRaw(...)`, `val errors: SharedFlow<String>`. Opens `Done` jobs from `jobs.finished` as `FromDevice`.
  - `@KoinViewModel class ReportViewModel(zip: Path, …)` exposing `val state: StateFlow<ReportState>` (`Loading`, `Ready(file, overview, crashes)`, `Failed(message)`), `fun section(s: ReportSection): StateFlow<SectionState<*>>` (parses lazily once; `SectionState.Loading | Ready(data) | Missing`), `var search: String`, `val searchCounts: StateFlow<Map<ReportSection, Int>>`.
  - `@Composable fun ReportWindow(report: OpenReport, offsetIndex: Int, theme: AppTheme, onClose: () -> Unit)`: `AppWindow(title = "Bug report · <device> · <MMM d, HH:mm>", minSize = DpSize(360.dp, 400.dp))`, size 1000×700, position offset `32.dp * offsetIndex`; pin button with toasts "Report window stays on top" / "Report window no longer stays on top"; flash outline on `focusRequests`.
  - `@Composable fun ReportSidebar(selected: ReportSection, counts: Map<ReportSection, Int>, crashBadge: Int, onSelect: (ReportSection) -> Unit, width: Dp)` — follows `ui/settings/SettingsScreen.kt`'s sidebar: full labels, narrower, then icon column with tooltips, same switch widths; `SelectionHighlight`; section content switches with the vertical shared axis of the mirror rail.
  - `@Composable fun ReportToolbar(source: ReportSource, fileName: String, search: String, onSearch: (String) -> Unit, onEnter: () -> Unit, menu: List<ReportMenuItem>)` — search folds to an icon under 520 dp; file name hides under 520; Show in Finder moves into ⋮ under 520.
- [ ] **Step 1: Write the failing tests**:
  - `BugReportWindowsTest`: `open` twice same path → one entry, one `focusRequests` emission; `recent` holds max 10 newest first and persists via `AppSettings`; a missing file drops out of `recent` on load; a `NotABugReport` → `errors` emits "This file isn't a bug report Scrcpy Vwr can read." and `open` stays empty; a `Done` job on `jobs.finished` opens as `FromDevice`.
  - `ReportWindowSceneTest` at 360, 520, 700, 1000 dp (new scene per width, motion off): all 13 sidebar items present (by label text or content description); at 1000 labels are visible text; at 360 the sidebar is icons with descriptions and the search field is an icon; the crash badge shows `3`.
- [ ] **Step 2: Run** `--tests '*BugReportWindowsTest' --tests '*ReportWindowSceneTest'` → FAIL.
- [ ] **Step 3: Implement**, with placeholder section bodies (each shows its label) until Tasks 9–11. Host in `Main.kt`: `for ((i, r) in reports.withIndex()) key(r.zip) { ReportWindow(r, i, settings.appTheme) { bugReportWindows.close(r.zip) } }`.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): report windows, sidebar and Recent`

---

### Task 9: Overview, Crashes, Properties and Files screens; whole-report search

**Files:**
- Create: `ui/bugreport/sections/OverviewScreen.kt`, `CrashesScreen.kt`, `PropertiesScreen.kt`, `FilesScreen.kt`, `bugreport/ReportSearch.kt`
- Test: `jvmTest/.../bugreport/ReportSearchTest.kt`, `jvmTest/.../ui/bugreport/ReportSectionsSceneTest.kt`

**Interfaces:**
- Consumes: Tasks 2, 3, 8.
- Produces:
  - `fun searchCounts(file: BugReportFile, log: ReportLog?, query: String): Flow<Pair<ReportSection, Int>>` — scope: only the sources behind the 13 sections plus zip entry names (Files). Case-insensitive, cancels with the collector.
  - Overview "What we found" cards: "App crash"/"App crashes", "App not responding", "Native crash"/"Native crashes", "Apps closed for memory"; each calls `onGo(section)`.
  - Crash card actions: Copy, "Show in Logcat" (opens Logcat with query `is:crash`), "Open in raw text" / "Open ANR file" / "Open tombstone" → `BugReportWindows.openRaw`.
  - Files rows: Open (text entries → raw window), Show in Finder (extract to temp, reveal).
- [ ] **Step 1: Write the failing tests**: `ReportSearchTest` — "CartFragment" counts in Crashes and Logcat, 0 in Properties; a word only in an unindexed dumpsys section counts nowhere; zip entry name match counts under Files. Scene test at 360/520/700/1000: Overview cards inside the window; a crash card expands to show its trace text (motion off); Properties hides non-matching rows under search "sdk".
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.** Crash cards expand/collapse with height animation; own-package lines in the trace use `colorScheme.primary`. Enter in search jumps to the first section with a count > 0.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): overview, crashes, properties, files and search`

---

### Task 10: Report Logcat screen

**Files:**
- Create: `ui/bugreport/ReportLogcatScreen.kt`, `ui/mirror/logcat/LogcatFilterSource.kt`
- Modify: `ui/mirror/logcat/LogcatFilterField.kt` (take `LogcatFilterSource` instead of `LogcatController`), `ui/mirror/logcat/LogcatController.kt` (implements it)
- Test: `jvmTest/.../ui/bugreport/ReportLogcatSceneTest.kt`; existing logcat UI tests must keep passing

**Interfaces:**
- Consumes: `ReportLog` (Task 4), `LogcatRow.kt` helpers (`highlight`, `tagHue`, colors).
- Produces:
  - `interface LogcatFilterSource { var query: String; val parsed: LogcatQuery; val suggestionContext: SuggestionContext }`
  - `class ReportLogcatState(log: ReportLog, scope: CoroutineScope, initialQuery: String?, initialMine: String?) : LogcatFilterSource` with `var mine: String?`, `val shown: StateFlow<IntArray>`, `val levelCounts: StateFlow<Map<LogLevel, Int>>`, `fun addTerm(term: String)`. `parsed` uses `reportKeys = true`; `suggestionContext` includes `buffers` and `mine`.
  - Starting `mine`: package of the newest crash, else null.
- [ ] **Step 1: Write the failing tests** (motion off): typing `level:warn` reduces rows to W and E; chip "Crashes" adds `is:crash`; clicking a tag cell adds `tag:<tag>`, Alt-click adds `-tag:<tag>` with toasts "Filtering to <tag>" / "Hiding <tag>"; "mine = <pkg> ▾" menu lists the report's packages; status shows "X of Y lines"; package column hidden at 520 and 360, pid-tid hidden at 360; `buffer:` appears in suggestions here and not in the live tab's field.
- [ ] **Step 2: Run** `--tests '*ReportLogcatSceneTest' --tests '*Logcat*'` → new FAIL, old PASS.
- [ ] **Step 3: Implement.** `LazyColumn` over `shown` indexes; rows call `log.line(i)` (cache a small LRU of recent lines). Filtering re-runs `log.filter` on query/mine/search change with `collectLatest`. Rows leaving/entering animate like the live list; turn placement springs off while resizing (`resizing(width)`).
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): Logcat section with the shared filter field`

---

### Task 11: Battery, Memory, Kept awake, Apps, Network, Storage, Heat, Kernel log screens

**Files:**
- Create: `ui/bugreport/sections/BatteryScreen.kt`, `MemoryScreen.kt`, `KeptAwakeScreen.kt`, `AppsScreen.kt`, `NetworkScreen.kt`, `StorageScreen.kt`, `HeatScreen.kt`, `KernelLogScreen.kt`, `ui/bugreport/sections/Bars.kt` (shared labelled bar row)
- Test: `jvmTest/.../ui/bugreport/ReportSystemSectionsSceneTest.kt`

**Interfaces:**
- Consumes: Tasks 5, 6.
- Produces: `@Composable fun LabeledBar(label: String, value: String, fraction: Float, stacked: Boolean)` — `stacked = true` puts the full label on its own wrapping line above the bar (Kept awake always uses `stacked = true`; never ellipsize).
- Missing data: each screen shows "Not in this report".
- [ ] **Step 1: Write the failing tests** at 360/520/700/1000: the 80+ char wake lock name text is fully present (no ellipsis: node text equals the full name and its laid-out line count > 1 at 360); Battery chart draws (non-empty canvas node) with "Charging" label; Apps shows DEBUG badge; each screen shows "Not in this report" with a null data source.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.** Bars grow in once with `layoutSpring()`-style spring (snap under reduce motion). Battery chart: level line, area fill, charging band, end-point dot, hour ticks.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): system sections`

---

### Task 12: Raw text window

**Files:**
- Create: `bugreport/TextLineIndex.kt`, `ui/bugreport/RawTextWindow.kt`
- Modify: `Main.kt` (host raw windows), `bugreport/BugReportWindows.kt` (raw requests)
- Test: `jvmTest/.../bugreport/TextLineIndexTest.kt`, `jvmTest/.../ui/bugreport/RawTextSceneTest.kt`

**Interfaces:**
- Produces:
  - `class TextLineIndex` with `val lineCount: Int`, `fun line(n: Int): String`, `fun lineAt(byteOffset: Long): Int`, `suspend fun find(needle: String, onProgress: (Float) -> Unit): IntArray`, `companion suspend fun build(file: Path): TextLineIndex`.
  - `sealed interface RawTarget { data object Top; data class Byte(val offset: Long); data class Line(val n: Int) }`; `data class RawRequest(val zip: Path, val entry: String, val target: RawTarget)`.
  - `@Composable fun RawTextWindow(request: RawRequest, deviceName: String, theme: AppTheme, onClose: () -> Unit)`: title "<entry file name> · <device name>", 900×640, min 360×360; toolbar: file name, Find (⌘F/Ctrl+F; Enter / ⇧Enter, ⌘G / ⇧⌘G), "Line N", **Open in default app** (extract to temp, `openExternally`); jump list of sections (main file only), a "Sections" menu under 520 dp; line numbers; no wrap; pin.
  - Closing a report window closes its raw windows.
- [ ] **Step 1: Write the failing tests**: `TextLineIndexTest` — line count and `line(n)` on a fixture, `lineAt` maps a byte offset into the right line, `find` returns all matching line numbers; a synthetic 1,000,000-line file indexes with the offset array as the only retained data. Scene: opening with `RawTarget.Byte` of a crash scrolls so that line is visible; jump list visible at 700, replaced by a "Sections" button at 360; "Open in default app" present at every width.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.** `LazyColumn` over line numbers reading from `TextLineIndex`; the target line gets a brief highlight fade; the jump list highlight follows the scroll position.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): raw text window`

---

### Task 13: Reports rail item and take-report dialog

**Files:**
- Modify: `ui/navigation/TopLevelNavigation.kt` (`Reports` route between Actions and Settings), `ui/App.kt` (label "Reports", icon `Icons.Filled.BugReport`, screen, ring badge)
- Create: `ui/bugreport/ReportsScreen.kt`, `ui/bugreport/TakeReportDialog.kt`
- Test: `jvmTest/.../ui/bugreport/ReportsScreenSceneTest.kt`; update `ui/AppNavigationTest.kt` and `ui/NarrowWidthsTest.kt`

**Interfaces:**
- Consumes: `BugReportJobs`, `BugReportWindows`, native file dialogs (`NativeFileDialogs.open("Open bug report", listOf("zip"), multiple = false)`).
- Produces:
  - `TopLevelRoute.Reports`; `TopLevelRoute.all == listOf(Devices, Presets, Actions, Reports, Settings)`.
  - `@Composable fun ReportsScreen(jobs: Map<String, BugReportJob>, open: List<OpenReport>, recent: List<Path>, onOpenFile: () -> Unit, onOpen: (Path) -> Unit, onFocus: (Path) -> Unit, onCancel: (String) -> Unit)`: header "Bug reports", Open file…, hint "Or drop a bug report .zip on any window.", running rows (ring + device + "Collecting · 42%" / "Copying to this computer" / "Opening"), "Open now", "Recent".
  - `@Composable fun TakeReportDialog(job: BugReportJob, onCancel: () -> Unit, onKeepWorking: () -> Unit)`: title "Taking a bug report on <device>", body "This takes 1 to 3 minutes. You can keep using the phone.", steps "Collecting on the phone" (percent), "Copying to this computer · <size>", "Opening"; buttons Cancel, Keep working. Cancel toast: "Bug report cancelled. Nothing was saved." Done toast: "Saved to Downloads › Scrcpy Vwr › Bug reports".
  - Rail ring: the Reports item shows a progress ring while any job runs, scaling in and out.
- [ ] **Step 1: Write the failing tests**: navigation order includes Reports between Actions and Settings; Reports screen at 360/520/700/1000 shows "Open file…" inside the window (add to `NarrowWidthsTest`); a running job renders a row with "Collecting · 42%"; the rail item has a progress semantics node while a job runs; the dialog shows three steps and both buttons at 360.
- [ ] **Step 2: Run** `--tests '*ReportsScreenSceneTest' --tests '*AppNavigationTest' --tests '*NarrowWidthsTest'` → FAIL.
- [ ] **Step 3: Implement.** "Keep working" shrinks the dialog toward the rail item (scale + fade toward its bounds) and the ring scales in. Rows expand in / collapse out. Main window shows `BugReportWindows.errors` and job failures as snackbars.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(bugreport): Reports rail item and take-report dialog`

---

### Task 14: Entry points and drag and drop

**Files:**
- Modify: devices detail pane (`ui/devices/` file with the Mirror button), `ui/mirror/ActionTiles.kt` + `ui/mirror/QuickActions.kt` (`QuickActionEvent.TakeBugReport`), main title bar in `Main.kt` (⋮ menu + key handling), tray popup (`ui/tray/popup/TrayPopupSections.kt`, `TrayPopupModel.kt`, `TrayMenuModel.kt` `TrayAction.TakeBugReport`), main and report windows' drop targets
- Test: `jvmTest/.../ui/bugreport/EntryPointsSceneTest.kt`; extend the existing tray popup and quick actions tests

**Interfaces:**
- Consumes: `BugReportJobs.start`, `BugReportWindows.open`, `StartResult.Refused` messages.
- Produces:
  - Device detail: "Take bug report" button after Mirror; disabled with tooltip "Bug reports need Android 7 or newer." when `info.sdk < 24`.
  - Mirror Actions tile "Bug report", state line "Take one", placed after Developer options; while that device's job runs the tile fills with progress and reads "Collecting · 42%", then "Copying…", then "Opened" for 1.5 s.
  - Title bar ⋮ menu: "Open bug report…" (⌘⇧O / Ctrl+Shift+O), "Take bug report on" › each connected device, divider, "Settings…". ⌘⇧O works in every app window (main, mirror, report, raw).
  - Tray popup: bug icon button per device row ("Take bug report"), progress ring on it while that device's job runs; works with the main window closed.
  - Drop: a `.zip` dropped on the main window or a report window → `BugReportWindows.open(path)`. Mirror windows keep their current drop behavior.
- [ ] **Step 1: Write the failing tests**: device detail button enabled for SDK 34, disabled with the reason for SDK 23; Actions tile present after "Developer options" and sends `TakeBugReport`; title bar menu lists connected devices; tray popup row has a "Take bug report" button and sends `TrayAction.TakeBugReport(serial)`; dropping `x.zip` on the main window calls `open`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.** Menus stay outside any `PriorityBar` item (repo `CLAUDE.md`).
- [ ] **Step 4: Run** → PASS, plus `--tests '*Tray*' --tests '*QuickAction*'`.
- [ ] **Step 5: Commit** `feat(bugreport): entry points and drag and drop`

---

### Task 15: Telemetry, docs, full check

**Files:**
- Modify: telemetry events file under `telemetry/` (follow the existing feature-event pattern: `bugreport_taken` with `result`, `bugreport_opened` with `source`; no report content), `README.md` feature list
- Test: existing telemetry tests extended

- [ ] **Step 1: Write the failing test** that the two events are sent with only the listed properties.
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS.
- [ ] **Step 5: Run the whole suite** `./gradlew :composeApp:jvmTest` → PASS. Then `./gradlew :composeApp:jvmTest -Pscreenshots` and compare wide renders of existing screens before/after: only the rail (new Reports item) may differ.
- [ ] **Step 6: Launch the app** (`./gradlew :composeApp:run`), take a real report from the Samsung, open it, and check every section at 360, 520, 700 and full size, with reduce motion on and off.
- [ ] **Step 7: Commit** `feat(bugreport): telemetry and docs`
