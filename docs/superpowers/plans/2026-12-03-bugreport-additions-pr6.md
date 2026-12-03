# Bug Report Additions PR 6 (Built-in trace timeline) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Open a bug report's Perfetto trace inside the app: download Google's `trace_processor_shell` on first use (after asking), verify it, run it locally, and draw a zoomable thread/slice timeline with jank frames. "Open in Perfetto UI" stays.

**Architecture:** A tool manager (`bugreport/trace/TraceProcessorTool.kt`, app-wide Koin single) owns the pinned binary: download with Ktor, size + SHA-256 check, atomic install under `AppDataDir/tools/trace_processor/<version>/`. A session (`TraceProcessorSession.kt`) runs `trace_processor_shell server http --port <free port> <trace>` bound to loopback, waits on `/status`, and answers SQL through `POST /query` (protobuf `QueryArgs` → chunked `QueryResult`, decoded with Wire from a small hand-copied schema). A timeline model issues windowed queries; the Trace section screen shows the download card (approved mockup) and the timeline.

**Tech Stack:** Kotlin 2.3.21, Compose Desktop, Ktor client (already present), Wire 5.5.1 (added in PR 5), kotlin.test + Ktor MockEngine.

**Spec:** `docs/superpowers/specs/2026-12-01-bugreport-additions-design.md` ("Built-in trace timeline (PR 6, B1)"). Mockups: download flow https://claude.ai/artifact/2kxHy6V6ubFDLaC9qTmZth (approved, with the user's spacing feedback: ~24 dp between card blocks, 26 dp card padding, 14 dp between steps); timeline look https://claude.ai/artifact/Q3L6dzELYzhHGMRuwt2dzE (Trace page).

## Global Constraints

