# Bug Report Viewer Additions: design

Mockups (approved 2026-12-01):
- Sections: https://claude.ai/artifact/Q3L6dzELYzhHGMRuwt2dzE
- Trace tool download: https://claude.ai/artifact/2kxHy6V6ubFDLaC9qTmZth

Builds on `2026-11-30-bugreport-viewer-design.md` (PR #109). A parallel polish round
(`2026-12-01-bugreport-polish-design.md`, branch `worktree-bug-report-improvements`) changes Overview, Crashes, Apps,
Memory, Heat, Properties, Battery, Network and Kernel log screens.

## Intent

The user wants to see **all** information in a bug report in an easy UI. Today the viewer parses about 15 of the
report's outputs. Two real reports (NUU X6P_S, Android 12; Galaxy A15, Android 16) hold 239 and 292 `DUMP OF SERVICE`
outputs, 89 and 188 other `------ … ------` section kinds, plus zip files the viewer ignores (`dumpstate_log.txt`,
`dumpstate_board.txt`, `proto/*.proto`, `visible_windows.zip`, `.pb` tombstones). Everything else is only reachable in
the raw text window.

Audience is the app's QA and developer users, and anyone a tester sends a report to.

## Goals

- Every part of a report is reachable from a readable screen, not only the raw text window.
- New sections answer one plain question each, with real numbers from the report.
- Missing data is called out, so "no data" never reads as "no problem".
- Perfetto traces in a report can be opened: first in Perfetto UI, then in a built-in timeline.
- Same adaptive and motion rules as the rest of the app (repo `CLAUDE.md`).

## Non-goals

- Comparing two reports (still its own follow-up).
- Reports older than Android 7.
- Editing traces, recording traces, or uploading anything.
- A full Perfetto UI clone. The built-in timeline covers threads, slices and frames; deep work goes to Perfetto UI.

## Anti-goals

- Loading a whole report or trace into memory per window.
- Showing private addresses by default (MAC, BSSID, IMEI, serial) in parsed sections. Raw text (All services, raw
  text window) shows the report exactly as written; no masking there (user's pick A, 2026-12-01).
- Running a downloaded tool whose checksum was not verified.
- Downloading anything without asking.

## Constraints

- Same architecture as the viewer: `BugReportFile` indexes the main text once (`section(title)`, `dumpsys(service)`);
  each section has a parser in `bugreport/sections/` that runs the first time its sidebar item opens, and a screen in
  `ui/bugreport/sections/`. Sections are `ReportSection` entries with an icon in `ui/bugreport/ReportSidebar.kt`.
- Android 11+ splits DUMPSYS into CRITICAL / HIGH / NORMAL; a service can appear more than once
  (e.g. `activity` in CRITICAL and NORMAL). Parsers must pick the right one or merge.
- Vendor variation: Samsung adds services (`sem_wifi`, `sdhms`, …) and formats some differently. Parsers return null
  or partial data rather than fail; screens show what they have.
- Ktor client is already a dependency (`ktor.client.cio`); use it for downloads. `AppDataDir.kt` gives the per-OS app
  data folder.
- One subagent at a time (Gradle memory on this machine).

## Approaches

Section architecture: one sensible way, extend the existing per-section parser pattern. A generic "parse every
dumpsys into a tree" approach was rejected: dumpsys formats are free text and differ per service, so a generic tree
would be unreadable for most services.

Protobuf (`.pb` tombstones, `proto/*.proto`):
- **A1 (picked). A protobuf library** (Wire or protobuf-java) with Android's `.proto` schemas copied in. Exact field
  names. Adds a dependency and vendored schema files.
- A2. A schema-free wire-format walker. No dependency, but fields show as numbers.

`trace_processor_shell` for the built-in timeline:
- **B1 (picked). Download on first use**, cached, one pinned version with its SHA-256.
- B2. Bundle in every installer (+about 20 MB per platform).

Perfetto overall: **C (picked)**: "Open in Perfetto UI" first, built-in timeline as its own later PR.

## Branches and PRs

Feature branch `feat/bugreport-additions` off `main`. Each group below is its own PR into the feature branch, merged
when its CI passes and the user has hand-checked it. When all are in, one PR from the feature branch into `main`.

PR order and stacking *(my call)*: 1, 2, 3, 4, 6, then 5 (5 waits for the polish branch). While a PR waits for its
hand check, the next one may branch off it and is retargeted to the feature branch after the earlier one merges.
The "N missing" chip goes in the report toolbar in PR 1; its Overview link comes in PR 5 with the other Overview work.

1. **All services + Report health**
2. **Timeline + What was running** (includes the `visible_windows.zip` view tree decoder)
3. **CPU, Graphics, Power & Doze, Radios, Device setup**
4. **Trace section + Open in Perfetto UI**
5. **More for existing screens**: Overview fields, more crash sources (incl. `.pb` tombstones via A1), per-app page,
   Kernel log previous boot, Files opens `.proto` and `visible_windows.zip` as trees. Starts after the polish branch
   merges to `main` and is merged into the feature branch, since both touch the same screens.
6. **Built-in trace timeline** (trace processor download + track view)

## Sidebar

Groups, in order (group headers shown at full width only; the icon column keeps the order):

- **Report**: Overview, Report health, Timeline
- **Problems**: Crashes & ANRs, Logcat, Kernel log
- **Device**: What was running, CPU, Memory, Graphics, Battery, Power & Doze, Kept awake, Heat, Network, Radios,
  Storage, Device setup, Apps
- **Everything**: Trace, All services, Properties, Files

Badges: Report health shows the count of failed parts (amber). All services shows the total count. A section whose data
is missing from the report stays in the sidebar and explains what is missing (existing behavior).

## Sections

Each lists its question, sources, and content. Numbers in the mockup are from the NUU report.

### Report health
"Which parts of this report are missing or failed?"
Source: `dumpstate_log.txt`, plus `*** command '…' failed/timed out` markers and `Error dumping service` lines in the
main text.
Rows: one per failed or timed-out step, red for failed, amber for timed out or partial. Plain titles mapped for common
steps (Perfetto trace, previous boot's log via `logcat -L`, librank, iotop, board dump missing); otherwise the command
itself. One "slowest step" info row from `Duration of '…'` lines. Overview shows a chip "N missing" that opens this
section; the report window's toolbar shows the same chip.

### All services
"Can I read any part of the report?"
Source: every `DUMP OF SERVICE [CRITICAL|HIGH ]<name>:` block, every `------ TITLE (…) ------` section, and every zip
entry outside `FS/` plus notable `FS/` folders.
List with search and filter chips: Critical, High, Services, Sections, Files (with counts). Selecting an item shows its
text on the right (disk-backed, line numbers, Find), reusing the raw text window's reader. Under 700 dp: list first,
then push to the text with "Back to list" (task-screen pattern). "Open in raw text window" jumps to the same spot.
Index entries come from the existing `SectionIndex` pass; zip entries from the zip directory.

### Timeline
"What happened just before the bug?"
Sources: EVENT LOG (`am_kill`, `am_proc_died`, `am_crash`, `am_anr`, `am_low_memory`, `screen_toggled`,
`boot_progress_start`), dropbox entry times, crash and ANR times already parsed, LMK kills, batterystats level history,
the report time.
A strip with one lane per kind (Screen, App processes ended, Crashes & ANRs, System warnings, Battery, Report) and a
time axis; below, the event list newest first. Drag across the strip to select a range; the list filters to it (rows
fade). Hover a dot to light its row. Lane chips toggle lanes. Events before the event log starts (e.g. boot-time
tombstones) get a note under the strip. Clicking a crash row opens it in Crashes & ANRs.

### What was running
"What was on screen and in front when the report was taken?"
Sources: `dumpsys activity` (resumed activity, task stack), `dumpsys window` (`mCurrentFocus`), `dumpsys notification`
(posted count), `visible_windows.zip`.
Facts: focused app, activity, task, notifications posted. "Visible windows": one expandable tree per window from
`visible_windows.zip`. Those files are `ViewHierarchyEncoder` output (binary, map of properties per view); decode
class, id, size and visibility, and show other properties on expand. Kept although "On screen" was skipped earlier;
the user reversed that on 2026-12-01.

### CPU
"Was the phone busy or stalled?"
Sources: `CPU INFO` / `dumpsys cpuinfo` (load average, per-process %), `/proc/pressure` (PSI cpu, memory, io),
core count from `nproc`/props.
Load average line, busiest processes bars, "time stalled waiting (last 10 s)" bars from PSI `some avg10`.

### Graphics
"Which apps dropped frames?"
Sources: `dumpsys gfxinfo` (`Janky frames: N (P%)` per pid/package), `SurfaceFlinger` and `display` (resolution,
refresh rates).
Janky frames bars per app (count and %), display facts.

### Power & Doze
"Was it charging, dozing, or held awake?"
Sources: `dumpsys battery` (charger, max current/voltage, voltage, health, technology, temperature), `dumpsys power`
(wake locks held now), `dumpsys deviceidle` (`mState`, `mLightState`), `dumpsys jobscheduler` (job count),
`KERNEL WAKE SOURCES` (wakeup_count per source).
Facts block plus "What woke the CPU most" bars.

### Radios
"How good was the connection?"
Sources: `dumpsys wifi` (`mWifiInfo`: SSID, RSSI, standard, link speeds), `telephony.registry` (signal strength,
service state, carrier), `bluetooth_manager` (on/off, name, bonded devices).
Three cards. MAC, BSSID, IP, IMEI, the Wi-Fi network name, the phone's Bluetooth name and paired device names are
hidden ("Hidden", paired devices as a count) until "Show private details" is turned on in this window (user decision
2026-12-01). Signal labels: RSSI ≥ −55
excellent, ≥ −67 good, ≥ −80 fair, else poor.

### Device setup
"How is this phone set up and managed?"
Sources: `dumpsys user`, `account` (types only, account names hidden like addresses), `device_policy` (device/profile
owner, admins, suspended apps, allowed launchers, input methods), `dumpsys settings` (change history).
Facts plus "Changed settings" list.

### Trace (PR 4, then PR 6)
"What were threads doing, frame by frame?"
Source: `FS/data/misc/perfetto-traces/bugreport/*.pftrace` (and any `*.perfetto-trace` / `*.pftrace` under
`FS/data/misc/perfetto-traces/`).
- No trace: explain why from Report health (failed, or no background trace running) and how to turn on tracing
  (Developer options › System tracing, "Attach recordings to bug reports"; long traces on Android 14+).
- PR 4: trace facts (size, file) and **Open in Perfetto UI**: extract the trace to a temp file, serve it from a
  localhost HTTP server on **port 9001** (the port ui.perfetto.dev's content security policy allows; Perfetto's own
  `open_trace_in_ui` script uses it) for up to 60 s, open
  `https://ui.perfetto.dev/#!/?url=http://127.0.0.1:9001/<name>` in the browser. Perfetto UI loads it in the browser;
  nothing is uploaded. Server answers only that one path, with the CORS header Perfetto UI needs. *(Builder call:
  confirm the CSP against current Perfetto UI.)* If 9001 is busy, or the browser blocks the fetch: show the trace file
  in Finder/Explorer/Files with "Drag it into ui.perfetto.dev" and a button that opens ui.perfetto.dev.
- PR 6: built-in timeline (below).

### More for existing screens (PR 5)
- **Overview**: fingerprint, kernel version, baseband, bootloader, carrier (`Network:` header), verified boot state
  and lock (`androidboot.verifiedbootstate`, `vbmeta.device_state`), last boot reason, display, chip
  (`androidboot.hardware`, core count). Follows the polish round's grouped cards.
- **Crashes & ANRs**: "Why processes ended" bars from `dumpsys activity exit-info` (reason counts); "System health
  log" bars from `dumpsys dropbox` tag counts with entry times; tombstones that exist only as `.pb` are decoded (A1)
  and listed like text tombstones. Keeps the polish round's colors and grouping.
- **Apps › an app**: one page per package gathering exits, jank, wake locks, jobs, alarms, data use, memory PSS,
  permissions (granted/denied from `dumpsys package`) and app ops (`dumpsys appops`). Task-screen push under 840 dp.
- **Kernel log**: "Previous boot" tab from `LAST KMSG` / pstore when present.
- **Files**: `.proto` files open as decoded trees (A1); `visible_windows.zip` opens as view trees.

## Protobuf (A1)

Library: Wire (Kotlin-first, small runtime) unless the builder finds a blocker; protobuf-java is the fallback.
Schemas vendored from AOSP into `composeApp/src/jvmMain/proto/`: `tombstone.proto`, and the dump protos used by
`proto/*.proto` files (`activitymanagerservice.proto`, `windowmanagerservice.proto`, `surfaceflinger` layers,
`incident.proto` subset). Builder picks the minimal schema set that decodes the files in the two sample reports;
unknown fields show by number.

## Built-in trace timeline (PR 6, B1)

### Download flow (approved mockup)
1. **Ask**: card "Open this trace in the app": needs Perfetto's trace processor, one-time download, size, this
   computer's platform, "from Google's Perfetto releases", "stays on this computer". Buttons: **Download and open**,
   **Open in Perfetto UI instead**.
2. **Download**: progress bar, "X of Y MB", speed, time left, Cancel. The Trace sidebar item shows a progress ring;
   other sections stay usable.
3. **Check**: SHA-256 against the pinned value.
4. **Read the trace**: progress while trace processor loads the file.
5. **Ready**: tracks fade in, staggered.
- Errors: **Offline / network** ("Couldn't download the trace processor", Try again, Open in Perfetto UI, Back);
  **Check failed** (file deleted, never run, Try again, Open in Perfetto UI).
- Cancel: toast "Download canceled. Nothing was saved."
- One download at a time, app-wide (Koin single). Other windows that open a trace join it and show
  "Downloading trace processor · started in another window" with the same progress.
- Card spacing: generous vertical padding (user feedback on the mockup): about 24 dp between card blocks, 26 dp card padding, 14 dp between steps.

### Tool management
- Source: Perfetto release artifacts on `commondatastorage.googleapis.com/perfetto-luci-artifacts/<version>/<platform>/trace_processor_shell(.exe)`.
  Platforms: mac-arm64, mac-amd64, windows-amd64, linux-amd64, linux-arm64.
- One pinned version and per-platform SHA-256 in code. Download to a temp file, verify, move into
  `<AppDataDir>/tools/trace_processor/<version>/`, mark executable.
- Newer version: the app only moves to a new pinned version in an app release; when the pinned version changes and an
  older one is cached, the Trace card asks before downloading the new one ("Update trace processor").
- **Settings › Tools** row: "Perfetto trace processor", version and size or "Not downloaded · N MB when needed",
  location with Show in Finder/Explorer/Files, Remove (or Download).
- Run: `trace_processor_shell --httpd --http-port <random, never 9001> <trace>` bound to localhost, queried over its HTTP RPC, or
  `-q` with SQL queries; builder's choice. Process is killed when the window closes.
  Limit: a hard kill of the app (SIGKILL or a crash) can leave `trace_processor_shell` running until the OS reaps it; normal close and quit kill it.

### Timeline view
Process groups with thread tracks, slices nested by depth, time ruler, frame deadline lines, jank frames flagged.
Zoom with ⌘/Ctrl-scroll and W/S around the pointer, pan with A/D or drag, Fit. Clicking a slice shows its name,
duration (flag over 16.7 ms), start, thread, args. "Open in Perfetto UI" stays in the toolbar. Only visible time ranges
are queried; slices narrower than a pixel merge.

## Adaptive and motion

- All new sections follow the browse-screen sidebar (full, 156 dp under 700, icons under 520). List/detail inside a
  section (All services, Apps › app) uses the task-screen push under 700 dp (840 for the per-app page, matching
  `AdaptiveListDetail`).
- Section switches use the existing shared-axis transition. Bars grow on entry. Timeline range selection fades rows.
  Trace card height animates between states (`layoutSpring()`); checkmarks draw in; tracks fade in staggered.
  Under reduce motion, snap or fade.
- Narrow scene tests at 360, 520, 700, 1000 for every new screen; add each to `ui/NarrowWidthsTest.kt` where it has a
  primary action.

## Testing

- Sample reports (not in the repo, never committed):
  `~/Downloads/Scrcpy Vwr/Bug reports/bugreport-X6P_S-SP1A.210812.016-2026-12-01-04-06-31.zip` (NUU, Android 12) and
  `~/Downloads/Scrcpy Vwr/Bug reports/dumpstate-2026-11-30-17-28-24.zip` (Galaxy A15, Android 16). Use them through
  `RealReportProbeTest` (`-PrealReport=…`) and to cut fixtures.
- Parsers: unit tests on trimmed fixtures cut from the two sample reports (no full reports in the repo; strip
  serials, MACs, account names). Samsung format cases where they differ.
- `RealReportProbeTest`-style optional probe against local reports when present.
- Protobuf: decode a sample `.pb` tombstone and one `proto/` file.
- Trace processor: download, verify, cancel and mismatch paths tested with Ktor's mock engine; process launch tested
  behind an interface.
- Hand check per PR in the running app on both sample reports before merge.

## Left to the builder

- Exact parsing for each dumpsys format, per Android version, within the sources listed.
- Mapping table of dumpstate step titles to plain names in Report health.
- Wire vs protobuf-java if Wire has a blocker; minimal schema set.
- trace_processor query interface (HTTP RPC vs `-q`).
- Colors per timeline lane from the theme.
