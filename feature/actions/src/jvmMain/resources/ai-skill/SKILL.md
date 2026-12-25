---
name: scrcpy-vwr-actions
description: Create or edit Scrcpy Vwr custom quick actions (toggles and run-once adb shell commands) and add them to the running app. Use when the user asks to make, add, write, change, or edit a Scrcpy Vwr action, quick action, toggle, or shell shortcut for the mirror window, such as "make a Scrcpy Vwr toggle for Bluetooth", "add a quick action", or "edit my Scrcpy Vwr action". Also use it to debug an Android app's network requests (HTTP, websockets, MQTT, DNS) captured by Scrcpy Vwr through its `scrcpy-vwr` MCP server, such as "why does the login request fail?" or "watch the MQTT topic". Also use it to change how Scrcpy Vwr looks, to make or edit a custom skin (theme) from a mood or style, such as "make Scrcpy Vwr look vaporwave" or "give it a Game Boy look".
metadata:
  scrcpy-vwr-skill-version: {{SKILL_VERSION}}
---

# Create or edit a Scrcpy Vwr custom action

Custom actions are user-defined buttons in the Scrcpy Vwr mirror window's quick-actions sheet. Each runs
commands through `adb shell` on the mirrored device. Turn the user's request into valid action JSON, then
drop it in the app's inbox folder. The app picks it up within a few seconds.

Inbox folder: {{INBOX_DIR}}

Actions file (read only): {{ACTIONS_FILE}}

## 1. Pick the action type

| Type | `"type"` | Use when |
|------|----------|----------|
| Toggle | `"toggle"` | Something with an on and an off state (stay awake, animations, Wi-Fi). |
| Run once | `"once"` | A single command (launch app, grant permission, dump info, type text). |

## 2. Write the commands

Commands are device-shell commands. Never prefix them with `adb shell` or `adb -s ...`; the app adds that.
Chain several commands with `;` or newlines. Prefer commands that exit; a command that never ends
(`logcat`, `top`) only makes sense with `"output": "shell"`.

A nonzero exit code is a failure: the app shows the last output line and flips a toggle back. Some
commands work but still exit nonzero (`svc bluetooth enable` prints `Killed` and exits 137 on some
devices). Check `echo $?` while testing. When that happens, silence the command and check the result
instead: `svc bluetooth enable >/dev/null 2>&1; [ "$(settings get global bluetooth_on)" = 1 ]`.
Never end a command with `exit`: a command that ends the shell loses its exit code and always counts as success.

Verify a command before you put it in an action when a device is connected:
`adb devices`, then `adb -s <serial> shell '<command>'`. Ask the user which device when more than one is listed.
Do not run destructive commands (`pm clear`, `pm uninstall`, `rm`, `reboot`, `wipe`) to test them.

## 3. Fields

All actions:
- `id` (string, required): unique across the user's actions. For a new action use a short slug
  (`bluetooth-toggle`); the app keeps it. To edit an existing action, reuse its `id` (see section 6).
- `name` (string, required, non-blank): unique across the user's actions, ignoring case.
- `icon` (string, optional): one name from the list in section 5. Unknown names fall back to the default icon.

Toggle (`"type": "toggle"`), default icon `toggle_on`:
- `on` (required): command that turns it on.
- `off` (required): command that turns it off.
- `read` (optional): command whose output tells the current state. Without it, the app remembers the
  last state per device.
- `onWhen` (optional, only counts with `read`): `{ "mode": "equals" | "contains" | "regex", "value": "..." }`.
  The `read` output is trimmed, then matched. `regex` uses find (partial match), not full match.

Run once (`"type": "once"`), default icon `play_arrow`:
- `command` (required).
- `output`: `"toast"` (default, short result), `"shell"` (stream into the Shell tab, use for long or
  endless output), or `"none"`.
- `confirm` (default `false`): ask before running. Set `true` for destructive commands.
- `variables`: map of variable name to `{ "label", "kind", "default", "choices" }`.
  - `label` is required: the prompt the user sees when running the action.
  - `kind`: `"text"` (free text, default), `"list"` (pick from `choices`), `"app"` (pick an installed package).
  - Every `{name}` in `command` needs an entry; names match `[A-Za-z_][A-Za-z0-9_]*`.
  - Write a literal brace as `{{` or `}}` (for example `awk '{{print $1}}'`).
  - Values are inserted as-is, with no shell quoting. Wrap a text variable in quotes in the command when
    it may contain spaces: `am start -a android.intent.action.VIEW -d '{url}'`.
  - Variables work only in run-once actions, not toggles.

