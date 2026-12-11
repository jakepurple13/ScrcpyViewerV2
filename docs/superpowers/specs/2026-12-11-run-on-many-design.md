# Run on many: one command, install, push or quick action across connected phones: design

Mockup (approved 2026-12-11, look 3 "Console", v3): https://claude.ai/artifact/3trCza3i7vCGwcsqgocPD8

The mockup still shows an 8-at-a-time cap and made-up quick-action categories. This document wins where they differ.

## Intent

With several phones connected, the user wants to do one thing on all of them (or a chosen few) at once and see each
phone's result:

- run an `adb shell` command,
- run a plain `adb` command (`reverse`, `forward`, `root`, `logcat -c` …),
- install an APK,
- push a file or folder,
- run one of their quick actions.

Today each of these is per phone: open a mirror window, use its Shell tab, Files tab or quick actions, repeat. QA
testers with a tray of phones and developers who need `adb reverse tcp:8081 tcp:8081` on every phone feel this most.

Audience: everyone the app serves (QA, developers, creators). The quick-action and install paths must be usable
without knowing adb.

## Goals

- A **Run on many** screen in the main window rail.
- Two ways in (the user picked "the mix"):
  1. Devices screen → **Select** → tick phones → **Run on N phones** (or a mode icon) → the Run on many screen opens
     with exactly those phones picked and that mode chosen.
  2. The **Run on many** rail item on its own: all ready phones picked.
- Look 3, "Console": phone list on the left, an output console on top of the main column, and the command card
  below it (the user asked for the console above the card).
- Five modes in one command card: Shell, adb, Install, Push, Quick action.
- **All at once** by default, with **One by one** as the other choice. **No concurrency limit**: every picked phone
  starts at once.
- Per-phone live status and output, an "All phones" summary, status filters, group same output, retry failed,
  copy all, stop.
- Works with many phones (20+) and many quick actions (25+): find boxes, filters, scrolling regions of fixed size.
- The adaptive and motion rules of the repo `CLAUDE.md`: every state change animates; works from 360 dp up.

## Non-goals

- MCP / agent tools for running on many phones. The agent already has per-phone tools; a fan-out tool can follow.
- Scheduling, saved "run lists" of commands, or running a sequence of several commands as one job.
- `.apks` bundles (bundletool archives) and `.xapk`. Single `.apk` and split-APK folders only.
- Pulling files from many phones.
- Keeping a history of earlier runs on screen. The console shows the latest run only (look 2 "Run feed" was not
  picked).
- iOS devices.

## Anti-goals (failure even if it works)

- **Running twice on one phone.** A phone on USB and Wi-Fi at the same time is two adb devices. It must appear as
  one row and run once.
- **Touching a phone the user did not pick.** New phones that connect while the screen is open join the list
  unticked.
- **A destructive command running without a confirm.** See "Risky commands".
- **The window stuttering** with 20+ phones streaming output. Output is batched per frame and capped per phone.
- A long-running command (`logcat`, `monkey`) timing out on its own. Only Stop ends it.

## Constraints and existing code (from recon)

- `AdbClient` (`:core:device`) has no global lock: every `shell`/`shellStream` opens its own socket and every
  `exec`/`startProcess` its own `adb` process, so N phones in parallel is fine. `QuickActions.runOn` in
  `:feature:mirror` already fans a command out with `async`.
- Live shell output with an exit code: `ShellRunner(adb, serial).stream(cmd): Flow<ShellEvent>` (`Output` chunks, then
  `Exit(code, millis)`; `code == null` when stopped; no timeout). Use this for Shell and Quick action.
- Plain adb, install and push: `AdbClient.exec` only returns at the end. Use `AdbClient.startProcess(vararg args)`
  (stderr merged into stdout) and read its stdout as it arrives; `Process.waitFor()` gives the exit code; destroy the
  process on Stop.
- Install today is `installArgs(serial, path) = -s serial install -r path` in `:feature:files` `FileTransfer.kt`. No
  split-APK support exists. `adbErrorLine(result)` extracts `Failure [...]`.
- Push progress today polls the phone with `stat -c %s` (`FileTransferQueue.withProgress`, `PUSH_POLL_MS`).
- Devices: `DeviceTracker.devices: StateFlow<List<Device>>` (`Device(serial, state, model, isTcp, info …)`). Ready
  means `state == DeviceState.Device`. USB + Wi-Fi pairing: `LinkedDevice(usb, wifi)` / `linkOf` in `:feature:devices`
  `ui/devices/DeviceLinks.kt`. Booting emulators are hidden by the Devices screen's `hidden` set.
