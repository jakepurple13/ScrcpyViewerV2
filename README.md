<p align="center">
  <img src="core/common/src/jvmMain/resources/icon.png" width="128" alt="Scrcpy Vwr icon">
</p>

<h1 align="center">Scrcpy Vwr</h1>

<p align="center">
  A desktop app for mirroring and controlling Android devices, built on the
  <a href="https://github.com/Genymobile/scrcpy">scrcpy</a> protocol with Compose Multiplatform.
</p>

---

## What it is

Running [scrcpy](https://github.com/Genymobile/scrcpy) usually means typing a command in a terminal and remembering
which flags you want. Scrcpy Vwr replaces that with a desktop app: a live list of connected devices, a searchable
list of every scrcpy option as checkboxes, and saved presets you can share.

It is not a wrapper around the `scrcpy` program. The app includes its own scrcpy client. It talks to `scrcpy-server`
directly, decodes the video with FFmpeg, and draws it in a window the app owns. scrcpy-server and adb come bundled,
so you do not need to install scrcpy, adb or FFmpeg.

## Features

### Devices
- **Live device list.** Uses adb's `track-devices` stream, so devices appear and disappear as they connect. You never
  need to press refresh.
- **Device states.** Shows each device as ready, unauthorized (accept the prompt on the phone), or offline.
- **Simple and advanced views.** Clicking a device opens a simple pane: connection, Android version, serial, the
  chosen preset and a large **Mirror** button. **Advanced options** opens the full options pane. The app remembers
  which view you used.
- **Info tab.** Battery, storage, memory, display, network and software details for the selected device. Battery and
  memory refresh every 5 seconds. **Copy as text** copies every field, for bug reports.
- **Wi-Fi debugging.** Pair a device with a QR code, a pairing code, or an IP address, or scan the network for
  devices. You can also switch a USB device to Wi-Fi with one click. Devices on the network are found through mDNS,
  with a `dns-sd` fallback on macOS.
- **Restart adb** from the device list when the adb server gets stuck. If mirror windows or Wi-Fi devices would be
  lost, the app asks first.
- **Emulators.** A collapsible Emulators section under the connected devices lists your Android Virtual Devices with
  their API level and size. **Start** boots one with no emulator window of its own, so Scrcpy Vwr is its window, and
  shows each boot stage. **Stop** works on any running emulator, including ones started elsewhere. The ⋮ menu has Cold
  boot, Mirror when ready, Show emulator window, Show in Finder (Show in folder on Windows and Linux), Wipe data and
  Delete emulator. **New** creates a phone, tablet, watch or TV emulator without opening Android Studio, from an Android
  version already on your computer or one to download. The list of versions and the download come from Google
  (`dl.google.com`). A version is only downloaded when you press **Create**, after you accept its license; its row then
  shows the progress and can be canceled. Deleting an emulator can also remove an Android version no other emulator uses.
  While no emulator uses an Android version, a line under the list says how much space it takes. Its **Review** button
  opens **Android versions**: every installed version with its size and the emulators that use it. An unused one can be
  deleted there with its bin button, or all unused ones with **Delete N unused**. The line goes when none is left.
  To tell what is used, the app looks for emulators in the standard folder and in the folders that Android's environment
  variables name, such as `ANDROID_AVD_HOME` and `ANDROID_USER_HOME`.
  Nothing has to be installed first. An Android SDK that is already on your computer is used: the app finds it through
  `ANDROID_HOME`, `ANDROID_SDK_ROOT`, the standard folder or a folder you choose. Without one, or when it lacks the
  Android Emulator, **Create** or **Start** offers to download what is missing into it, or into the standard folder, where
  Android Studio finds it too. On Windows the app also helps to turn on Windows Hypervisor Platform, which emulators need;
  Google has no emulator for Windows and Linux on ARM.

### Options and presets
- **Every scrcpy 5.2 option** as a checkbox. Options that take a value add a text field or dropdown.
- **Search and filter** options by group: Video, Audio, Control, Device, Window, Recording, Camera, Virtual display
  and Connection.
- **Generated command.** Shows the equivalent `scrcpy -s <serial> …` command line, with a copy button.
- **Per-device options.** Each device remembers its own options.
- **Presets.** Save, edit, duplicate, delete and apply presets, and set one as the default for new devices.
- **Import and export** presets as `.scrcpypresets.json` files or pasted JSON. When an imported name already exists,
  you choose Replace, Keep both or Skip.

### Mirroring
- **Several mirror windows at once**, one per device.
- **Mouse and keyboard input**, including scrcpy's UHID keyboard and mouse modes.
- **Navigation buttons:** Back, Home, Recents, Volume up/down, Rotate and Power.
- **Audio playback** from the device.
- **Screenshots and screen recordings**, saved to a capture folder you choose in Settings.
- **Screenshot thumbnail.** After a screenshot, a thumbnail floats in the corner for 6 seconds (hover to keep it).
  Copy puts the PNG image on the clipboard, Show in folder reveals the file, and you can drag it into another app.
  Settings › After a screenshot can instead copy it at once or open the markup editor.
- **Markup editor.** Draw on a screenshot in its own window: Pen, Arrow, Box, Circle and Pixelate in four colors,
  with Undo. Save writes a new `-edited.png` next to the original and never overwrites it.
- **GIF export.** When a recording stops, its thumbnail offers **Export GIF**. Trim the clip, pick a width
  (320, 480 or 640 px) and a frame rate (10 or 15 fps), and see a size estimate. The app's bundled FFmpeg encodes it.
- **Zoom** from 25% to 400%, plus fit to window.
- **Drag and drop files.** Drop an APK to install it. Other files go to `/sdcard/Download/`.
- **Reconnect.** If a device disconnects, the window keeps the last frame and offers Reconnect when the device returns.
- **Send input to other windows.** One mirror window can lead. Its taps, swipes, scrolls, typing, nav buttons and
  quick actions also go to the other mirror windows you pick. Positions map by percent of each device's screen.
- **Arrange mirror windows.** An Arrange button in the title bar (and in the menu bar icon) tiles open mirror windows:
  As placed, Grid, Side by side, Focus this window or Cascade. Windows animate into place and keep their device's
  shape. **Keep tiled** re-tiles them as windows open and close; dragging a window turns it off.

### Quick actions sheet
A bolt button in each mirror window's side toolbar opens a sheet beside the device screen. The window grows to make
room, so the mirrored image keeps its size. Drag the sheet's edge to resize it. It has these tabs:

- **Actions.** Quick-settings tiles: dark mode, Wi-Fi, airplane mode, show taps, auto-rotate, Developer options and
  Reboot. Your own custom actions appear below them.
- **Apps.** Every launchable app, with icon, name, package and version. Search, filter to user or system apps, and
  Launch, Force stop, Uninstall or Copy package name.
- **Files.** A file browser for the device's shared storage. Pull, push, move, rename, delete and make folders.
  Drag files in from your computer, or drag rows out to Finder or Explorer. On macOS and Windows the copy starts after
  you drop, with no wait. A transfers tray shows progress, speed and Cancel.
- **Data.** Browse the SQLite databases of an app on the device. The app list is the same one the Network tab uses:
  every installed package, debug builds first. A debug build opens through `run-as`; any app opens on a rooted
  device through `su`. It can pop out into its own window.
- **Network.** See everything an app sends and receives over the network, live, like a browser's network panel.
  Every connection the app opens goes through your computer while you watch, so nothing is missed: web requests
  (HTTP and HTTPS) with their URL, status, timing, headers and body, WebSocket messages both ways, MQTT messages,
  DNS lookups, and any other connection as raw bytes.
  - **Set up once:** the tab needs a small companion app, **Scrcpy Vwr Capture**, on the device. Press **Install**
    to put it there. Nothing installs on its own: not when you open the tab, and not when you press **Start
    watching**.
  - **Watch an app:** pick it, then press **Start watching**. The list has every installed package, not only the
    apps with an icon. Background and system services are in their own group. Apps that share one Android user ID
    (system apps often do) show each other's traffic, and the list says so.
  - **Watch every app:** switch **Picked apps** to **All apps** to see the whole phone's traffic at once. A
    **Whole phone** chip shows while it is on. Narrow the list with **Apps**: a checklist of every app seen so far
    (system apps too), with live counts and a search. Each checked app gets a chip; remove a chip with its ×. No
    chips means every app. Each window keeps its own app filter, and the filter starts with every app each time.
  - **Privacy in All apps mode:** every app on the phone sends its traffic through your computer while you watch,
    not only the app you care about. Scrcpy Vwr asks before it switches. Nothing leaves your computer, and if Scrcpy
    Vwr closes or the cable comes out, the phone's apps reconnect on their own within 5 seconds.
  - **Kinds of traffic:** the chips **HTTP**, **WS**, **MQTT**, **DNS**, **TCP**, **UDP** and **Errors** filter the
    list, and you can pick several at once.
    - **MQTT** (the messaging protocol many smart home and IoT apps use, plain, over TLS or over WebSockets): a
      timeline of every packet with its topic, QoS, retain flag and payload. **Copy as mosquitto_pub** gives a
      command that sends the same message again.
    - **DNS:** each name an app looked up and the addresses it got back. Rows that would only show an IP address
      show the name it came from instead.
    - **TCP and UDP:** anything else (a game, a custom protocol, a local device) shows its address, bytes each way,
      duration, and the first 64 KB each way as hex and text.
  - **Unknown app:** now and then Android can't tell which app opened a connection (it closed too fast, or it was a
    broadcast packet). Those rows are listed under **Unknown app**, and the detail says why.
  - **Work with the list:** search and the filters fade and slide the rows into place. **Copy as cURL** repeats one
    request in a terminal. **Save all as HAR** exports the list for other tools. **Open in new window** gives each
    watched app its own window. **Clear** empties only the window you press it in.
  - **Network conditions:** press **Conditions** in the bar to see how the app behaves on a bad network. Pick
    **Slow 3G**, **Fast 3G**, **Lossy Wi-Fi**, **Offline**, or **Custom** (latency, download, upload and loss
    sliders). The condition covers every app the window captures, and stays when you stop and restart capture. It
    only shapes traffic while capture runs. Each row shows the time the condition added (**+544**), the
    **Timing** tab shows the same time as a striped phase, and a lossy condition marks an app's retries. **Offline**
    cuts only the captured apps by default. **Whole phone** also turns off Wi-Fi and mobile data. It needs a USB
    connection, because turning off Wi-Fi would cut a Wi-Fi debugging connection. Turning the condition off brings
    the radios back. So does closing the window or quitting the app, and the next launch repairs them after a crash.
    While a condition is on, an amber strip (red for Offline) sits under the bar, and a chip names it in the mirror
    window's title bar. Every mirror window starts at **Normal**.
  - **What the companion can reach:** only the apps you watch go through it, and it never connects to services on
    your computer (requests to `localhost` or the computer's own addresses are blocked and say so).
  - **Live layout (optional):** the companion also has an accessibility service, off unless you turn it on. When it is
    on, screen layouts are read in milliseconds instead of a second or two, even while the screen animates. It reads
    only when Scrcpy Vwr asks and sends only to the computer the phone is plugged into. Its card in the companion app
    shows whether it is on; tapping it opens Accessibility settings. When it is on for a phone, Inspect, macros, agent
    tools and repros all read that phone's layout through it; when it is off, they fall back to `uiautomator dump`.
    Turn it on from the desktop in Inspect › Layout: a **Snapshot** chip shows where the tree came from and how old it
    is, and **Make it live** opens a card that says what you get and turns the service on over USB (installing or
    updating the companion first if needed). **Turn off when this phone disconnects** is ticked by default. A phone that
    refuses services set from a computer (often a work phone) gets a button that opens the setting on the phone, and
    Inspect waits up to 2 minutes for it. While on, a green **Live** chip follows the screen; its menu turns it off.
    Macros, agents and repros use it quietly, with nothing to set.
  - **Settings › Network capture:**
    - **Block QUIC** (on by default): many apps use QUIC (HTTP/3), which can't be read. Blocking it makes them fall
      back to regular HTTPS, which Scrcpy Vwr can read. Turn it off to see the app exactly as it behaves normally;
      its QUIC traffic then shows as UDP. A change applies from the next **Start watching**.
    - **Let emulator apps reach this computer** (off by default, emulators only): inside an emulator, `10.0.2.2` is
      your computer. Turn this on when an app in the emulator talks to a test server on your computer. It never
      applies to real phones.
  - **Private DNS:** with Android's Private DNS on **Automatic**, the phone falls back to regular DNS while you
    watch, so lookups show. With a specific Private DNS provider, lookups stay encrypted: the tab says so, they show
    as encrypted connections to the provider (port 853) under **Unknown app**, and other rows show addresses instead
    of names. Lookups keep working either way.
  - **What still can't be read:** QUIC (HTTP/3) when **Block QUIC** is off, and apps that pin their certificates
    (banking apps often do): those show the host name only. Phones that can only run 32-bit apps see web requests
    only (HTTP, HTTPS and WebSockets from apps that use the proxy setting), and **All apps** is not available there.
  - **HTTPS on a rooted device:** Scrcpy Vwr reads the traffic of all apps, except apps that pin their certificates.
    **Stop** and **Uninstall** take the certificate off the device again.
  - **HTTPS on a device that is not rooted:** first add the certificate to the device. In the companion app, tap
    **Save certificate**. Then open **Settings**, **Encryption & credentials**, **Install a certificate**, **CA
    certificate**, and pick `scrcpy-vwr-ca.crt` from Downloads. Remove it there by hand when you are done. Apps built as
    debug builds then work if they trust user certificates. Add this to the app's network security config
    (`res/xml/network_security_config.xml`, set as `android:networkSecurityConfig` on `<application>`):
    ```xml
    <network-security-config>
      <debug-overrides>
        <trust-anchors>
          <certificates src="user" />
        </trust-anchors>
      </debug-overrides>
    </network-security-config>
    ```
    Other apps show their host names only. The first connection to a host from an app that rejects the certificate
    fails once, then passes through untouched, so the app keeps working. The same happens for a server your computer
    doesn't trust (a company network that inspects traffic, or a dev server with its own certificate): the row says
    so, and the app's own trust decides. **Clear** gives those hosts another try.
- **Logcat.** Live `adb logcat` with Android Studio's filter language (`tag:`, `package:`, `level:`, `is:crash`,
  regex and more), level colors, folded stack traces and autocomplete. **Show in Logcat** in the Apps tab filters to
  one app. **Open in new window** moves Logcat to its own window, with an always-on-top pin.
