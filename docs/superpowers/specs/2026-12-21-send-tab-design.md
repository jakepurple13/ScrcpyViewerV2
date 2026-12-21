# Send tab: notifications, broadcasts and activities

Feature 8 of the December 2026 ideas. Mockup: https://claude.ai/artifact/6mJQxCTesbgKNRz75ThfB1 (feature 8,
"Notification and intent sender").

## Why

Testing how an app reacts to a notification, a broadcast or a deep entry point today means typing `adb shell cmd
notification post …`, `am broadcast …` or `am start …` by hand, getting the quoting and extra flags right, and
retyping it for the next run. The mirror window already has the phone, its apps and a Links tab that opens links. The
Send tab puts the other three next to it as forms, shows the exact command each one runs, and lets an AI agent do the
same through MCP tools.

The app's audience is everyone (creators, testers, QA, developers), so the forms use plain labels and never require
knowing adb.

## Goals

- The mirror window's **Links** tab becomes **Send**, with four segments: **Link**, **Notification**, **Broadcast**,
  **Activity**. Link is today's Links tab, unchanged, and is the first segment.
- **Notification:** title, text and style (Big text, Default, Inbox). Posted by the shell (`cmd notification post`),
  so it shows on the phone as "Shell".
- **Broadcast:** action, component (package/receiver) and extras.
- **Activity:** action, data URI, flags (New task; New task + Clear top; None), the activity to start (picked from the
  app's activities), and extras.
- **Extras** are rows of key, type and value, added and removed one at a time. Types: string, int, long, float, bool.
- Every form shows the command it will run, updated as you type. It has **Send**, **Copy command** and **Save as
  quick action**.
- A **Recent** list per segment: the last 20 sends per phone, kept across restarts. Clicking a row fills the form;
  each row has a one-click send again.
- Agent tools `post_notification`, `send_broadcast` and `start_activity`, each with its own switch.

## Non-goals

- Posting a notification as the app itself (its icon and channels). That needs a library inside the app; it waits for
  the in-app SDK (see the network SDK direction). The Notification segment says so in one line.
- Ordered broadcasts with result extras, sticky broadcasts, and `--user` targeting.
- Services (`am startservice`). Not in the mockup; can come later as a fifth segment.

## Anti-goals

- The Link segment must not change for people who use it today: same fields, history, stars and result strip.
- No text the user typed may be run as shell syntax on the phone: every value is quoted the same way the Link segment
  already quotes (`DeviceApps.quote`, the `SAFE` rule in `links/LinkCommand.kt`).
- The tab must stay usable from the mirror sheet's narrowest width (see the adaptive UI rules in `CLAUDE.md`).

## Decisions (the user's)

- Notifications come from Shell only (option A). The debug library is for later.
- The tab is renamed **Send**.
- Build it as a new **`:feature:send`** module (approach 2 below), in three PRs on a `feat/send` branch, merged on green
  CI; the user hand-checks before `feat/send` goes into `main`.
- Every new feature gets MCP tools behind Settings › AI Off/Ask/Allow switches (from the network conditions work).

## Approaches considered

1. **Grow `LinksTab.kt` in `:feature:mirror`.** Fastest to start, but the file is already 852 lines and the agent
   tools would have to copy the command code or move it later.
2. **A new `:feature:send` module (picked).** It owns the forms, the command builders and runners, and the Recent
   store. The mirror sheet's Send tab hosts the existing Link content plus the module's three segments. The agent tools
   call the same builders, so what the UI runs and what an agent runs can't drift. Follows the module rule in
   `CLAUDE.md`.
3. **Make each send a quick-action template.** No new runner, but no typed extras, no version checks and no live
   command preview, which the user liked in the mockup.

## Design

### Modules

- `:feature:send` (new; `scrcpy.jvm`, `scrcpy.compose`, and `scrcpy.koin` if it needs view models). Depends on the
  core modules and `:core:mirror-api` if it needs to know about the window, like `:feature:files`.
  - Command model and builders: `SendRequest` subtypes (`NotificationRequest`, `BroadcastRequest`,
    `ActivityRequest`), each with `deviceCommand()` and `previewCommand(serial)` in the style of
    `links/LinkCommand.kt`.
  - A runner that runs a request through the device's shell and turns the output into a result (posted / "Broadcast
    completed: result=0" / "Starting: Intent { … }" / the error line).
  - `SendStore`: a JSON file in the data dir with the Recent rows per phone, 20 per segment, newest first.
  - The three segment composables and their state.
- `:feature:mirror`: `SheetTab.Links` becomes `SheetTab.Send` (`QuickActionsMemory.kt` in `:feature:files` holds the
  enum). The saved sheet memory must read an old `Links` value as `Send`. The tab's label and its subtitle ("Open a
  link, post a notification, or send an intent") change. The Link segment is today's `LinksTabContent`, untouched.
  Mirror depends on `:feature:send`.
- `:feature:agent`: the three tools, calling `:feature:send`'s builders and runner.
- `:core:device`: `Extra` and `ExtraType` already exist in `links/LinkCommand.kt` with String, Int and Bool.
  `ExtraType` gains Long (`--el`) and Float (`--ef`). The Link segment's own type picker keeps its three types.

### Segments

The segment control is `AdaptiveSegmentedButtons` (labels at full width, icons when narrower, one menu button at the
narrowest). Switching segments slides the content in the direction of travel with `layoutSpring()`; reduce motion
cross-fades. Each segment keeps its form while you switch away and back, for the life of the window.

### Notification

- Fields: Title, Text, Style (Big text, Default, Inbox).
- Command: `cmd notification post -S <style> -t <title> <tag> <text>`. The tag is fixed per window
  (`scrcpyvwr`), so posting again replaces the last test notification instead of stacking them. A one-line note under
  the form says notifications show as "Shell".
- Android 10 or newer: on older phones the form is disabled with "Needs Android 10 or newer".

### Broadcast

- Fields: Action (required), Component (optional; `package/.Receiver`), Extras.
- A one-line hint under Component: "Since Android 8, most apps only receive a broadcast sent to their component."
- Component has a picker of the receivers of an installed app, from the same source as the activity list.
- Command: `am broadcast -a <action> [-n <component>] <extras>`. Result line from its output
  ("Broadcast completed: result=0").

### Activity

- Fields: App and activity (picker: installed apps, then that app's activities), Action (default
  `android.intent.action.VIEW`), Data URI (optional), Flags, Extras.
- The activity list comes from the app's package info on the phone (exported activities first). Typing a component by
  hand is allowed.
- Command: `am start -W [-a] [-d] [-f] -n <component> <extras>`. The result strip reuses the Link segment's outcome
  look (headline plus the phone's raw lines).

### Shared

- The command preview is a monospace block that updates as you type, with Copy command.
- Send shows a progress state, then the result strip (success or the phone's error line), animated in like the Link
  segment's.
- Save as quick action creates a run-once quick action with the device command and a name from the form (notification
  title, broadcast action, activity name); the user can rename it in Actions.
- Recent rows: an icon per segment, a summary ("DEBUG_PUSH · 2 extras"), and the time. Click fills the form; the row's
  button sends again. Clear recent per phone, like Links history.

### Agent tools

New group **Send** in Settings › AI › Apps (`AgentGroup.Send`, `AgentTab.Apps`). All three are Changes switches with
prompt phrases, so they follow Off/Ask/Allow and the session rules of the other phone-change tools (need a session:
mirror window or background).

| Tool | Switch | New-install level | Prompt phrase |
|---|---|---|---|
| `post_notification` (title, text, style) | Post notifications | Allow | "post a notification on" |
| `send_broadcast` (action, component, extras) | Send broadcasts | **Ask** | "send a broadcast to" |
| `start_activity` (component or package, action, data, flags, extras) | Start activities | Allow | "start an activity on" |

- Broadcast starts at Ask because the shell can send broadcasts that change system state.
- Existing installs: the new switches follow the install's level for new tools (`newToolLevel`), except
  `send_broadcast`, which is Ask unless the install's level is Off.
- Extras in tool args are a list of `{key, type, value}`.
- Each tool answers the device command it ran and the phone's result line; errors come back as tool errors with the
  phone's line.
- Agent sends are added to the phone's Recent list, marked with the agent's name.
- Server instructions, the AI skill (`SKILL.md`) and the README describe the tools.

### Narrow widths

At 360 dp: segments become a menu button; Extras rows stack key over type and value; the command preview wraps; the
buttons fold into a ⋮ menu by priority (Send stays). Check at 360, 520, 700 and full width, and add the tab to the
narrow scene tests.

## PRs

1. `:feature:send` module, the Send tab rename and segments, Notification, the command preview, Copy, Recent.
2. Broadcast and Activity, extras rows, the app/activity/receiver pickers, Save as quick action.
3. Agent tools, switches, docs.

## Calls made in writing this up (check these)

These were not discussed; each is a proposal the user can overturn.

- **Who owns what:** `:feature:mirror` owns the Send tab's shell (the segment control and the Link segment, which stays
  in mirror untouched); `:feature:send` provides the Notification, Broadcast and Activity segment composables, their
  state, the command builders and the runner. No Link code moves.
- **Extras:** Send reuses `Extra` and `ExtraType` from `:core:device`. `ExtraType` gains Long (`--el`) and Float
  (`--ef`); the Link segment's picker lists an explicit subset (String, Int, Bool), never `ExtraType.entries`.
- **Notification style:** Big text maps to `-S bigtext`, Inbox to `-S inbox`, Default omits `-S`. The Android 10 gate
  reads the SDK level the window already knows; the first PR confirms on an emulator that `cmd notification post`
  works on API 29 and moves the gate if not.
- **Activity flags:** New task is `0x10000000`; New task + Clear top is `0x14000000`.
- **Recent store:** keyed by serial, like Links history (not by the merged USB/Wi-Fi device). Link keeps its own
  history; Send's three segments share one `SendStore`. The row schema has an optional `agent` field from PR 1, so PR 3
  needs no migration.
- **`SendStore`** is a Koin singleton, so agent sends from a background session (no window) are recorded too.
- **Existing installs and `send_broadcast`:** a per-switch rule beside `newToolLevel` in `AgentSwitches.kt`'s default
  level: Ask when the install's new-tool level is Ask or Allow, Off when it is Off. `AllApps` and
  `WholePhoneOffline` already have per-switch defaults the same way.
- **Old sheet memory:** a saved `Links` tab reads as `Send`; PR 1 adds a test for it, whatever the saved format is.
- **Save as quick action:** stores the device command as a run-once action, exactly as previewed (already quoted); the
  name gets " 2", " 3" on a collision, like other saved names.
- **Receiver picker** for Broadcast's Component, from the same source as the activity list (the mockup only showed a
  text field).
- **Fixed notification tag** (`scrcpyvwr`), so a new test notification replaces the last one.

## Left to the builder

- The exact source of the activity and receiver lists (`dumpsys package`, `cmd package query-activities`/
  `query-receivers`, or what the Apps tab already reads).
- How Save as quick action reaches the Actions store from `:feature:send` (an interface in `:core:mirror-api` if the
  module can't depend on `:feature:actions`).
- Icons for the segments and Recent rows.