- Connection kind is derived: `isEmulatorSerial(serial)`, `isTcp` = Wi-Fi, else USB. "Remote" phones exist only on
  `feat/remote-access`, not on `main`.
- Quick actions: `CustomAction` (`ToggleAction(on, off, …)`, `RunOnceAction(command, output, confirm, variables)`,
  `source: User|Ai`), `ActionStore.actions`, `CommandTemplate.substituteForShell`. The run flow (variables prompt →
  confirm → substitute → run) lives in `:feature:mirror` `ui/mirror/QuickActions.kt`. `VariablesDialog` is in
  `:feature:actions`. Actions have **no category, recent or favorite** today.
- No classifier for risky commands exists. Danger-styled `DialogButton(danger = true)` / `MenuItem(danger = true)`
  are private in `:feature:files` `FilesDialogs.kt` / `FilesMenus.kt`.
- Rail: `TopLevelRoute` (`:core:ui`), `label`/`icon`/screen `when`s in `composeApp` `ui/App.kt`. Navigation with
  arguments follows `ActionsNavigation` (a Koin single with a `SharedFlow` of requests, collected in `App.kt`).
- Devices multi-select: none today. `ActionsScreen` has an export-selection mode to copy (`exportSelection: Set?`,
  header with count, Select all / None).
- Console UI: the mirror Shell tab (`ShellTab.kt`, `ShellConsole.kt`) is single-phone and private to `:feature:mirror`.

## Approaches considered

1. **New `:feature:runmany` module (picked).** Its own screen, view model, run engine and console. Reuses
   `ShellRunner`, `AdbClient`, the install/push helpers from `:feature:files` and the action model from
   `:feature:actions`. Shared pieces that sit too high today move down (below). Clean module boundary that matches
   the module design; the cost is moving the quick-action prepare flow and `LinkedDevice` down.
2. Inside `:feature:mirror`: everything it needs is already there, but that module is the mirror window, and a
   main-window screen there muddies it.
3. Inside `:feature:devices`: closest to selection, but it would take on actions and file-transfer code it does not
   use.

The user picked 1 on 2026-12-11.

## Branch order

Built from today's `main`, before `feat/remote-access` merges (user, 2026-12-11). That branch changes
`DeviceLinks.kt` too; whichever lands second resolves the overlap with the `LinkedDevice` move. The Remote group and
filter chip are not built now; add them when remote access reaches `main`.

## Module and moves

`:feature:runmany`, package `com.programmersbox.scrcpyviewer.runmany` (engine, model) and
`com.programmersbox.scrcpyviewer.ui.runmany` (UI). Applies `scrcpy.jvm`, `scrcpy.compose`, `scrcpy.koin`. Depends on
`:core:common`, `:core:device`, `:core:ui`, `:feature:actions`, `:feature:files`. `composeApp` depends on it and
`AppModule` includes its `RunManyModule`.

Moves (no behavior change for the old callers):

- `LinkedDevice`, `linkOf` and whatever they need → `:core:device` (pure model; `:feature:devices` and runmany both
  use it).
- The quick-action prepare flow (which values to ask for, whether to confirm, substitute safely) → `:feature:actions`
  as a public helper, used by `:feature:mirror` `QuickActions` and by runmany. `VariablesDialog` stays where it is.
- `DialogButton(danger)` → `:core:ui` `ui/common`, so the risky-command confirm matches the Files dialogs.
- A navigation request type `RunManyRequest(serials: List<String>, mode: RunMode?)` and its `RunManyNavigation`
  (Koin single, `SharedFlow`) in `:core:ui` `ui/navigation`, next to `MainWindowRequests`, so `:feature:devices`
  can send phones without depending on runmany.

## Entry points

### Rail

New `TopLevelRoute.RunMany`, label "Run on many", placed after Actions. While the Devices screen is in select mode,
the rail item shows a count badge with the number of ticked phones (pops in, bumps on change, scales out at 0).

### Devices screen select mode

- A **Select** text button in the Devices list header. Pressing it puts the list in select mode: a checkbox slides in
  on every row (width animates from 0), and the header cross-fades to "✕ · N selected · All".