- **Send.** Four segments: Link, Notification, Broadcast and Activity. **Notification** posts a test notification (title,
  text and a Big text, Default or Inbox style) on Android 10 and newer. It shows as “Shell” on the phone, and a new one
  replaces the last. Each form shows the adb command it runs, with Copy command, and keeps the phone's last 20 sends
  under Recent: click one to fill the form, or send it again. **Broadcast** sends `am broadcast` with an action, an
  optional receiver (typed, or picked from an app's receivers) and typed extras (string, int, long, float, bool).
  **Activity** starts an app's activity (picked or typed) with an action, a data URI, flags and extras, and shows the
  launch time. **Save as quick action** turns any of them into a custom action.
  **Link:** open a web link, custom-scheme link or intent URI on the device. Pick the app to open it with, force-stop
  first for a cold start, and see the launch time. History is kept per device, and starred links are shared by all
  devices. **Save as quick action** turns a link into a custom action.
- **Shell.** An `adb shell` console with live output, Stop and Ctrl+C, a filter, Pause, Copy and command history.
- **Inspect.** Look at how the screen on the device is built. Every tool is off until you turn it on in this
  window, and the tab says what each one costs the phone first.
  - **Layout:** point at the mirrored screen to see each element's box, class, ID and size in dp; click to pick one.
    Dragging, scrolling and keys still reach the phone. The tree list and the picked element's properties show beside
    it, with **Copy selector** (a UI Automator `By` selector and a Compose test matcher) and **Tap it**. The tree reads
    again when the screen changes, at most once a second; **Freeze screen** stops that. A "Layout on" chip shows in
    the title bar, and minimizing the window turns Layout off.
  - **Accessibility:** **Check screen** finds elements with no label, touch targets under 48 × 48 dp, and text whose
    contrast with its background is too low (read from the frame the mirror already shows). Each issue is numbered,
    with a pin on the mirror at the same number; click a row to see the fix and box the element. Filter by Labels,
    Targets or Contrast, turn on **Check again when the screen changes**, and copy or save the list as Markdown for a
    ticket. When an AI agent runs `check_accessibility` on the phone, its issues show under your list in a
    **Checked by <agent>** card (no pins), until you press **Dismiss** or it checks again.
  - **Performance:** frame rate, janky frames, CPU and memory (PSS) of the app in front, with a chart of its last 48
    frame times against the display's frame interval. A small overlay (HUD) sits in a top corner of the mirror and
    stays there whatever tab is open: **Compact** shows the numbers, **Graph** adds the frame bars, and a click on it
    switches the two. Scrcpy Vwr draws it, so it never shows in screenshots or recordings. **Record trace (10 s)**
    opens the trace recorder with the app filled in. It reads nothing until you turn it on.

### Custom actions
- **Actions page** in the main window. Build a **Toggle** (with a command that reads its state) or a **Run once**
  action, with a name, an icon and `adb shell` commands.
- **Variables.** `{variables}` ask for a value when the action runs: text, a list, or an app picked from the device.
- **Output** goes to a toast, the Shell tab or nowhere. Actions can ask for confirmation first.
- **16 templates** such as Grant permission, Start activity, Send broadcast and Stay awake.
- **Import and export** actions as JSON. The import preview shows every command and never runs anything.
- **AI skill.** Settings › AI installs a skill into Claude Code, Gemini CLI, Codex, Grok CLI or a folder you pick.
  The AI tool can then write actions that appear in the app within about 2 seconds, in a "Made by AI" group.

### Macros
- **Record** taps, swipes, keys and typing in the mirror window's **Macros** tab, or press ⌘⇧M (Ctrl+Shift+M on
  Windows and Linux). Steps that hit a button with an accessibility id or text find it again by that, so a macro
  keeps working when the screen moves.
