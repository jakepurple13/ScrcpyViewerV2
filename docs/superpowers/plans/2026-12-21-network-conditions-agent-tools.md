# Network conditions: agent tools (PR 3) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Agents set and clear a phone's network condition over MCP, under the Off / Ask / Allow switches, and their condition ends with their session.

**Architecture:** Two new Changes switches in a "Network conditions" group on Settings › AI › Network. Two tools in `AgentToolsImpl`'s control tools call `NetworkController.setCondition(c, SetBy.Agent(sessionId, tool))` through the existing `change()` gate. A session close hook resets the conditions that session still owns. `capture_status` and the request tools gain the condition and `added_ms`.

**Tech Stack:** Kotlin, kotlinx.serialization DTOs, the MCP Kotlin SDK server already in `:feature:agent`.

**Spec:** `docs/superpowers/specs/2026-12-21-network-conditions-design.md` (section "Agent tools (MCP)").

## Global Constraints

- Tools: `set_network_conditions(serial?, preset, latency_ms?, down_kbps?, up_kbps?, loss_percent?, scope?)`, preset one of `normal`, `slow_3g`, `fast_3g`, `lossy_wifi`, `offline`, `custom`; scope `captured_apps` (default) or `whole_phone`. Answers the previous condition. `clear_network_conditions(serial?)`.
- Needs a capture running in the phone's mirror window.
- Switches: "Set network conditions" (default Allow) and "Offline for the whole phone" (default Off), group "Network conditions" on the Network tab. `whole_phone` needs both.
- Ask prompt: "Let Claude Code throttle Pixel 8?" (prompt phrase `throttle`), with the condition in its text.
- A session's condition goes back to Normal when the session closes, only if it is still that session's. A user's condition is never cleared by an agent leaving.
- Server instructions and `list_devices` capabilities mention the tools.
- Existing installs: new switches follow `newToolLevel` (PR 1's rule), AllApps-style Off for whole phone.

## Review Focus

1. An agent sets Slow 3G, then the user picks Fast 3G, then the agent's session closes → Fast 3G stays (owner check).
2. Two sessions of the same tool on one phone: the first closing never clears the second's condition.
3. `whole_phone` while the phone is on Wi-Fi debugging → refused with the USB note, nothing switched.
4. Custom numbers out of range → clamped like the picker, and the answer shows the clamped values.
5. Off while the prompt waits → refused (PR 1's recheck covers `change()`; the test pins it for this tool).

---

### Task 1: Switches and the condition DTO

**Files:**
- Modify: `core/common/.../agent/AgentSwitches.kt` (group `Conditions("Network conditions", AgentTab.Network)`; switches `NetworkConditions("network_conditions", "Set network conditions", "Slow the phone's captured traffic down or cut it off", Changes, Conditions, true, "throttle")` and `WholePhoneOffline("whole_phone_offline", "Offline for the whole phone", "Turn off the phone's Wi-Fi and mobile data (USB only)", Changes, Conditions, false, "throttle")`; `defaultLevel` Off for `WholePhoneOffline`)
- Modify: `feature/agent/.../AgentDto.kt` (`ConditionDto(preset, latency_ms, down_kbps, up_kbps, loss_percent, scope, set_by)`; `CaptureStatusDto.conditions: ConditionDto`; request rows and `get_request` gain `added_ms: Long?`)
- Test: `ChangeLevelsTest` (new defaults), `ToolNamesTest`/`AgentAccessSettingsTest` (the new group renders)

- [ ] Step 1: failing tests: `WholePhoneOffline.defaultLevel == Off`, `NetworkConditions` level follows `newToolLevel`; `ConditionDto.of(ConditionState)` maps Slow 3G → `preset = "slow_3g"`, numbers, `scope = "captured_apps"`, `set_by = "user"` (agent: `"agent:<tool>"`).
- [ ] Step 2: run `:core:common:jvmTest :feature:agent:jvmTest` → FAIL. Step 3: implement. Step 4: PASS. Step 5: commit `feat(agent): switches and status for network conditions`.

### Task 2: set_network_conditions and clear_network_conditions

**Files:** `feature/agent/.../tools/ConditionTools.kt` (new, registered with the control tools), `AgentToolsImpl.kt` (register; activity verbs "set network conditions"/"cleared network conditions"; read-only list unchanged), `NetworkController` (`conditionOwner`: nothing new; uses `conditionState.setBy`)
**Test:** `feature/agent/src/jvmTest/.../ConditionToolsTest.kt`

- [ ] Step 1: failing tests:
  - `setSlow3gAnswersThePrevious`: Normal → set slow_3g → reply `previous.preset == "normal"`, `now.preset == "slow_3g"`, controller condition Slow 3G, `setBy == SetBy.Agent(session, tool)`.
  - `customClamps`: latency 9000, down 1 → reply 2000 ms, 50 kbps.
  - `needsCapture`: capture stopped → `Reply.Error` "Start capture first (start_capture)".
  - `offReturnsRefusal`: switch Off → refused naming "Set network conditions".
  - `wholePhoneNeedsBothSwitchesAndUsb`: whole_phone with WholePhoneOffline Off → refused naming it; on but `onUsb = false` → error with the USB note.
  - `askPromptsWithTheCondition`: level Ask → prompt action text "Slow 3G (400 ms · 400 kbps down · 400 kbps up)", phrase "throttle".
  - `clearGoesNormal`: clear → Normal, answers previous; clear at Normal is a no-op Ok.
- [ ] Step 2 FAIL → Step 3 implement (`change(AgentSwitch.NetworkConditions, action)`; for whole_phone check `isOn(WholePhoneOffline)` first and pass that switch to the gate) → Step 4 PASS → Step 5 commit `feat(agent): set and clear network conditions`.

### Task 3: End with the session; status, requests, instructions

**Files:** `ConditionTools.kt` (`reg.session.onClose { … }` resets every controller whose `conditionState.setBy == SetBy.Agent(thisSession, tool)`), `AgentCaptures.kt` (`captureStatus` conditions; request rows `added_ms`), `AgentServer.kt` INSTRUCTIONS, `SessionTools`/capabilities text, `feature/actions/.../ai-skill/SKILL.md`, README "What agents can do".
**Test:** `ConditionToolsTest` (session close), `AgentCapturesTest` (status + added_ms), `AiSkillTest` strings.

- [ ] Step 1: failing tests: `sessionCloseClearsOnlyItsOwn` (agent sets, close → Normal; agent sets then user picks Fast 3G, close → Fast 3G stays; a second session's condition survives the first's close); `statusShowsConditions`; `listRequestsCarriesAddedMs`.
- [ ] Step 2 FAIL → Step 3 implement → Step 4 PASS → Step 5 commit `feat(agent): an agent's condition ends with its session`.

### Task 4: Full check and PR

- [ ] `./gradlew jvmTest` → PASS; push `feat/conditions-agent`, PR into `feat/network-conditions`, merge on green CI.
