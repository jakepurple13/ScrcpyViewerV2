# Traces: record, open and read Perfetto traces: design

Mockup (approved 2026-12-03): https://claude.ai/artifact/22yvrUjxjMKudby56zX1Nd

Builds on the bug report trace work: `2026-12-01-bugreport-additions-design.md` (PR4 #117 "Open in Perfetto UI",
PR6 #131 built-in timeline, trace processor download in Settings › Tools).

## Intent

Today a Perfetto trace can only be looked at when it comes inside a bug report, and the built-in timeline shows
threads, slices, CPU scheduling and jank only. The user wants to:

1. Record their own system trace from a connected phone.
2. Open any Perfetto trace file, with no bug report involved.
3. See every kind of data a trace holds, in a UI that is easy to read, not only the timeline.
4. Use one viewer everywhere: a new Traces screen, a trace's own window, and the bug report's Trace section.
5. See the selected trace in a panel on the Traces screen, with a button (and a right-click item) to open it in its
   own window as well.

Audience: everyone the app serves (QA, developers, creators). Recording must work without knowing Perfetto config.

## Goals

- A Traces screen in the main window: a list of traces with the selected one in a detail panel.
- Record a trace from any connected phone with a preset, and optionally adjust data sources and buffer.
- Open `.perfetto-trace`, `.pftrace` and `.trace` files from a file picker or by dropping them on the window.
- A viewer with tabs covering every data kind (below). A tab with no data says what to record to get it.
- One `TraceViewer` composable, reused in three places.
- The adaptive and motion rules of the repo `CLAUDE.md`: every state change animates; works from 360 dp up.

## Non-goals

- Editing traces, merging traces, or comparing two traces side by side in one view.
- Recording on iOS, or on phones without Perfetto (Android 8 and older).
- Heap profile viewers (flame graphs for Java heap dumps and native heap samples). Recording them is offered; the
  viewer lists that they are present and sends deep work to Perfetto UI. A flame graph can be a follow-up.
- A full Perfetto UI clone. Perfetto UI stays one click away.

## Anti-goals

- Loading a trace into the trace processor twice because it is shown in two places.
- A recording that silently fails or leaves a trace file on the phone after it was pulled.
- Downloading the trace processor without asking (the existing ask-first card is reused).
- Any panel or window that snaps between states.

## Decisions (user, 2026-12-03)

All five picks from the mockup:

1. **Traces is its own rail destination**, placed under Reports: Devices, Presets, Actions, Reports, Traces,
   Settings.
2. **Popping out keeps the panel live.** "Open in new window" opens the trace window; the Traces panel keeps showing
   the same trace. Both views share one loaded trace (one trace processor session).
3. **Recorded traces save to `~/Downloads/Scrcpy Vwr/Traces/`**, beside `Bug reports/`.
4. **Traces inside saved bug reports are listed** in an "In bug reports" group. Delete is off for them (they live in
   the zip); Rename is off too.
5. **Shipping: a feature branch with sub-PRs, then one PR into main**, as the bug report additions did. Each sub-PR
   is reviewed and hand-checked on its own. Order:
   1. Traces screen, open files, trace window, right-click menu, shared viewer shell (Overview + existing Timeline).
   2. Recording.
   3. Viewer tabs, a few per PR (see "Viewer tabs" for the groups).
   4. The bug report's Trace section uses the shared viewer.

## Approaches

**Viewer reuse.** Picked: one `TraceViewer` composable that takes an already loaded trace (a holder around
`TraceQueries` plus `TraceTimeline`) and knows nothing about where the file came from. Each host supplies the session
and its own extra header buttons. Rejected: keeping the bug report's `TraceScreen` and building a second viewer for
files (two copies to keep in step); and a viewer that loads its own file (would load the trace twice when the panel and
window both show it, an anti-goal).

**Loaded-trace ownership.** Picked: an app-wide `TraceSessions` registry keyed by the trace's real path (for a
trace in a report: zip path + entry). Hosts `acquire` and `release`; the session closes when the last host releases
it. This is what lets the panel and the trace window share one processor. Rejected: one session per host (double
memory and load time).

**Recording transport.** Picked: run the phone's own `perfetto` binary through adb with a text config built in the
app, as an app-wide job like bug report capture (`BugReportJobs`). Rejected: bundling `record_android_trace` (Python,
not shipped with the app) and driving Perfetto UI's recording over WebUSB (needs the browser and conflicts with adb).

## Traces screen