- **Review** before saving: rename, drop or re-record a step, add waits ("Wait until text shows", or a pause), and
  pick **Keep my timing** or **As fast as possible**.
- **Play** from the Macros tab or from its tile in the quick actions sheet. The tab follows each step, and Esc stops.
- **Play on many** from a macro's ⋮ menu, or from the **Macros** filter in the Many screen's Quick action grid.
  Each phone shows its own step and its own failure.
- **Import and export** macros as JSON, with the quick actions in the same file format. **Leave typed text out**
  keeps passwords off the file; a step left out asks for its text when the macro plays, and the text isn't saved.
  The Actions page's export offers the same switch. A file from a newer Scrcpy Vwr imports what this one knows and
  says what it skipped.

### Repros

Every mirror window keeps its last minute in memory: the screen video with its sound, and the taps and keys sent to
the phone (by you, a macro or an agent). Settings › Repro sets how long (Off, 30 s, 60 s or 2 min), what is kept, and
what a repro reads when it is saved; it shows the memory this takes.

When something goes wrong, click the Repro button in the title bar (or press ⌘⇧R, Ctrl+Shift+R elsewhere). The sheet
lists each source with its size: untick what to leave out of this file. Sources off in Settings show "Turn on". Add a
note on what happened and click Save. The repro is written to Downloads/Scrcpy Vwr as a `.vwrrepro` file, a zip with:

