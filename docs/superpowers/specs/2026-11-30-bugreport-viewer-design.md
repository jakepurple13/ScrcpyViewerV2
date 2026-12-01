# Bug Report Viewer: design

Mockup (approved 2026-11-30, round 3): https://claude.ai/artifact/Tea9zp4HpuvgnarAnScJPp

## Intent

Android bug reports (`adb bugreport`) are 15 to 80 MB zips around a 60 to 150 MB text file. Today, reading one means
unzipping it and scrolling a huge text file, or uploading it to a web tool. Scrcpy Vwr already talks to the phone, so
it can take a report in one click and show it in a readable window: what crashed, what froze, what drained the
battery, what was using memory, plus the logs with the same filter as the live Logcat tab.

It serves the app's QA and developer users: take a report the moment a bug shows up, or open one a tester sent.
Several reports can be open at once, each in its own window.

## Goals

- Take a bug report from a connected device, with real progress, and open it when done.
- Open a bug report `.zip` from disk: Open file…, Recent, drag and drop.
- One window per report. Several windows at once.
- Readable sections (below), each answering a plain question.
- Logcat with the Android Studio style filter of the live Logcat tab.
- Works at every window size (repo `CLAUDE.md`), with motion on every state change.

## Non-goals

- Comparing two reports. Mocked and liked; a follow-up PR (compare window in the mockup).
- Android 6 and older. Their reports are a single text file without the zip layout.
- Editing reports or uploading them anywhere.
- An "On screen" (activity stack) section. Shown in the mockup, not picked.
- Battery Historian-level detail. The Battery section is a summary.

## Anti-goals

- Loading a whole report into memory. Several open windows must not run the app out of memory.
- A window that stays blank for seconds while a report loads.
- A filter language that differs from the live Logcat tab's, apart from the `buffer:` key.

## Constraints

- Desktop Compose app. adb access through `adb/AdbClient.kt` (`shellStream`, `openExecStream`, `exec`).
- Live Logcat filter is `logcat/LogcatQuery.kt` with `logcat/QuerySuggestions.kt` and the field
  `ui/mirror/logcat/LogcatFilterField.kt`. Reuse them.
- Repo `CLAUDE.md` rules: adaptive layouts (Settings-style "browse screen" sidebar), `layoutSpring()`,
  `LocalReduceMotion`, narrow scene tests, no AWT move cursor, window minimum sizes set through
  `AppWindow(minSize = …)`.
- The app draws its own title bar and has no native menu bar.

## Approaches

Picked: **A**.

- **A. Index once, parse sections on demand (picked).** On open, read `main_entry.txt` to find the main text file,
  stream it once, and record each section's byte range. Parse Overview and Crashes right away; parse every other
  section the first time its sidebar item is opened, then cache it in that window. Small memory, window shows in about
  a second. Costs an index plus one parser per section.
- **B. Parse everything on open.** Simpler, but hundreds of MB per window and several seconds per open. Rejected:
  breaks the memory anti-goal with several windows.
- **C. Read the zip's `proto/*.proto` files.** Exact, but covers only activity, window and some battery data.
  Logcat, crashes and most sections still need the text. Rejected as the main path. A parser may use a proto file
  where it is easier, as a builder's choice.

## Taking a report

- Command: `adb shell bugreportz -p`. It prints `BEGIN:<path>`, then `PROGRESS:<n>/<total>` lines, then
  `OK:<device path to zip>` or `FAIL:<reason>`. Then `adb pull` the zip, then delete it from the device (as
  `adb bugreport` does).
- If the device prints no `PROGRESS:` lines, the bar is indeterminate during collection.
- Three steps shown: **Collecting on the phone** (percentage), **Copying to this computer** (size), **Opening**.
- Saved right away to `~/Downloads/Scrcpy Vwr/Bug reports/<zip name from the device>`. Create the folder if missing.
- **Cancel** stops the shell stream and the pull, and deletes any partial local file. Toast: "Bug report cancelled.
  Nothing was saved." dumpstate may keep running on the phone; that is accepted.
- **Keep working** closes the dialog; progress moves to the Reports rail item's ring and a row on the Reports screen.
- At most one report per device at a time. A second request shows "A bug report is already running on <device>".
  Different devices may run at once.
