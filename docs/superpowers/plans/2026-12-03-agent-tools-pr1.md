# Agent tools PR 1: switches, general gate, title bar chip, Settings › AI tabs. Implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Lay the ground for the new agent tools. Every agent tool gets its own switch, the Ask me gate covers any
change (not only capture), the mirror window shows a title bar chip while an agent acts, and Settings › AI becomes
the tabbed page (Overview, Network, Connection). PR 1 adds no new tools.

**Architecture:**
- An `AgentSwitch` catalog (id, title, kind, group, default) is the one list both the settings page and the tool
  registrar read.
- `AgentSettings` stores switch values by id plus `changeMode` (Ask or Allow), and migrates the old `control`,
  `allApps` and `clearAndSave` fields on load.
- `PermissionGate` asks a `DeviceWindow` interface instead of `NetworkController`. `NetworkController` implements it
  for now, and `CaptureRegistry` is the lookup.

**Tech Stack:** Kotlin, Compose Multiplatform Desktop, Kotlin MCP SDK, kotlinx.serialization, kotlin.test with
`ImageComposeScene`.

**Spec:** `docs/superpowers/specs/2026-12-03-more-agent-tools-design.md` (sections 4.7, 5, 6, 8 PR 1).

## Global Constraints

- Repo `CLAUDE.md` rules hold. In particular:
  - Use `layoutSpring()` for size and position changes, and read `LocalReduceMotion.current`.
  - Clamp animated sizes with `coerceAtLeast(0)`.
  - Pass motion explicitly in tests.
  - Narrow tests at 360, 520, 700 and 1000 dp (mirror window: 344, 520, 1000).
- Gradle on this machine:
  `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :composeApp:jvmTest --tests '<pattern>'`.
  Run one Gradle at a time.
- Refusal copy for a switched-off tool, verbatim:
  `"<title>" is off in Scrcpy Vwr Settings › AI › <tab>. Ask the user to turn it on.`
- Prompt body addition, verbatim: `Allow lets it make any change you've switched on in Settings › AI until this window closes.`
- Defaults: every switch on except Watch every app. `changeMode = Ask`.
- Letting go never needs a switch or the gate: `stop_capture`, and `set_apps` when it only drops apps, work even
  with their switch off.
- The wide Settings › AI render changes on purpose (the user approved the redesign). Every other wide screenshot
  must match before and after.

## Review Focus

1. **A saved file with `"control":"Off"`.** It must load with every Changes switch off, never quietly on. Task 1
   test `old Off turns every change switch off`.
2. **The user presses capture Stop while an agent holds a grant.** The agent's next tap must not prompt again.
   Capture itself stops as today. Task 3 test `a capture Stop keeps the grant`.
3. **Switching Watch every app off while an agent holds All apps.** The next `set_mode all` is refused with the
   switch copy. The current watch keeps running until the agent or the user stops it, as Off does today. Task 2
   test `all apps refused when its switch is off`.
4. **Two agents on one window, one taken back.** The chip still shows the other agent, and the popover lists only
   it. Task 4 test `take back one of two agents keeps the chip`.
5. **A 344 dp mirror window with the follow chip and Arrange both showing.** The agent chip shows as a dot only,
   and no title text squeezes under 40 px. Task 4 test `chip at 344 with follow and arrange`.

---

### Task 1: Switch catalog and settings migration

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentSwitches.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentSettings.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsViewModel.kt:280-292`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/AgentSettingsPersistenceTest.kt`

