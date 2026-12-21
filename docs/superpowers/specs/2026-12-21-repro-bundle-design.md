# Repro bundle: design

Feature 2 of the December 2026 feature set. Mockups: the original feature page
(https://claude.ai/artifact/6mJQxCTesbgKNRz75ThfB1, "Repro bundle") and the switches page
(https://claude.ai/artifact/89rvy2CbZPowtksvY681Cb, option "Settings + save sheet").

## Intent

A bug often shows up before anyone thought to record. A repro bundle lets the user save what just happened, after
it happened: the last minute of the screen, what they tapped, the log, the network requests, and a picture of the
device's state, in one `.vwrrepro` file that opens on a timeline where everything lines up. It serves the app's
whole audience: QA filing a ticket, a developer chasing a crash, a creator showing a vendor what broke.

The user wants control over what is captured. Two moments matter, and each gets its own place:

- **What is kept** (the cost: memory and phone work, paid before the bug) is decided in **Settings › Repro**.
- **What goes into a file** (privacy, decided after the bug, per file) is decided in the **save sheet**.

## Goals

- Save the last N seconds (Off, 30 s, 60 s default, 2 min) of a mirror window's phone with one action.
- Each source has its own on/off switch in Settings › Repro, with its cost shown beside it.
- The save sheet ticks what goes into this file; a source off in Settings shows greyed with a "Turn on" link.
- A `.vwrrepro` file opens in its own window with one synced timeline: video, steps, log, requests.
- Taps and keys in a repro open as a macro.
- Auto-save on crash or ANR, off by default.
- An agent can save a repro (`save_repro`) behind its own Settings › AI switch.

## Non-goals

- Keeping more than 2 minutes, or keeping to disk (the user chose memory; see Approaches).
- Repros for background agent sessions (no mirror window): a repro belongs to a mirror window.
- Editing or trimming a saved repro. Sharing goes through the existing share sheet.
- Starting network capture from a repro: a repro only keeps what the Network tab already captures.

## Anti-goals

- No extra work for the phone from the default sources. Screen video keeps the stream that already arrives, with no
  re-encode; logcat is read from the phone's own buffer at save; taps are what the window already sends.
- Nothing the user typed leaves the computer by default: typed text is hidden unless the user turns that off.
- Never slow the mirror. Keeping packets must not block the session's reader threads.

## The sources

| Source | Default | Kept how | Cost shown in Settings |
|---|---|---|---|
| Screen video | on | ring of encoded video packets, from the last key frame at or before the window start | about 1 MB per second at 8 Mbps (60 s ≈ 60 MB) |
| Taps and keys | on | the control messages the window sends, with times; sub-switch **Hide typed text**, on | tiny |
| Logcat | on | nothing kept: read from the phone's buffer at save for the window plus 5 minutes | about 2 MB at save |
| Network requests | on | nothing kept: the Network tab's capture already holds them | only while the Network tab captures |
| Screenshot | on | taken at save | at save |
| Device info | always (no Settings switch) | read at save: model, Android version, the foreground app and its version, screen size, language, serial | at save |
| Screen layout | off | one uiautomator dump at save | 0.5 to 2 s at save, can break running UI tests |
| Performance | off | the Inspect performance sampler's readings every 500 ms, kept for the window | 1 to 3% of one core |
| Bug report | off | started at save, added to the file when it finishes | 1 to 3 minutes, about 20 MB |

Device info has no Settings switch (it is tiny and every report needs it) but has a tick box in the save sheet,
because it carries the serial.

Taps and keys are kept as positions only: a repro never reads the screen's layout per tap (that is phone work and
can break UI tests). "Open as macro" therefore makes position-only steps; the user can re-record a step to target a
button.

## Settings › Repro

A new Settings page, in the sidebar after Bug reports. It holds:

- **Keep the last**: Off, 30 s, 60 s, 2 min (segmented). Off turns every keeper off; Save repro then still works for
  the at-save sources (screenshot, device info, logcat, network, layout, bug report) with no video or steps.
- The source rows from the table above: icon, name, one-line description, a switch, and cost tags. Taps and keys
  has the Hide typed text sub-switch, which slides open under it while the source is on.
- **Memory while kept**: a running total with a meter, updated as switches change.
- **Save a repro when an app crashes or stops responding**: off by default. It uses every source that is on, except
  a bug report.

Settings are app-wide: every mirror window keeps the same sources. The page follows the Settings browse pattern at
every width (sidebar narrows to icons).

## Saving

Entry points: a **Repro** button in the mirror window's title bar (a `PriorityBar` item; a green dot shows while
something is being kept), ⌘⇧R (Ctrl+Shift+R elsewhere), and auto-save.

