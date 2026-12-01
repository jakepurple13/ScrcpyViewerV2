# Bug Report Additions PR 4 (Trace section + Open in Perfetto UI) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a Trace section that finds Perfetto traces in a bug report, explains why there is none when there isn't, and opens a trace in Perfetto UI (ui.perfetto.dev) in the browser without uploading it.

**Architecture:** A finder in `bugreport/sections/Trace.kt` lists trace entries in the zip and derives a no-trace reason from Report health and the main text. A small one-shot local HTTP server in `bugreport/PerfettoUiServer.kt` (plain `java.net.ServerSocket`, no new dependency, no `jdk.httpserver` module) serves the extracted trace once on `127.0.0.1:9001` with the CORS header Perfetto UI needs, then the app opens the Perfetto UI URL in the browser. The screen lives in `ui/bugreport/sections/TraceScreen.kt`. PR 6 will add the built-in timeline to this same section.

**Tech Stack:** Kotlin, Compose Desktop, kotlinx.coroutines, kotlin.test.

**Spec:** `docs/superpowers/specs/2026-12-01-bugreport-additions-design.md` (section "Trace (PR 4, then PR 6)", Sidebar). Mockups: https://claude.ai/artifact/Q3L6dzELYzhHGMRuwt2dzE (Trace page) and https://claude.ai/artifact/2kxHy6V6ubFDLaC9qTmZth (the trace card style; its download flow is PR 6).

## Global Constraints

- Branch `pr/additions-4-trace` from `feat/bugreport-additions` after PR #116 merges; PR targets `feat/bugreport-additions`.
- `Trace("Trace", ReportGroup.Everything)` is the first Everything entry (before All services). Group order is test-enforced.
- Perfetto UI handoff, verified against Perfetto's own `tools/open_trace_in_ui`: serve on port **9001** (the only port ui.perfetto.dev's CSP allows), open `https://ui.perfetto.dev/#!/?url=http://127.0.0.1:9001/<file name>&referrer=scrcpy_vwr`; every response carries `Access-Control-Allow-Origin: https://ui.perfetto.dev` and `Cache-Control: no-cache`; the server stops after one successful GET of the trace path, and other paths get 404 without stopping it. Bind to `127.0.0.1` only (never all interfaces). Stop after 60 s if no request arrives.
- Nothing is uploaded; the trace never leaves the machine except to the user's own browser.
- Repo `CLAUDE.md`: narrow scene tests at 360/520/700/1000 dp, NarrowWidthsTest entry, `layoutSpring()`, `LocalReduceMotion` in tests. Card spacing per the user's earlier feedback: about 24 dp between card blocks, 26 dp card padding.
- No real report has a trace (NUU: `perfetto --save-for-bugreport` failed; A15: SERIALIZE PERFETTO TRACE ran 0.028 s and saved nothing), so trace-present tests use small fixture zips with fake trace bytes.
- Gradle: `ANDROID_HOME=$HOME/Library/Android/sdk`; probes without `-D` flags. One subagent at a time. Commit trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. Port 9001 already in use (another Perfetto tool, a second click): the user gets a clear message and the fallback (show the file, open ui.perfetto.dev to drag it in), never a silent failure or a crash.
2. Clicking "Open in Perfetto UI" twice quickly: one server at a time; the second click reuses or waits for the first, never two binds.
3. The report window closes while the server waits: the server stops and the socket is released.
4. A report with several traces (`bugreport/` plus older `*.perfetto-trace` files): each is listed and can be opened on its own.
5. No browser available (`Desktop.isDesktopSupported()` false or browse throws): show the URL as selectable text with a Copy button.

---

### Task 1: Trace finder and no-trace reason

**Files:** Create `bugreport/sections/Trace.kt`; test `bugreport/sections/TraceTest.kt`.

**Interfaces:**
```kotlin
data class TraceFile(val entry: String, val name: String, val bytes: Long)
enum class NoTraceReason { SaveFailed, NothingRecorded, NotCollected }
data class TraceData(val traces: List<TraceFile>, val reason: NoTraceReason?)
fun readTraces(file: BugReportFile): TraceData   // never null
```
Rules: traces are zip entries under `FS/data/misc/perfetto-traces/` ending in `.pftrace`, `.perfetto-trace` or `.trace` (any depth), newest-looking first (`bugreport/` entries first, then by name descending). `name` = file name only. When there are none: `SaveFailed` if `dumpstate_log.txt` has a `*** command 'perfetto …` failed line; `NothingRecorded` if the main text has a `SERIALIZE PERFETTO TRACE` section (it ran but saved nothing); else `NotCollected`.
- [ ] Tests: fixture zip with `FS/data/misc/perfetto-traces/bugreport/systrace.pftrace` and `FS/data/misc/perfetto-traces/old.perfetto-trace` → both, bugreport first; NUU-style log line `*** command 'perfetto --save-for-bugreport' failed: exit code 1` → SaveFailed; main text with `------ SERIALIZE PERFETTO TRACE (perfetto --save-all-for-bugreport) ------` and no trace → NothingRecorded; neither → NotCollected; real-report probe: NUU SaveFailed, A15 NothingRecorded.
- [ ] Implement, run, commit `feat(bugreport): find Perfetto traces in a report`.

### Task 2: One-shot Perfetto UI server

**Files:** Create `bugreport/PerfettoUiServer.kt`; test `bugreport/PerfettoUiServerTest.kt`.