- `manifest.json`: when it was saved, the window's start and end, the phone's clock offset, your note
- `video.mp4` (and `video-before.mp4` after a Reconnect)
- `steps.json`: the taps and keys as a macro, with each step's time and who sent it
- `logcat.txt`: the log for the window and the 5 minutes before it
- `network.har`: the requests the Network tab captured in the window
- `screenshot.png`, `device.json`, `layout.xml`, and `bugreport.zip` when ticked (the bug report is added when it
  finishes)

A part the phone doesn't answer within 10 s is left out and named in the manifest.

To open a repro, click Open on the card after saving, choose ⋮ › Open repro… in the main window, drop the
`.vwrrepro` file on the main window, or double-click it in Finder or Explorer (installed builds). Each repro opens in its own window: the video on the left and the panes on the
right (stacked in a narrow window), with the timeline above them. The timeline marks each step, log error, crash,
failed request and reconnect; click or drag it to move, use ← and → (with Shift for 5 s) and Space to play or pause.
The panes follow the playhead: Steps (click a step to go to it), Logcat (the bug report window's log view; click a
line to go to its time), Network (each request with its headers and body), and Device (device info, the screenshot
and the screen layout). Open as macro sends the steps to the Macros tab of that phone's mirror window when one is
open, or saves them to your macros.

The Repros tab on the rail lists every repro in Downloads › Scrcpy Vwr, newest first and grouped by day: each row shows
the screenshot, the phone, the time and length, the note, a Crash mark when the log has one, and its parts. Search
by note or phone. Pick one to see its timeline marks and parts, and to open it, open its steps as a macro, show it in
its folder, share it, or delete it (to the Trash, with Undo). A repro you open or drop from another folder is copied
into Downloads › Scrcpy Vwr first, so it stays in the list.

**Save a repro when an app crashes or stops responding** (Settings › Repro, off by default) saves one on its own
while a phone's mirror window is open: with every source that is on except the bug report, at most one per phone
every 30 seconds, so a crash loop makes one file. A notification says "Saved a repro of the crash in <app>", with
Open. Agents can save one too, with `save_repro` (see AI agents).

### AI agents
An AI agent on your computer (Claude Code, Gemini CLI, Codex or Grok CLI) can look at what the Network tab captures
and, if you let it, start and stop watching. Ask it things like "why did checkout fail?", "did login send the right
token?" or "start watching the shop app, I'll tap Buy, then tell me what the API returned". The agent reads the same
requests you see: devices, capture state, requests of every kind with headers, bodies and timing, and the apps seen.
It can search, and it can wait for the next request that matches. Under the hood this is a small MCP server inside
the running app.

- **Turn it on:** Settings › AI › **Let AI agents use network captures**. It is off until you turn it on. The status
  line under the switch says where it listens (`127.0.0.1:47321` by default) and how many tools are connected. Agents
  can only reach it while Scrcpy Vwr is running.
- **Add it to a tool:** **Add to an AI tool…** lists the tools. Tools found on this computer start checked, the
  others unchecked; only the checked ones get the server's address and access key in their own user settings, and
  nothing is written for the rest. Each tool shows **Added**, **Update** (its settings have an old port or key) or **Not added**, and
  **Remove** takes the entry out again. Only the `scrcpy-vwr` entry changes; everything else in the file stays as it
  was, and the first change saves a copy next to it as `.bak`. The files are:
  - Claude Code: `~/.claude.json`
  - Gemini CLI: `~/.gemini/settings.json`
  - Codex: `~/.codex/config.toml`
  - Grok CLI: `~/.grok/config.toml`

  For any other tool that speaks MCP over HTTP, **Copy settings** copies the address and key as JSON to paste in.
  Restart the tool (or start a new session) after adding it.