- Branch `pr/additions-6-timeline` from `main` at v1.29.0 or later (the feature branch merged into `main` as #120). Recreate `feat/bugreport-additions` from `main` first and target the PR at it, so the "PRs into the feature branch, then one PR into main" flow continues.
- Pinned tool: Perfetto **v59.1** (released 2026-10-27). URLs `https://commondatastorage.googleapis.com/perfetto-luci-artifacts/v59.1/<arch>/trace_processor_shell` (`.exe` on Windows), raw executables:

  | arch | bytes | sha256 |
  |---|---|---|
  | mac-arm64 | 14376168 | 8488edbefadfc4be152cda1d42d9bfcede8b47638295eb85eb3bad8cd148fdf4 |
  | mac-amd64 | 15741720 | df38039845244c353c399994748599345cf08f740491b5832e7feb9a4dbcc476 |
  | windows-amd64 | 15872000 | 3acc5aca1c764541033a82ba3bb0a47524b5c3c0aa194eea8d9a7b0cdb346bdc |
  | linux-amd64 | 15885448 | 2434129a3af4dc9e2034a476f7b76447b490975213e301769310d3bd0d5d6458 |
  | linux-arm64 | 14859080 | a08e4836171c87be3ba5834eef3489aa8803476d35f292ed7feaccae252747d0 |

  (Source: Perfetto `python/perfetto/prebuilts/manifests/trace_processor_shell.py` on main; hashes re-verified by download.)
- User decisions: **ask before downloading**; **Settings › Tools row** kept; **one pinned version, ask before moving to a newer one**. Never run a file whose size and SHA-256 don't match; a mismatch deletes it.
- The tool's server must never use port 9001 (reserved for the Open in Perfetto UI handoff). Bind loopback only. Kill the process when the report window closes or the app quits.
- One download at a time, app-wide; other windows join it.
- Repo `CLAUDE.md`: narrow scene tests at 360/520/700/1000, NarrowWidthsTest entries, `layoutSpring()`, `LocalReduceMotion` explicit in tests, window-sized content follows drags in the same frame, no `animateContentSize` on window-sized content.
- No real trace in the sample reports; a real 5 s trace captured from the Galaxy A15 is at `/private/tmp/claude-501/-Users-jacobrein-Desktop-scrcpy-viewer/f31d365b-91cd-4d84-b1eb-2bada348eaa8/scratchpad/trace-handcheck.zip` (never commit it). Tests that need the real binary run only when `-PtraceProcessor=<path to a downloaded binary>` is given (skipped otherwise, like RealReportProbeTest).
- Commit trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. One subagent at a time.

## Review Focus

1. Download cut off mid-way (network drop, app quit, Cancel): no partial file left in the tools folder, and the next try starts clean.
2. Two report windows open traces at once: one download, both windows follow it; both get their own processor session afterwards.
3. The processor process outlives nothing: window close, app quit, and a crash in the session all kill it (no orphaned `trace_processor_shell` processes).
4. A trace the processor can't parse, or `/status` never becoming ready: a clear error card with "Open in Perfetto UI instead", within a bounded time (60 s).
5. Zooming fast across a large trace: queries are cancelled when superseded, the UI never blocks, and slices narrower than a pixel are merged or dropped in SQL.

---

### Task 1: Tool manager (download, verify, install)

**Files:** create `bugreport/trace/TraceProcessorTool.kt`, `bugreport/trace/TraceProcessorManifest.kt`; Koin module wiring where the app's singles are declared; tests `TraceProcessorToolTest.kt`.

**Interfaces:**
```kotlin
enum class ToolPlatform(val arch: String, val fileName: String) { MacArm64(…), MacAmd64(…), WindowsAmd64(…, "trace_processor_shell.exe"), LinuxAmd64(…), LinuxArm64(…) }
data class ToolBuild(val version: String, val platform: ToolPlatform, val url: String, val bytes: Long, val sha256: String)
sealed interface ToolState {
    data object NotDownloaded : ToolState
    data class Downloading(val bytes: Long, val total: Long, val bytesPerSecond: Long) : ToolState
    data object Verifying : ToolState
    data class Ready(val path: Path, val version: String, val bytes: Long) : ToolState
    data class UpdateAvailable(val installed: Ready, val pinned: ToolBuild) : ToolState
    data class Failed(val reason: ToolFailure) : ToolState
}
enum class ToolFailure { Offline, ChecksumMismatch, DiskFull, Unsupported, Other }
class TraceProcessorTool(client: HttpClient, dir: Path /* AppDataDir/tools/trace_processor */, build: ToolBuild? = currentBuild()) {
    val state: StateFlow<ToolState>
    suspend fun download()          // joins a running download; cancellable; temp file → verify → chmod +x → atomic move into <dir>/<version>/
    fun cancel()
    fun remove()                    // deletes <dir> entirely; state → NotDownloaded
}
fun currentBuild(osName: String = System.getProperty("os.name"), osArch: String = System.getProperty("os.arch")): ToolBuild?
```
Rules: on start, `Ready` if `<dir>/v59.1/<fileName>` exists with the right size (hash checked once after download, size on start); an older version folder only → `UpdateAvailable`. Speed is a moving average over the last 2 s. Offline = connect/UnknownHost/timeout exceptions; DiskFull = `IOException` with no space (best effort) — else Other. Cancel/failure deletes the temp file.
- [ ] Tests (Ktor MockEngine): happy path emits Downloading → Verifying → Ready and the file is executable; wrong bytes → ChecksumMismatch and no file left; size mismatch → ChecksumMismatch; network error → Offline and no temp file; cancel mid-way → NotDownloaded, no temp file; two concurrent `download()` calls make one request; existing install → Ready on start; older folder → UpdateAvailable; `remove()`; `currentBuild` for each os.name/os.arch pair (Mac OS X/aarch64, Mac OS X/x86_64, Windows 11/amd64, Linux/amd64, Linux/aarch64, unknown → null).
- [ ] Commit `feat(bugreport): download and verify Perfetto's trace processor`.

### Task 2: Processor session (start, status, query)

**Files:** create `composeApp/src/jvmMain/proto/trace_processor_rpc.proto` (hand-copied `QueryArgs { string sql_query = 1; string tag = 3; }`, `QueryResult { repeated string column_names = 1; string error = 2; repeated CellsBatch batch = 3; … }`, `CellsBatch` with its `CellType` enum and packed fields, from Perfetto v59.1 `protos/perfetto/trace_processor/trace_processor.proto`, Apache 2.0 header + source URL; extend the Wire `root(...)` list), `bugreport/trace/TraceProcessorSession.kt`; tests `TraceProcessorSessionTest.kt`, `QueryResultDecodeTest.kt`.

**Interfaces:**
```kotlin
data class QueryRows(val columns: List<String>, val rows: List<List<Any?>>)   // cells: Long, Double, String, ByteArray, null
class TraceProcessorSession private constructor(…) : AutoCloseable {
    companion object { suspend fun start(binary: Path, trace: Path, onProgress: (String) -> Unit = {}): TraceProcessorSession }  // free port ≠ 9001; `server http --port N <trace>`; poll GET /status until loaded (60 s cap, then throw)
    suspend fun query(sql: String): QueryRows   // POST /query, decode chunked QueryResult batches until is_last_batch; error → throws QueryException(message)
    override fun close()                        // destroy process (and descendants), wait ≤ 3 s, destroyForcibly
}
internal fun decodeQueryResult(chunks: Sequence<ByteArray>): QueryRows
```
Process: stdout/stderr drained on a thread (stderr lines feed `onProgress`); a JVM shutdown hook kills any live session. Start failure (exit before ready) → exception with the stderr tail.
- [ ] Tests: `decodeQueryResult` on Wire-encoded fixtures (mixed cell types, strings NUL-joined, several batches, error result); a fake `/status` + `/query` server (plain ServerSocket) exercises start polling, timeout, query, close; real-binary integration test (skipped without `-PtraceProcessor`) loads the hand-check trace and runs `SELECT count(*) FROM slice`.
- [ ] Commit `feat(bugreport): run the trace processor and query it`.

### Task 3: Timeline model

**Files:** create `bugreport/trace/TraceTimeline.kt`; tests `TraceTimelineTest.kt` (fake session returning canned rows).

**Interfaces:**
```kotlin
data class ThreadTrack(val utid: Long, val tid: Long, val name: String?, val upid: Long?, val pid: Long?, val process: String?, val maxDepth: Int)
data class TraceSlice(val id: Long, val trackUtid: Long, val ts: Long, val dur: Long, val name: String, val depth: Int)
data class JankFrame(val ts: Long, val dur: Long, val type: String, val layer: String?)
data class TraceBounds(val start: Long, val end: Long)
class TraceTimeline(private val query: suspend (String) -> QueryRows) {
    suspend fun bounds(): TraceBounds                       // trace_bounds
    suspend fun tracks(): List<ThreadTrack>                 // threads that have slices, grouped by process, busiest processes first
    suspend fun slices(start: Long, end: Long, minDur: Long): List<TraceSlice>   // overlap query; dur -1 treated as open to bounds.end; ORDER BY track, depth, ts; LIMIT 200k
    suspend fun jank(start: Long, end: Long): List<JankFrame>   // actual_frame_timeline_slice where jank_type != 'None'; empty when the table is absent
}
```
SQL per the research (slice JOIN thread_track, overlap `s.ts < :end AND (s.dur < 0 OR s.ts + s.dur > :start)`, `s.dur >= :minDur OR s.dur = 0` for instants); values bound safely (numbers only, formatted into SQL).
- [ ] Tests: SQL text contains the window and minDur; rows map to the data classes; dur -1 handled; jank table missing → empty list (the fake throws `no such table`).
- [ ] Commit `feat(bugreport): query thread tracks, slices and jank for a time window`.

### Task 4: Download flow card (Trace section)

**Files:** `ui/bugreport/sections/TraceScreen.kt` (+ new `TraceToolCard.kt`), `ReportViewModel.kt` (tool state, session lifecycle per window, close kills session), `ReportSidebar.kt` (progress ring on the Trace item while downloading), `ReportWindow.kt`; tests `TraceToolCardSceneTest.kt`, VM tests, NarrowWidthsTest.

Screen per the approved mockup: **Ask** (title "Open this trace in the app", body, facts chips: size, platform, "from Google's Perfetto releases", "stays on this computer"; buttons **Download and open** / **Open in Perfetto UI instead**) → **Download** (steps list, progress bar, "X of Y MB", speed, time left, Cancel) → **Check** (indeterminate) → **Read the trace** (progress from session start) → **Ready** (timeline, Task 5). Errors: **Offline** ("Couldn't download the trace processor", Try again / Open in Perfetto UI / Back), **Check failed** ("The download didn't match", file deleted). Cancel → toast "Download canceled. Nothing was saved." Another window: "Downloading trace processor · started in another window" with the same progress. UpdateAvailable: "Update trace processor" card that asks before downloading. Spacing: 24 dp between blocks, 26 dp padding, 14 dp between steps. Card height animates between states (`layoutSpring`), checkmarks draw in; reduce motion snaps/fades.
- [ ] Tests: each state renders its copy at 360/520/700/1000; buttons call the right VM actions; cancel shows the toast; second window shows the joined state; height animation strictly-between-then-settled with motion on; window close cancels a starting session (fake).
- [ ] Commit `feat(bugreport): download flow for the trace processor`.

### Task 5: Timeline view

**Files:** create `ui/bugreport/sections/TraceTimelineView.kt` (+ split if > 350 lines); VM holds the visible window and issues queries (latest wins, previous cancelled; `minDur` = 1 pixel's duration); tests `TraceTimelineSceneTest.kt`, NarrowWidthsTest.

Look (mockup Trace page): left label column (process name small caps, thread name), tracks with nested slices by depth (colors from the theme palette by name hash), time ruler with nice steps, frame-deadline guide lines when jank data exists, jank frames as a red strip above the tracks, details card for the clicked slice (name, duration with "over a frame" pill when > 16.7 ms, start, thread, process). Controls: Zoom in / Zoom out / Fit buttons, ⌘/Ctrl + scroll zooms around the pointer, W/S zoom, A/D pan, drag pans, plain scroll scrolls tracks vertically. Label column collapses to 0 under 520 dp (thread name shown inside the track row instead). Open in Perfetto UI stays in the toolbar. Canvas sized by the window (same-frame on drag); zoom animates the window with a short ease (snap under reduce motion).
- [ ] Tests (fake timeline): tracks and slices draw at 4 widths; zoom in/out/fit change the window; ⌘-scroll zooms around the pointer (the time under the pointer stays put); drag pans; clicking a slice shows its details; long slice shows the pill; superseded queries are cancelled (fake records cancellations); NarrowWidthsTest entry.
- [ ] Real-binary check (manual/optional with `-PtraceProcessor`): the hand-check trace shows tracks and slices.
- [ ] Commit `feat(bugreport): built-in trace timeline`.

### Task 6: Settings › Tools

**Files:** the Settings registry/screens (`ui/settings/SettingsRegistry.kt` and a new section file), tests in the Settings scene tests.

Row "Perfetto trace processor": Ready → "v59.1 · 14.4 MB · used for the Trace section", Remove button (confirm inline), location row with Show in Finder/Explorer/Files; NotDownloaded → "Not downloaded · 14.4 MB when needed" with a Download button; Downloading → progress; UpdateAvailable → "Update to v59.1" button. Follows the Settings browse-screen pattern and narrow rules.
- [ ] Tests: each state at the Settings narrow widths; Remove deletes and switches to NotDownloaded (fake tool); Settings search finds "trace processor".
- [ ] Commit `feat(settings): manage the trace processor download`.

### Task 7: Flaky test

`RunningSceneTest.deepTreeScrollsSidewaysInsideItself` failed once on Windows CI (run 46872134275, docs-only PR #122) and passed on rerun. (`CaptureProxyTest`, `BugReportJobsTest` and `PerfettoUiServerTest` were already fixed on `main` by #127.) Follow repo `CLAUDE.md` "Flaky tests": find the timing assumption and fix it (no sleeps-as-sync; wait on conditions with bounded timeouts); only if it can't be fixed, mark it `@Flaky(reason = …, retries = 1)`. Don't weaken what it checks. Run it 20× locally.
- [ ] Commit `test: make the deep tree sideways-scroll test deterministic`.

### Task 8: Full check, hand check, PR

- [ ] Package tests + NarrowWidthsTest + Settings tests; real-binary integration test with a downloaded v59.1 binary; packaging build once.
- [ ] Hand check: open the hand-check zip → Trace → Download and open (real download from Google) → tracks and slices for the A15's 5 s trace; zoom/pan/click; a second window joins; Settings › Tools shows it, Remove works, Trace asks again; offline (turn Wi-Fi off) shows the Offline card; close the window → no `trace_processor_shell` left running (`pgrep -fl trace_processor_shell`).
- [ ] After OK: PR into `feat/bugreport-additions`, merge on green CI; then the feature branch PR into `main`.
