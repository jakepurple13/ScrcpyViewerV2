# More agent tools and the Settings › AI redesign

Date: 2026-12-03. Status: approved by the user on 2026-12-03 ("It looks good!"). Builder check done. Builds on
`2026-12-01-mcp-agent-access-design.md` (the agent server, merged in PRs #115 and #118).

## 1. Intent

Scrcpy Vwr runs a local MCP server (Settings › AI) that lets AI agents read and control network captures. This
project adds 11 more tool groups, so an agent can do with Scrcpy Vwr what Claude Code does today with `adb`:
read logs, look at the screen, use the phone, and read app data.

**Why:** the user cares about agents without a shell, like Claude Desktop. Those agents can't run `adb`, so for
them every tool here is a new capability. Agents that have a shell still gain from the tools that use what the
app already holds or does: buffered and parsed logcat, the decoded mirror frame, database access through
`run-as`/`su`, parsed bug reports, the user's quick actions, and scrcpy recording. The app's audience is everyone
(creators, QA, developers), not only adb power users.

The Settings › AI page gets a redesign, because the current single list can't hold about 30 switches readably.

## 2. Goals, non-goals, anti-goals

**Goals**
- Tool groups: logcat, bug reports, screenshot, UI tree, screen recording, input, app control, app databases,
  files, device state and settings, quick actions.
- Every tool has its own on/off switch in Settings › AI, grouped by what it touches.
- Tools that change the phone go through the existing Ask me / Allow gate, generalized beyond capture.
- The approved Settings › AI layout (section 5).

**Non-goals**
- A raw `adb_shell` tool. The user dropped it.
- A window with quick actions but no scrcpy mirror. The user wants it as a separate project later. The gate is
  designed so such a window can plug in (section 6.2).
- Agents acting on a phone with no window open (approach B, rejected).
- New AI tools in "Connect a tool". Claude Desktop is already a target client through Copy settings.

**Anti-goals** (failure even if it works)
- An agent changing a phone the user can't see.
- A secret or private data reaching an agent with its switch off.
- The settings page reading as a wall of switches.
- Any snap in the new UI. Every state change animates (user rule, repo `CLAUDE.md` motion rules).

## 3. Approaches

- **A. Reads work without a window; changes need the mirror window open (chosen).** Reads go straight over
  adb. Tools that change the phone need that phone's mirror window open: the Ask me prompt shows there and the
  user watches the agent act. If the window is closed, the agent is told to ask the user to open it, the same
  way capture works today.
- **B. Everything works without a window.** Prompts would show in the main window or as a notification.
  Rejected: an agent could tap around on a phone the user can't see.
- **C. Everything needs the window.** Rejected: reading logcat or a bug report would force the user to open a
  mirror for no reason.

The user picked A on 2026-12-03.

## 4. The tools

Names are the contract agents see. Each tool takes `serial`. When `serial` is left out, it means the only device
with a mirror window open (as today), or the only device attached for tools that need no window. Every tool lands
in the activity list with a short summary, never content.

**Kind** decides its tag in Settings and how it is gated:
- **Reads**: only looks.
- **Private data**: can show private things (screen contents, app data).
- **Changes**: changes the phone. Always goes through the gate (section 6) and needs the mirror window open.

Every tool, whatever its kind, is refused when its switch is off. The refusal names the switch, for example:
`"App databases" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on.`

### 4.1 Logs and bug reports

| Switch | Tools | Kind | Window |
|---|---|---|---|
| Read logcat | `logcat_query`, `logcat_wait_for` | Reads | no |
| Clear logcat | `logcat_clear` | Changes | yes |
| Bug reports | `bugreport_start`, `bugreport_status`, `bugreport_summary` | Reads | no |

- `logcat_query`: `filter` in the Logcat tab's own syntax (`LogcatQuery.parse`: `package:`, `tag:`, `level:`,
  free text), plus `since` and `limit` (default 200, max 1000). Returns parsed lines (time, pid, package, level,
  tag, message), newest last.
- When the mirror window is open, it reads that window's Logcat buffer (up to 20,000 lines, already parsed and with
  packages filled in). Otherwise it runs `logcat -d -t <n>` through the existing command builder and parser.
- `logcat_wait_for`: `filter` and `timeout_ms` (default 30 s, max 120 s, counted against the session's wait
  slots like `wait_for_request`). Returns the first matching line, or `timedOut`.
- `bugreport_start` uses `BugReportJobs`. The report is saved to Downloads, the same as the user's own reports.
  `bugreport_status` reports progress. `bugreport_summary` reads a finished report (newest by default, or by
  path): device and build, crashes, ANRs, and the top timeline events, from the existing section parsers. It is
  capped in size, with a note when cut.

