# Unused Android versions and agent tools Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Show and delete Android versions no emulator uses, and let an AI agent list, create, start, stop and delete emulators.

**Architecture:** What the Devices screen's view model decides about creating, starting and deleting moves to `EmulatorControl`, an app-wide class. The view model and the MCP tools both call it. Agent questions about emulators have no phone, so `PermissionGate` gets a second path that asks through `AppQuestions`, shown by the main window and by a system notification.

**Tech Stack:** Kotlin, Compose for Desktop, Koin, the MCP Kotlin SDK.

**Spec:** `docs/superpowers/specs/2026-12-25-emulator-create-delete-design.md`, sections "Unused Android versions" and "AI agents". Mockup (option B): https://claude.ai/artifact/XZc47LTdCpK3b2brZfmvZt

Build this after part 3 is merged into `feat/emulator-create`: part 3 changes the view model, the queue and the installer. Names below are from part 2; where part 3 renamed one, use the new name.

## Global Constraints

- The rules in `CLAUDE.md`: every width from 360 dp, `layoutSpring()`, `LocalReduceMotion`, `motion` passed explicitly in tests.
- Nothing is deleted that the current checks in `AvdDelete.kt` would refuse. No check gets weaker.
- No test reaches the network, the real SDK or the real AVD home.
- An agent never accepts a license, installs the SDK, installs or updates the emulator, wipes data, or deletes an Android version.
- Text an agent sends (an emulator's name) is shown as plain text, on one line, at most 60 characters.
- Copy is quoted from the spec and the mockup. Use it word for word.

## Review Focus

1. An AVD is made in Android Studio between the notice and the delete: its version is kept and the snackbar says so.
2. The user turns a switch off, or access off, while a question is open: Allow then does nothing.
3. Two agents, or one agent twice, ask at once: one question shows at a time, and each answer goes to its own call.
4. The same emulator is started or deleted by the user while the agent's question is open: the action checks again after Allow.
5. The app is in the tray with its window hidden: the question arrives as a notification, and a delete can't be allowed there.

---

### Task 1: Find and delete unused versions

**Files:** modify `emulator/AvdDelete.kt`, `emulator/EmulatorLauncher.kt`, `ui/devices/emulators/EmulatorsViewModel.kt` in `:feature:devices`; tests beside the existing ones.

**Interfaces, produces:**
- `internal fun imageUsers(image: SystemImage, avdHome: Path): List<String>?`: the names of the AVDs on it, Gradle managed devices included; null when any AVD can't be read. Shares its reading with `imageUse`.
- `EmulatorLauncher.launchDeleteImages(images: List<SystemImage>, sdkRoot: Path, avdHome: Path): Deferred<List<SystemImage>>`: the ones deleted. One notice covers them all.
- `data class InstalledVersion(val image: SystemImage, val users: List<String>, val size: Long?)`; `EmulatorsUiState.versions: List<InstalledVersion>` (newest first) and `unused: List<InstalledVersion>`, empty when any AVD is unreadable or a size of an unused one isn't measured.
- `EmulatorEvent.DeleteVersions(sysdirs: Set<String>)`.

- [ ] Write failing tests: `noNoticeWhenAnAvdCannotBeRead`, `aGradleManagedDeviceCountsAsAUser`, `aPendingEmulatorKeepsItsVersion`, `aVersionUsedSinceTheReviewIsKept`, `aFolderBehindALinkIsNeverUnused`.
- [ ] Implement. The launcher checks `imageUsers` again under the lock `delete` uses, right before each deletion.
- [ ] Notices: `Deleted Android 14. Freed 3.1 GB`, `Deleted 2 versions. Freed 6.8 GB`, and for a kept one `Kept Android 14: an emulator uses it now.`
- [ ] Run `./gradlew :feature:devices:jvmTest`, then commit `feat(emulators): find Android versions no emulator uses`.

### Task 2: The notice and the Android versions dialog

**Files:** create `ui/devices/emulators/UnusedVersionsNotice.kt` and `AndroidVersionsDialog.kt`; modify `EmulatorSection.kt`; scene tests for both, and an entry in `composeApp`'s `ui/NarrowWidthsTest.kt`.

**Interfaces, consumes:** Task 1's state and event.

- [ ] Write failing scene tests at 360, 520, 700 and 1000 dp: the notice's two wordings; it grows in and shrinks away; Review opens the dialog; a used version has no bin; Keep puts the row back; Delete sends one `sysdir`; `Delete 2 unused, 6.8 GB` sends both; with nothing unused the button says `Delete unused` and is disabled; focus starts on Close; Esc closes.
- [ ] Implement with the dialog frame the New emulator dialog uses. A deleted row shrinks away once the state drops it, not before.
- [ ] Run the module's tests and `NarrowWidthsTest`, then commit `feat(emulators): offer to delete unused Android versions`.

### Task 3: One place for what can be done with emulators

**Files:** create `emulator/EmulatorControl.kt`; modify `EmulatorsViewModel.kt` and `composeApp`'s `di/AppModule.kt`; create `EmulatorControlTest.kt`.

**Interfaces, produces** (public, a Koin singleton, callable from any thread):
- `suspend fun emulators(): EmulatorList` and `suspend fun versions(kind: DeviceKind?): VersionList`: read fresh, off the main thread. `versions` also loads Google's lists; when that fails it gives the installed ones and says so.
- `suspend fun plan(request: CreateRequest): CreatePlan`: `Ready(new: NewAvd, downloadBytes: Long, downloadName: String?)` or `Refused(reason: String)`. It changes nothing.
- `suspend fun create(plan: CreatePlan.Ready): Outcome`, `start(avdId: String, quiet: Boolean)`, `stop(avdId: String)`, `delete(avdId: String)`; `Outcome` is `Done` or `Refused(reason)`.
- `CreateRequest(kind, device, api, playStore, name, storageGb, memoryGb)`: only `kind` is required; the rest default as the dialog does, the name included.
- `quiet`: starts with neither the emulator's window nor a mirror window, without changing the saved `EmulatorPrefs`.

- [ ] Move `refusal`, the start and the delete out of the view model. Its own tests must pass with no change to what they assert.
- [ ] Write failing tests: `createChecksAgainAfterThePlan` (space, name and SDK folder changed meanwhile), `anUnacceptedLicenseIsRefused`, `aMissingOrOldEmulatorIsRefused`, `quietStartKeepsTheSavedChoices`, `deleteOfARunningOneIsRefused`, `worksWithNoViewModel`.
- [ ] Refusals: a license, `Google's license for <version> isn't accepted yet. The user has to create an emulator with it in Scrcpy Vwr once.`; the SDK or emulator missing or too old, `The user has to create an emulator in Scrcpy Vwr once, so that it can install the Android Emulator.`
- [ ] Run the module's tests and `FullGraphTest`, then commit `refactor(emulators): one app-wide place to create, start and delete`.

### Task 4: Switches and the permission path without a phone

**Files:** modify `agent/AgentSwitches.kt` (`:core:common`), `agent/PermissionGate.kt`; create `agent/AppQuestions.kt` (`:feature:agent`); modify `AgentToolGroups.kt` (`composeApp`); extend `PermissionGateTest` and the settings tests.

**Interfaces, produces:**
- `AgentGroup.Emulators("Emulators", AgentTab.Phone)`, with the tablet-and-phone icon `Icons.Outlined.Devices`.
- Switches, with the mockup's titles and descriptions: `EmulatorsList("emulators_list")` Reads, on; `EmulatorsRun("emulators_run")` Allow; `EmulatorsCreate("emulators_create")` Ask; `EmulatorsDelete("emulators_delete")` Off. On an install whose `newToolLevel` is Off, Create is Off too, as `SendBroadcasts` is.
- `data class AppQuestion(val id: Long, val tool: String, val title: String, val text: String, val allow: String, val destructive: Boolean)`.
- `class AppQuestions { val current: StateFlow<AppQuestion?>; suspend fun ask(question): AgentAnswer; fun answer(id: Long, answer: AgentAnswer) }`: one at a time, the rest wait their turn. An answer to an old id does nothing. A canceled call takes its question away.
- `suspend fun PermissionGate.allowAppChange(tool: String, switch: AgentSwitch, question: AppQuestion, remember: Boolean, always: Boolean): Gate`. `remember`: Allow holds for this tool and switch until it leaves. `always`: asks also at Allow.

- [ ] Write failing tests: the four defaults and `newToolLevel` Off; 60 seconds without an answer refuses; Don't allow refuses that tool and switch for a minute; Esc refuses once; a grant ends with `toolLeft` and `accessOff`; an Allow after either grants nothing; Delete asks at Allow; two tools asking at once get their own answers. The 60 seconds start when the question shows, not while it waits its turn.
- [ ] Implement. Existing phone questions keep their behavior and their tests.
- [ ] Run `:core:common`, `:feature:agent` and the settings tests, then commit `feat(agents): permissions for emulators`.

### Task 5: The question in the main window

**Files:** create `ui/agents/AppQuestionDialog.kt` and `agent/AppQuestionNotices.kt` (`:feature:agent`); modify `App.kt` and `di/AppModule.kt` (`composeApp`); scene and unit tests.

**Interfaces, consumes:** `AppQuestions`; `Notifier`; `MainWindowRequests.show(TopLevelRoute.Devices)`.

- [ ] Write failing tests: title, text and buttons for all three questions at 360, 520, 700 and 1000 dp; focus starts on Don't allow; Esc and the scrim dismiss; the next question replaces an answered one with a fade; a 60 character name without spaces wraps inside the dialog.
- [ ] Write failing tests for the notice: shown only when the main window isn't in front; its body opens Devices with the question; Create and Start have Don't allow and Allow; Delete has no buttons; it goes away once answered anywhere.
- [ ] Copy: `Let <tool> create an emulator?` / `<name>` and `Downloads 1.8 GB from Google: Android 15.` or `Nothing to download.`; `Let <tool> start <name>?` (or `stop`) / `It can start and stop your emulators until it disconnects.`; `Let <tool> delete <name>?` / `This deletes the emulator with its apps, accounts and files. It can’t be undone. You are asked every time.`
- [ ] Implement, run both modules' tests, then commit `feat(agents): ask about emulators in the main window`.

### Task 6: The tools

**Files:** create `agent/tools/EmulatorTools.kt` and `EmulatorToolsTest.kt` (`:feature:agent`); modify `PhoneDeps.kt` (`emulators: EmulatorControl? = null`), `AgentToolsImpl.kt` (registration, `TOOL_NAMES`, `ACTION_WORDS`), `AgentServer.kt` (instructions), `AppModule.kt`, and the contract tests `ToolNamesTest` and `PhoneSerialTest`.

**Interfaces, produces:**
- `list_emulators()`: id, name, kind, Android version, API, state (`stopped`, `starting`, `running`, `stopping`, `waiting`, `downloading`, `unpacking`, `creating`, `failed`), serial when running, percent when downloading, reason when failed.
- `list_android_versions(kind?)`: API, name, Play Store or not, `installed`, download bytes, `licenseNeeded`.
- `create_emulator(kind, device?, api?, play_store?, name?, storage_gb?, memory_gb?)`, `start_emulator(emulator)`, `stop_emulator(emulator)`, `delete_emulator(emulator)`. `emulator` is an id or a name; a name two share is refused with their ids.

- [ ] Write failing tests: each switch off names the switch; a bad `kind`, `device`, `api` or size is refused before any question and lists what there is; a refused plan shows no question; the plan is checked again after Allow; a switch turned off during the question refuses; create answers with the state and the download size without waiting; delete passes through `EmulatorControl.delete` and never deletes a version; a name with line breaks is shown on one line.
- [ ] Implement in the style of `MacroTools.kt`. These tools take no `serial`.
- [ ] Run `:feature:agent:jvmTest` and `FullGraphTest`, then commit `feat(agents): tools to create and run emulators`.

### Task 7: Docs, skill, demo and a check for real

- [ ] `SKILL.md` (`feature/actions/src/jvmMain/resources/ai-skill/`) with `AiSkillTest`, the README's AI agents and emulator parts, and `site/demo.html` (the notice, the dialog and the new settings group).
- [ ] Run every module's tests, with the app closed.
- [ ] By hand, in a copy of an SDK and AVD home made for this: with a real MCP client, list, create with a small download, follow it, start, `start_session`, stop, delete; the questions at Ask, a notification with the app hidden, and a disconnect in the middle of a download.
- [ ] Commit `docs: unused Android versions and emulator tools for agents`.