- **What agents can do** (Settings › AI):
  - **Read captures** is always allowed while agent access is on.
  - **Each tool that changes something is Off, Ask or Allow.** **Off**: agents can't use it. **Ask**: the first
    time a tool wants to change something, the mirror window (or a notification, for a background session) asks you;
    **Allow** lasts until you close the window or press Stop, **Always allow** also sets that tool to Allow, and
    **Don't allow** keeps it from asking again for a minute. **Allow**: no question.
    New installs start with every change tool at Allow, except **Open, stop and reset apps**, **Send broadcasts**,
    **Save repros** and **Create emulators** (Ask), and **Watch every app**, **Offline for the whole phone** and
    **Delete emulators** (Off). An install from before keeps its settings: tools that were on take its old Ask me or Allow.
    **All ask** and **All allow** on the Overview tab set every tool that isn't Off at once, with Undo.
  - **Watch every app (All apps)** (Off by default): lets an agent switch the capture to the whole phone. At Ask
    you confirm it. An agent that has no control yet and asks for All apps gets one prompt, not two: allowing it
    gives control and the whole phone together.
    At Allow it switches without asking, for hands-off test runs.
  - **Clear and save captures** (on by default): lets an agent clear its list and save a HAR file to Downloads.
    Clearing only hides rows from that agent; your Network tab keeps them.
  - **Set network conditions** (Allow by default): lets an agent put Slow 3G, Fast 3G, Lossy Wi-Fi, Offline or
    custom numbers on a phone while it captures. The strip in the Network tab names the agent that set it. The
    condition ends when the agent's session ends, unless you changed it since. **Offline for the whole phone**
    (Off by default) also lets it turn off the phone's Wi-Fi and mobile data, over USB only.
  - **Send** (Settings › AI › Phone): **Post notifications** and **Start activities** (Allow by default) and **Send
    broadcasts** (Ask by default, since the shell can reach system receivers). Agents can post notifications, send
    broadcasts and start activities; their sends show under Recent in the Send tab with the agent's name.
  - **Inspect** (Settings › AI › Phone): **Check accessibility** and **Read performance** (on by default; neither
    changes the phone). `check_accessibility` returns the screen's accessibility issues as JSON, using the mirror's
    frame for contrast, or one screenshot when no window is open. `performance_stats` measures the app in front for
    1 to 30 seconds: fps, janky frames, the worst frame, CPU and memory.
  - **See macros** (on by default) and **Play macros** (Ask by default): `list_macros` lists your macros with a
    summary of each step (what a step types stays hidden), and `play_macro` plays one on a phone and answers each
    step's result. Text left out of a macro is passed for that play only.
  - **Save repros** (Ask by default): `save_repro` saves a repro of a phone's mirror window, with the sources that
    are on in Settings › Repro (never a bug report), and answers the file and its parts. Typed text is always left
    out for agents. It needs the phone's mirror window open.
  - **Emulators** (Settings › AI › Phone): `list_emulators` and `list_android_versions` (**See emulators**, on by
    default), `start_emulator` and `stop_emulator` (**Start and stop emulators**, Allow by default),
    `create_emulator` (**Create emulators**, Ask by default) and `delete_emulator` (**Delete emulators**, Off by
    default, and asked every time, also on Allow). A stopped emulator has no mirror window, so these questions show in
    the main window, with **Don't allow** and **Allow** (**Delete** for a delete). While another app is in front, a
    system notification asks too; a delete can only be allowed in the window. Create asks for each new emulator and
    says what it downloads. Allow for start or stop holds for both until the agent disconnects. Esc or a click outside
    refuses once, **Don't allow** refuses for a minute, and no answer in 60 seconds refuses. An agent can't accept
    Google's licenses (create an emulator with that version in Scrcpy Vwr once), install or update the Android
    Emulator, wipe an emulator's data or delete an Android version.

  Letting go is always allowed, even with control Off or right after you pressed Don't allow: an agent can always
  stop, drop apps from its list or switch back to Picked apps, and **Take back** always works.

  An agent's apps are its own list. Your windows, filters and picked apps never change. The Network tab shows
  "Claude Code is watching: shop ×", and × removes that app. When the agent stops, only its apps go; the capture
  keeps running if you or another tool still watch something.
- **You always see it:** while an agent controls or reads a phone's capture, its mirror window shows a banner with
  **Take back**, which ends the agent's control there and drops its apps. Settings › AI lists recent agent activity
  (what each tool did, never header values or bodies) and has **Disconnect all**.
- **Privacy:**
  - Only this computer can connect. The server listens on `127.0.0.1` only and refuses web pages in your browser.
  - Every call needs the access key. **New key** replaces it and disconnects every tool until you add them again.
    The key is saved with the app's settings, and in each tool's settings file you add it to (new files are made
    readable by you only).
  - **Hide secrets from agents** (on by default) shows these as `•••`: the headers `Authorization`,
    `Proxy-Authorization`, `Cookie` and `Set-Cookie`, and the query values `token`, `access_token`, `api_key`, `key`
    and `password`. Add your own header or query names to the list. JSON fields inside bodies are not masked. MQTT
    passwords are always hidden. The cURL and `mosquitto_pub` commands agents ask for are masked the same way.
  - **Largest body an agent reads:** 16, 64 (default) or 256 KB per body. Longer bodies are cut with a note.
  - The activity list stays in memory and is gone when you quit. Nothing is sent anywhere: agents read from the app on
    your computer, and what they do with it is up to the tool you use.
- **Port:** 47321 by default; change it in Settings › AI (1024 to 65535) and press **Apply**, which restarts the
  server. **Use a free port if this one is taken** (on
  by default) starts on another port when another app holds this one, and the status line says which. Tools set up
  for the old port then show **Update**: press it so they get the new address. With the switch off, agent access
  stays off until you pick a free port.
- **Troubleshooting:**
  - "Port 47321 is in use by another app": pick another port, or turn on **Use a free port if this one is taken**.
  - The agent says to open the mirror window: capture runs in a phone's mirror window, so open it first.
  - The agent asks you to install the companion: agents never install, update or remove **Scrcpy Vwr Capture**.
    Press **Install** (or **Update**) in the mirror window's Network tab yourself.
  - A tool shows **Update**, or can't connect after **New key**: press **Update** (or **Add to an AI tool…** again),
    then restart the tool.

### Bug reports
When something goes wrong on a phone, a bug report captures what it was doing. Scrcpy Vwr takes one in a click and
shows it in a readable window, so you don't have to unzip and scroll a huge text file.

- **Take a bug report** from the device detail, a mirror window's Actions tab, the title bar ⋮ menu or the menu bar
  icon. It shows real progress, keeps going while you work (**Keep working** moves it to the Reports item), and opens
  when done. Reports are saved to Downloads › Scrcpy Vwr › Bug reports. Needs Android 7 or newer.
- **Open a report someone sent you** with Open bug report… (⌘⇧O, Ctrl+Shift+O on Windows and Linux), from Recent on
  the **Reports** screen, or by dropping the `.zip` on the window. Each report opens in its own window.
- **Plain answers first.** What crashed or froze (Crashes & ANRs), what drained the battery, what used memory, what
  kept the phone awake, storage, network, heat, installed apps and system properties.
- **Logcat** from the report with the same filter as the live Logcat tab, plus **Search whole report** and a raw text
  window for any file in the report.