### 4.2 Screen

| Switch | Tools | Kind | Window |
|---|---|---|---|
| Screenshots | `screenshot` | Private data | no (better with) |
| Screen layout | `ui_tree` | Reads | no |
| Screen recording | `recording_start`, `recording_stop` | Private data | yes |
| Tap, swipe and type | `tap`, `swipe`, `type_text`, `press_key` | Changes | yes |

- `screenshot` returns MCP image content (PNG, or JPEG for large frames), scaled so its longest side is at most
  `max_size` (default 1280). With the window open it copies the latest decoded frame (`Screenshot.copyLatest`).
  Without it, it uses `screencap -p`.
- `ui_tree` runs `uiautomator dump` and returns compact JSON: nodes with text, content description, resource id,
  class, bounds, and clickable/checked/enabled flags, with empty layout wrappers dropped. `text` and `package`
  filters are optional. Capped in size.
- Recording uses the mirror's own recorder and saves to the user's Recordings folder. `recording_stop` returns
  the file path. A recording an agent started also stops when that agent's session closes, or after 30 minutes
  (whichever comes first), so a test that fails partway never leaves one running. The user can stop it from the
  mirror window too.
- `tap` takes `x`,`y` in device pixels, or `text` / `resource_id` (it finds the node through `ui_tree`, taps its
  center, and refuses when the match is ambiguous). `swipe` takes a start, an end and `duration_ms`.
  `type_text` takes text. `press_key` takes a named key (back, home, recents, enter, delete, volume_up, …). Input
  goes through the mirror's input path, so the click indicator shows it.

### 4.3 Apps

| Switch | Tools | Kind | Window |
|---|---|---|---|
| List apps | `list_apps`, `app_info` | Reads | no |
| Open, stop and reset apps | `launch_app`, `stop_app`, `clear_app_data`, `set_permission`, `open_link` | Changes | yes |
| App databases | `list_databases`, `db_query` | Private data | no |

- `list_apps`: `filter`, `third_party_only` (default true). `app_info`: version, install time, permissions
  (granted or not), debuggable.
- `db_query` pulls the database through `DeviceDatabases.pull` (`run-as`, else `su`, as the Database viewer
  does), then runs the SQL on the local copy with a read-only connection. A statement that writes is refused.
  Limits: at most 200 rows, cells cut at 2 KB, a 10 s timeout. The pulled copy is cached by fingerprint, as the
  viewer does.

### 4.4 Files

| Switch | Tools | Kind | Window |
|---|---|---|---|
| Copy files from the phone | `list_dir`, `pull_file` | Private data | no |
| Copy files to the phone | `push_file` | Changes | yes |

- `pull_file` saves into `Downloads/Scrcpy Vwr/agent/` and returns the path. For text files under 64 KB it also
  returns the content, so agents without a filesystem can read it. App-private paths go through `run-as` for
  debuggable apps.
- `push_file` takes either a local `path` or `content` (text or base64, at most 5 MB), because shell-less agents
  have no local files. It writes into `/sdcard/Download/` or a debuggable app's folder only.

### 4.5 Device

| Switch | Tools | Kind | Window |
|---|---|---|---|
| Read device state | `device_state` | Reads | no |
| Change device settings | `set_device_setting` | Changes | yes |

- `device_state`: battery, charging, network type, locale, dark mode, font scale, animation scales, screen size
  and density, Android version.
- `set_device_setting` uses a fixed list only: `dark_mode`, `font_scale`, `animation_scale`, `locale`,
  `stay_awake`, `show_taps`. There is no free-form `settings put`.

### 4.6 Quick actions

| Switch | Tools | Kind | Window |
|---|---|---|---|
| See your quick actions | `list_actions` | Reads | no |
| Run quick actions | `run_action` | Changes | yes |

- `run_action` takes an `id` or exact `name` and runs it as the mirror window's quick action would, toggles
  included. Returns the command's output, capped.

### 4.7 Network (existing tools, now switchable)

| Switch | Tools | Kind |
|---|---|---|
| Read captures | `capture_status`, `apps_seen`, `list_requests`, `get_request`, `wait_for_request` | Reads |
| Start, stop and pick apps | `start_capture`, `stop_capture`, `set_apps`, `set_mode` | Changes |
| Watch every app | (`mode: all`) | Changes |
| Clear and save captures | `clear_capture`, `save_har` | Changes |
| Copy as curl or mosquitto_pub | `export_curl`, `export_mosquitto_pub` | Reads |