- When done, the report window opens and comes to the front, from whichever entry point started it. Toast in the
  main window: "Saved to Downloads › Scrcpy Vwr › Bug reports".
- Job state lives in one shared service (Koin single), so every entry point shows the same progress.

### Errors

- Device disconnects: "<device> disconnected. The bug report stopped."
- `FAIL:<reason>`: "The phone couldn't make a bug report: <reason>"
- Pull fails or the disk is full: "Couldn't copy the bug report to this computer: <reason>"
- Android 6 and older: the entry point is disabled with the reason "Bug reports need Android 7 or newer."

## Entry points

All four, plus Open file… and drag and drop:

- **A. Device detail.** A "Take bug report" button next to Mirror.
- **B. Mirror sheet › Actions.** A built-in "Bug report" tile after Developer options, state line "Take one". While
  collecting, it fills with progress like other busy tiles ("Collecting · 42%", then "Copying…").
- **C. Main window title bar ⋮ menu.** "Open bug report… ⌘⇧O" (Ctrl+Shift+O on Windows and Linux), "Take bug report
  on ›" with each connected device, then Settings…. The shortcut works in every Scrcpy Vwr window.
- **D. Tray / menu bar popup.** A bug icon on each device row, with a progress ring while collecting. Works with the
  main window closed.
- **Reports rail item** in the main window, between Actions and Settings (user's pick; mockup "Where the Bug reports
  list lives", option 1). The screen holds Open file…, a drop hint, running reports (ring rows with device and step),
  "Open now" (click to bring that window forward), and "Recent". While any report is being taken, the rail item
  shows a progress ring on any screen; it scales away when the report opens. "Keep working" in the take-report
  dialog shrinks the dialog toward the rail item. This is a single list screen: no list-detail split, since a click
  opens or focuses a report window.
- **Drag and drop** a report `.zip` on the main window or any report window opens it.

## Report windows

- One window per report file. Opening one that is already open brings its window forward and flashes its outline.
- Title: "Bug report · <device name> · <date, time taken>".
- Opens at 1000 × 700 dp, minimum 360 × 400, each new window 32 dp down and right of the last. Nothing about size or
  position is saved.
- Title bar: a pin button for "Keep on top" (toasts "Report window stays on top" / "…no longer stays on top"), like
  the Logcat window.
- Toolbar: a source badge ("From device" or "Imported"), the file name, "Search whole report", Show in Finder
  (Explorer, file manager), and a ⋮ menu: Copy device info, Open raw text, Show in Finder.
- Closing a window removes its row from "Open now". Closing the main window quits the app, as today, so report
  windows close with it.

### Sidebar

This is a "browse screen" (repo `CLAUDE.md`): the sidebar stays at every width. It narrows, then becomes an icon
column with tooltips, the same way `ui/settings/SettingsScreen.kt` does. The selection uses `SelectionHighlight`.
Sections, in order:

Overview, Crashes & ANRs, Logcat, Battery, Memory, Properties, Files, Apps, Kept awake, Network, Storage, Heat,
Kernel log.

Crashes & ANRs carries a count badge (crashes + ANRs + native crashes). During a search, items show match counts.

### Sections

Each section lists where its data comes from. Exact text formats vary across Android versions and OEMs; parsers
must skip what they don't recognize and show "Not in this report" instead of failing.

- **Overview.** Device name, model, software (Android version, OEM skin when known), build, security patch, uptime,
  battery level and temperature when taken. "What we found" cards: app crashes, app not responding, native crashes,
  apps closed for memory. Each card jumps to its section. Source: the main file's header, `SYSTEM PROPERTIES`,
  `dumpsys battery`, and the counts from the other parsers.
- **Crashes & ANRs.** Newest first. Type badge (CRASH, ANR, NATIVE), package, one-line message, time. Expands to the
  stack trace, with lines from the app's own package highlighted. Actions: Copy, Show in Logcat (sets the filter to
  `is:crash`), Open in raw text / ANR file / tombstone. Sources: crash buffer lines, `FS/data/anr/*`,
  `FS/data/tombstones/tombstone_*` (text).