### Appearance
- **Light and dark mode**, with 11 color palettes, neon palettes, a Custom palette editor and a pure black option.
- **Styles:** Material, Glass (see-through panes; on macOS the real desktop blurs behind them), Soft (neumorphic) and
  Retro 95.
- **Motion everywhere.** Theme changes reveal in a circle from the control you clicked. Mirror windows grow out of the
  Mirror button and shrink back into it when closed. The main window has a launch and quit animation (Icon unfold,
  Screen on or Off). All motion follows your OS reduce-motion setting.
- **Menu bar / system tray icon.** Its menu lists connected devices: mirror one, or bring its mirror window forward.
  It also has the Arrange mirror windows submenu, Open Scrcpy Vwr, Settings… and Quit. You can turn it off in
  Settings › Appearance.

### App
- **Searchable settings**, grouped into Appearance, Mirroring, adb, AI, Updates and Help.
- **Updates.** Checks on launch and every 6 hours. It can also download updates in the background and install them
  when you quit.
- First-run welcome guide. You can reopen it from Settings.
- Uses the bundled adb by default, or a custom adb path you choose.

## Privacy

Scrcpy Vwr can send anonymous usage statistics and crash reports to PostHog (US cloud). You choose what to share.

**What is sent**
- Which features you use, such as mirroring, screenshots, recording, file transfer, presets, quick actions and bug
  reports.
- The Android major version of a device and how it connects (USB, Wi-Fi or emulator).
- Durations and sizes, as ranges (for example "1 to 5 minutes"), never exact values.
- The app version, your OS and your CPU architecture.
- An anonymous random install ID. It is not linked to you or to any device.
- For crashes: the error type and the stack trace. The error message is sent only for the app's own fixed
  messages (such as "adb push failed"); any other message is left out. For native crashes only the signal and
  function names are sent.

**What is never sent**
- Device serials, IP addresses and device model names.
- Package or app names.
- Shell commands, logcat lines and custom action commands.
- File names, folder paths and link URLs.
- Preset names and scrcpy option values.
- Screenshots and recordings.
- Bug report contents and file names.
- Network captures (URLs, headers, bodies).

Network captures stay in memory on your computer until you press **Clear** or close the mirror window. They stay
after a cable pull, so you can still look at what happened. The app never writes them to disk unless you save a HAR
file, and it never sends them anywhere. In the Network tab's **All apps** mode, every app on the phone sends its
traffic through your computer while you watch; Scrcpy Vwr asks before it switches.