- A task screen (`AdaptiveListDetail`), like Devices and Presets. Two panes from 840 dp; narrower, list first and
  the viewer is pushed over it with "Back to list", Esc and ⌘[ (Ctrl+[).
- List pane header: title "Traces", **Record trace** (filled) and **Open file…** (tonal). A search field filters by
  name, device and file name. A dashed "Drop .perfetto-trace, .pftrace or .trace files here" hint at the bottom; the
  whole main window accepts the drop, with an overlay while dragging.
- Groups, in order: **Recorded on this computer** (files in the Traces folder, newest first), **Opened files** (files
  opened from elsewhere, remembered across launches, newest first), **In bug reports** (traces in the saved and
  recently opened bug reports that `readTraces` finds). Empty groups are hidden. A row shows an icon, name, a sub-line
  (device · length · size, or folder · size), and a date or time.
- Row names: a recorded trace is named "<device> · <preset>" until renamed; an opened file shows its file name; a
  report trace shows its entry name with the report as the sub-line.
- Right-click menu (outside any `PriorityBar` item): Open, Open in new window (⌘↩ / Ctrl+Enter on a focused row; ⌘⇧O stays Open bug report), Open in Perfetto
  UI, Rename… (inline edit in the row), Show in Finder (Explorer / file manager), Share…, Delete…. For opened files
  Delete becomes "Remove from list" (the file is kept). For report traces Rename and Delete are disabled, Delete with
  the tooltip "This trace lives inside its bug report". Delete asks nothing; the row collapses and a snackbar offers
  Undo, and the file goes to the system trash when the snackbar ends (builder: if moving to trash isn't available on a
  platform, delete only after the snackbar ends).
- Detail panel: the shared viewer, with "Open in new window" and "Perfetto UI" in its header.
- Empty state (no traces at all): a short text that names both actions, with the same two buttons.

## Trace window

- One window per trace (keyed like `TraceSessions`); opening it again brings the window forward. Title:
  "<name> · <device> · Trace". Minimum size 360×400 (add it to the `CLAUDE.md` list of minimum sizes).
- Holds only the viewer: no list, no "Open in new window". The viewer's selected tab, zoom and selection are its own
  (not shared with the panel).
- Opened from: the panel's button, the row's right-click item, and the bug report Trace section's button.
- Motion: on macOS use `animateMacFrame` (see Nucleus 3 memory/notes) for the window appearing; elsewhere the platform
  default. The mockup's "outline flies to the window" ghost is a nice-to-have; the builder may drop it if a
  cross-window animation isn't practical, keeping the window's own open animation.

## Recording

### Entry points

The record dialog opens from: the Traces screen's Record trace button; the device detail pane (beside Take bug
report); the main window's ⋮ title bar menu ("Record trace on" each connected device, like "Take bug report on"); and a
mirror window's overflow / tools menu (builder picks the existing menu that fits). Opened from a device or mirror, the
phone is picked already.

### Dialog

- **Phone**: connected devices; one older than Android 9 is listed but disabled with the reason.
- **What are you looking into?**: preset cards. Each turns on a fixed set of data sources:

  | Preset | Sources |
  |---|---|
  | General | scheduling, CPU frequency, app tracing, logcat, memory counters |
  | App startup | scheduling, CPU frequency, app tracing, frame timeline, logcat, memory counters; plus the cold-start option |
  | Scrolling and frames (default) | scheduling, CPU frequency, app tracing, frame timeline, logcat |
  | Battery and power | scheduling, CPU frequency, battery counters, power rails, logcat |
  | Memory | scheduling, memory counters, logcat, Java heap dump |
  | Custom | whatever is ticked |

  Ticking or unticking a source by hand switches the preset to Custom.
- **App to focus on (optional)**: a package picker (installed packages). It adds the app to `atrace_apps`, Java heap
  dump and native heap targets.
- **Cold start** (App startup only, shown with an expand animation): force-stops the app, starts recording, then
  launches it (`am start` of its launcher activity) once tracing has started.
- **Length**: 5 s, 10 s (default), 30 s, 1 min, Until I stop. "Until I stop" still has a ceiling (builder: 10 min) so
  a forgotten trace can't fill the phone.
- **Advanced** (collapsed): buffer size (32, 64 default, 256 MB) and the data source checklist:
  scheduling and thread states, CPU frequency and idle, app tracing (atrace categories gfx, view, input, am, wm, dalvik,
  binder_driver, sched, freq), frame timeline (Android 12+; disabled with reason on older), logcat, process and memory
  counters, battery counters, power rails (shown always; empty on phones without rails), Java heap dump at the end
  (debuggable apps), native heap sampling (profileable apps).
- **You'll get these tabs**: the viewer tabs, each lit or dimmed by whether the ticked sources feed it.
- **Perfetto config**: the generated text config, read-only, with Copy.
- Remember the last preset, length, buffer, app and custom source set (app settings).

### Running

- States, shown in the dialog with a shared-axis slide from the form: **Recording** (ring showing elapsed of total,
  buffer use, Stop now), **Copying from phone** (bytes of total), **Opening** (trace processor loading). Then the dialog
  closes, the new row slides into the top of the list, selected, and the viewer opens.
- Closing the dialog while recording does not stop it: the recording is an app-wide job (like bug report jobs), and
  the Traces screen row shows its ring and step until done. Re-opening Record on that phone shows the running dialog.
- While recording, the mirror window of that phone shows a red "Recording trace" chip (with elapsed time).
- Stop now (or "Until I stop") ends the trace early and keeps what was recorded.

### On the phone (builder may refine)

- Android 9: `traced` may be off. Ask once in the dialog, then `setprop persist.traced.enable 1`.
- Config goes over stdin, not as a file path, because SELinux blocks `perfetto` reading most shell-writable paths on
  Android 12+: e.g. push to `/data/local/tmp/scrcpy-vwr-trace.pbtx`, then
  `cat <cfg> | perfetto --txt -c - -o /data/misc/perfetto-traces/scrcpy-vwr-<time>.perfetto-trace --background`, which
  returns a pid. Stop early with `kill -TERM <pid>` (Perfetto flushes and writes the file). Poll for the process to
  end for the normal finish.
- Pull with the same machinery as bug report pulls, then `rm -f` the phone's trace and config files (also on cancel,
  like `BugReportJobs`).