- Rows that are not ready (unauthorized, offline) cannot be ticked; their checkbox is dashed and their hint stays.
- A USB + Wi-Fi phone is one row (as today) and one tick.
- With at least one tick, a dark bar slides up from the bottom of the list: a wide **Run on N phones** button plus five
  mode icons (Shell, adb, Install, Push, Quick action) with tooltips. Narrow lists keep the same bar (icons only fit
  from 360 dp).
- Pressing the bar sends `RunManyRequest(serials, mode)` and selects the RunMany route (rail indicator slides, screen
  shared-axis transition). Select mode ends.
- Esc or ✕ leaves select mode and clears the ticks. In select mode, clicking a row toggles its tick instead of
  opening it.

### Rail item alone

Picks live in the app-lifetime `RunManyEngine` state, not the view model. The first open of the session picks all
ready phones. Later opens keep whatever is picked (so phones the user unticked stay unticked); "all ready" applies
again only when nothing is picked. The last mode and command typed are kept. (Design call, from the builder check.)

### Requests while the screen is open

A new request replaces the picked set and mode, unless a run is in progress, in which case the request waits and a
snackbar says "Finish or stop this run first". (Builder may pick a different way to say it.)

## Screen layout

Width breakpoint for this screen: **760 dp of content width** (the mockup's container query).

Wide (≥ 760 dp):

```
┌ rail ┬ Phones 4 of 4        All ┬───────────────────────────────────────┐
│      │ [Find a phone or serial] │ ┌ All phones · Pixel 8 · Galaxy … ──┐ │
│      │ [USB 2][Wi-Fi 1][Emu 1]  │ │ All 4  OK 3  Failed 1   Group Copy│ │
│      │ USB                      │ │ $ adb shell getprop ro.build…     │ │
│      │ ☑ Pixel 8 Pro      ✓     │ │ Pixel 8 Pro        15             │ │
│      │ Wi-Fi                    │ │ Galaxy A15 5G      14             │ │
│      │ ☑ Galaxy A15 5G    ✓     │ └───────────────────────────────────┘ │
│      │ Not ready                │ ┌ Shell│adb│Install│Push│Quick action┐ │
│      │ ☐ moto g play (dim)      │ │ adb shell [getprop ro.build…    ] │ │
│      │                          │ │ [All at once|One by one]  ▶ Run on 4│ │
└──────┴──────────────────────────┴───────────────────────────────────────┘
```

- Phone list column: 264 dp, `surfaceContainerLow`.
- Main column: console fills the height left over (minimum 150 dp); command card below, at its natural height.

Narrow (< 760 dp): the phone list column is hidden. The command card's footer gains a **phones chip** (stacked
device icons + "All phones" / "N phones" + ▾) that opens a menu with a find box, "All connected", and every phone with
a checkbox. The menu opens above or below the chip, whichever has room. The console and card stack as in wide.

Window minimum stays 360×480. Check 360, 520, 700 and full width.

## Phone list

- Header: "Phones" + "N of M" (picked of ready), and a text button **All / None** that applies to the phones the
  current filter shows; while a filter or find text is active it reads **All shown / None shown**.
- Find box (name, model, serial) and connection filter chips with counts: USB, Wi-Fi, Emulator (Remote later, see Branch
  order). Shown only when more than 8 phones are connected; with ≤ 8 they would be clutter.
- Rows grouped under small headers: USB, Wi-Fi, Emulators, then **Not ready** last. A group with no visible
  rows collapses away (height + fade). Filtered-out rows collapse the same way, so the list never jumps.
- Row: checkbox, device icon, name, "USB · Android 15" (or the not-ready hint), and a status slot on the right: empty,
  spinner (running), ✓ (OK), ✕ (failed), ⚠ (exit ≠ 0). The status icon pops in on change.
- Clicking the checkbox ticks; clicking the row of a phone in the current run opens its console tab; clicking the row
  of a phone not in the run ticks it.
- During a run, ticks cannot change (attempts show a short snackbar). The list stays readable.
- A phone that disconnects while not picked fades out of the list. A picked phone that disconnects stays, dimmed,
  with its tick cleared, until the user leaves the screen or it reconnects.
- New phones join unticked (anti-goal above), with an enter animation. A picked phone that disconnects and comes
  back also returns unticked.
- A USB + Wi-Fi phone runs over `LinkedDevice.primary` (USB first). If USB drops mid-run that phone fails
  "Disconnected"; Retry failed then uses Wi-Fi.
