# Live layout: design

Status: approved in conversation on 2026-12-22 (mockup: https://claude.ai/artifact/MHirrV7wC9TTucSDzpEfBT).

## Why

Every layout read in Scrcpy Vwr runs `uiautomator dump` over adb. Inspect, Macros (find by text or id, "wait until
text shows"), the agents' `ui_tree` and `tap` by text, and a repro's layout snapshot all pay for it:

- A read takes 0.5 to 2 s of one CPU core on the phone.
- It often fails while the screen animates ("could not get idle state").
- A read can interrupt a UI test running on the phone (one UiAutomation connection at a time).
- Inspect can follow the screen at most once a second.

An accessibility service in the companion app (Scrcpy Vwr Capture) can keep the tree ready and answer in tens of ms.
The user first deferred this as too much setup. They revived it as an **optional boost**: everything must keep
working without it; turning it on only makes things better.

## Goals

- With the service off, or no companion, nothing changes from today.
- With it on, every layout read in the app is live: Inspect, Macros, agents, Repros.
- Turning it on is one click in Inspect, done over adb, with no trip to Settings on the phone.
- The app explains, in Inspect, what live layout gives before anything changes on the phone.
- The service reads only when Scrcpy Vwr asks and sends only to the computer over adb.

## Non-goals

- No new screen-reading features beyond what `uiautomator dump` gives today (same XML, same attributes).
- No offering outside Inspect on the desktop (not in the Network tab, not in Settings).
- No live layout over Remote ADB relays unless it falls out for free (it uses the same adb forward, so it may).
- No change to how the companion does network capture.

## Anti-goals

- A phone without the service must never read worse than today, and never show errors about the service.
- The service must never keep running after the user unplugs, unless they chose so.
- Turning it on must never turn off another accessibility service (TalkBack, a password manager).

## Decisions (from the user)

1. Offered only in Inspect › Layout on the desktop. The companion app on the phone gets its own "Live layout" card
   for people who start there.
2. "Turn off when this phone disconnects" is on by default (a tick box in the sheet, and in the Live chip's menu).
3. Macros, agents and Repros use live layout quietly when it's on. Only Inspect shows the source chip.
4. The app explains what live gives: the "Make it live" sheet (five gains, one line each, plus what the service can
   see), and a one-time hint card in Inspect when a snapshot read fails while the screen animates.

## Approaches considered

- **A. Accessibility service in the companion, answering with uiautomator-format XML (picked).** Every consumer
  already parses that XML (`parseScreenTree`, the agents' `parseUiTree`), so the change on the desktop is a source
  switch, not a new model. Live change notices come for free from accessibility events.
- B. Keep a long-lived `uiautomator` session over adb (app_process with UiAutomation). Faster than a dump per read,
  no companion setup, but it still holds the one UiAutomation connection (breaks UI tests), and needs our own
  on-device runner. Rejected: it fixes speed, not the test interference, and is a second on-device program to ship.
- C. Companion service answering with a new compact JSON tree. Smaller messages, but every consumer would need a
  second parser, and agents' output would differ by source. Rejected for consistency.

## How it works

### On the phone (companion)

- A new `LayoutService : AccessibilityService` in the companion, declared with
  `android.accessibilityservice` meta-data: `canRetrieveWindowContent=true`, flags
  `flagReportViewIds|flagIncludeNotImportantViews|flagRetrieveInteractiveWindows`, event types for window state and
  content changes. Its description string (shown in Android's Accessibility settings) says what it does, in the
  mockup's words.
- It opens its own `LocalServerSocket` `scrcpyvwr_layout` when connected (`onServiceConnected`), and closes it in
  `onUnbind`/`onDestroy`. Like `ControlLink`, it accepts only peers with uid shell (2000) or root (0). One client at a
  time; a newer trusted client replaces the older one.
- Protocol (in `:capture-protocol`, new file `Layout.kt`): newline-delimited JSON like the control channel.
  - Desktop → phone: `Hello(appVersion, offOnDisconnect: Boolean)`, `Dump(id)`.
  - Phone → desktop: `Hello(appVersion)`, `DumpResult(id, xml)` or `DumpFailed(id, reason)`, `Changed(at)`.
  - `xml` is the same document `uiautomator dump` writes (`<hierarchy rotation=…><node index text resource-id class
    package content-desc checkable checked clickable enabled focusable focused scrollable long-clickable password
    selected bounds>`), built from `getWindows()` roots (all interactive windows, as uiautomator does) by walking
    `AccessibilityNodeInfo`. A contract test on the desktop parses a recorded companion dump with `parseScreenTree`
    and `parseUiTree`.
  - Lines can be large (a dump is tens of KB): the layout channel gets its own line limit (2 MiB), separate from the
    control channel's.
  - `Changed` is sent on window state or content change events, at most every 100 ms, only while a client is
    connected.
- Off on disconnect: when the client set `offOnDisconnect` and its socket closes, the service waits 10 s for a
  reconnect (a mirror Reconnect, a cable wiggle), then calls `disableSelf()`. The phone does this itself because an
  unplugged phone can't be reached over adb.
- The companion's home screen gets a "Live layout" section: Off (with "Open accessibility settings") or On
  ("Reading the screen for Scrcpy Vwr on <computer> when it asks"; "Turns off when the phone disconnects" when set).
- `minSdk` stays 29. `getWindows()` and `disableSelf()` are available there.

### On the desktop

- `:core:device` gets the source switch, so every consumer can use it without depending on a feature:
  - `interface ScreenDumper { suspend fun dump(serial: String): String }` (the XML). `UiAutomatorDumper` is today's
    `uiDumpCommand` path. `UiAutomatorSource` becomes `DumperSource(dumper)`.
  - `LiveLayout` (one per app): per serial, the state `Off | TurningOn | On(readMs) | Blocked | NoCompanion |
    Outdated`, the forwarded connection to `scrcpyvwr_layout` (`adb forward tcp:0 localabstract:scrcpyvwr_layout`),
    the request/response matching by id, a `changes: Flow<Unit>` per serial, and `turnOn(serial, offOnDisconnect)` /
    `turnOff(serial)`.
  - `PreferLiveDumper(live, fallback)`: uses live when `On`, else the fallback; a live failure (socket closed, 3 s
    timeout, `DumpFailed`) falls back to uiautomator for that read and marks the state for a reconnect. This is what
    every consumer gets from Koin.
  - All current constructions of `UiAutomatorSource` / direct `uiDumpCommand()` calls (MacroRunner, QuickActions'
    Macros wiring, InspectTools, ScreenTools, ReproReads, the Inspect and A11y states) take the injected dumper
    instead.
- Turning on over adb (`turnOn`):
  1. Read `settings get secure enabled_accessibility_services`; append
     `com.programmersbox.scrcpyviewer.capture/.LayoutService` with `:` unless present; `settings put` it back.
     Never drop other entries. Then `settings put secure accessibility_enabled 1`.
  2. Wait up to 3 s for the socket to accept a connection and say Hello.
  3. No answer: re-read the setting. If our entry is gone or the service never bound, the phone blocked it (a device
     policy's permitted-services list, or an OEM restriction): state `Blocked`.
  - `turnOff`: remove only our entry (and leave `accessibility_enabled` as it is).
  - Opening the setting on the phone for `Blocked`: `am start -a android.settings.ACCESSIBILITY_SETTINGS`. (The
    service's own page, `ACCESSIBILITY_DETAILS_SETTINGS`, needs `OPEN_ACCESSIBILITY_DETAILS_SETTINGS`, which neither
    adb nor the companion holds; found in PR1.) The desktop then polls the socket every second until On or the user
    cancels.
- Detecting a service turned on from the phone: when a mirror window opens, and while Inspect is shown, try the
  socket once (cheap: an adb forward plus one connect); if it answers, state On without a click.
- Companion missing or outdated: the sheet offers "Install and turn on" / "Update and turn on". Inspect reaches the
  installer through a small interface in `:core:device` (`CompanionSetup { status(); install() }`) that
  `:feature:network`'s `CompanionInstaller` implements; `AppModule` binds it.
- Inspect › Layout UI (`:feature:inspect`), as in the mockup:
  - Source chip: "Snapshot" (grey, "read 1.4 s ago", "Make it live" link) or "Live" (green, pulsing dot, "updated
    just now · 28 ms"). Busy states: "Turning on…", "Installing Scrcpy Vwr Capture…", "Waiting for the phone".
  - The "Make it live" sheet: one line on what changes, the five gains, the privacy line, the "Turn off when this
    phone disconnects" tick box (on), Not now / Turn on. Variants for no companion, outdated, and blocked.
  - The Live chip's menu: last read time and update count, "Macros, agents and repros are using it too", the
    disconnect tick, "Turn off live layout".
  - The hint card: shown once per phone (remembered in settings) the first time a snapshot read fails with "could
    not get idle state" or similar; Not now hides it for that phone.
  - With live on, Inspect re-reads on `changes` (debounced 100 ms) instead of its screen-change check, and drops the
    "at most once a second" text from its help.
  - All of it follows CLAUDE.md's window-size rules (360, 520, 700, 1000 dp scene tests) and motion rules.
- Settings: one stored set, `liveLayoutHintDismissed: Set<String>` (serials), and the last chosen
  `offOnDisconnect` (default true). No other Settings UI.

## Calls made after the builder check

These settle what the first draft left open. Each is a call, not something the user said; the user checks them
while reading.

1. **Connection lifetime.** `LiveLayout` holds one connection per serial for as long as adb sees the device and the
   app runs, not per mirror window. Closing a mirror window or leaving Inspect does not close it, so Macros and agents
   keep live reads. "Disconnect" means that connection is gone: the phone unplugged, adb lost, or the app quit.
   Probes (a mirror window opening, Inspect showing) are ordinary connects that send `Hello` with the stored
   `offOnDisconnect`; the connection then stays open.
2. **Reboots.** The companion stores the last `offOnDisconnect` it was sent. If it was true, the 10 s timer also
   arms in `onServiceConnected`, so a phone rebooted away from the computer turns the service off by itself. If the
   desktop reconnects in time, nothing changes; otherwise the user turns it on again with one click.
3. **Failures and the dumper contract.** `ScreenDumper.dump` keeps today's contract: it returns text, the XML or the
   phone's own words, and callers keep checking for `<hierarchy`. A live `DumpFailed` (secure window, null root,
   timeout, socket closed) falls back to uiautomator for that read, so the user sees today's messages. The hint card
   keys only on snapshot failures that live reads don't have (the screen was animating).
4. **Which windows.** Live dumps match what `uiautomator dump` prints on the same phone. The PR1 spike diffs the two
   side by side on the emulator on four screens (home, Settings, a scrolling list, the keyboard open) and the writer
   follows uiautomator's choice of windows and order. Small attribute differences are accepted; a different set of
   windows is not.
5. **Identity.** State is keyed by adb serial, with no merging. A merged USB + Wi-Fi row uses the serial its mirror
   window uses; the other serial simply reads as Snapshot.
6. **Consumers.** `ReproReads.layout()` also switches to the injected dumper, as does every `TreeSource`
   implementer. `UiAutomatorSource`'s tests move to `DumperSource` with the uiautomator dumper.

## PR split

1. **Spike + companion service + protocol.** First, on the emulator: confirm `settings put` turns a service on with
   no prompt, measure dump time against `uiautomator dump`, and check `disableSelf()`. Then `LayoutService`, the
   socket, `Layout.kt` protocol, XML writer with a contract test, the companion's Live layout card. Companion
   version bump.
2. **Desktop source switch.** `ScreenDumper`, `LiveLayout`, `PreferLiveDumper`, `CompanionSetup`, turn on/off over
   adb, all consumers switched. No UI yet (live is used only if already on).
3. **Inspect UI.** Chip, sheet and its variants, menu, hint card, live following, README and AI skill notes.

## Left to the builder

- The exact accessibility event mask and throttle, as long as `Changed` stays ≤ 10 per second.
- How `LiveLayout` reconnects (backoff), within: a read never waits more than 3 s on live before falling back.
- Copy of the companion card and the service description, within the mockup's meaning.
- Whether `ScreenTools`' raw-XML callers move to `ScreenDumper` directly or through a thin helper.

## Risks

- OEMs that kill accessibility services in the background (some Xiaomi/Oppo builds): falls back to snapshot; the
  chip returns to Snapshot.
- Android 13+ "restricted settings" for sideloaded apps blocks only the Settings toggle, not `settings put`; to be
  confirmed in the spike. If it blocks adb too, the Blocked path covers it.
- A dump built from accessibility nodes can differ slightly from uiautomator's (e.g. WebView content, `index`
  numbering). The contract test pins the format; small differences are accepted.