- A phone that disconnects mid-trace fails the job with "<device> disconnected. The trace stopped." and keeps nothing.
- Save as `~/Downloads/Scrcpy Vwr/Traces/<yyyy-MM-dd_HH-mm-ss>_<device>.perfetto-trace`, plus a small sidecar (or app
  settings entry) holding the display name, device, preset and length for the list. Builder picks sidecar vs index;
  rename changes only the display name, not the file.

## Viewer

### Shell

- Header: name, a meta line (device · Android version · length · size · when / where), and the host's buttons:
  Open in new window (panel and bug report only), Perfetto UI, ⋮ (Show in Finder, Share, Copy path, Close trace).
- Tabs in one row that scrolls sideways at narrow widths; the indicator slides between tabs. Switching tabs uses a
  horizontal shared-axis transition, direction by tab order. Tabs without data are dimmed but still open.
- Frames tab shows a red count of janky frames.
- The trace processor download card (`TraceToolCard`) shows in place of the tabs until the tool is ready, exactly as
  in the bug report today.
- Loading shows the processor's progress (bytes loaded).
- Each tab runs its queries the first time it opens and keeps the result while the trace is loaded.
- A tab with no data shows a dashed card: what is missing, which preset or source records it, and a "Record again
  with …" button that opens the dialog with that source ticked (only when a phone is connected).

### Viewer tabs

Every tab is queries against the loaded trace (`TraceQueries.query`). Table and module names are Perfetto's stdlib;
the builder checks them against the pinned trace processor version and falls back to raw tables where a module is
missing.

| Tab | Shows | Sub-PR group |
|---|---|---|
| Overview | Trace facts; "What stands out" cards (janky frames, longest main-thread block, cold start, low-memory kills, GC, busiest process, slowest binder call, log errors), each jumping to its tab or timeline spot; cold start phase bar when a startup is found; data sources present and missing | 1 |
| Timeline | The existing built-in timeline, extended: track groups (Frames, CPU, each process with its threads, Device) that collapse with a height animation; collapsed process groups show a CPU summary strip; frames expected/actual with jank colors; thread-state strip on threads (Running, Runnable, Sleeping, Uninterruptible); counter tracks (CPU frequency, process RSS, battery current); logcat marks lane; find-slices with match count and dimming; details drawer (slice facts, args, thread-state split during the slice, children, binder calls); drag across to select a range with a summary (frames, slices by total time, log lines, CPU busy); zoom to slice and to range | 1 (as today) then 3a (extensions) |
| Frames | p50/p90/p99, frame-time histogram with the budget line, janky-frame table (time, duration, jank type, layer, frame); click jumps to the timeline | 3a |
| CPU | Use per core, CPU time by process, time at each frequency per cluster, top threads (running and runnable time) | 3b |
| Memory | RSS over time per process, system free memory, low-memory kills, GC events with freed and paused, memory at the end per process (RSS, anon, file, swap, oom_adj) | 3b |
| Power | Battery level and current, power rails per subsystem, wakelocks held | 3b |
| Processes | Every process (pid, threads, CPU time, slices, peak RSS, lifetime) expanding to its threads | 3c |
| Logcat | Lines recorded in the trace, level chips, package filter, "Timeline" link per line | 3c |
| Binder | Transactions (time, from, to, method, duration), slowest first, "Timeline" link | 3c |
| Slices | Every slice name (numbers at the end folded) with count, total, average, p95, max; filter; click finds them on the timeline | 3c |
| SQL | A query box with example queries, results table, row count and time, Copy as CSV | 3d |
| Trace info | File, size, recorded time, length, device, build, Perfetto versions, buffer use, dropped events, overruns, ftrace errors, data sources, the config used (from trace metadata when present) | 1 |