## 4. File format

```json
{
  "format": "scrcpy-viewer.actions",
  "version": 1,
  "author": "Claude",
  "actions": [
    {
      "type": "toggle",
      "id": "stay-awake",
      "name": "Stay awake",
      "icon": "battery_full",
      "on": "svc power stayon true",
      "off": "svc power stayon false",
      "read": "settings get global stay_on_while_plugged_in",
      "onWhen": { "mode": "equals", "value": "7" }
    },
    {
      "type": "once",
      "id": "clear-app-data",
      "name": "Clear app data",
      "icon": "cleaning_services",
      "command": "pm clear {package}",
      "output": "toast",
      "confirm": true,
      "variables": {
        "package": { "label": "App to clear", "kind": "app" }
      }
    }
  ]
}
```

`format` and `version` are required. The app rejects `version` greater than 1.
`author` is optional: the name of the tool writing the file (for example `Claude`, `Gemini`, `Codex`).
The app shows it in its message, such as "✦ Claude added Stay awake". Without it the app says "AI".

## 5. Icons

{{ICONS}}

## 6. Add or edit actions through the inbox

The app watches the inbox folder (the "Inbox folder" line at the top of this skill) while it runs.
Never write the actions file. The app owns it and overwrites it on every change.

1. Read the actions file (read only) for the user's current action names and ids. Its shape is
   `{ "actions": [ ... ] }` with the same action objects as section 4. It may not exist yet when the user
   has no actions.
2. To add an action, use an `id` that is not in the actions file. The app adds it under "Made by AI".
   If the `name` is taken, the app adds " (2)" (or the next free number) to it.
3. To edit an action, copy its full object from the actions file, change what the user asked for, and keep
   its `id`. The edit replaces the whole action and keeps its position and section. Do not rename it to a
   name another action already has; the app rejects that.
4. Write the JSON to `<slug>.json.tmp` in the inbox folder, then rename it to `<slug>.json`. The app only
   reads `*.json` files, so the rename keeps it from reading a half-written file. Pick a `<slug>` that is
   not already in the folder. Quote the folder path in shell commands; it may contain spaces. This works
   in bash, zsh, and PowerShell:
   `cd "{{INBOX_DIR}}"; mv <slug>.json.tmp <slug>.json`
5. Wait about 5 seconds, then check the result:
   - The file is gone: the app accepted it.
   - The file is in the `rejected` folder inside the inbox: read `rejected/<slug>.json.error.txt` for the
     reason, fix the JSON, and write a new file. The app rejects a whole file when any action in it has a
     blank `name`, `on`, `off`, or `command`, an invalid `onWhen` regex, or an edit that takes another
     action's name. It also rejects a file that is not valid JSON or lacks `format`, `version`, or `actions`.
   - The file is still there: wait once more (about 5 seconds) and check again. If it is still there, the
     app is not running. It adds the actions the next time the user opens it.

The inbox folder is outside the project, so your tool may ask the user to approve writing there. Tell the
user why you need it and ask them to approve it.

You cannot delete actions. When the user wants one removed, tell them to delete it in Scrcpy Vwr
(**Actions** screen).

## 7. Check before you finish

- Every required field is present and non-blank for its type.
- Every `{name}` in a run-once `command` has a `variables` entry, and no toggle uses `{name}`.
- `list` variables have non-empty `choices`.
- `icon` is from section 5.
- Destructive run-once actions have `"confirm": true`.
- Commands have no `adb shell` prefix.
- New actions use an `id` not in the actions file; edits reuse the existing `id`.
- You wrote only to the inbox folder, never to the actions file.
- The inbox file is gone (accepted), or you fixed the reason in its `.error.txt`.
- Tell the user what each action does and how you tested it (or that you did not).

## Change how Scrcpy Vwr looks

Skins inbox: {{SKIN_INBOX_DIR}}