AI agent access (Settings › AI) is off by default. When you turn it on, only tools on this computer that have the
access key can read captures, with secrets hidden unless you turn that off. See [AI agents](#ai-agents).

**Defaults.** Crash reports are on from the first launch, before you are asked. Usage statistics are off. In builds
with an analytics key, the first-run welcome guide asks about both; if you finished the guide before this was added,
the app asks once.

**Change it.** Open Settings › Privacy. It has a switch for each, shows what was sent recently, and can reset your
anonymous ID.

**Building from source.** A build from source sends nothing unless you add your own `posthog.key` (and optionally
`posthog.host`) to `local.properties`. Release builds get the key from the release workflow.

## Download

The [website](https://jakepurple13.github.io/ScrcpyViewerV2/) links the installer for your computer. Installers for
each release are also on the [Releases](https://github.com/jakepurple13/ScrcpyViewerV2/releases) page:

| Platform | File   |
|----------|--------|
| macOS    | `.dmg` (the `.zip` is for the in-app updater) |
| Windows  | `.exe` (NSIS installer, per user) |
| Linux    | `.deb` |

The app checks for updates when it opens and can install them itself (Settings > Updates).

> **macOS:** the builds are not signed. The first time you open the app, right-click it and choose **Open**. When
> macOS asks for Local Network access, allow it. Wi-Fi debugging does not work without it.

> **Linux requirements:** GIF export uses the bundled FFmpeg, which needs `libasound2t64` (or `libasound2` before
> Ubuntu 24.04), `libpulse0`, `libxcb1`, `libxcb-shm0`, `libdrm2` and `libudev1`. The `.deb` installs them; when you
> run the app another way, install them with your package manager.

## Getting started

1. On the Android device, turn on **Developer options**, then turn on **USB debugging**.
2. Connect the device with USB, or pair it over Wi-Fi from the Devices screen.
3. Accept the "Allow USB debugging" prompt on the device.
4. Double-click the device. Or select it, change options, and press **Mirror**.

## Tech stack

| Area           | Technology                                                                                      |
|----------------|-------------------------------------------------------------------------------------------------|
| Language       | Kotlin 2.4 (JVM target only)                                                                    |
| UI             | Compose Multiplatform 1.13 for Desktop, Material 3, Material Icons Extended                     |
| Navigation     | Jetpack Navigation 3 and Material 3 Adaptive (list-detail panes)                                |
| Windows        | [Nucleus](https://nucleusframework.dev) Tao window backend (no AWT) with the Nucleus Material title bar |
| Video decoding | FFmpeg 8.1 through [JavaCPP presets](https://github.com/bytedeco/javacpp-presets) (`org.bytedeco:ffmpeg`) |
| Device link    | Bundled adb (Android platform-tools) and scrcpy-server 5.2, using the adb wire protocol over sockets |
| Concurrency    | kotlinx.coroutines                                                                              |
| Serialization  | kotlinx.serialization (JSON settings and presets)                                               |
| QR codes       | [QRose](https://github.com/alexzhirkevich/qrose) (Wi-Fi pairing)                                |
| DI             | [Koin](https://insert-koin.io) 4.2 with the Koin compiler plugin                                |
| App icons      | [apk-parser](https://github.com/hsiafan/apk-parser) (reads icons out of APKs for the Apps tab)  |
| Native calls   | [JNA](https://github.com/java-native-access/jna) (macOS desktop blur, file promise drags, Windows virtual-file drags) |
| Tray icon      | Nucleus ComposeNativeTray (macOS menu bar / Windows and Linux system tray)                       |
| Runtime        | JDK 25, the Gradle daemon JVM (compiled with JDK 21 toolchain); no JetBrains Runtime needed     |
| Build          | Gradle (Kotlin DSL) with version catalog, one module per feature, build cache, [Nucleus](https://nucleusframework.dev) packaging (electron-builder) |
| Updates        | Nucleus updater (`latest-*.yml` metadata on GitHub releases)                                     |
| CI             | GitHub Actions: tests on macOS, Windows and Linux; installers built and released on `v*` tags |

## How it works

1. **Device tracking.** The app connects to the adb server on `localhost:5037` and sends `host:track-devices-l`. If no
   server is running, it starts one with the bundled adb.
2. **Starting a session.** For each mirror window, the app pushes `scrcpy-server` to the device and sets up an
   `adb reverse` tunnel (or `adb forward` as a fallback). It then launches the server with `app_process`, passing your
   options as server arguments.
3. **Video.** The app reads the H.264/H.265/AV1 stream from the video socket and decodes it with FFmpeg. It then draws
   each frame in a Compose canvas, scaled to keep the aspect ratio.
4. **Audio.** The app plays the audio socket through Java Sound.
5. **Control.** Mouse, keyboard and scroll events become scrcpy control messages. Window coordinates are mapped to
   device coordinates using the current frame size.

Closing a mirror window closes its sockets. This stops the server on the device and removes the tunnel.

## Building from source

Requirements: JDK 21 or newer. Gradle downloads JDK 25 automatically for its daemon, and the app runs and is
packaged on that JDK.
The build compiles the capture companion app, so it also needs the Android SDK (`ANDROID_HOME`) with platform 37.2
and NDK 29.0.13113456 (`sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "ndk;29.0.13113456"`). The
companion builds its network tunnel (hev-socks5-tunnel, `companion/src/main/cpp`) from C source with ndk-build, which
the NDK includes (`ndk-build.cmd` on Windows); CMake is not needed. ndk-build refuses an SDK path with spaces: on
Windows, keep the SDK in a folder like `C:\Android\sdk`, not under `C:\Program Files`.
Packaging also needs Node.js (24 in CI): the Nucleus plugin builds the installers with electron-builder.

```bash
# Run the app (downloads scrcpy-server and adb into composeApp/bundled on first run)
./gradlew :composeApp:run

# Run the unit tests of every module (one module: ./gradlew :feature:logcat:jvmTest)
./gradlew jvmTest

# Screenshot tests (slow, offscreen rendering)
./gradlew jvmTest -Pscreenshots

# Real-device tests (needs attached devices)
./gradlew jvmTest -PdeviceTests -PdeviceSerials=<serial1,serial2>

# AI agent access end to end on one phone (maintainers: needs a probe app that is not in this repo; see AgentEndToEndTest)
./gradlew :feature:agent:jvmTest -PdeviceTests --tests '*AgentEndToEndTest' -PdeviceSerials=<serial> -PprobeDir=<dir>

# Frame-time benchmarks (*PerfTest, several minutes)
./gradlew jvmTest -PperfTests

# Build an installer for the current OS
# (macOS: DMG + ZIP, Windows: NSIS .exe, Linux: .deb, each with latest-*.yml)
./gradlew :composeApp:packageDistributionForCurrentOS
```

The `downloadBundledTools` task fetches scrcpy-server v5.2 (checked against its SHA-256) and the latest Android
platform-tools adb for each OS.

## Releasing

A release is built and published by the `release` job in `.github/workflows/build.yml` when a `v*` tag is pushed.
The only file to change is `gradle.properties`. These steps are written for people and AI agents alike;
follow them in order.

1. **Pick the version.** List what was merged since the last release:
   `git fetch --tags origin && git log $(git describe --tags --abbrev=0 origin/main)..origin/main --merges --oneline`.
   Bump the minor version (`1.23.0` to `1.24.0`) when anything user-visible was added or changed, and the patch
   version (`1.23.0` to `1.23.1`) for fixes only.
2. **Bump it on a branch.** From the latest `main`, create `chore/release-<version>` and change `appVersion` in
   `gradle.properties` (shared by `composeApp` and `:companion`):
   ```properties
   appVersion=<version>
   ```
3. **Open a PR** titled `chore: bump version to <version>`. In the body, list the merged PRs since the last tag
   (`- What changed (#123)`). Merge it once CI is green.
4. **Tag the merge on `main` and push the tag:**
   ```bash
   git fetch origin
   git tag v<version> origin/main
   git push origin v<version>
   ```
   The tag must be `v` plus `appVersion` exactly. The release job's "Check the tag matches the built version" step
   fails otherwise, because the update metadata takes its version from the tag.
5. **Watch the tag's Build run** (`gh run list --branch v<version>`, then `gh run watch <id>`). It runs the tests and
   packaging on macOS, Windows and Linux. The `release` job then creates a draft release with generated notes,
   uploads the files, and publishes the draft.
6. **Check the release** with `gh release view v<version>`. It must not be a draft, must be the latest release, and
   must have 10 files: `latest.yml`, `latest-mac.yml`, `latest-linux.yml`, the macOS `.dmg` and `.zip`, the Windows
   `-nsis.exe`, the Linux `.deb`, and a `.blockmap` for the `.dmg`, `.zip` and `.exe`. Installed apps find it through
   their update check.
7. **Check the website.** When the tag's Build run succeeds, the Pages workflow redeploys the site with the new
   version and download links. Confirm `https://jakepurple13.github.io/ScrcpyViewerV2/` shows `v<version>`.

The `POSTHOG_KEY` and `POSTHOG_HOST` repository secrets must be set for release builds to report usage statistics
and crash reports.

The capture companion APK inside every release is signed with one key, from these repository secrets:
`COMPANION_KEYSTORE` (the `.jks` file, base64), `COMPANION_KEYSTORE_PASSWORD`, `COMPANION_KEY_ALIAS` and, only when the
key has its own password, `COMPANION_KEY_PASSWORD` (default: the keystore password). The package job passes them on tags only, together with `COMPANION_SIGNING_REQUIRED=true`; with that flag a build
without the secrets fails. Nothing else reads the secrets: PR and test builds (also on tags) sign with the debug key.
Never change this key or lose it: Android refuses to update an app that a different key signed, so every installed
companion would have to be uninstalled first. Back up the keystore outside the repository.

If a job fails on the tag run, re-run only the failed jobs (`gh run rerun <id> --failed`); some tests are timing
sensitive. Never move or delete a tag that has a published release. If the code needs a fix, merge it and release
the next patch version.

## Website

The GitHub Pages site lives in `site/`. `site/index.html` is one self-contained page with placeholders
(`__VERSION__`, `__MAC_URL__`, `__WIN_URL__`, `__LINUX_URL__`, `__DEB_NAME__`). `site/build.sh` fills them from the
latest GitHub release and writes the site to `_site/`. A missing installer falls back to the releases page.

`site/demo.html` is a clickable demo of the app with made-up data. `site/try/` is the browser version (`try.html`): it
mirrors and controls a real phone over USB in Chrome and Edge, or a drawn sample phone anywhere. It is plain HTML, CSS and
JavaScript modules. `site/build.sh` bundles them, and downloads the scrcpy-server named in `gradle.properties` (checked
against the checksum in `composeApp/build.gradle.kts`), so a scrcpy version bump reaches the page by itself. After a
bump, run the emulator checks below, since the page speaks scrcpy's protocol itself.

- `npm ci --prefix site/try && npm test --prefix site/try` runs the unit tests. The input messages are compared with
  `site/try/test/control-bytes.json`, which `WebMirrorBytesTest` in `:core:device` checks against the app's own.
- `site/test/try.cjs` drives the page in Chrome, and with `ADBD_PORT` set also against an emulator. How to run it is at
  the top of the file.

`.github/workflows/pages.yml` deploys it when `site/` changes on `main`, after each successful tag Build run, and on
demand (`gh workflow run pages.yml`). Pull requests that touch `site/` build it without deploying. To preview
locally, run `site/build.sh` (needs `gh`, `jq` and Node), then `python3 -m http.server -d _site` and open
`http://localhost:8000`. The browser version needs `localhost` or HTTPS to reach a phone.

The repository's Pages source must be set to **GitHub Actions** (Settings › Pages).

## Project layout

The desktop app is split into Gradle modules: core modules at the bottom, one module per feature above them, and the
app on top. A module depends only on modules below it. Packages stay `com.programmersbox.scrcpyviewer.*` in every
module.

| Module | What it holds | Depends on |
|---|---|---|
| `core/common` | settings and their store, OS and data folder helpers, telemetry, the HTTP client, `BuildInfo` | nothing |
| `core/device` | adb, the scrcpy session, video and audio decoding (FFmpeg), recording, installed apps, device files | common |
| `core/ui` | theme and styles, the adaptive layout building blocks, window chrome, motion | common, device |
| `core/mirror-api` | what features know of mirror windows | common, device, ui |
| `core/agent-api` | what features know of AI agents | common |
| `core/testing` | test-only: `@Flaky`, scene and screenshot helpers, shared fakes | common, device, ui |
| `feature/logcat` | logcat reading, filters, export, the Logcat tab and window | core |
| `feature/files` | file transfer and the Files tab | core, mirror-api |
| `feature/database` | app data and the database viewer | core |
| `feature/traces` | Perfetto recording, trace_processor, the trace window | core, logcat |
| `feature/bugreport` | bug report capture, the readers, the report window | core, logcat, files, traces |
| `feature/shots` | screenshots and recordings | core, mirror-api, files |
| `feature/network` | the capture tunnel, its CA, the Network tab | core, agent-api, files, database |
| `feature/actions` | custom actions, the Actions screen, the AI skill | core, mirror-api, agent-api |
| `feature/devices` | Devices and Presets screens, pairing, emulators, device info | core, mirror-api, traces, bugreport |
| `feature/mirror` | the mirror window, its toolbar, side panel and quick actions | core, both apis, every feature but agent |
| `feature/agent` | the MCP server, agent tools, permissions, the Agents screen | core, both apis, every other feature |
| `composeApp` | the app: `Main.kt`, the Koin graph, Settings, tray, updates, packaging | everything |

(`core` in the last column means common, device and ui.) Beside them:

```
build-logic/       convention plugins every module applies: scrcpy.jvm, scrcpy.compose, scrcpy.koin
companion/         the "Scrcpy Vwr Capture" Android app that captures a device's traffic (built into the app bundle)
capture-protocol/  the messages and version numbers the app and the companion share
```

## Data location

Settings, presets, custom actions and per-device options are stored as JSON in:

| OS      | Path                                                         |
|---------|--------------------------------------------------------------|
| macOS   | `~/Library/Application Support/ScrcpyViewer`                 |
| Windows | `%APPDATA%\ScrcpyViewer`                                     |
| Linux   | `$XDG_DATA_HOME/ScrcpyViewer` (default `~/.local/share/ScrcpyViewer`) |

Set the `scrcpyviewer.dataDir` system property to use a different folder.

## Acknowledgements

- [scrcpy](https://github.com/Genymobile/scrcpy) by Genymobile, whose server this app bundles and whose protocol it
  implements.
- [Android platform-tools](https://developer.android.com/tools/releases/platform-tools) for adb.
- [FFmpeg](https://ffmpeg.org/) and [JavaCPP](https://github.com/bytedeco/javacpp) for video decoding and GIF export.
  FFmpeg is LGPL v3 or later; the app ships its notice as `FFMPEG-NOTICE.txt` (from `composeApp/bundled/common/`), and
  the binaries are built from [javacpp-presets 1.5.14](https://github.com/bytedeco/javacpp-presets/tree/1.5.14/ffmpeg).
- [BouncyCastle](https://www.bouncycastle.org/) for the certificates the Network tab makes (MIT-style license).
- The [MCP Kotlin SDK](https://github.com/modelcontextprotocol/kotlin-sdk) (MIT) and [Ktor](https://ktor.io)
  (Apache 2.0) for the AI agent server.
- [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) by hev (MIT), with hev-socks5-core and
  [hev-task-system](https://github.com/heiher/hev-task-system) (MIT), [lwIP](https://savannah.nongnu.org/projects/lwip/)
  (BSD 3-Clause) and [LibYAML](https://pyyaml.org/wiki/LibYAML) (MIT), for the phone companion's full tunnel. The
  companion builds them from source with a small patch; see `companion/src/main/cpp/README.md`.

## License

Scrcpy Vwr is licensed under the [Apache License 2.0](LICENSE). Bundled third-party code keeps its own license; see
Acknowledgements above.