**Interfaces:**
- Produces:
  - `enum class SwitchKind { Reads, PrivateData, Changes }`
  - `enum class AgentTab(val title: String) { Overview("Overview"), Phone("Phone"), Network("Network"), Connection("Connection") }`
  - `enum class AgentGroup(val title: String, val tab: AgentTab) { Capture("Network capture", AgentTab.Network) }`.
    PRs 2 to 4 add the Phone groups.
  - `enum class AgentSwitch(val id: String, val title: String, val description: String, val kind: SwitchKind, val group: AgentGroup, val default: Boolean)`.
    Entries, with copy from the mockup:
    - `CaptureRead("capture_read", "Read captures", "List, search and open requests; wait for one", Reads, Capture, true)`
    - `CaptureControl("capture_control", "Start, stop and pick apps", "Agents watch their own list of apps; yours never changes", Changes, Capture, true)`
    - `AllApps("all_apps", "Watch every app", "Capture may switch to the whole phone", Changes, Capture, false)`
    - `ClearSave("clear_save", "Clear and save captures", "Clear a window’s list or save it as a HAR file", PrivateData, Capture, true)`
    - `Export("export", "Copy as curl or mosquitto_pub", "Turn a request into a command", Reads, Capture, true)`
  - `enum class ChangeMode { Ask, Allow }`
  - `AgentSettings`:
    - Gains `switches: Map<String, Boolean> = emptyMap()` and `changeMode: ChangeMode = ChangeMode.Ask`.
    - `control` becomes `control: AgentControl? = null`, `allApps` becomes `allApps: Boolean? = null`, and
      `clearAndSave` becomes `clearAndSave: Boolean? = null`. These are legacy fields, read only for migration.
  - `fun AgentSettings.isOn(s: AgentSwitch): Boolean` = `switches[s.id] ?: s.default`
  - `fun AgentSettings.withSwitch(s: AgentSwitch, on: Boolean): AgentSettings`
  - `fun AgentSettings.withGroup(g: AgentGroup, on: Boolean): AgentSettings`
  - `SettingsViewModel`: `setAgentSwitch(s: AgentSwitch, on: Boolean)`, `setAgentGroup(g: AgentGroup, on: Boolean)`,
    `setAgentChangeMode(m: ChangeMode)`. These replace `setAgentControl`, `setAgentAllApps` and
    `setAgentClearAndSave`.

- [ ] **Step 1: Write the failing tests** in `AgentSettingsPersistenceTest`

```kotlin
@Test fun `old Off turns every change switch off`() {
    Files.writeString(file, """{"agent":{"control":"Off","key":"sv_k"}}""")
    val a = AppSettings(file).settings.value.agent
    AgentSwitch.entries.filter { it.kind == SwitchKind.Changes }.forEach { assertFalse(a.isOn(it), it.id) }
    assertTrue(a.isOn(AgentSwitch.CaptureRead))
    assertEquals(ChangeMode.Ask, a.changeMode)
    assertNull(a.control)
}
@Test fun `old Allow becomes change mode Allow`() { /* "control":"Allow" -> changeMode Allow, CaptureControl on */ }
@Test fun `old allApps and clearAndSave become switches`() {
    // {"allApps":true,"clearAndSave":false} -> isOn(AllApps) true, isOn(ClearSave) false, legacy fields null
}
@Test fun `defaults have every switch on but Watch every app`() {
    val a = AgentSettings()
    assertFalse(a.isOn(AgentSwitch.AllApps))
    AgentSwitch.entries.filter { it != AgentSwitch.AllApps }.forEach { assertTrue(a.isOn(it)) }
}
@Test fun `group switch sets every switch in it`() {
    val a = AgentSettings().withGroup(AgentGroup.Capture, false)
    AgentSwitch.entries.filter { it.group == AgentGroup.Capture }.forEach { assertFalse(a.isOn(it)) }
}
```

Update `agent settings round-trip` to use `switches` and `changeMode` in place of the legacy fields.

- [ ] **Step 2: Run them and see them fail.**
  Run: `./gradlew … :composeApp:jvmTest --tests '*AgentSettingsPersistenceTest'`
  Expected: compile failure (`isOn`, `ChangeMode` unresolved).

- [ ] **Step 3: Implement.** Do the migration in `AgentSettings.normalized()` (it already runs on load in
  `AppSettings.kt:147`):
  - Legacy `Off`: write `false` for every `Changes` switch not already in `switches`, and set `changeMode = Ask`.
  - Legacy `Allow`: set `changeMode = Allow`.
  - Legacy `allApps` / `clearAndSave`: copy into `switches` when present.
  - Then null all three legacy fields.
  - Update `toString()` to list the new fields (still never the key).
  - Delete the three old VM setters and add the three new ones.

- [ ] **Step 4: Run the tests and see them pass.** Same command, expected PASS.

- [ ] **Step 5: Commit** `feat(agent): per-tool switches and change mode in agent settings`