The **save sheet** (a dialog over the mirror window) lists every source with a tick box and its size in this file:

- Sources off in Settings are greyed with "Off in Settings. Turn on", which opens Settings › Repro.
- Network is greyed with "The Network tab isn't capturing" when there is nothing.
- An optional **What happened** note.
- Totals: the file's size.
- **Save** writes `repro-<model>-<MMdd-HHmm>.vwrrepro` to Downloads/Scrcpy Vwr (the bug report save folder setting
  applies), then shows the same card as a saved bug report: Open, Copy file, Show in folder, Share.

Unticking leaves a source out of this file only; nothing stops being kept. The keepers' contents are snapshotted
when the sheet opens, so the minute the user is looking at doesn't slide away while they decide.

Auto-save skips the sheet, saves with every kept source ticked, and posts a notification ("Saved a repro of the
crash in <app>") with Open.

## The file

A `.vwrrepro` is a zip:

| Entry | When |
|---|---|
| `manifest.json` | always: format version, app version, saved-at, the window's start and end (computer clock, ms), the phone-to-computer clock offset, the note, the sources present |
| `video.mp4` | screen video; written by the existing `Recorder` from the kept packets (stream copy) |
| `steps.json` | taps and keys, in the macro file format (`ActionCodec`), each step with its time; typed text left out when hidden |
| `logcat.txt` | the log for the window, `-v epoch` lines, plus the 5 minutes before it |
| `network.har` | the captured requests in the window, through the Network tab's HAR export (secrets stay hidden) |
| `screenshot.png`, `device.json`, `layout.xml`, `perf.json`, `bugreport.zip` | when present |

Times: everything is stored on the computer's clock. The phone's clock offset is measured at save (one shell round
trip, `date +%s%3N`, halved) and applied to log lines; the video's packet times map through the session's
`StreamClock`. A file whose manifest version is newer than the app opens with what it understands and says what it
skipped.

## The repro window

A `.vwrrepro` opens in its own window, one per file, like a bug report (minimum 360×400, the `ReportWindow`
placement rules). Opening comes from the save card, File › Open (and drag and drop onto the main window), and the
OS file association.

- **Timeline** across the top: the window's length, with marks for taps (and steps), log errors and the crash,
  and failed requests. Dragging or arrow keys move the playhead.
- **Video** plays from the playhead; the step, log line and request at that time are highlighted.
- **Steps**, **Logcat** (reusing the bug report window's logcat view and its level filter), **Network** (request
  list and detail, read-only) and **Device** (device info, screenshot, layout, performance) as tabs or panes.
- Clicking any row moves the playhead to it.
- **Open as macro** turns the steps into a macro draft in the Macros tab of a mirror window of that phone, if one is
  open, else saves it to the library.

Wide: video left, timeline above, panes right. Narrow (under 840 dp): timeline, video, then tabs below. Every layout
follows the repo's adaptive rules.

## Agents

`save_repro(serial?, note?, include?: [source])` saves a repro of the phone's mirror window and answers the file's
path and contents. It needs an open mirror window (no background sessions). Its switch, **Save repros**, is in a new
Repro group in Settings › AI, Private data kind (the file holds screen video and the log), Ask by default. Typed text
is always hidden for agents, whatever the setting.

## Approaches

Where the last minute is kept was the one real choice:

- **Memory (chosen).** A ring of encoded video packets and control messages in memory, oldest dropped. About 60 MB at
  60 s, 120 MB at 2 minutes. Simple; nothing to clean up after a crash.
- **Disk.** 10 s temp segments, oldest deleted. Little memory, but writes about 1 MB/s the whole time, and needs temp
  folder cleanup after a crash. Only worth it for windows much longer than 2 minutes, which nobody asked for.

The user picked memory.

For where the switches live, the user picked **Settings + save sheet** over Settings alone (no per-file privacy),
a title-bar popover per phone (more to tune on every phone), and the save sheet alone (no way to save memory).

## Decided by the user

- Placement: Settings › Repro decides what is kept; the save sheet decides what goes into each file.
- Device info: no Settings switch, a save-sheet tick box.
- Taps and keys: on the timeline, Open as macro, typed text hidden by default.
- Network: only what the Network tab already captures.
- Auto-save on crash or ANR: a Settings switch, off by default, every source on except bug report.
- Keep in memory, not disk.

## My calls (the user may revise)

- The window lengths Off / 30 s / 60 s / 2 min, 60 s default; logcat reaches 5 minutes before the window.
- Repros only for mirror windows.
- Taps kept as positions only, no layout reads.
- Its own window per file; File › Open and drag and drop; file association.
- The `save_repro` agent tool, Private data, Ask by default; always hides typed text.
- Settings are app-wide, not per phone.
- New module `:feature:repro` (depends on core, mirror-api, logcat, network, actions, macros, bugreport, shots); the mirror
  window hosts the Repro button and save sheet through `:core:mirror-api`, as other features do.

## Answers to the builder check (my calls)

- **Taps into the session.** `:core:device` gains a public, always-on packet listener on `ScrcpySession` (video and
  audio packets, config packets included), called on the reader thread; listeners must only copy and enqueue. The
  keeper keeps the latest config packet and, after a mid-stream size change, starts the saved video at the first key
  frame after the newest config packet, so the mp4 has one size. A repro also keeps device audio when the session
  has it (about 16 KB/s), as part of Screen video.
- **Control messages.** The keeper listens to what the session sends (`ScrcpySession.send`), from any sender: the
  user, macro playback and agents. Each step in `steps.json` notes who sent it (you, a macro, or an agent's name).
- **Clock.** `:core:device` exposes a public mapping from a packet's pts to the computer clock (the session's
  `StreamClock`), so video, steps, log and requests share one clock. Arrival stamps are not used.
- **Performance.** The sampler moves behind an interface in `:core:mirror-api` (`PerfReadings`), implemented in
  `:feature:inspect`; with the Performance source on, the window runs the sampler headless even with the overlay
  off, and the overlay reads the same one. `:feature:repro` doesn't depend on `:feature:inspect`.
- **Steps file.** `steps.json` wraps the macro file: `{ "macro": <ActionCodec text>, "times": [ms per step] }`.
  `:feature:repro` depends on `:feature:actions` for the codec.
- **Network.** `CaptureRegistry` holds a phone's capture while capture runs, whether or not the tab is shown. The
  HAR writer moves out of the tab UI into a function `:feature:repro` can call with a time range. "Isn't capturing"
  means no capture session for that phone in the registry.
- **Lifetime and memory.** Keepers start when a mirror window opens and stop and free their memory when it closes.
  Settings shows the cost per phone and "≈ N MB with the M windows open now". No hard cap; above 500 MB in total the
  Settings page and the Run on many screen show a warning line.
- **Auto-save.** Writes to the bug report save folder (default Downloads/Scrcpy Vwr). Only phones with a mirror
  window. The debounce is per phone: one auto-save per phone per 30 s.
- **Open as macro.** The phone the repro was saved from: its open mirror window's Macros tab if there is one, else
  the library. Never another phone's window.
- **Opening files.** File › Open and drag and drop onto the main window in PR 3. The OS file association, if Nucleus
  packaging supports one, follows as its own small PR; not required for the feature to ship.
- **Logcat reach.** When the phone's buffer holds less than the window plus 5 minutes, the file has what there is,
  and the manifest says from when.

## Left to the builder

- The ring's data structure and the key-frame trimming rule's details, as long as the saved video starts on a key
  frame and covers at least the window.
- Crash and ANR detection (for example `logcat -b crash` and the events buffer's `am_anr`) and its debounce.
- The exact pane layout of the repro window at each width, within the repo's adaptive rules.
- The file name's collision rule.

## Split

Four sub-PRs into `feat/repro`, each merged on green:

1. The keepers (video packet ring, control-message ring, performance readings) and Settings › Repro.
2. The Repro button, the save sheet, and writing the file.
3. The repro window.
4. Auto-save on crash or ANR, and `save_repro`.
