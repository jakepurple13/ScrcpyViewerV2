# Background agent sessions and the Agents destination

Mockup: https://claude.ai/artifact/Bq3z2uqv8bY4bZYgrqKfEF

## Why

Agents that tap, type, swipe, take screenshots or record need a scrcpy session, and today a session always has a mirror
window. The user wants an agent to be able to work on a phone without a window popping up, while still seeing what it
does and being able to stop it.

## What the user decided (2026-12-04)

- Before tasks that need scrcpy on a phone with no window, the agent asks the user **in its own chat** whether to run in
  the background or open a window, then starts the session accordingly.
- A new rail destination, **Agents**, lists every phone an agent controls (window or background) and every connected
  agent.
- Under Ask me, a background session's permission prompt is **a system notification only**. The main window does not
  come forward.
- Shown in the mockup and kept: Show window gives the same session a window without restarting it; Take back ends a
  background session and keeps its recording.

## Goals

- A scrcpy session with no window that every scrcpy-backed agent tool can use (input, screenshot, UI-tree taps, recording).
- One place (Agents) to see and stop every agent's control, window or not.
- The same permission rules as windows: Ask me asks first, Allow doesn't, notifications follow rule B.

## Non-goals

- Network capture in the background. The capture controller and its prompts live in the mirror window; network tools
  keep needing a window and say so.
- Turning an open window into a background session (a "Run in background" button on the window). Possible later.
- Background sessions the user starts by hand from Devices.

## Approaches

1. **Headless session in `MirrorController` (picked).** The app already runs the scrcpy server, decoder and control
   socket in `ScrcpySession`; the window only draws frames and forwards input. `MirrorController` gains a set of
   sessions that have no window, and `Main.kt` composes `MirrorWindow` only for the others. Show window moves the
   serial out of that set and the window composes around the running session.
2. Invisible or off-screen mirror window. Reuses everything, but a hidden native window still takes focus, shows in
   window lists and Mission Control, and costs rendering. Rejected.
3. A separate `scrcpy --no-window` process. Scrcpy Vwr doesn't use the scrcpy client, so input, screenshots and
   recording would all need a second path. Rejected.

## Design

### Sessions without a window

- `MirrorController.open(serial, window: Boolean = true)`. With `window = false` the serial is added to
  `background: StateFlow<Set<String>>`. `showWindow(serial)` removes it; `close(serial)` ends the session either way.
- Background sessions add `no-audio-playback` to the user's options, so phone audio never plays on the computer. Audio is
  still read, so recordings keep it.
- Video is still decoded (screenshots, the Agents preview and UI-tree taps need frame size).
- `Main.kt` composes `MirrorWindow` for `open - background` only.
- A background session ends when the device goes away, the app quits, the user presses Take back or End session, the
  agent calls `stop_session`, or its control ends (agent left for 30 s, access turned off). Its agent recording is saved
  first.

### The permission gate

- The gate's `DeviceWindows` becomes "places the user oversees a phone": the mirror windows (`CaptureRegistry`) plus
  `BackgroundSessions`. `BackgroundSession : DeviceWindow` for each background serial.
- `askAgentChange` on a background session sends a system notification, "Let <agent> control <phone> in the
  background?", with **Don't allow** and **Allow** buttons. The answer feeds the gate exactly as a window prompt does;
  no answer in 60 s is "No answer from the user". Clicking the notice body opens Agents with that phone selected; the
  question stays open.
- The Agents rail item shows a badge while a background question waits.
- Rule B for background: the Allow pressed on the notice counts as the user's own action, so no second "controlling"
  notice. Under Allow mode the "controlling" notice always shows (no window is ever in front).
- `noteAgentCall`, `noteAgentGranted` and `noteAgentRecording` feed the Agents screen instead of a chip.

### New agent tools (Phone tab, Screen group, "Changes the phone")

- `start_session(serial, window: boolean)`: opens a session. `window: true` opens a mirror window (as Devices' Mirror
  button); `window: false` starts a background session and, under Ask me, waits for the notification's answer. If a
  window is already open it says so and does nothing.
- `stop_session(serial)`: ends a background session this agent started. Like other releases it never asks.
- `list_devices` reports per phone: `window`, `background` or none.
- INSTRUCTIONS and SKILL.md: before a scrcpy-backed tool on a phone with no session, ask the user in the chat
  "background or a window?", then call `start_session`. Tools that need scrcpy and find no session say to do that.

### The Agents destination

- `TopLevelRoute.Agents`, between Actions and Reports, shown while agent access is on. A task screen:
  `AdaptiveListDetail` (two panes from 840 dp; below that the list first, the detail slides over, Back to list / Esc /
  ⌘[).
- List: **Controlling a phone** (one row per phone and agent: phone, agent, last action, a Background or Window chip
  that cross-fades when Show window is pressed), then **Connected** (agents with a session and when they connected).
  Empty state: "When an agent controls a phone, in a window or in the background, it shows here."
- Detail: a live preview from the session's frames at about 2 fps, the agent, how it runs, its last action, the
  recording timer, and buttons **Show window** (background only), **Take back**, and **End session** (background only).
  Take back on a background session also ends it.
- Data: an `AgentBoard` (a `StateFlow`) built from the gate's control events, the `noteAgent*` calls of windows and
  background sessions, and `AgentServer.sessions`.
- Motion: rows slide in and fold out with `layoutSpring()`, the chip colour fades, the detail slides over the list on
  narrow widths; reduce motion fades.
- Narrow tests at 360, 520, 700, 1000 dp and an entry in `NarrowWidthsTest`.

### Notifications on macOS (a risk found while designing)

Nucleus 3.0.2's macOS dispatcher re-registers earlier button categories without their actions whenever a notice with a
new set of buttons is sent (`MacOsDispatcher.registerAllCategories`). The background prompt (Don't allow / Allow) is a
second set, so after it, every "controlling" notice would lose its Show window / Take back buttons. Plan: report it
upstream with a fix, and until it ships, register both categories once at start on macOS through `NotificationCenter`
directly, with the same identifiers the dispatcher uses, after its first send (verify while building; if it can't be
made reliable, macOS notices lose their buttons and the body click opens Agents).

## Left to the builder

- Names of classes and files beyond those above.
- Preview frame rate and size (keep it cheap).
- Where `AgentBoard` lives in Koin.

## Delivery

A new PR on its own branch, made from #135 once it merges, so #135 isn't held up.