Motion inside tabs: the details drawer opens with a height animation and cross-fades when the selection changes;
zoom transitions the visible range rather than jumping; SQL results fade in; tables use the app's list placement
springs.

## Bug report Trace section (sub-PR 4)

Keeps the trace picker (chips when a report has several traces) and Open in Perfetto UI. Below them the shared viewer
replaces the timeline-only view. Adds Open in new window (the trace window above, keyed by zip + entry). The
`InAppTrace` download / reading flow moves into the shared viewer's loading so both hosts behave the same.

## Narrow widths

- 360 dp: list first; rail icons only; the viewer's header buttons drop their labels; tabs scroll; timeline label
  column 88 dp; details drawer one column; Overview cards one column; dialog presets two per row, form and "You'll get"
  stack.
- 520 and 700 dp: still one pane (two panes start at 840); labels return as width allows.
- Add the Traces screen, record dialog and trace window to `ui/NarrowWidthsTest.kt` and add narrow scene tests at 360,
  520, 700 and 1000 dp.

## Constraints

- Existing pieces to build on: `TraceProcessorTool` / `TraceTool` (pinned download, Settings › Tools),
  `TraceProcessorSession` (`TraceQueries`), `TraceTimeline` / `TimelineSource`, `TraceTimelineModel` and its canvas,
  `PerfettoUiServer` (port 9001), `BugReportJobs` (adb job pattern), `AdbClient.shellStream` / `shell`,
  `AdaptiveListDetail`, `PriorityBar`, `layoutSpring`, `LocalReduceMotion`.
- Only numbers are formatted into SQL, never user text (as `TraceTimeline` does). The SQL tab is the exception: it
  runs what the user types, read-only use of their own trace.
- Desktop: no AWT move cursor; menus outside `PriorityBar` items.
- One subagent and one Gradle build at a time on this machine.

## Loaded-trace lifetime (user, 2026-12-03: pick B)

- The Traces panel holds one loaded trace. Selecting another row releases the current one at once (its processor
  stops unless a trace window still holds it) and loads the new one, showing "Opening" progress. Leaving the Traces
  screen keeps the panel's trace loaded; it is released when the window closes or another trace is picked.
- Each trace window holds its trace until the window closes. Many trace windows can be open at once; that is how
  the user keeps several traces at hand.
- ⋮ › Close trace releases the trace for that view only (the panel returns to its empty state; a window closes).
- So `TraceSessions` is reference counted with no cache: a session lives while at least one view holds it.

## Calls made after the builder check (author's, 2026-12-03)

- **Rename on an opened file** changes only the display name kept in the remembered list. Files outside the Traces
  folder are never renamed on disk.
- **Delete or Remove from list while the trace is open**: at the click, the trace window for it closes, the panel
  moves to the next row, and the view releases its session, so the processor stops before the file is touched. The
  file goes to the trash when the snackbar ends. Undo restores the row only and doesn't reopen a closed window.
- **Leftovers on the phone**: a disconnect mid-trace can leave `perfetto` running and files under
  `/data/misc/perfetto-traces/scrcpy-vwr-*` and `/data/local/tmp/scrcpy-vwr-trace.pbtx`. The app removes them, and
  stops any `perfetto` it started (pid kept per serial), when that phone next connects and before each new recording on
  it. Only files with the `scrcpy-vwr-` prefix are touched.
- **"In bug reports"** scans every zip in `~/Downloads/Scrcpy Vwr/Bug reports/` plus the recently opened reports, in
  the background after launch, and caches results by path and modified time. The group fills in with its own row
  enter animation; the rest of the list never waits on it.

## Left to the builder

- Sidecar file vs app-settings index for recorded trace names and metadata.
- Exact Perfetto stdlib modules per tab and fallbacks per trace processor version.
- Which mirror window menu gets "Record trace".
- Whether the cross-window "ghost" animation is feasible.
- Splitting the viewer-tab sub-PRs differently if a group turns out large.