### Task 2: Switches guard the tools; list_devices reports them

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentToolsImpl.kt` (`Registrar.tool`, every
  `tool(...)` call, `start`, `clearAndSaveTools`, line 432's `AgentControl.Off` check)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentDto.kt` (`DeviceDto`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentServer.kt` (`INSTRUCTIONS`)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/AgentToolsTest.kt`

**Interfaces:**
- Consumes: `AgentSwitch`, `isOn`, `AgentTab` (Task 1).
- Produces:
  - `Registrar.tool(name, description, schema, readOnly, switch: AgentSwitch?, block)`. A null switch means always
    on (`list_devices`, `ping`).
  - `fun switchOff(s: AgentSwitch): String` (companion of `AgentToolsImpl`) returns the refusal copy, with
    `<tab>` = `s.group.tab.title`.
  - `DeviceDto.capabilities: List<String>`: the ids of switches that are on.

Tool to switch mapping:
- `capture_status`, `apps_seen`, `list_requests`, `get_request`, `wait_for_request` → `CaptureRead`
- `start_capture`, `set_apps`, `set_mode` → `CaptureControl`. `stop_capture`, and `set_apps` when it only drops
  apps, skip the switch check.
- `set_mode all` and `start_capture mode all` → also `AllApps`, replacing `settings().allApps`.
- `clear_capture`, `save_har` → `ClearSave`
- `export_curl`, `export_mosquitto_pub` → `Export`

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `a tool with its switch off is refused with the switch copy`() {
    settings = settings.withSwitch(AgentSwitch.CaptureRead, false)
    val r = call("list_requests", serial)
    assertTrue(r.isError)
    assertEquals("\"Read captures\" is off in Scrcpy Vwr Settings › AI › Network. Ask the user to turn it on.", r.text)
}
@Test fun `stop_capture works with Start, stop and pick apps off`() { /* withSwitch(CaptureControl,false); stop -> not error */ }
@Test fun `all apps refused when its switch is off`() { /* AllApps off; set_mode all -> switchOff(AllApps) */ }
@Test fun `list_devices lists the switches that are on`() {
    settings = settings.withSwitch(AgentSwitch.Export, false)
    assertFalse("export" in devices().single().capabilities)
    assertTrue("capture_read" in devices().single().capabilities)
}
@Test fun `a refused call is in the activity list`() { /* refused=true, summary starts "Refused: \"Read captures\" is off" */ }
```

  Replace the existing tests that set `control = AgentControl.Off` with the matching switch off.

- [ ] **Step 2: Run them and see them fail.** `--tests '*AgentToolsTest'`. Expected: FAIL (no switch check yet).

- [ ] **Step 3: Implement.** In `Registrar.tool`, check the master switch through the existing path, then
  `settings().isOn(switch)`, before `block` runs. In `INSTRUCTIONS`:
  - Replace the Off/Ask me/Allow paragraph: each tool has a switch in Settings › AI; a refused call names the switch
    to ask for; changes ask under "Ask me".
  - Add one line: "Use these tools rather than adb while Scrcpy Vwr is connected."

- [ ] **Step 4: Run the tests and see them pass.** Then run `--tests '*Agent*'`. Expected: all PASS.

- [ ] **Step 5: Commit** `feat(agent): each tool follows its own switch; list_devices reports them`

### Task 3: A general gate over DeviceWindow

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/DeviceWindow.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/PermissionGate.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/network/NetworkController.kt:405-640`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/network/CaptureRegistry.kt`
- Modify: the `NetConfirm.AgentControl` copy (`ui/mirror/network/`, where `WHOLE_PHONE_VERB` lives)
- Modify: the DI wiring that builds `PermissionGate` (`di/`)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/PermissionGateTest.kt`

**Interfaces:**
- Consumes: `ChangeMode`, `isOn(AgentSwitch.AllApps)` (Task 1).
- Produces:

```kotlin
/** A window that shows one device to the user: where agent prompts and the agent chip live. */
interface DeviceWindow {
    val serial: String
    suspend fun askAgentChange(tool: String, action: String, app: String?): AgentAnswer
    suspend fun askAgentWholePhone(tool: String): AgentAnswer
    suspend fun noteAgentGranted(tool: String)
    /** [action]: a few words for the chip's "last action" ("started watching", "read requests"). */
    suspend fun noteAgentCall(tool: String, action: String)
}
interface DeviceWindows {
    fun window(serial: String): DeviceWindow?
    fun onClosed(listener: (serial: String) -> Unit)
}
```

  - `NetworkController : DeviceWindow`. `askAgentControl` is renamed `askAgentChange`, and `noteAgentCall` gains
    `action`.
  - `CaptureRegistry : DeviceWindows`. `window` = `controller`.
  - `PermissionGate(settings, windows: DeviceWindows, clock, answerTimeoutMs)`. The method `allowControl` is renamed
    `allowChange(tool, serial, action, app): Gate`. `allowAllAppsControl` and `allowAllApps` keep their names.
  - `Grant` holds `WeakReference<DeviceWindow>` only. It no longer checks `userStops`.
  - `PermissionGate.OFF` is removed. `ChangeMode.Allow` returns `Allowed` only when `windows.window(serial) != null`,
    else `noWindow(serial)`.
  - `AgentToolsImpl` callers are updated to the new names. The `action` words come from a
    `private val ACTION_WORDS: Map<String, String>` in `AgentToolsImpl`, one entry per tool name, with the tool name
    as fallback.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `a capture Stop keeps the grant`() {
    allowFirstPrompt(); assertEquals(Gate.Allowed, gate.allowChange("claude-code", SERIAL, "start watching", null))
    window.userStop()
    assertEquals(Gate.Allowed, gate.allowChange("claude-code", SERIAL, "tap", null)); assertEquals(1, window.asks)
}
@Test fun `Allow mode still needs the window`() {
    settings = settings.copy(changeMode = ChangeMode.Allow); windows.close(SERIAL)
    assertEquals(Gate.Refused(PermissionGate.noWindow(SERIAL)), gate.allowChange("claude-code", SERIAL, "tap", null))
}
@Test fun `the prompt says it covers every change`() {
    assertTrue(NetConfirm.AgentControl("Pixel 8", "Claude Code", "tap and type", null).body.endsWith(
        "Allow lets it make any change you've switched on in Settings › AI until this window closes."))
}
```

  Port the existing grant, deny, timeout, dismiss and take-back tests to a `FakeDeviceWindow`. Delete the tests for
  `OFF` and for Stop ending a grant.

- [ ] **Step 2: Run them and see them fail.** `--tests '*PermissionGateTest'`. Expected: compile failure.

- [ ] **Step 3: Implement.**
  - Move the gate's `NetworkController` uses onto `DeviceWindow` and `DeviceWindows`.
  - Keep `userStops` and `agentEpoch` in `NetworkController`: Stop still ends a call in flight, as today. Only
    `Grant.holds` stops reading `userStops`.
  - Add the prompt sentence to the `AgentControl` body.

- [ ] **Step 4: Run the tests and see them pass.** Then run `--tests '*Agent*' --tests '*Network*'`. Expected: PASS.

- [ ] **Step 5: Commit** `refactor(agent): the permission gate asks a DeviceWindow; grants cover every change`

### Task 4: The agent chip in the mirror title bar

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/agent/AgentChip.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/MirrorTopStrip.kt` (`TopStrip`,
  `stripRoom`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/follow/StripRoom.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/MirrorWindow.kt` (pass the strip state)
- Modify: `NetworkController` (expose `agentLast: Map<String, String>` as state, set in `noteAgentCall`)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/agent/AgentChipTest.kt`

**Interfaces:**
- Consumes: `NetworkController.agentRecent`, `agentsGranted`, `agentLast`, `takeBackAgent` (Task 3).
- Produces:

```kotlin
@Immutable data class AgentPresence(val tool: String, val label: String, val last: String?, val granted: Boolean)
@Immutable data class AgentStrip(val agents: List<AgentPresence>, val reduceMotion: Boolean, val onTakeBack: (tool: String) -> Unit)
@Composable internal fun AgentChip(strip: AgentStrip, compact: Boolean, modifier: Modifier = Modifier)
```

  - `TopStrip(…, agent: AgentStrip? = null, …)`. The chip sits before the zoom controls. `compact` = window width
    under 520 dp: the dot only, with tooltip and content description "<label> is using this phone".
  - `stripRoom` reserves the chip's width: 28 dp compact, else measured from the label.
  - Click opens a `Popup` anchored top-right. It has one block per agent: dot + "<label> can change this phone" when
    granted, else "<label> read this phone"; "Last: <last>"; a Take back button. Esc and an outside click close it.
  - Motion:
    - The chip enters and leaves with `expandHorizontally(layoutSpring())` + fade.
    - The last-action text uses `AnimatedContent` fade.
    - The popover scales from 0.85 with `layoutSpring()`, transform origin top-right.
    - Under reduce motion, fades only.

- [ ] **Step 1: Write the failing tests** (one scene per width, motion passed explicitly)

```kotlin
@Test fun `no agents, no chip`() { scene(1000, agents = emptyList()); assertNull(node("agent chip")) }
@Test fun `chip shows the name at 520 and up`() { listOf(520, 1000).forEach { scene(it, one()); assertTrue(textShown("Claude Code")) } }
@Test fun `chip is a dot at 344`() { scene(344, one()); assertFalse(textShown("Claude Code")); assertEquals("Claude Code is using this phone", chipDescription()) }
@Test fun `chip at 344 with follow and arrange`() { scene(344, one(), follow = followStrip(), arrange = arrangeStrip()); assertNoTextUnder40px() }
@Test fun `popover take back calls back with the tool`() { scene(1000, one()); click(chip); click("Take back"); assertEquals(listOf("claude-code"), takenBack) }
@Test fun `take back one of two agents keeps the chip`() { /* two agents; take back first; chip shows second; popover lists only it */ }
@Test fun `chip enters with motion`() { /* reduce=false: width strictly between 0 and settled mid-animation, then settled */ }
```

- [ ] **Step 2: Run them and see them fail.** `--tests '*AgentChipTest'`. Expected: compile failure.

- [ ] **Step 3: Implement** `AgentChip`, the `TopStrip` parameter and the `stripRoom` width, and build
  `AgentStrip` in `MirrorWindow` from the window's `NetworkController`. The window's `LocalReduceMotion` goes in
  `reduceMotion`.

- [ ] **Step 4: Run the tests and see them pass**, then run `--tests '*MirrorTopStrip*' --tests '*StripRoom*' --tests '*AgentUiTest'`. Expected: PASS.

- [ ] **Step 5: Run the screenshot tests** with `-Pscreenshots --tests '*Mirror*Screenshot*'`. Expected: wide renders
  unchanged when no agent is present.

- [ ] **Step 6: Commit** `feat(mirror): title bar chip while an AI agent uses the phone`

### Task 5: Settings › AI as tabs

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/AgentTabs.kt` (tab row, panes, Overview)
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/AgentToolGroups.kt` (group card,
  tool row, kind tag, mixed switch)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/AgentAccessSection.kt`
  (`AgentAccessDetails` hosts the tabs; `WhatAgentsCanDo` is removed; privacy and connection move into panes)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsRegistry.kt:83-100` (actions)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsScreen.kt` or the wiring
  that maps actions to `SettingsViewModel`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/settings/AgentAccessSettingsTest.kt`,
  `AgentSettingsNarrowTest.kt` (new), `ui/NarrowWidthsTest.kt`

**Interfaces:**
- Consumes: `AgentSwitch`, `AgentGroup`, `AgentTab`, `ChangeMode`, VM setters (Task 1). The prompt preview uses the
  `NetConfirm.AgentControl` copy (Task 3).
- Produces:
  - Actions: `onAgentSwitch: (AgentSwitch, Boolean) -> Unit`, `onAgentGroup: (AgentGroup, Boolean) -> Unit`,
    `onAgentChangeMode: (ChangeMode) -> Unit`. These replace `onAgentControl`, `onAgentAllApps` and
    `onAgentClearAndSave`.
  - `@Composable internal fun ToolGroupCard(group: AgentGroup, settings: AgentSettings, changeMode: ChangeMode, initiallyOpen: Boolean, onSwitch: (AgentSwitch, Boolean) -> Unit, onGroup: (AgentGroup, Boolean) -> Unit)`
  - The selected tab is kept in `rememberSaveable` and reset to Overview when the master switch turns on.

Layout (spec section 5, PR 1 subset; mockup https://claude.ai/artifact/1Jgk2FGgNjb49wgsZ2YU76):
- **Overview:**
  - Three tiles: "Tools on" `N of M`; "Server" status; "AI tools" connected count. "Tools on" opens Network,
    "Server" opens Connection.
  - The "When an agent wants to change something" card: an Ask me / Allow `AdaptiveSegmentedButtons`, and a
    "Preview the prompt" text button that shows the real prompt dialog read-only.
  - "AI tools" (today's `ConnectTools`), then "Recent activity".
- **Network:** a `ToolGroupCard(Capture, initiallyOpen = true)`, then "What agents see in captures": Hide secrets
  (with extra names folding under it) and the body limit.
- **Connection:** port, free-port fallback, access key, then "Other" with the AI skill row (moved from the top of
  the page).
- **Group card:** the count copy is "All N on" / "N of M on" / "All off". The group switch is a `Switch` drawn mixed
  (a 22×6 dp bar thumb, centered) when the group is partly on. Clicking it turns all on unless all are on.
- **Tag copy:** Reads → "Reads"; PrivateData → "Private data"; Changes → "Asks first" under Ask, "Changes the
  phone" under Allow (crossfade).
- **Tab row:** icons Home, Wifi, Cable (Material). Under a 520 dp pane only the selected tab shows its label. The
  indicator moves with `layoutSpring()`. The content uses `AnimatedContent` with a horizontal slide by direction,
  and `SizeTransform(layoutSpring())`. Under reduce motion: fade.

- [ ] **Step 1: Write the failing tests**

```kotlin
// AgentAccessSettingsTest
@Test fun `group switch shows mixed when some tools are off`() { /* withSwitch(Export,false) -> group switch state "mixed", count "4 of 5 on" */ }
@Test fun `group switch turns all on when mixed`() { /* click group switch -> onAgentGroup(Capture, true) */ }
@Test fun `changes tag follows the change mode`() { /* Ask -> "Asks first" shown; Allow -> "Changes the phone" */ }
@Test fun `tiles open their tab`() { /* click "Tools on" -> Network pane shown */ }
@Test fun `the AI skill row is on Connection`() { /* not on Overview; on Connection */ }
// AgentSettingsNarrowTest: for 360, 520, 700, 1000 (new scene each, motion passed)
@Test fun `every tab fits at every width`() { /* each tab: no text under 40 px, master switch inside the window */ }
@Test fun `only the selected tab has a label under 520`() { }
```

  Add `Settings - AI master switch at every window width` to `ui/NarrowWidthsTest.kt`. The primary action is the
  agent access switch: it must be shown and inside the window.

- [ ] **Step 2: Run them and see them fail.** `--tests '*AgentAccessSettingsTest' --tests '*AgentSettingsNarrowTest'`.

- [ ] **Step 3: Implement** `AgentTabs.kt` and `AgentToolGroups.kt`, rewire `AgentAccessDetails`, and update the
  bindings and the VM wiring. Rows use `AdaptiveRow`. A group's fold animates height with `layoutSpring()`,
  clamped at 0.

- [ ] **Step 4: Run the tests and see them pass**, then run `--tests '*Settings*' --tests '*NarrowWidthsTest'`.
  Expected: PASS.

- [ ] **Step 5: Screenshots.** Run `-Pscreenshots --tests '*Settings*Screenshot*'`. The AI page render changes, so
  regenerate only its baseline, and look at it against the mockup. Every other settings render must match.

- [ ] **Step 6: Commit** `feat(settings): Settings › AI as Overview, Network and Connection tabs with per-tool switches`

### Task 6: Whole-branch check and PR

- [ ] **Step 1:** Run the full `./gradlew … :composeApp:jvmTest`. Expected: PASS, with no unmarked test passing only
  on a retry.
- [ ] **Step 2:** Launch the app for a hand check:
  `./gradlew :composeApp:run -PdevLabel="Agent tools PR 1: AI tabs + chip"`. Look at Settings › AI at four widths,
  plus a mirror window with Claude Code connected and calling `start_capture`.
- [ ] **Step 3:** Open the PR against `main` with the spec link, the mockup links, and the hand checks left for the
  user. Merge on green CI (user rule).