`list_devices` and `ping` are always on. `list_devices` gains `windowOpen` and `capabilities`, listing which
switches are on, so an agent knows what it may call.

Stopping, and dropping apps, stay always allowed (as today). Letting go of something never needs permission.

Clear and save keep today's behaviour (builder's call, settled in the builder check): no prompt, only their switch,
and the window must be open. `clear_capture` deletes only the agent's own rows, and `save_har` writes a file on this
computer, so neither changes the phone. Their tag is Private data, because a HAR file holds what was captured.
Watch every app keeps its own "Watch every app?" question under Ask me.

## 5. Settings › AI layout (approved)

Mockup: https://claude.ai/artifact/1Jgk2FGgNjb49wgsZ2YU76 (user: "That looks perfect!").

- **Header card:** "Let AI agents use Scrcpy Vwr", the master switch, and the status line (pulsing dot, as
  today). Everything below folds away when the switch is off.
- **Tabs:** Overview, Phone, Network, Connection, each with an icon. Under a 520 dp pane only the selected tab
  shows its label; the others show icons with tooltips. The tab indicator slides with `layoutSpring()`. The
  content enters along the same axis (from the right when moving right), and the container's height animates.
- **Overview:** three summary tiles (tools on, "N of M"; server state; AI tools connected). Tiles jump to their
  tab. Then a card with "When an agent wants to change something": Ask me / Allow segmented, with "Preview the
  prompt". Then the AI tools list (today's Connect a tool) and Recent activity.
- **Phone:** a legend for the three tags, then six group cards: Logs and bug reports, Screen, Apps, Files,
  Device, Quick actions.
- **Network:** a Network capture group card, then "What agents see in captures": Hide secrets (extra names fold
  in under it), and the largest body an agent reads.
- **Connection:** port, free-port fallback, access key, then "Other": AI skill for custom actions.
- **Group card:** an icon tile, a title, a count ("All 4 on", "2 of 3 on", "All off"; crossfades), a fold
  chevron, and a group switch. The group switch turns everything on, or off when all are on. It shows a mixed
  state (a dash) when only some tools are on. The first Phone group starts open, the others closed. The Network
  group starts open. The fold animates height with `layoutSpring()`.
- **Tool row:** title, a one-line description, the kind tag, and a small switch. A switched-off row dims its text.
  The "Changes" tag reads "Asks first" under Ask me and "Changes the phone" under Allow, crossfading.
- **Narrow widths:** rows use `AdaptiveRow`, and the tool rows drop their left indent under 420 dp. The settings
  sidebar keeps its current narrow and icon-column behaviour.
- **Motion list:** master unfold/fold, tab indicator slide, tab content shared-axis plus height, group fold,
  group switch mixed-state morph, count and tag crossfades, row dim, segmented indicator slide, prompt preview
  scale-in. Under reduce motion: snaps and fades only.

## 6. Permissions

### 6.1 Settings model

`AgentSettings` gains:
- `toolSwitches: Map<String, Boolean>`, keyed by switch id (stable ids such as `logcat`, `db`, `input`). A
  missing key means the default.
- `changeMode: Ask | Allow`, replacing `control: Off | Ask | Allow`.

Defaults: every switch on except Watch every app (`allApps`, false as today); `changeMode = Ask`.

Migration from a saved file:
- `control = Off`: every Changes switch is set off, and `changeMode = Ask`.
- `Ask`/`Allow`: carried over as is.
- `allApps` and `clearAndSave` become switch entries.

This is the builder's call on mechanics, but a saved Off must never quietly become on.

### 6.2 The gate

`PermissionGate` today asks "Let <tool> control capture?" through `NetworkController`. It becomes general:
- A `DeviceWindow` interface (`askAgent(tool, action, detail)`, `noteAgentCall`, closed events) that the mirror
  window implements. The capture prompt and banner move onto it. A later quick-actions window implements the
  same interface (non-goal here, but no gate changes needed for it).
- Grants stay per (device window, tool) and cover every Changes tool for that tool on that window. This is the
  builder's call: one prompt per tool per window, not one per tool group. The prompt's title names the first
  action ("Let Claude Code tap and type on Pixel 8?" / "…open and stop apps…" / "…control capture…"), and its
  body says the grant covers every change that is switched on: "Allow lets it make any change you've switched on
  in Settings › AI until this window closes."