- Booting emulators are hidden, as on the Devices screen.

## Command card

One `surfaceContainerLowest`-on-surface card, 24 dp corners:

- **Mode tabs**: Shell, adb, Install, Push, Quick action, with a sliding filled indicator behind the current one
  (`layoutSpring()`). Below 640 dp the tabs drop their labels (icons with tooltips). Switching mode slides the body
  horizontally in the direction of the tab (shared X axis).
- **Body** per mode (below).
- **Footer**: (narrow only) phones chip · **All at once | One by one** · spacer · **Run on N** (or **Install on N**,
  **Push to N**). While running, the Run button becomes **Stop**. The Run button turns `error` red for risky commands.
  It is disabled with no phones picked or nothing to run, and then reads "Pick phones".
- Enter in a command field runs.
- **All at once | One by one** starts on All at once. The last choice is remembered (new setting
  `runManyOneByOne: Boolean = false` in `Settings`, no Settings screen row needed).

### Shell

`adb shell` prefix label + monospace field. Below it, a row of suggestion chips: the last 8 distinct shell commands
run from this screen (newest first), persisted. With no history yet, show 3 starter commands
(`getprop ro.build.version.release`, `pm list packages`, `settings get global window_animation_scale`).

### adb

`adb` prefix + field for everything after `adb -s <serial>`. The app splits the text into arguments the way a POSIX
shell would split words (quotes, backslash escapes; no variable expansion, globbing or pipes). Suggestions as for
Shell, with starters `reverse tcp:8081 tcp:8081`, `logcat -c`, `root`.

Refused before running, with an inline message under the field:

- a global flag that picks a device or server (`-s`, `-t`, `-d`, `-e`, `-H`, `-P`, `-L`): "Scrcpy Vwr fills in each
  phone. Leave out -s.",
- commands that are not for one phone: `devices`, `connect`, `disconnect`, `pair`, `start-server`, `kill-server`,
  `reconnect` (with no args is fine per phone; refuse `reconnect offline`), `version`, `help`, `mdns`, `host-features`,
  `wait-for-*` is allowed.
- `shell` as the first word: switch to the Shell tab with the rest moved over (a convenience, with a short note).

### Install

- A file line: "Choose an APK" (opens a file dialog) or the chosen file's name, size, package and version code when it
  can be read (`aapt`-free: read `AndroidManifest.xml` is out of scope, so show name and size only unless an existing
  helper gives more). Accepts a single `.apk` or a folder of split APKs (as saved by Pull APK).
- Flag chips: **Replace `-r`** (on by default), **Grant permissions `-g`**, **Allow downgrade `-d`**.
- Single APK: `-s serial install <flags> file`. Split folder: `-s serial install-multiple <flags> base.apk split_*.apk`
  (every `.apk` in the folder).

### Push

- A file line: "Choose a file or folder".
- **To** field for the folder on the phone (default the existing `DEFAULT_PUSH_TARGET`, `/sdcard/Download/`), with
  suggestion chips `/sdcard/Download/`, `/sdcard/DCIM/`, `/data/local/tmp/`.
- `-s serial push <file> <target>`: plain push (no temp-file swap), then the same media scan the Files tab runs.
  Progress polling covers single files; folders show "Pushing…" with no byte count.

### Quick action

- The grid holds the user's quick actions **and the mirror's built-in toggles** (`QuickToggle` in `:feature:actions`
  `ui/mirror/DeviceQuickActions.kt`: Dark mode, Wi-Fi, Airplane mode, Show taps, Auto-rotate; user, 2026-12-11).
  Built-ins carry a small "Built-in" label, sort after the user's actions under All, and use ids prefixed `builtin:`
  for favorites and recents.
- Turning **Wi-Fi off** or **Airplane mode on** cuts adb for phones connected over Wi-Fi. When any picked phone is on
  Wi-Fi only (no USB link), Run shows a confirm first: "N phones are connected over Wi-Fi and will disconnect. They'll
  show as Disconnected." listing them, with **Cancel** and **Run anyway**. Those phones then end as OK if the command
  was sent before the link dropped, otherwise Failed "Disconnected".
- With more than 8 tiles: a find box (matches name and command text) and filter chips **All · Favorites · Recent ·
  Toggles · Run once · Built-in**. (Actions have no category field; these filters use what exists.) With ≤ 8 tiles
  only the grid shows.