**Interfaces:**
```kotlin
sealed interface ServeResult { data object Served : ServeResult; data object TimedOut : ServeResult; data object PortBusy : ServeResult; data class Failed(val message: String) : ServeResult }
class PerfettoUiServer(private val port: Int = 9001, private val timeoutMillis: Long = 60_000) {
    /** Binds 127.0.0.1:[port] (PortBusy if taken), calls [onReady] with the URL path, serves [trace] once, returns. Cancellable: cancelling closes the socket. */
    suspend fun serveOnce(trace: Path, onReady: suspend (url: String) -> Unit): ServeResult
}
fun perfettoUiUrl(port: Int, fileName: String): String  // "https://ui.perfetto.dev/#!/?url=http://127.0.0.1:<port>/<url-encoded name>&referrer=scrcpy_vwr"
```
HTTP: minimal HTTP/1.1 over `ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))`; handle `OPTIONS` preflight (204 with `Access-Control-Allow-Origin: https://ui.perfetto.dev`, `Access-Control-Allow-Methods: GET`, `Access-Control-Allow-Headers: *`), `GET /<name>` (200, `Content-Type: application/octet-stream`, `Content-Length`, streamed from disk, then return Served), anything else 404 (keep waiting). All responses carry the CORS and `Cache-Control: no-cache` headers. Socket accept timeout drives the 60 s limit; work on `Dispatchers.IO`.
- [ ] Tests (use a free random port, not 9001): GET returns the bytes with both headers and ends with Served; a GET to `/other` gets 404 and a later correct GET still works; OPTIONS → 204 with CORS; no request → TimedOut after a short test timeout; a socket already bound on the port → PortBusy; cancelling the coroutine releases the port (re-bind succeeds); `perfettoUiUrl(9001, "systrace.pftrace")` exact string; names with spaces are URL-encoded.
- [ ] Implement, run, commit `feat(bugreport): serve a trace once for Perfetto UI`.

### Task 3: Trace section

**Files:** Create `ui/bugreport/sections/TraceScreen.kt`; modify `BugReportWindows.kt` (entry), `ReportSidebar.kt` (icon `Icons.Outlined.Insights` or nearest), `ReportViewModel.kt` (parse + `fun openInPerfetto(trace: TraceFile)` exposing `perfettoState: StateFlow<PerfettoOpen>`; one server at a time — a second call while one is waiting is ignored and the state stays; the server job is cancelled in `close()`), `ReportSearch.kt` (counts trace names), `ReportWindow.kt`; tests `ui/bugreport/TraceSceneTest.kt`, `ui/NarrowWidthsTest.kt`.

**Interfaces:** `sealed interface PerfettoOpen { Idle; Starting; Waiting(url); Opened; PortBusy(path); NoBrowser(url); Failed(message) }`; `@Composable fun TraceScreen(data: TraceData?, state: PerfettoOpen, onOpen: (TraceFile) -> Unit, onReveal: (TraceFile) -> Unit, onOpenSite: () -> Unit, onOpenHealth: () -> Unit, modifier: Modifier = Modifier)`.

Screen:
- With traces: one card per trace (name, size, entry path muted), buttons **Open in Perfetto UI** (filled) and **Show in Finder** (Explorer/Files by OS). Status line under the buttons, animated in (fade + height with `layoutSpring()`): Starting "Getting the trace ready…", Waiting "Opened ui.perfetto.dev in your browser. It loads the trace from this computer; nothing is uploaded.", PortBusy "Port 9001 is in use, so Perfetto UI can't load the trace from here. Drag the file into ui.perfetto.dev instead." + Show in Finder + Open ui.perfetto.dev buttons, NoBrowser the URL as selectable text + Copy, Failed the message. Note under the card: "A built-in timeline comes in a later version." (no download UI in this PR).
- No trace: one card titled by reason — SaveFailed "The trace couldn't be saved", NothingRecorded "No trace was recording", NotCollected "This report has no trace" — body explaining, a "See Report health" text button (SaveFailed only), then "To include one next time" steps: "1. On the phone, open Developer options › System tracing. 2. Turn on Attach recordings to bug reports (Android 14+: long traces also work). 3. Start a trace, reproduce the bug, then take the bug report."
- Card spacing per Global Constraints; buttons wrap under each other under 520 dp.
- [ ] Tests: no-trace states for all three reasons at 360/520/700/1000 (text present, no squeeze, primary action inside window); trace card at 4 widths; clicking Open calls the VM once even when clicked twice; each PerfettoOpen state renders its text; status line animates (strictly between then settled with motion on); VM test with an injected fake server: PortBusy maps to PortBusy(path), window close cancels the server job; NarrowWidthsTest entry.
- [ ] Implement, run focused + package tests and both real-report probes, commit `feat(bugreport): Trace section with Open in Perfetto UI`.

### Task 4: Full check, hand check, PR

- [ ] Package tests + NarrowWidthsTest + both probes (skipped="0").
- [ ] Hand check: NUU Trace shows "The trace couldn't be saved" with a link to Report health; A15 shows "No trace was recording"; open the fixture zip with a fake trace (the implementer leaves one at a scratch path outside the repo, real Perfetto trace preferred if one can be captured from an emulator with `adb shell perfetto`) and click Open in Perfetto UI — the browser opens ui.perfetto.dev and loads it; click again while waiting — nothing breaks; close the window — port 9001 is free (`lsof -i :9001` empty).
- [ ] After OK: PR into `feat/bugreport-additions`, merge on green CI.