- A grant ends when the window closes, or on Take back. A capture Stop no longer ends it, because Stop now only
  stops capture (builder's call: otherwise stopping capture would also take away tap and type).
- Don't allow refuses for 60 s, no answer times out at 60 s, and Take back works as today. The All apps second
  question stays.
- `changeMode = Allow` skips the prompt but still needs the window open (approach A).

### 6.3 Check order for every call

1. Master switch.
2. The tool's switch.
3. For tools whose table says Window "yes": is the window open?
4. For Changes tools: the gate.

Reads and Private data tools never meet the gate. Screen recording is Private data but needs the window (it
records the mirror's stream), so it passes step 3 and skips step 4. The user decided on 2026-12-03 that recording
does not ask first: the indicator (6.4) shows the recording dot and timer, and Stop is one click.

### 6.4 The agent indicator in the mirror window (user's pick)

Today the agent banner and Take back live only in the Network tab, so an agent acting while the user is on
another tab, or with the sheet closed, would leave no sign. The user picked a title bar chip
(mockup: https://claude.ai/artifact/7SZgxNtHrbPoGLvo7rBnPD, option 1).

- While any agent holds a grant on this window, or has called a tool on it in the last minute, a chip shows in
  the mirror title bar, before the zoom controls: a pulsing dot and the agent's name. Under 520 dp it shrinks
  to the dot alone (tooltip and content description keep the name).
- While an agent's recording runs, the chip adds a red dot and the timer.
- Clicking the chip opens a popover: which agent can change this phone, its last action ("tapped “Sign in”"),
  the recording row with Stop, and Take back. With several agents, one row each.
- Motion: the chip scales and widens in with `layoutSpring()` and leaves the same way; the last-action text
  crossfades; the popover scales from its top-right corner. Under reduce motion: fades.
- The Network tab keeps its own watch-list chips (apps an agent watches). The Take back there and in the
  popover do the same thing.
- Narrow tests at 344 dp (mirror minimum), 520 and full width.

## 7. Limits and privacy

- Text answers are capped (the body limit setting keeps its meaning for captures). New tools use fixed caps
  (section 4), each with a note saying what was cut.
- Hide secrets applies to network captures only, as today. Logcat, databases and files are passed as they are,
  which is why their switches carry the Private data tag (logcat is tagged Reads, as the user approved; logcat
  can hold tokens, and the description says so).
- Files the agent pulls go under `Downloads/Scrcpy Vwr/agent/`, never elsewhere. Push targets are the fixed
  folders in 4.4.
- Tool calls run on the tool dispatcher, never the UI thread. Per-session call and wait slots apply to the new
  waits (`logcat_wait_for`, `bugreport_status` polling stays a plain call).

## 8. Delivery

Four PRs, each merged on green CI (user rule: no batching, no tags):

1. **Settings redesign + switches + general gate.** New settings model and migration, the tabbed page, existing
   network tools behind their switches, `DeviceWindow`, the title bar agent chip (6.4), `list_devices`
   capabilities. The Phone tab and each of its
   groups appear only in the PR that builds their tools (builder's call), so no switch ever does nothing on main.
   PR 1 ships Overview, Network and Connection.
2. **Read tools:** logcat query/wait, bug report start/status/summary, UI tree, list apps/app info, device
   state, list actions.
3. **Private data tools:** screenshot, databases, list/pull files, recording.
4. **Changes tools:** input, app control, push file, device settings, run action, clear logcat.

Tests per repo `CLAUDE.md`: unit tests for each tool against a fake adb runner and fake windows; settings
migration tests; gate tests (switch off, window closed, Ask/Allow, Don't allow minute); narrow scene tests for
the page at 360, 520, 700 and 1000 dp; and an entry in `ui/NarrowWidthsTest.kt`. Motion is passed explicitly in
tests. Wide screenshot renders are compared before and after.

## 9. Left to the builder

- Exact JSON shapes of each tool's answer (follow `AgentDto.kt` style), and the exact caps where none is given.
- File and class layout under `agent/`. Splitting `AgentToolsImpl` per group is expected.
- How `ui_tree` prunes nodes, the key names `press_key` accepts, and how the uiautomator fallback handles
  secure windows.
- Tool descriptions and server `INSTRUCTIONS` text: plain, and each says which switch governs it.

## 10. Agents picking these tools

The user wants "record this device while you test it" to just work. To get there:
- `INSTRUCTIONS` and each tool's description say to use these tools rather than `adb` while Scrcpy Vwr is
  connected (agents with a shell otherwise reach for `adb shell screenrecord` and similar).
- The `scrcpy-vwr-actions` skill (installed through Settings › AI) gains a short section on the agent tools,
  with recording around a test as the worked example.
- "This device" resolves through `serial` defaults (section 4).
