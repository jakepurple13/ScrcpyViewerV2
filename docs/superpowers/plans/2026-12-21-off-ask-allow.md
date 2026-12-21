# Off / Ask / Allow for agent tools — Implementation Plan (PR 1 of 3)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every agent tool that changes the phone gets its own Off / Ask / Allow, replacing on/off plus the global Ask me / Allow.

**Architecture:** `AgentSettings` stores a level per `SwitchKind.Changes` switch (`changeLevels`) plus the install's `newToolLevel`; old files migrate once in `normalized()`. `PermissionGate` decides per switch instead of from the global mode, and a prompt answer "Always allow" sets that tool to Allow. Settings › AI shows a three-way segmented control per change tool and turns the global card into All ask / All allow with Undo.

**Tech Stack:** Kotlin, kotlinx.serialization, Compose Desktop (Material 3), Koin, kotlin.test.

**Spec:** `docs/superpowers/specs/2026-12-21-network-conditions-design.md` (section "Off / Ask / Allow for agent tools", decision table). Mockup: https://claude.ai/artifact/GNNfRBQKaieTomJZ8JpaMM

**Branch:** `feat/off-ask-allow` from `feat/network-conditions`; PR into `feat/network-conditions`, merged on green CI.

## Global Constraints

- New installs: every change tool Allow, except `app_control` → Ask, `all_apps` → Off.
- Existing installs keep their settings: a change switch that was on takes the file's old `changeMode` (Ask when absent); off becomes Off.
- A change switch with no stored level whose default is Allow starts at `newToolLevel`; defaults of Ask or Off are used as is.
- `newToolLevel` is Allow on new installs, the old `changeMode` on migrated ones. All ask / All allow never change it.
- "Existing install" means the agent settings were touched: `enabled || key != null || switches.isNotEmpty() || changeMode != null`.
- `changeMode` becomes a legacy, read-only field: `@EncodeDefault(NEVER)`, null after `normalized()`, never written (same pattern as `control`).
- Ask behaves as today: one prompt the first time each tool acts on a phone; quick actions that confirm, or that an agent made, still ask every time.
- All ask / All allow skip tools that are Off.
- UI copy: "Off", "Ask", "Allow"; group count "3 allowed · 1 asks · 1 off" (parts with 0 left out; reads and private data count as "on"/"off"); Overview card title "Set every change tool at once", buttons "All ask" and "All allow", snackbar "N tools set to Ask|Allow" with "Undo"; prompt button "Always allow".
- Motion per repo CLAUDE.md: `layoutSpring()` for size/position, read `LocalReduceMotion`, scene tests at 360, 520, 700, 1000 dp.
- "Always allow" is only in the mirror window prompt. Background-session notifications and the Agents screen's question row (`ui/agents/AgentsScreen.kt:442`, answered as a Boolean through `BackgroundSessions.answer`) keep Allow and Don't allow. (Designer's call: keeps PR 1 small; revisit with feature 1 or 2.)

## Review Focus

1. An old settings file with `"changeMode":"Allow"` and `"switches":{"all_apps":true}` → all_apps is Allow, every other change tool Allow, `newToolLevel` Allow. (Task 1 test.)
2. A file from someone who never touched AI settings (`{"agent":{}}`) → treated as a new install (Allow defaults, app_control Ask). (Task 1 test.)
3. The user flips a tool to Off while its Ask prompt is open, then presses Allow → refused (today's re-check after the gate must use the level). (Task 2 test.)
4. "Always allow" on a whole-phone prompt or an every-time prompt → not offered there. (Task 3 test.)
5. All allow, then Undo, restores the exact previous map, including tools that were Off. (Task 4 test.)

---

### Task 1: Levels in the settings model

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentSwitches.kt`
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentSettings.kt`
- Test: `feature/agent/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/AgentSettingsPersistenceTest.kt` (extend), `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/ChangeLevelsTest.kt` (new)

**Interfaces:**
- Produces:
  - `enum class ChangeLevel { Off, Ask, Allow }` (AgentSwitches.kt). `ChangeMode` stays only as the legacy field's type.
  - `AgentSwitch.defaultLevel: ChangeLevel?` (null for non-Changes switches): `AllApps` → Off, `AppControl` → Ask, other Changes → Allow.
  - `AgentSettings.changeLevels: Map<String, ChangeLevel> = emptyMap()`, `newToolLevel: ChangeLevel = ChangeLevel.Allow`, `changeMode: ChangeMode? = null` (legacy).
  - `fun AgentSettings.level(s: AgentSwitch): ChangeLevel` — requires `s.kind == Changes`; stored, else `defaultLevel` with Allow mapped to `newToolLevel`.
  - `fun AgentSettings.isOn(s: AgentSwitch): Boolean` — Changes: `level(s) != Off`; others unchanged.
  - `fun AgentSettings.withLevel(s: AgentSwitch, l: ChangeLevel): AgentSettings`
  - `fun AgentSettings.withSwitch(s, on)` — for a Changes switch: on → `newToolLevel` if currently Off (keeps Ask/Allow otherwise), off → Off.
  - `fun AgentSettings.withGroup(g, on)` — reads/private as today; change switches as `withSwitch`.
  - `fun AgentSettings.withAllChanges(l: ChangeLevel): AgentSettings` — sets every Changes switch that isn't Off to `l`.
  - `fun AgentSettings.allLevels(l: ChangeLevel): AgentSettings` — test helper semantics but public: every Changes switch to `l` (Off included). Used by tests in place of `changeMode = …`.

- [ ] **Step 1: Write failing tests** in `ChangeLevelsTest`:
  - `newInstallDefaults`: `AgentSettings().normalized()` → `level(AppControl) == Ask`, `level(AllApps) == Off`, `level(Input) == Allow`, `newToolLevel == Allow`.
  - `untouchedOldFileIsNewInstall`: `AgentSettings(changeMode = null).normalized()` same as above.
  - `migratesAskMode`: `AgentSettings(enabled = true, changeMode = ChangeMode.Ask, switches = mapOf("input" to false)).normalized()` → `level(Input) == Off`, `level(DeviceSettings) == Ask`, `level(AllApps) == Off`, `newToolLevel == Ask`, `changeMode == null`, `changeLevels` has every Changes id.
  - `migratesAllowMode`: `changeMode = Allow, switches = mapOf("all_apps" to true)` → `level(AllApps) == Allow`, `level(AppControl) == Allow`, `newToolLevel == Allow`.
  - `missingLevelFollowsNewToolLevel`: `AgentSettings(changeLevels = mapOf(), newToolLevel = Ask).level(Input) == Ask`, `.level(AllApps) == Off`.
  - `withAllChangesSkipsOff`: from levels Input=Off, LogcatClear=Ask → `withAllChanges(Allow)` gives Input Off, LogcatClear Allow; `newToolLevel` unchanged.
  - `withSwitchOnRestoresNewToolLevel`: `newToolLevel = Ask`, Input Off → `withSwitch(Input, true).level(Input) == Ask`.
- [ ] **Step 2:** In `AgentSettingsPersistenceTest`, add `writesNoChangeMode`: save after loading `{"agent":{"enabled":true,"changeMode":"Allow","key":"sv_k"}}`; the written JSON contains `"changeLevels"` and no `"changeMode"`.
- [ ] **Step 3: Run** `./gradlew :core:common:jvmTest --tests '*ChangeLevelsTest*'` — Expected: FAIL (unresolved `ChangeLevel`).
- [ ] **Step 4: Implement** the Interfaces above. Migration lives in `normalized()` after `migrateLegacy()` (whose `AgentControl.Off/Allow` branch now writes `changeMode` as before, so old-old files chain through). Migrated when "existing install" (Global Constraints) and `changeLevels` empty; otherwise only drop `changeMode`. Update `toString()` to print `changeLevels`, `newToolLevel` and no `changeMode`.
- [ ] **Step 5: Run** `./gradlew :core:common:jvmTest :feature:agent:jvmTest --tests '*AgentSettingsPersistenceTest*'` — Expected: new tests PASS; existing persistence tests asserting `a.changeMode` updated to assert levels (`changeMode == Allow` → `newToolLevel == Allow`).
- [ ] **Step 6: Commit** `feat(agent): per-tool Off/Ask/Allow levels in agent settings`

### Task 2: The gate decides per tool

**Files:**
- Modify: `feature/agent/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/PermissionGate.kt`
- Modify: `feature/agent/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentToolsImpl.kt:276-330, 630-705`
- Modify (mechanical): every test in `feature/agent/src/jvmTest` that passes `changeMode = ChangeMode.X` → `.allLevels(ChangeLevel.X)`; `settings.copy(changeMode = X)` → `settings.allLevels(ChangeLevel.X)`; `withSwitch(Changes, true)` after it stays.
- Test: `PermissionGateTest.kt`, `AgentToolsTest.kt` (extend)

**Interfaces:**
- Consumes: `level`, `isOn`, `allLevels` (Task 1).
- Produces:
  - `PermissionGate.allowChange(tool, serial, action, app, switch: AgentSwitch = AgentSwitch.CaptureControl)` — `phrase` now comes from `switch.promptPhrase`; Allow when `settings().level(switch) == Allow`.
  - `askEveryTime(tool, serial, action, switch: AgentSwitch)` — unchanged behaviour.
  - `allowAllAppsControl(tool, serial)` — passes at once only when both `CaptureControl` and `AllApps` are Allow; control Allow + AllApps Ask → `askWholePhone`; otherwise today's single combined prompt.
  - `allowAllApps(tool, serial)` — Allow when `level(AllApps) == Allow`.
  - `deniedChange(tool, serial, switch: AgentSwitch)` — null when that switch is Allow.
  - `AgentToolsImpl.interrupted(serial, switch: AgentSwitch)` — takes-back check when `level(switch) == Ask`.

- [ ] **Step 1: Write failing tests** in `PermissionGateTest`:
  - `allowLevelSkipsPrompt`: levels Input=Allow, LogcatClear=Ask; `allowChange(..., switch = Input)` → Allowed with 0 prompts; `switch = LogcatClear` → 1 prompt.
  - `allAppsControlNeedsBoth`: CaptureControl=Allow, AllApps=Ask → `allowAllAppsControl` shows the "Watch every app?" prompt once.
  - `deniedChangeIgnoredUnderAllow`: deny once under Ask, set that switch to Allow → `deniedChange` returns null.
- [ ] **Step 2: Write failing test** in `AgentToolsTest`: `offDuringPromptRefuses` — Input=Ask; while the prompt waits set Input=Off, answer Allowed → reply is `switchOff(Input)` refusal.
- [ ] **Step 3: Run** `./gradlew :feature:agent:jvmTest --tests '*PermissionGateTest*' --tests '*AgentToolsTest*'` — Expected: compile FAIL on the new parameters.
- [ ] **Step 4: Implement** the Interfaces; `change()` passes its `switch`; `gated()` in capture control passes `AgentSwitch.CaptureControl`; the post-prompt re-checks use `isOn` (already level-aware). Remove every read of `settings().changeMode`.
- [ ] **Step 5:** Apply the mechanical test replacement across `feature/agent/src/jvmTest` (also `ControlNoticesTest`'s `changeMode = mode()` → `allLevels(mode().toLevel())`; add `fun ChangeMode.toLevel()` in the test file only).
- [ ] **Step 6: Run** `./gradlew :feature:agent:jvmTest` — Expected: PASS.
- [ ] **Step 7: Commit** `feat(agent): permission gate follows each tool's level`

### Task 3: "Always allow" in the prompt

**Files:**
- Modify: `core/agent-api/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/network/AgentAnswer.kt`
- Modify: `feature/network/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/network/NetworkControllerTypes.kt:122-150`, `NetworkController.kt:625-670`, `NetworkTab.kt:178-215`
- Modify: `feature/agent/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/PermissionGate.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/di/AppModule.kt:535`
- Test: `PermissionGateTest.kt`, `feature/network/src/jvmTest/.../NetworkControllerTest.kt` (or the existing agent-prompt test there)

**Interfaces:**
- Consumes: `withLevel` (Task 1), `allowChange(…, switch)` (Task 2).
- Produces:
  - `AgentAnswer.AlwaysAllowed` — treated as Allowed, plus the level change.
  - `PermissionGate(settings, windows, …, alwaysAllow: (AgentSwitch) -> Unit = {})`; on `AlwaysAllowed` from `askControl` (not `everyTime`, not whole-phone) it grants as Allowed and calls `alwaysAllow(switch)`.
  - `NetConfirm.AgentControl.alwaysAllow: Boolean` = `!everyTime && !wholePhone`; `NetworkController.alwaysAllowAgentControl(c)`.
  - AppModule binds `alwaysAllow = { s -> settings.update { it.copy(agent = it.agent.withLevel(s, ChangeLevel.Allow)) } }`.

- [ ] **Step 1: Write failing tests:** `PermissionGateTest.alwaysAllowSetsLevel` — fake window answers `AlwaysAllowed` for `switch = Input` → Gate.Allowed and `alwaysAllow` called with `Input`; same answer on `askEveryTime` → Allowed, `alwaysAllow` not called. Network test `alwaysAllowNotOfferedForWholePhone` — an `AgentControl(verb = WHOLE_PHONE_VERB)` has `alwaysAllow == false`, `everyTime = true` too.
- [ ] **Step 2: Run** `./gradlew :feature:agent:jvmTest --tests '*PermissionGateTest*' :feature:network:jvmTest` — Expected: FAIL.
- [ ] **Step 3: Implement.** Dialog: a `TextButton("Always allow")` between Don't allow and Allow when `c is NetConfirm.AgentControl && c.alwaysAllow`. Fakes implementing `DeviceWindow` need no change.
- [ ] **Step 4: Run** the same command — Expected: PASS.
- [ ] **Step 5: Commit** `feat(agent): Always allow in the agent prompt`

### Task 4: Settings › AI rows and the Overview card

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/AgentToolGroups.kt` (`groupCountText`, `kindTag`, `ToolRow`, `ToolGroupCard`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/AgentTabs.kt:295-395` (`OverviewTile("Tools on")`, `ChangeModeCard`)
- Modify: `SettingsRegistry.kt:106-109`, `SettingsScreen.kt:134-137`, `SettingsViewModel.kt:387-391`
- Test: `composeApp/src/jvmTest/.../ui/settings/AgentAccessSettingsTest.kt`, `AgentSettingsNarrowTest.kt` (extend); `ui/NarrowWidthsTest.kt` unchanged

**Interfaces:**
- Consumes: Task 1 helpers.
- Produces:
  - Actions: `onAgentLevel: (AgentSwitch, ChangeLevel) -> Unit` (replaces `onAgentSwitch` for change switches; reads/private keep `onAgentSwitch`), `onAgentAllChanges: (ChangeLevel) -> Unit`, `onAgentUndoLevels: (AgentSettings) -> Unit` (restores `changeLevels` from the snapshot). `onAgentChangeMode` removed.
  - `SettingsViewModel.setAgentLevel`, `setAllAgentChanges(l)` (posts snackbar message with Undo; keeps the pre-change `changeLevels` for Undo), `undoAgentLevels()`.
  - `fun groupCountText(levels: List<ChangeLevel>, readsOn: Int, readsOff: Int): String` — e.g. `"3 allowed · 1 asks · 2 on · 1 off"`; all-off group "All off".
  - `fun kindTag(kind: SwitchKind): String` — "Reads", "Private data", "Changes".

- [ ] **Step 1: Write failing tests** in `AgentAccessSettingsTest`:
  - `changeRowShowsThreeWay`: Network tab, "Start, stop and pick apps" row shows "Off", "Ask", "Allow"; clicking "Ask" calls `onAgentLevel(CaptureControl, Ask)`.
  - `groupCountMixesLevels`: `groupCountText(listOf(Allow, Allow, Off), 2, 0) == "2 allowed · 2 on · 1 off"`; `groupCountText(listOf(Off), 0, 2) == "All off"`.
  - `allAllowWithUndo`: Overview, click "All allow" → `onAgentAllChanges(Allow)`; view model test: after `setAllAgentChanges(Allow)` then `undoAgentLevels()` the levels equal the snapshot exactly (Off tools included).
  - `toolsOnCountsNotOff`: "Tools on" tile counts reads that are on plus change tools not Off (update the existing "21 of 22" expectation to the new defaults).
- [ ] **Step 2:** `AgentSettingsNarrowTest`: at 360 dp the change row's control is the menu form and stays inside the window; at 520 icons; at 700 and 1000 full labels. Pass `LocalReduceMotion` explicitly.
- [ ] **Step 3: Run** `./gradlew :composeApp:jvmTest --tests '*AgentAccessSettingsTest*' --tests '*AgentSettingsNarrowTest*'` — Expected: FAIL.
- [ ] **Step 4: Implement.** `ToolRow` for `SwitchKind.Changes`: `AdaptiveSegmentedButtons` with `SegmentOption(ChangeLevel.Off, "Off", Icons.Outlined.Block)`, `(Ask, "Ask", Icons.Outlined.HelpOutline)`, `(Allow, "Allow", Icons.Outlined.Check)`, `size` from the `AdaptiveRow` control slot; the row's text dims (existing `dim`) when Off. Group header's `MixedSwitch`: On when every switch is on/not Off, Off when all off/Off, mixed otherwise; clicking uses `withGroup`. The count text crossfades as today. `ChangeModeCard` becomes "Set every change tool at once" with the subtitle "Each tool keeps its own setting afterwards. Tools that are Off stay off.", Preview the prompt kept, and two buttons "All ask" (outlined) and "All allow" (tonal). Remove the old tag width/alpha animation tied to `ChangeMode`.
- [ ] **Step 5: Run** the same command plus `./gradlew :composeApp:jvmTest --tests '*NarrowWidthsTest*'` — Expected: PASS.
- [ ] **Step 6:** Screenshot check: `./gradlew :composeApp:jvmTest -Pscreenshots --tests '*AgentAccessScreenshotTest*'`; update the goldens for Settings › AI (the change rows changed on purpose) and confirm other wide screens match.
- [ ] **Step 7: Commit** `feat(settings): Off/Ask/Allow rows and set-all card in Settings › AI`

### Task 5: Server text and full check

**Files:**
- Modify: `feature/agent/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentServer.kt:~600` (server instructions: "Every tool but list_devices and ping has a switch …" paragraph), `AgentToolsImpl.switchOff` copy, `README.md` AI agents section
- Test: `AgentServerTest.kt` (extend)

- [ ] **Step 1: Write failing test** `instructionsNameLevels`: server instructions contain "Off, Ask or Allow" and no longer contain "Ask me".
- [ ] **Step 2: Implement.** Instructions: each change tool is Off, Ask or Allow in Settings › AI; Ask prompts the user the first time; Allow needs no prompt. `switchOff` copy: `"\"${s.title}\" is Off in Scrcpy Vwr Settings › AI › ${s.group.tab.title}. Ask the user to set it to Ask or Allow."` for Changes switches (reads keep "turn it on"). README: describe the three choices and the defaults.
- [ ] **Step 3: Run** `./gradlew jvmTest` — Expected: PASS (all modules).
- [ ] **Step 4: Commit** `docs(agent): describe Off/Ask/Allow to agents and in the README`
- [ ] **Step 5:** Push `feat/off-ask-allow`, open the PR into `feat/network-conditions`, merge when CI is green.