- **Logcat.** See "Logcat filter" below.
- **Battery.** Level chart since unplugged (charging shaded), and "Use since unplugged" bars by app or component.
  Source: `dumpsys batterystats`.
- **Memory.** Free and total RAM, largest processes by PSS, apps closed for memory with time and amount freed.
  Sources: `dumpsys meminfo`, lmkd lines in logcat.
- **Properties.** Key/value table, filtered by the window search. Source: `SYSTEM PROPERTIES` (`[key]: [value]`).
- **Files.** Every entry in the zip with its size. Open shows a text file in the raw text window; other files get
  Show in Finder after extracting to a temp folder.
- **Apps.** Package, version name and code, last updated, target SDK, badges for DEBUG and SYSTEM. Source:
  `dumpsys package`.
- **Kept awake.** Wake locks with time held, and alarms that woke the phone by app. Wake lock names are often long:
  they always show in full, wrapping onto their own line above the bar, never cut off. Sources:
  `dumpsys batterystats`, `dumpsys alarm`.
- **Network.** Current connection (Wi-Fi name, signal, band, or mobile carrier), Private DNS mode, recent
  connectivity events, data used per app. Sources: `dumpsys connectivity`, `dumpsys wifi`, `dumpsys netstats`.
- **Storage.** Used and free, by category, largest apps. Source: `dumpsys diskstats`.
- **Heat.** Temperature per sensor with its throttling point, current throttling status, and past throttling when
  the report has it. Source: `dumpsys thermalservice`. Past throttling isn't shown yet: no real report with thermal
  history was available to build it from, so the block below the sensors shows the cooling devices instead.
- **Kernel log.** The `dmesg` output, in the logcat line style. Source: `KERNEL LOG`.

### Search whole report

- Scope (designer's call): only the sources behind the 13 sidebar sections, plus file names in Files. Text in other
  dumpsys sections isn't searched.
- Typing searches those sources in the background (cancel on each change) and shows match counts on sidebar
  items as they arrive.
- Enter jumps to the first section with matches.
- Matches are highlighted in Crashes, Properties, Files and Logcat. Properties and Logcat also hide rows without a
  match; in Logcat the search applies on top of the filter.

## Raw text window

User's pick: an in-app window, plus a way to open the file in the default text app. Mockup "Raw text", option 1.

- Opened by ⋮ › Open raw text (main text file), the crash cards' "Open in raw text / ANR file / tombstone", and Open
  in Files.
- Its own window, titled "<file name> · <device name>". One per file per report: opening the same file again brings
  it forward and scrolls to the requested spot. Opens at 900 × 640 dp, minimum 360 × 360. Closing the report window
  closes its raw text windows.
- Read-only. Reads from disk through a line-offset index, so a 150 MB file opens without loading it into memory.
- Opens at the right spot: a crash opens on the first line of its trace, highlighted briefly; a section opens on its
  header line.
- Line numbers. Monospace text, no wrapping, horizontal scroll.
- Find (⌘F / Ctrl+F): match count, next and previous (Enter, ⇧Enter, ⌘G / ⇧⌘G), matches highlighted. Runs off the
  UI thread for big files and shows progress.
- Jump list on the left: every `------ <TITLE> ------` section of the main file, with the current one highlighted as
  you scroll. Hidden for files without sections (ANR, tombstone). Under 520 dp it becomes a "Sections" menu button in
  the toolbar.
- Toolbar: file name, Find, current line, and **Open in default app**, which copies the file out of the zip to a temp
  folder and opens it with the system's default app for text files.
- Kept-on-top pin like the report window.

## Logcat filter

Same field, parser and suggestions as the live Logcat tab (`LogcatQuery`, `QuerySuggestions`, `LogcatFilterField`):
syntax colors, wavy underline and one-line hint on a bad term, up to 7 suggestions, the Picked app / Warnings and up
/ Crashes chips, click a tag or package to add `tag:` / `package:`, Alt-click to add the `-` form, ⌘K clears.

Changes for a saved report:

- New key **`buffer:`** with values `main`, `system`, `crash`, `events`, `radio`. Its hint: "buffer: expects main,
  system, crash, events or radio." It appears in the key suggestions only in report windows; the live tab doesn't
  get it.
- **`age:`** counts back from when the report was taken, not from now.
- **`package:mine`** is picked from a "mine = <package> ▾" menu listing the report's packages. It starts on the app
  with the most recent crash, else empty ("Pick an app").
- Every line in the report shows; there is no cap like the live tab's 20,000 (designer's call). A full report can
  hold several hundred thousand lines, so the window keeps a compact per-line index in memory (offset, level, pid,
  tid, time, tag id, buffer, package id; roughly 7 MB for 300,000 lines) and reads message text from disk when a row
  is shown or a filter term needs it. Filtering runs off the UI thread and cancels on each change. This means the
  live tab's `LogcatController` and list are not reused as is; `LogcatQuery`, the suggestions and the field are.
