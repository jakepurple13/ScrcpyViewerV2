# Agent tools part 4: tools that change the phone Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let agents tap, swipe, type, press keys, open/stop/reset apps, set permissions, open links, push files, change a fixed set of device settings, run quick actions and clear logcat — each behind its own switch, all through the permission gate and the open mirror window.

**Architecture:** Every tool here is `SwitchKind.Changes`. Check order per spec 6.3: master switch → tool switch (Registrar) → mirror window open → gate (`PermissionGate.allowChange`). One shared helper does the last two. The gate's prompt title names the kind of change by switch group. Input goes through the mirror session's control socket (`ScrcpySession.send(ControlMessage)`) via `AgentMirror`, so it lands exactly like the user's own input, and the click indicator shows taps.

**Tech Stack:** Kotlin, Compose Multiplatform Desktop, Kotlin MCP SDK, scrcpy control messages (`scrcpy/ControlMessage.kt`).

**Spec:** `docs/superpowers/specs/2026-12-03-more-agent-tools-design.md` (4.1 clear logcat, 4.2 input, 4.3 app control, 4.4 push, 4.5 settings, 4.6 run action, 6.2–6.3, 7).

**Branch:** `worktree-more-mcp` (PR #135). Base: the head after part 3.

## Global Constraints

- Read-tools and part 3 constraints still bind (serial defaulting, switch refusal copy, summaries without content, `Switch:` line, IO dispatcher, caps with notes, CLAUDE.md UI rules, one Gradle at a time, commit attribution, `shellQuote` for every agent value in a shell string).
- Every new switch is `SwitchKind.Changes`, default on. Legacy `control = Off` turns them off through the existing kind-based migration (nothing released has migrated yet).
- Every tool needs the mirror window open and passes the gate. Under Ask me, the first change by a tool on a window prompts; Allow grants every change switched on, until the window closes or Take back. Don't allow refuses for 60 s.
- Answers to `set_device_setting` include the previous value so an agent can put it back.

## Switches and groups (exact values)

Within each group, declare after the existing switches.

| AgentSwitch | id | title | description | group | prompt title phrase |
|---|---|---|---|---|---|
| `LogcatClear` | `logcat_clear` | "Clear logcat" | "Empty the phone's log buffer" | Logs | "clear the phone's log" |
| `Input` | `input` | "Tap, swipe and type" | "Tap, swipe, type text and press keys on the phone" | Screen | "tap and type" |
| `AppControl` | `app_control` | "Open, stop and reset apps" | "Open and force-stop apps, clear their data, change permissions, open links" | Apps | "open and stop apps" |
| `FilesPush` | `files_push` | "Copy files to the phone" | "Put files in Download or a debuggable app's folder" | Files | "copy files to" |
| `DeviceSettings` | `device_settings` | "Change device settings" | "Dark mode, font size, animations, language, stay awake, show taps" | Device | "change settings on" |
| `RunActions` | `actions_run` | "Run quick actions" | "Run the quick actions you've made, toggles included" | QuickActions | "run quick actions on" |

Prompt title: `"Let <tool> <phrase> <device>?"` (e.g. "Let Claude Code tap and type on Pixel 8?"); capture keeps "Let <tool> control capture?". The body stays: "<tool> wants to <action> on <device>. Allow lets it make any change you've switched on in Settings › AI until this window closes."

## Review Focus

1. `tap` by `text` matching two nodes → refused naming both, nothing tapped. (Task 2 `ambiguousTextIsRefused`.)
2. A tool called with the window closed under Allow → refused (approach A), nothing sent. (Task 1 `allowStillNeedsTheWindow`.)
3. `run_action` on an action marked "confirm" → the user is asked every time, even after Allow or a grant. (Task 6 `confirmActionsAlwaysAsk`.)
4. `push_file` with a name containing `/`, `..` or a quote, or a target outside the allowed folders → refused, no shell breakout. (Task 4 `pushStaysInAllowedFolders`.)
5. `set_device_setting` with an out-of-range or unknown value (`font_scale=50`, `animation_scale=-1`, `locale="en; reboot"`) → `BadArgs`, nothing run. (Task 5 `badValuesAreRefused`.)

---

### Task 1: Change helper, prompt titles, confirm-every-time, mirror input access

**Files:** `agent/AgentToolsImpl.kt` (helper), `agent/PermissionGate.kt`, `agent/DeviceWindow.kt`, `ui/mirror/network/NetworkControllerTypes.kt` (`NetConfirm.AgentControl` gets a `title`), `ui/mirror/network/NetworkController.kt`, `agent/tools/AgentMirror.kt` (+ `MirrorControllerAgentMirror`), tests `PermissionGateTest`, `AgentToolsTest`, `FakeAgentMirror`.

**Interfaces (produces):**
- `suspend fun Call.change(switch: AgentSwitch, action: String): Reply?` — `phoneSerial()` then `gate.allowChange(tool, serial, action, null, phrase = switch.promptPhrase)`; null means go ahead, else the refusal.
- `PermissionGate.allowChange(tool, serial, action, app, phrase: String = CAPTURE_PHRASE)`; `suspend fun PermissionGate.askEveryTime(tool, serial, action, phrase): Gate` — always prompts (ignores grants and Allow), same timeout and Don't-allow minute; still needs the window.
- `AgentSwitch.promptPhrase` from the table (null for non-Changes).
- `AgentMirror` gains `fun send(serial: String, msg: ControlMessage): Boolean` (false when the session is gone or has no control), `fun frameSize(serial: String): IntSize?`, `fun showTap(serial: String, devicePoint: Offset)`.
- Device size: `suspend fun deviceSize(serial): IntSize` from `wm size` (override wins), cached per serial for the session.

- [ ] Tests: `promptTitleNamesTheChange` (tap → "Let Claude Code tap and type on …?"; capture unchanged), `allowStillNeedsTheWindow`, `askEveryTimeIgnoresGrants`, `switchOffBeforeWindowCheck` (order per 6.3).
- [ ] FAIL → implement → PASS (`*PermissionGate*`, `*Agent*`) → commit `feat(agent): gate titles per change, ask-every-time, mirror input access`

### Task 2: Input — `tap`, `swipe`, `type_text`, `press_key`

**Files:** Create `agent/tools/InputTools.kt`; modify `AgentSwitches.kt`, `TOOL_NAMES`, `ACTION_WORDS` (`tapped “<text>”` / `tapped`, `swiped`, `typed text`, `pressed <key>`); the mirror window wires `showTap` to its `ClickIndicator` when "show touches" is on (`ui/mirror/MirrorWindow.kt` ~L482); test `InputToolsTest.kt`.

Behavior:
- Coordinates are device pixels (the same space as `ui_tree` bounds and `screenshot` from screencap). Convert to frame pixels: `Position(x * fw / dw, y * fh / dh, fw, fh)` with `frameSize` and `deviceSize`. Out of bounds → `BadArgs`.
- `tap(serial?, x?, y?, text?, resource_id?)`: exactly one of (x,y) / text / resource_id. Text/id: run `ui_tree`'s dump + `parseUiTree`, match case-insensitively on text or desc (text) or id suffix (resource_id); 0 matches → `BadArgs("Nothing on screen matches …")`; >1 → `BadArgs` listing up to 5 matches with their bounds. Tap the center: `InjectTouch(ACTION_DOWN, POINTER_ID_VIRTUAL_FINGER, p, 1f, 0, 0)` then `ACTION_UP` with pressure 0. Call `showTap`.
- `swipe(serial?, x1, y1, x2, y2, duration_ms?)`: default 300, 50–5000; DOWN, MOVE every 16 ms along the line, UP.
- `type_text(serial?, text)`: max 2000 chars; `InjectText` in chunks of 100. Characters scrcpy can't inject as text are a known limit — say so in the description.
- `press_key(serial?, key)`: names → keycodes: back 4, home 3, recents 187, enter 66, delete 67, tab 61, escape 111, space 62, menu 82, search 84, power 26, volume_up 24, volume_down 25, volume_mute 164, dpad_up 19, dpad_down 20, dpad_left 21, dpad_right 22, dpad_center 23. Key down then up. Unknown → `BadArgs` listing the names.
- `send` returning false → `Reply.Error("The mirror window isn't accepting input (it may be view-only).")`.

- [ ] Tests (fake mirror records messages): `tapConvertsDevicePixels`, `tapByTextTapsTheCenter`, `ambiguousTextIsRefused`, `swipeSendsDownMovesUp`, `typeChunksBy100`, `pressKeyNames`, `unknownKeyListsNames`, `viewOnlyWindowIsAnError`, gate prompt on first call.
- [ ] FAIL → implement → PASS → commit `feat(agent): tap, swipe, type and press keys through the mirror`

### Task 3: App control — `launch_app`, `stop_app`, `clear_app_data`, `set_permission`, `open_link`

**Files:** Create `agent/tools/AppControlTools.kt`; modify `AgentSwitches.kt`, `TOOL_NAMES`, `ACTION_WORDS`; test `AppControlToolsTest.kt`.

Behavior (all through `adb.shell` with `; echo __svwr_exit=$?` to read the exit code; package validated with `PACKAGE`):
- `launch_app(package)`: `monkey -p <pkg> -c android.intent.category.LAUNCHER 1`; "No activities found" → error "<pkg> has no launcher screen."
- `stop_app(package)`: `am force-stop <pkg>`.
- `clear_app_data(package)`: `pm clear <pkg>`; answer says the app's data was deleted.
- `set_permission(package, permission, granted)`: permission matches `^[A-Za-z0-9_.]+$`; `pm grant|revoke`; non-runtime permission errors come back readable.
- `open_link(url)`: no whitespace or control chars, max 2000; `am start -a android.intent.action.VIEW -d <quoted url>`.

- [ ] Tests: each command recorded exactly (quoting), failures readable, bad package/permission/url → `BadArgs`, switch off and gate refusal paths.
- [ ] FAIL → implement → PASS → commit `feat(agent): open, stop and reset apps; permissions; links`

### Task 4: `push_file`

**Files:** Create `agent/tools/PushTools.kt`; `AgentAdb.push(serial, local: Path, target: String): String?` (→ `AdbClient.exec(*pushArgs(...))`); modify `AgentSwitches.kt`, `TOOL_NAMES`, `ACTION_WORDS`; test `PushToolsTest.kt`.

Behavior: `push_file(serial?, name, path? | content?, encoding? = "text"|"base64", package?)`. Exactly one of `path` (a readable regular local file, ≤ 200 MB) or `content` (decoded ≤ 5 MB). `name`: no `/`, `\`, NUL, newline, not `.`/`..`. Target: `/sdcard/Download/<name>`, or with `package` (debuggable only) push to `/data/local/tmp/svwr_<random>` then `run-as <pkg> cp <tmp> files/<name>` and `rm -f <tmp>`. Content goes through a temp file under `cacheDir`, deleted after. Answer: device path + size.

- [ ] Tests: `pushesContentToDownload`, `pushesALocalFile`, `appFolderViaRunAs`, `pushStaysInAllowedFolders`, `tooBigIsRefused`, `badBase64IsBadArgs`.
- [ ] FAIL → implement → PASS → commit `feat(agent): push_file`

### Task 5: `set_device_setting`

**Files:** Create `agent/tools/DeviceSettingTools.kt`; modify `AgentSwitches.kt`, `TOOL_NAMES`, `ACTION_WORDS`; test `DeviceSettingToolsTest.kt`.

Behavior: `set_device_setting(serial?, name, value)`, names only from this list; read the old value first and return `{name, previous, now}`:
- `dark_mode` (true/false): `cmd uimode night yes|no`.
- `font_scale` (0.85–2.0): `settings put system font_scale <v>`.
- `animation_scale` (one of 0, 0.5, 1, 1.5, 2, 5, 10): the three `settings put global …_scale` keys.
- `locale` (BCP 47, `^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$`): probe the attached phones for a non-root way that works on Android 13+ (e.g. `cmd locale` / `settings put system system_locales`); if none works without root, refuse with "Changing the language needs the phone's Settings app." and say so in the report.
- `stay_awake` (true/false): `svc power stayon true|false`; read `settings get global stay_on_while_plugged_in`.
- `show_taps` (true/false): `settings put system show_touches 1|0`.

- [ ] Tests: each setting's command and previous-value read, `badValuesAreRefused` (Review Focus 5), unknown name lists the names.
- [ ] FAIL → implement → PASS → commit `feat(agent): set_device_setting from a fixed list`

### Task 6: `run_action`, `logcat_clear`, and the wait fix

**Files:** Create `agent/tools/ActionRunTools.kt`; add `logcat_clear` to `agent/tools/LogTools.kt`; modify `AgentSwitches.kt`, `TOOL_NAMES`, `ACTION_WORDS`; tests `ActionRunToolsTest.kt`, `LogToolsTest.kt`.

Behavior:
- `run_action(serial?, id? | name?, on?, values?)`: find by id or exact name (not found → `BadArgs` listing names). Toggle: `on` required → runs `on`/`off` as written. Run-once: `CommandTemplate.substitute(command, defaults + values)`; a variable with no default and no value → `BadArgs` naming it. `confirm = true` → `gate.askEveryTime` (Review Focus 3) after the normal gate. Output (any `OutputTarget`) returned, capped at 8 KB with a note; non-zero exit → error with the output.
- `logcat_clear(serial?)`: `logcat -c`. If the mirror's Logcat tab is running, also clear its list (`LogcatController.clear()` on the UI thread, via `LogcatBuffers` growing a `clear(serial)`).
- Wait fix (from the read-tools final review): `logcat_wait_for` starts from the device's current time (`-T '<date +%m-%d %H:%M:%S.000>'`) instead of dropping the first line, so a cleared log can't lose the first new line. Test `waitAfterClearKeepsTheFirstLine`.

- [ ] Tests: `togglesRunOnAndOff`, `runOnceSubstitutesValues`, `missingValueIsBadArgs`, `confirmActionsAlwaysAsk`, `outputIsCapped`, `logcatClearClearsBoth`, `waitAfterClearKeepsTheFirstLine`.
- [ ] FAIL → implement → PASS → commit `feat(agent): run quick actions and clear logcat`

### Task 7: Phone tab, instructions, coverage

**Files:** settings tests for counts and the "Asks first" / "Changes the phone" tags now on the Phone tab; `AgentServer.kt` `INSTRUCTIONS` (change tools, Ask/Allow, "if the user says no, don't retry for a minute", window needed); `SKILL.md` (bump `AiSkill.VERSION`); narrow tests 360/520/700/1000; settings screenshots.

- [ ] Tests updated/added; `-Pscreenshots --tests '*Settings*Screenshot*'`.
- [ ] Commit `feat(settings): change tools on the Phone tab; instructions for changing the phone`

### Task 8: Whole-branch check

- [ ] Full `:composeApp:jvmTest` green; push; CI green on #135.
- [ ] Dev run for the user's single hand check across all parts: `./gradlew :composeApp:run -PdevLabel="Agent tools: all parts"`; installed app must not hold port 47321.