When the user asks for a look, theme, style, mood or era for Scrcpy Vwr ("make it look vaporwave", "give it a Game
Boy look", "make my skin pinker"), read `skins.md` in this skill's folder first. It has the skin format, how to turn
a mood into colors, fonts and parts, an example, and the steps. In short:

1. Write one skin JSON file with both light and dark colors and readable text.
2. Save it as `<slug>.json.tmp` in the skins inbox, then rename it to `<slug>.json`.
3. Wait about 5 seconds. The file is gone: the app added the skin and switched to it. The file is in
   `rejected/`: read `rejected/<slug>.json.error.txt`, fix every line, and write it again.

Never write into the app's skins folder. To change an existing skin, keep its `name`.
You can't switch to a skin that already exists without writing it again: to use one as it is, ask the user to pick
it in Scrcpy Vwr (Settings › Appearance › Style › Custom).

## Debug network requests

Use this when the user wants to see or debug what an app on a mirrored phone sends over the network: a failing
or slow request, a wrong header or body, websocket or MQTT messages, DNS lookups. Scrcpy Vwr captures the traffic
and serves it through its local MCP server, `scrcpy-vwr` (the user adds it in Scrcpy Vwr: **Settings › AI ›
Connect a tool**). If you have no `scrcpy-vwr` tools, ask the user to turn on agent access there, press **Add to
an AI tool**, and restart you.

Tools:

| Tool | What it does |
|------|--------------|
| `list_devices` | Phones, their serials, whether a mirror window is open, their session (window, background or none), capture state. Start here. |
| `capture_status` | One phone's capture: state, mode, watched apps, counts, notices. |
| `apps_seen` | Apps with captured requests, most first. |
| `list_requests` | Requests newest first, paged (`cursor`); filters: `apps`, `kinds`, `text`, `method`, `status_min`, `status_max`, `errors_only`, `since`, `since_id`. |
| `get_request` | One request in full: headers, bodies, timing, websocket/MQTT messages, DNS answers. |
| `wait_for_request` | Waits (up to 120 s) for the next request matching the filters. A timeout is a normal result. |
| `export_curl`, `export_mosquitto_pub` | A command that repeats an HTTP request or MQTT publish. |
| `start_capture`, `stop_capture`, `set_apps`, `set_mode` | Control: which apps are watched, `picked` or `all`. |
| `clear_capture`, `save_har` | Delete your apps' rows; save a HAR file to Downloads. |
| `set_network_conditions`, `clear_network_conditions` | Slow the phone's captured traffic down (`slow_3g`, `fast_3g`, `lossy_wifi`, `custom`) or cut it off (`offline`, `scope: whole_phone` for Wi-Fi and data too); answers the previous condition. Needs capture running; ends with your session. Rows carry `addedMs`. |

Typical flows:

- **Find a failing request.** `list_devices`, then `list_requests` with `errors_only: true` (add `apps` or
  `text` to narrow it), then `get_request` on the row's id. Explain the status, the response body and the headers
  that matter.
- **Catch a request as it happens.** `start_capture` with the app's package, ask the user to do the action on the
  phone (or do it yourself if you can), and call `wait_for_request` with a `text` or `method` filter. Then
  `get_request`. Call `stop_capture` when you are done.
- **Watch an MQTT topic.** `start_capture` for the app, then `wait_for_request` with `kinds: ["mqtt"]` and the
  topic as `text`; `get_request` pages the messages. `export_mosquitto_pub` repeats a publish.

Rules:

- Capture needs the phone's mirror window open in Scrcpy Vwr. If it is closed, ask the user to open it.
- Never install, update or uninstall the companion app (Scrcpy Vwr Capture) yourself, and never ask the user to
  install it from you: when a tool says it is missing or old, tell the user to press **Install** or **Update** in
  the mirror window's **Network** tab.
- Control tools follow the user's choice in **Settings › AI**, where each is **Off**, **Ask** or **Allow**: Off
  refuses them (tell the user; don't retry); **Ask** shows the user a prompt in the mirror window and waits up to 60 s (if they say no, don't
  retry for a minute); **Allow** needs no prompt. Watching every app also needs **Watch every app**, and
  `clear_capture` and `save_har` need **Clear and save captures**.
- Your apps go into your own watch list. The user's views never change, and `stop_capture` only lets go of yours.
- Secrets (Authorization, cookies, tokens in query strings) are masked as `•••`. Don't ask the user to turn
  masking off unless they offer; never repeat a secret they show you.

## Phone tools

The `scrcpy-vwr` server also reads the phone itself: `logcat_query` and `logcat_wait_for` (the log),
`bugreport_start`, `bugreport_status` and `bugreport_summary` (bug reports), `ui_tree` (what is on screen),
`list_apps` and `app_info` (installed apps and their permissions), `device_state` (battery, network, language,
display), `list_actions` (the user's quick actions), `list_macros` (the user's recorded macros), `screenshot` (a picture of the screen),
`check_accessibility` and `performance_stats` (accessibility issues on screen, and how smoothly the app in front
runs), `recording_start` and
`recording_stop` (a screen recording), `list_databases` and `db_query` (read-only SELECT on an app's SQLite
database), and `list_dir` and `pull_file` (browse folders and copy a file to Downloads/Scrcpy Vwr/agent), and `save_repro` (a repro of the mirror window: screen video, taps, log and requests), and `list_emulators` and
`list_android_versions` (the emulators on this computer, see Emulators). Use these instead of `adb` while Scrcpy Vwr is connected:
they need no mirror window, and each follows its switch in **Settings › AI › Phone**. `ui_tree` answers in tens of ms
when live layout is on for the phone (Inspect › Layout › Make it live); nothing to change in calls. A refused call names the
switch to ask the user for.

Database tools read debuggable apps, or any app once the user grants root in the mirror window's **Data** tab.
The read tools above change nothing on the phone (`bugreport_start` starts a bug report).

### Sessions

Changing the phone and `recording_start` need a session on it: its mirror window, or a background session with no
window. `list_devices` shows each phone's `session` (`window`, `background`, or left out when it has none).

Before one of those tools on a phone with no session, ask the user in the chat: "background or a window?". Then call
`start_session` with `window: false` (background; when the tool is at **Ask** the user answers a system notification first) or
`window: true` (opens the mirror window). A phone with a mirror window already has a session. `stop_session` ends a
background session you started; it never closes a mirror window (the user does that). A tool that finds no session
says so: ask the user, then call `start_session`.

### Change the phone

These tools change the phone, each behind its own switch in **Settings › AI › Phone** (the ones tagged
"Asks first" or "Changes the phone"). All need a session (see Sessions).

| Tool | What it does |
|------|--------------|
| `tap`, `swipe`, `type_text`, `press_key` | Drive the screen. `tap` takes `x` and `y`, or the `text` or `resource_id` of an element. |
| `launch_app`, `stop_app`, `clear_app_data`, `set_permission`, `open_link` | Open, force-stop and reset apps, grant or revoke a runtime permission, open a link. `clear_app_data` erases the app's data. |
| `push_file` | Copy a file to the phone. Local files only from the user's home folder, outside hidden folders. |
| `set_device_setting` | Dark mode, font size, animations, stay awake, show taps. It returns `previous`: pass it back to undo. Locale is refused. |
| `run_action` | Run one of the user's quick actions (see `list_actions`). Ones that confirm, and ones an agent made or changed, ask the user every time. |
| `play_macro` | Play one of the user's macros (see `list_macros`) and get each step's result. Steps whose text was left out need `text`, by step number. |
| `save_repro` | Save a repro of the phone's mirror window (screen video, taps, log, requests, a screenshot) to Downloads/Scrcpy Vwr; `include` narrows the parts, `note` says what happened. Typed text is always hidden. Needs the mirror window open. |
| `logcat_clear` | Empty the phone's log. |
| `post_notification` | Post a test notification (`title`, `text`, `style`: `big_text`, `default` or `inbox`). It shows as "Shell"; Android 10 and newer. |
| `send_broadcast` | `am broadcast` with an `action`, an optional receiver `component` (`package/.Receiver`) and `extras`. |
| `start_activity` | Start an activity by `component`, or `package` for its launcher activity, with `action`, `data`, `flags` (`none`, `new_task`, `new_task_clear_top`) and `extras`. Answers the launch time. |

Extras are a list of `{key, type, value}`, with `type` one of `string`, `int`, `long`, `float` or `bool`:
`send_broadcast(action: "com.example.DEBUG_PUSH", component: "com.example/.DebugReceiver", extras: [{key: "count", type: "int", value: "3"}])`.
What these send shows in the mirror window's Send tab under Recent, with your name.

A tool set to **Off** is refused (tell the user; don't retry). At **Ask** the user gets a prompt on the first
change, in the mirror window or on a notification for a background session; if they say no, don't retry for a
minute. Their yes covers every change tool that isn't Off until that window closes (or the
background session ends) or you stay disconnected for 30 s. The user may get a system
notification when you take control of a phone and when it ends. Prefer the least destructive tool, and undo your
`set_device_setting` changes when the test is done.

Example, open an app and press a button:

1. `launch_app` with `package: "com.example.shop"`.
2. `ui_tree` to read the buttons on screen.
3. `tap` with `text: "Sign in"`. If several elements match, nothing is tapped and they are listed with their
   bounds: tap by `x` and `y` instead.
4. `ui_tree` again (or `screenshot`) to check the result.

### Emulators

These work with the Android emulators on this computer, each behind a switch in **Settings › AI › Phone**, under
Emulators. None needs a session or a serial.

| Tool | What it does |
|------|--------------|
| `list_emulators` | Every emulator: `id`, `name`, kind, Android version, `state` (`stopped`, `starting`, `running`, `stopping`, `waiting`, `downloading`, `unpacking`, `creating`, `failed`), `serial` while it starts or runs, `percent` of a download, `reason`. Switch: **See emulators**. |
| `list_android_versions` | Versions to create one on: `api`, the kinds it is for, Play Store, `installed`, download size, `licenseNeeded`; `kind` narrows it. Switch: **See emulators**. |
| `create_emulator` | Create one, stopped: `kind` (`phone`, `tablet`, `watch`, `tv`), and if you like `device`, `api`, `play_store`, `name`, `storage_gb`, `memory_gb`. Switch: **Create emulators**. |
| `start_emulator`, `stop_emulator` | Start (no emulator or mirror window opens) or stop one, by `emulator`: its id or name. Switch: **Start and stop emulators**. |
| `delete_emulator` | Delete a stopped one with its apps, accounts and files. It can't be undone. Off unless the user turns **Delete emulators** on, and they are asked every time. |

To test on a new emulator:

1. `list_emulators`. Use one that is there if it fits.
2. Else `create_emulator` with `kind`, and a `name` you can find again. `list_android_versions` shows what `api`
   takes. When the version isn't installed it answers at once and downloads it: tell the user the size.
3. Call `list_emulators` every so often and find yours by name (it has no `id` while it downloads). Wait until its
   `state` is `stopped`. `failed` says why in `reason`.
4. `start_emulator` with its name.
5. Call `list_emulators` until its `state` is `running`, then take its `serial`.
6. `start_session` with that serial (see Sessions) and use the phone tools.
7. When the test is done, `stop_emulator`. Delete it only if the user asks.

The user has to act when:

- A question waits in Scrcpy Vwr's main window (**Ask**, and every delete). Say so. It is refused after 60 s; after
  **Don't allow**, don't retry for a minute.
- A version has `licenseNeeded`: you can't accept Google's license. The user creates an emulator with that version in
  Scrcpy Vwr once.
- A tool says the Android Emulator is missing or too old: you can't install or update it. Pass on what the answer says.
- Data has to be wiped, a download canceled or an Android version deleted: only the user can, in Scrcpy Vwr.

### Check accessibility and performance

- `check_accessibility` lists the screen's elements with no label, touch targets under 48 × 48 dp and text with
  too little contrast, each with its bounds and a fix. Pass `package` to keep one app's issues. A check it couldn't
  run is named in `skipped`. The user sees the same issues in the mirror window's **Inspect** tab, under
  "Checked by" your name.
- `performance_stats` measures the app in front for `seconds` (1 to 30, default 5): fps, janky frames %, the worst
  frame, CPU % of the whole phone and memory (PSS). Start the interaction (a scroll, an animation) first, or run it
  while you drive the screen. It fails when no app is in front or the app changes while it measures.

### Record a test

To record the phone while you test it: call `recording_start` first (it needs a session; it never
asks the user first), run the test steps, then call `recording_stop` and tell the user where the video was saved.
A recording also stops on its own after a time limit, so stop it as soon as the steps are done.