- Packages for saved lines (designer's call): best effort. Build a pid → package map from the report's process list
  (`PROCESSES AND THREADS`) and from "Start proc <pid>:<package>" lines. A line whose pid isn't known has an empty
  package.
- Columns: time, pid-tid, level, tag, package, message. Package hides under 700 dp, pid-tid under 520 dp.
- Status bar: "X of Y lines" and the stacked level bar, like the live tab. No Live dot, Play, or Clear.
- Starting query in a new window: empty, unless opened through "Show in Logcat".

## Narrow layouts

Check at 360, 520, 700 and full size (repo `CLAUDE.md`):

- Sidebar: full labels wide, narrower under 700, icon column with tooltips under 520 (mockup values; follow
  `SettingsScreen`'s actual widths and switch points).
- Toolbar: search folds into an icon under 520 and expands on focus; the file name hides; Show in Finder moves into ⋮.
- Overview grids and "What we found" cards reflow by width.
- Wide layouts are the mockup at 1000 dp.

## Motion

- Sections switch on the vertical shared axis used by the mirror rail; the selection highlight slides.
- Report window: the app's standard window enter animation. A desktop window can't grow out of an element of another
  window, so the mockup's "grows from the chip" becomes: the source (chip, tile, tray ring) finishes its progress,
  shows "Opened", and the new window appears in front.
- Take-report dialog: scale in; "Keep working" shrinks it toward the Reports rail item, whose ring scales in. The
  ring scales away when the report opens. Rows on the Reports screen expand in and collapse out.
- Raw text window: the jump list highlight slides as you scroll; Find's current match scrolls into view with a
  spring and a brief highlight.
- Progress bars, tile fill and rings move smoothly with progress.
- "Open now" and job rows expand in and collapse out. Crash cards expand and collapse with height.
- Filter: rows that stop matching collapse, rows that start matching expand; the count and level bar tween; chip
  checkmarks grow in; suggestions scale from the field.
- Search count badges pop in. Flash on the already-open window.
- Sidebar width changes are discrete switches and animate with `layoutSpring()`; dragging the window edge follows in
  the same frame.
- Reduce motion: everything snaps or fades.

## Loading

- On open: read the zip's central directory, `version.txt` and `main_entry.txt`, then stream the main text file
  once, building the section index (`------ <TITLE> (<command>) ------` starts a section; `DUMPSYS` sections split
  further on `DUMP OF SERVICE <name>:`). Show Overview as soon as the header and properties are read.
- A section's sidebar item shows a small spinner while it parses the first time.
- A zip that isn't a bug report: "This file isn't a bug report Scrcpy Vwr can read." The window doesn't open.

## Recent

The last 10 opened report files, newest first, kept across launches. Missing files drop out of the list.

## Left to the builder

- Exact section header formats, encoding of the zip (stored or deflated), and random access into the main file
  (extract it to a temp file, or re-read the zip entry per section).
- Parser details per section, and which `proto/*.proto` files, if any, are easier than text.
- Where the job service and window list live in Koin and `Main.kt`; reuse the Logcat window's pop-out patterns.
- Telemetry events, following the existing PostHog feature-event pattern (no report content).
- Tests: parser unit tests on trimmed fixture snippets (no personal data); narrow scene tests at 360, 520, 700 and
  1000 dp plus a `NarrowWidthsTest` entry; a device test for taking a report, gated like the other device tests
  (Samsung SM-A156U1, serial R5CX12GDWPZ).