- A grid of action tiles (icon, name, "Toggle" / "Runs once"), 2–4 columns by width, inside a region capped at about
  three rows that scrolls, so the card never pushes the console off screen. Filtering moves tiles with FLIP and pops
  in newly shown ones. Enter in the find box picks the first match. Empty result: "No quick action matches “x”. Make
  one in Actions." with a link to the Actions screen.
- A star on each tile toggles **Favorite**. **Recent** lists actions run from this screen, newest first (last 8).
  Favorites and recents are stored by this feature, not in `actions.json` (the user's actions file stays unchanged).
- Toggle action picked: a **Turn on | Turn off** choice appears under the grid (height animates). Runs `on` or `off`.
- Run-once action with variables: on Run, `VariablesDialog` asks once; the values apply to every phone. An `App`
  variable lists apps from the first picked phone (builder's call if a union is cheap).
- An action that asks to confirm (`confirm = true`) or was made by an agent (`source == Ai`) always goes through the
  confirm dialog, listing the phones.
- Commands are filled with `CommandTemplate.substituteForShell`; a null result (command evaluates text) refuses with
  the same message the mirror uses.

## Risky commands

A small classifier in runmany marks Shell and adb text as risky when it contains, as words: `rm`, `pm clear`,
`pm uninstall`, `uninstall`, `reboot`, `wipe`, `format`, `dd`, `setprop persist.`, `settings delete`. Risky means:
the Run button turns red, an inline red note under the field ("Changes or erases data. You'll confirm before it
runs."), and on Run a confirm dialog: "Run on N phones?", the exact command, and the phone names (scroll past 8),
with **Cancel** and a danger **Run on N**. Quick actions use their own `confirm` flag instead (plus `Ai`, above).
Install with `-d` is not risky; it's a normal install.

## Running

A `RunManyEngine` (Koin single, app-lifetime scope) owns the current run, so leaving the screen does not stop it;
coming back shows it as it is. One run at a time.

- **All at once**: one coroutine per picked phone, all started together. No cap.
- **One by one**: phones in list order; each starts when the one before it ends (any result).
- Per phone:
  - Shell and Quick action: `ShellRunner.stream(cmd)`. `Output` chunks append; `Exit(code)` ends it.
  - adb, Install, Push: `AdbClient.startProcess("-s", serial, …)`; read stdout (merged) as it arrives; exit code from
    the process. Push progress: poll the target size on the phone (reuse the `:feature:files` polling, made public)
    and show "12.3 of 46 MB". Install shows "Installing…" (adb gives no progress) and has no timeout.
- Per-phone state: `Waiting → Running → OK | ExitNonZero(code) | Failed(reason) | Stopped`.
  - Shell/adb/action: exit 0 → OK; other code → ExitNonZero (amber, "Exit 1"), not Failed.
  - Install/push: exit 0 → OK ("Installed" / "Pushed"); otherwise Failed with `adbErrorLine` as the reason.
  - Phone disconnects during its run → Failed "Disconnected".
- **Stop** cancels every phone's coroutine (destroys processes, closes sockets); unfinished phones become Stopped.
- **Retry failed** reruns only Failed phones with the same command, in the same run.
- Output kept per phone: last 5,000 lines (as `ShellConsole`), older lines dropped with a "… earlier output dropped"
  marker. UI updates are batched (at most one state emission per frame) so 20+ streaming phones stay smooth.
- **Fixes** shown with a failure when adb names the cause:
  - `INSTALL_FAILED_VERSION_DOWNGRADE` → button **Retry with downgrade (-d)** for that phone.
  - `forward` with "Address already in use" on all but the first phone → a note: "Each phone needs its own computer
    port. Use tcp:9223, tcp:9224 …" (no button).
  - Builder may add more where the cause is obvious.

## Console

A dark panel (fixed dark colors, like a terminal, in light and dark themes; colors from the mockup: background
`#0F1716`, text `#D5E5E3`, prompt/OK `#4CDADA`/`#9CF1F0`, error `#FFB4AB`, amber `#F5BF48`, running `#A9C7FF`),
20 dp corners.

- **Tabs**: "All phones", then one tab per phone in the run, each with a status dot (running dot blinks). The strip
  scrolls horizontally with a fade at the right edge; the indicator underline slides (`layoutSpring()`). Selecting a
  phone (tab, list row, or a name in the All view) scrolls its tab into view. Switching tabs slides the content
  horizontally in the tab direction.
- **Bar** under the tabs: status filter chips with live counts **All · Running · OK · Failed · Exit ≠ 0** (a chip with
  0 hides unless selected; counts bump on change); then **Group** (Shell, adb, Quick action only), **Retry failed**
  (when any failed), **Copy**.
- **All phones view**: `$ <command>`, "on N phones · all at once", then one line per phone: name column (170 dp; above
  the output under 760 dp) and the last line of its output in the status color. Clicking a name opens that phone's
  tab. Status filters collapse non-matching lines (height + fade).
- **Group**: lines regroup under "── N phones answered the same ──" headers, largest group first; lines move with
  FLIP.
- **One phone view**: `# Name · serial`, the exact command with `-s serial` filled in (for adb modes), then the full
  streamed output, selectable, follow-bottom while at the bottom; fix buttons under a failure.
- **Copy**: All view copies every phone's full output, each block headed by the phone name and serial; a phone view
  copies that phone's output.
- Before the first run: a one-line hint and a blinking cursor.
- With no run and no phones picked, the bar says "No phones picked".

## Drag and drop

Dropping an `.apk` (or split folder) or other file onto the main window while it shows Devices or Run on many:

- An overlay offers two zones: **On the selected phones** (enabled only in Devices select mode with ticks) and **On
  all connected** (names any phones skipped as not ready).
- Dropping on a zone opens Run on many in Install (APK/split folder) or Push mode with the file filled in and those
  phones picked. It does not run until the user presses Run.
- Extends the main window's existing drop target (`mainWindowDropTarget` in `composeApp` `ui/App.kt`, which already
  takes report zips and traces).

## Motion (every state change)

Uses `layoutSpring()` for size/position, short tweens for fades/colors, `LocalReduceMotion` (snap or fade).

- Rail: indicator slides to Run on many; count badge pops/bumps/scales out.
- Devices select mode: checkboxes slide in/out; header cross-fade; ticks scale in; selection bar slides up/down; count
  bumps.
- Screen enter: shared vertical axis like other rail screens.
- Mode tabs: indicator slides; body slides on X; the toggle row and risky note animate their height.
- Phone list: filter/find collapse and expand rows and group headers; status icons pop; new phones enter.
- Quick-action grid: FLIP on filter; pop-in for shown tiles; star fills with a scale.
- Console: tab indicator slides; content slides on X; lines fade in; status filter collapse; Group FLIP; count bumps;
  running dots blink (no blink under reduce motion).
- Run/Stop button cross-fades; Run turns red with a color tween.
- Phones chip menu (narrow): scale + fade from the chip.
- Confirm dialog and drop overlay: scale/fade in and out.

## Storage

`<dataDir>/run-many.json`, owned by runmany: `{ shellHistory: [..8], adbHistory: [..8], recentActions: [..8 ids],
favoriteActions: [ids], lastMode, pushTarget }`. Deleted action ids are dropped when read.

## Telemetry

One event per run: mode, phone count, order, result counts. Never the command text, file names or serials (follow
the existing telemetry helpers in `:core:common`).

## Testing

- Engine (`:feature:runmany` jvmTest) with `FakeDevice`-style fakes: all-at-once starts every phone; one-by-one runs
  in order; exit codes map to states; Stop cancels and marks Stopped; Retry failed reruns only failed; disconnect
  fails a phone; USB + Wi-Fi phone runs once; output cap; adb argument splitting and refusals; risky classifier;
  install split folder builds `install-multiple`; downgrade fix reruns with `-d`.
- View model: request from Devices replaces picks and mode; request during a run waits; new phones join unticked.
- UI scene tests at 360, 520, 700 and 1000 dp (pass `motion` explicitly); add the screen to `ui/NarrowWidthsTest`.
  Devices select mode gets narrow tests too.
- `FullGraphTest` covers `RunManyModule`; `AppNavigationTest` / `TopLevelNavigatorTest` / `RailDirectionTest` for the
  new route.
- Hand check (user): several real phones plus an emulator, at least one on Wi-Fi.

## Left to the builder

- Exact file split inside the module; console composable structure; how per-frame batching is done.
- Whether to extract the mirror console's row rendering to `:core:ui` or write the dark console fresh.
- Wording of snackbars and refusals, keeping the plain-language tone of the app.
- Whether App-kind variables list apps from the first phone or the union.
- Icons (Material Symbols already used in the app).
