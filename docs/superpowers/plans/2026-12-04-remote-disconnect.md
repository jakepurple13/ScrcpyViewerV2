# Remote Disconnect and Companion Download Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A disconnect someone chose (on the phone or the desktop) fully disconnects a remote device and parks it in a "Not connected" section until Connect. Settings › Tools can save the companion APKs to share.

**Architecture:** The park state lives on `RemoteDeviceRecord` (persisted). `RemoteBridge` doesn't dial parked records, and it parks a record when the device sends EndSession. `RemoteConnector` drops adb for parked records. `RemoteAccess` adds disconnect, connect (dial once) and forget, closes mirror windows and reports what happened. The Devices screen moves remote-only parked or off devices into a collapsed section. A new `CompanionApkSaver` and a two-card Tools entry handle the download.

**Tech Stack:** Kotlin, Compose Desktop (Material 3), kotlinx.serialization, coroutines, Koin, JUnit with `ImageComposeScene`.

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md` §5.11 (and §5.1 for the bridge). Mockups: https://claude.ai/artifact/XuQwBGFsCTggLxX9jvhbD9, https://claude.ai/artifact/C9kfTC6yS2usmL2g347xt5.

Paths: `M/` = `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/`, `T/` = `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/`.

## Global Constraints

- Branch `remote/disconnect` from `feat/remote-access`; the PR targets `feat/remote-access`.
- Repo `CLAUDE.md` UI rules: works from 360 dp to full screen. Size and position changes use `layoutSpring()`. Read reduce motion from `LocalReduceMotion.current`. Clamp animated sizes with `coerceAtLeast(0)`. Narrow scene tests at 360, 520, 700 and 1000 dp. Wide layouts unchanged.
- Every state change animates: section expand and collapse, a row leaving or entering, button → progress → result.
- Gradle one run at a time: `./gradlew <task> -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`.
- Every `runBlocking` test declares `: Unit`. Tests pass `motion` or `LocalReduceMotion` explicitly.
- Copy, verbatim from spec §5.11:
  - Reasons: "Turned off on the phone", "Session ended on the phone", "Disconnected", "Remote access off".
  - Connect failure: "Couldn't connect. Check that remote access is on on the phone, then Connect."
  - Snackbars: "<name> turned remote access off. Disconnected.", "<name> ended the session.", "Disconnected from <name>. It won't reconnect until you press Connect."
  - Section header: "Not connected (n)".
  - Cards: "Phone & tablet" (Android 10+), "Wear OS watch" (Wear OS 3+). File names `scrcpy-vwr-companion-<version>.apk` and `scrcpy-vwr-companion-wear-<version>.apk` in `~/Downloads/Scrcpy Vwr/Companion/`. A missing APK shows "Not included in this build".
- No change to the companion apps (`companion*` modules) and no change to the remote protocol.

## Review Focus

1. **The phone turns remote access back on while parked.** The desktop must not dial until Connect. Task 2 test `parkedRecordIsNeverDialed`.
2. **A device on USB and also parked over remote.** It keeps its normal row and is not in "Not connected". Task 4 test `deviceOnUsbStaysInListWhenRemoteParked`.
3. **An existing `remote-devices.json` without the new field** loads, and every device is unparked. Task 1 test `oldFileWithoutParkedLoads`.
4. **Connect while the phone is off.** It dials once, parks again with `failed = true` and the failure copy, and doesn't redial. Task 2 test `dialOnceFailureParksAgain`.
5. **Download twice, or with `~/Downloads/Scrcpy Vwr/Companion` missing.** Folders are created and the file is replaced, with no error. Task 5 tests `createsFolders` and `secondSaveReplaces`.

---

### Task 1: Park state on the device record

**Files:**
- Modify: `M/remote/RemoteDeviceStore.kt` (record at :21-35, store functions near :81-83)
- Test: `T/remote/RemoteDeviceStoreTest.kt`

**Interfaces:**
- Produces:
  - `enum class ParkReason { TurnedOffOnPhone, EndedOnPhone, Disconnected }` (`@Serializable`)
  - `@Serializable data class Parked(val reason: ParkReason, val since: Long, val failed: Boolean = false)`
  - `RemoteDeviceRecord.parked: Parked? = null`
  - `RemoteDeviceStore.setParked(id: PeerId, parked: Parked?)`
  - `RemoteDeviceStore.connectAgain(id: PeerId)`: sets `enabled = true` and `parked = null` in one save.

- [ ] **Step 1: Write the failing tests.**
  - `setParkedPersists`: `setParked(id, Parked(ParkReason.EndedOnPhone, 5))`. A new store over the same file reads it back.
  - `connectAgainClearsParkAndEnables`: start with `enabled = false` and a park; after `connectAgain`, `enabled == true` and `parked == null`.
  - `oldFileWithoutParkedLoads`: write a JSON record without `parked`; it loads with `parked == null`.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*RemoteDeviceStoreTest*' …`. Expected: compile FAIL (no `Parked`).
- [ ] **Step 3: Implement** the types and functions above, using the existing `update(id) { … }` helper.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): store why a remote device was disconnected`.

### Task 2: The bridge parks on EndSession and dials parked devices only on request

**Files:**
- Modify: `M/remote/RemoteBridge.kt` (`follow` :79, `reconcile` :100-113, `Worker.run` :148-181, `session()` EndSession branch :204)
- Modify: `M/di/AppModule.kt:520` (wire `onPark` to `store.setParked`)
- Test: `T/remote/RemoteBridgeTest.kt` (use its `FakeDevice` and `InMemoryTransport`)

**Interfaces:**
- Consumes: `Parked`, `ParkReason` and `RemoteDeviceRecord.parked` from Task 1.
- Produces:
  - `RemoteBridge.follow(devices: Flow<List<RemoteDeviceRecord>>, onPark: (PeerId, Parked) -> Unit = { _, _ -> })`
  - `RemoteBridge.dialOnce(peer: PeerId, ifItFails: Parked)`: call it *before* the store clears the park. If the worker's first session for `peer` ends with anything other than Up (or Busy), the bridge calls `onPark(peer, ifItFails.copy(failed = true, since = clock()))`.
  - `internal fun parkReasonOf(endSessionReason: String): ParkReason`: "remote access off" → `TurnedOffOnPhone`, anything else → `EndedOnPhone`.

- [ ] **Step 1: Write the failing tests.**
  - `parkedRecordIsNeverDialed`: a record with `parked != null` gets status `Off`, and the fake device sees 0 dials in 1 s.
  - `endSessionFromDeviceParks`: the device sends `EndSession("remote access off")`. `onPark` gets `ParkReason.TurnedOffOnPhone`, and there are no further dials in 1 s (before the store updates, too).
  - `endSessionOtherReasonParksAsEnded`: `EndSession("ended by owner")` → `EndedOnPhone`.
  - `dialOnceFailureParksAgain`: with the device unreachable, `dialOnce(id, Parked(Disconnected, 1))`, then pass the record with `parked = null`. `onPark` gets `failed = true` once, and there is no second dial.
  - `linkDropStillRedials`: the device closes the link without EndSession; the bridge dials again (existing backoff).
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*RemoteBridgeTest*' …`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - `reconcile` wants `enabled && parked == null`.
  - `session()` returns a marker for a device EndSession, and `run()` then calls `onPark` and returns without `pause()`.
  - The dial-once set is checked after the first `session()`.
  - In AppModule: `follow(store.devices) { id, p -> store.setParked(id, p) }`.
- [ ] **Step 4: Run** the same command. Expected: PASS. Also `RemoteDirectoryTest`.
- [ ] **Step 5: Commit** `feat(remote): stop dialing a device that ended the session`.

### Task 3: Disconnect, connect and forget, with adb, mirror and snackbar

**Files:**
- Modify: `M/remote/RemoteDirectory.kt`
  - `infosOf` :46-61: set `RemoteInfo.parked`.
  - `RemoteConnector.reconcile` :96-114: `serials` = enabled and not parked, so parking runs `adb disconnect`.
- Modify: `M/adb/Device.kt:33-45`: `RemoteInfo.parked: Parked? = null`.
- Modify: `M/remote/RemoteDevices.kt`: the interface, `None`, and `RemoteAccess`.
- Modify: `M/di/AppModule.kt`: pass `closeMirror = { mirrorController.requestClose(it) }` to `RemoteAccess`.
- Modify: `M/ui/devices/DevicesViewModel.kt` (notices :157): collect `remote.events` into `WifiNotice`.
- Tests: `T/remote/RemoteDirectoryTest.kt`, new `T/remote/RemoteAccessDisconnectTest.kt`, `T/ui/devices/DevicesViewModelTest.kt` (`FakeRemote` :75).

**Interfaces:**
- Consumes: Task 1 store functions; Task 2 `dialOnce`.
- Produces, on `RemoteDevices`:
  - `suspend fun disconnect(hardwareSerial: String): String`: sets `Parked(Disconnected, now)`, closes the mirror, and returns "Disconnected from <name>. It won't reconnect until you press Connect."
  - `fun connect(hardwareSerial: String)`: `bridge.dialOnce(id, current park or Parked(Disconnected, now))`, then `store.connectAgain(id)`.
  - `fun forget(hardwareSerial: String)`: `store.remove(id)`.
  - `val events: Flow<String>`: snackbar text, only for parks the phone caused ("<name> turned remote access off. Disconnected." / "<name> ended the session."). `RemoteAccess` diffs `store.devices`: a record whose `parked` goes from null to non-null with a phone reason. On any new park or `enabled` → false, it also calls `closeMirror(record.adbSerial)`.

- [ ] **Step 1: Write the failing tests.**
  - `parkedDeviceIsAdbDisconnected` (RemoteDirectoryTest): after the record is parked, `FakeWirelessAdb.disconnected` contains `127.0.0.1:<port>`.
  - `phoneTurnOffClosesMirrorAndTellsUser`: `setParked(TurnedOffOnPhone)`. `closeMirror` gets the adb serial, and `events` emits "Galaxy A15 turned remote access off. Disconnected."
  - `desktopDisconnectParksWithoutEvent`: `disconnect()` returns the Disconnected copy, the record is parked `Disconnected`, and `events` emits nothing.
  - `connectClearsParkAndDialsOnce`: the record becomes `enabled`, unparked, and the bridge received `dialOnce`. Use a fake for the `dialOnce` seam: `RemoteAccess` takes `dialOnce: (PeerId, Parked) -> Unit`.
  - `forgetRemovesRecord`.
  - DevicesViewModelTest `remoteEventsBecomeNotices`.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*RemoteDirectoryTest*' --tests '*RemoteAccessDisconnectTest*' --tests '*DevicesViewModelTest*' …`. Expected: FAIL.
- [ ] **Step 3: Implement** the functions above. Update every `RemoteDevices` fake (`None`, `FakeRemote`) with no-op members.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): disconnect, connect and forget a remote device`.

### Task 4: Disconnect in the row menu and the "Not connected" section

**Files:**
- Modify: `M/ui/devices/DevicesScreen.kt`:
  - `RowActions` :475-484: add `onDisconnectRemote`, `onConnectRemote` and `onForgetRemote`, all taking `(hardwareSerial: String)`.
  - The row list: Column + verticalScroll at ~:489-598.
  - `RemoteItems` :710-743.
- Create: `M/ui/devices/NotConnectedSection.kt`
- Modify: `M/ui/devices/DevicesViewModel.kt`: the three actions call `remote.disconnect`, `remote.connect` and `remote.forget`. Disconnect's return text goes to notices.
- Tests: new `T/ui/devices/NotConnectedSectionTest.kt`; `T/ui/devices/RemoteRowTest.kt`; `T/ui/NarrowWidthsTest.kt`.

**Interfaces:**
- Consumes: `RemoteInfo.parked` and `RemoteInfo.enabled` (Task 3); `seenAgo` (`DeviceMotion.kt:293`).
- Produces:
  - `internal fun notConnected(links: List<LinkedDevice>): Pair<List<LinkedDevice>, List<LinkedDevice>>`: it returns (shown in the list, in the section). A link goes to the section only when its only member is the remote placeholder and `remote.parked != null || !remote.enabled`.
  - `internal fun notConnectedLine(info: RemoteInfo, now: Long): String`:
    - `failed` → the failure copy.
    - Otherwise `<reason> · <seenAgo(since)>`.
    - Not enabled → "Remote access off".

- [ ] **Step 1: Write the failing tests.**
  - `parkedRemoteOnlyMovesToSection`.
  - `deviceOnUsbStaysInListWhenRemoteParked`.
  - `lineTexts`: one assertion per reason, plus failed.
  - `disconnectItemLabel`: "Disconnect" on a remote-only row; "Disconnect remote" when the row also has a Wi-Fi link, next to the existing Wi-Fi "Disconnect".
  - Scene tests:
    - The section starts collapsed with "Not connected (1)", and a click expands it.
    - Connect shows "Connecting…" disabled until the park state changes.
    - ✕ opens the confirmation "Forget <name>? You'll need to link it again to connect."
  - Narrow: add the Devices screen with a parked device to `NarrowWidthsTest` at 360, 520, 700 and 1000. Connect is inside the window, and no text is under 40 px.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*NotConnectedSectionTest*' --tests '*RemoteRowTest*' --tests '*NarrowWidthsTest*' …`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - **Menu item:** "Disconnect" (`Icons.Filled.LinkOff`) appears in `RemoteItems` for an enabled, unparked link, above "Turn off remote access".
  - **Section:** a header row (chevron that rotates with `layoutSpring()`, "Not connected (n)") under the list, followed by expandable content whose height animates (`layoutSpring()`; snap under reduce motion).
  - **Entries:** dashed outline, name, line, `OutlinedButton("Connect")`, and an ✕ `IconButton` with tooltip "Forget".
  - **Moves:** rows leaving or entering the main list animate their height, the same way a merged row does today.
  - **Visibility:** the section is hidden when empty.
- [ ] **Step 4: Run** the same command. Expected: PASS. Then run the full `:composeApp:jvmTest`; the only allowed failure is the known `InAppTraceTest` flake.
- [ ] **Step 5: Commit** `feat(devices): Not connected section and Disconnect for remote devices`.

### Task 5: Settings › Tools "Companion app" download cards

**Files:**
- Create: `M/capture/CompanionApkSaver.kt`
- Create: `M/ui/settings/CompanionDownloadSection.kt`
- Modify: `M/ui/settings/SettingsRegistry.kt`
  - Tools category :273-285: a new Block entry `COMPANION_APK_ENTRY_ID`, title "Companion app", after the trace processor.
  - `SettingsActions` :46: `onCompanionDownload: (CompanionEdition) -> Unit`.
- Modify: `M/ui/settings/SettingsViewModel.kt` and `SettingsScreen.kt` ~:130 (wiring).
- Modify: `M/di/AppModule.kt` (provide the saver).
- Tests: new `T/capture/CompanionApkSaverTest.kt`; `T/ui/settings/ToolsSettingsTest.kt`; `SettingsNarrowTest.kt`.

**Interfaces:**
- Consumes:
  - `BundledTools.companionApkOrNull` / `companionWearApkOrNull: Path?` (`M/tools/BundledTools.kt`).
  - `CompanionEdition.PhoneTablet` / `Wear`.
  - `APP_VERSION`.
  - `revealInFolder(Path)` and `revealLabel` (`M/ui/common/OpenExternally.kt:113,117`).
  - `rememberShareLauncher` (`M/ui/common/Share.kt`).
- Produces:
  - `class CompanionApkSaver(private val source: (CompanionEdition) -> Path?, private val dir: Path, private val version: String = APP_VERSION)`:
    - `fun available(edition: CompanionEdition): Boolean`
    - `suspend fun save(edition: CompanionEdition): Path`: on IO, `createDirectories`, copy to a temp file in `dir`, then `ATOMIC_MOVE`/`REPLACE_EXISTING`. Throws `IOException` on failure.
  - `sealed interface ApkSaveState { Idle; Saving; Saved(path: Path); Failed(message: String) }`, one per edition, in `SettingsUiState`.

- [ ] **Step 1: Write the failing tests.**
  - `savesWithVersionedName` (`scrcpy-vwr-companion-1.2.3.apk`, `scrcpy-vwr-companion-wear-1.2.3.apk`).
  - `createsFolders`.
  - `secondSaveReplaces`.
  - `missingApkIsUnavailable`.
  - Scene tests:
    - Two cards side by side at 1000 dp, stacked at 360 dp (a switch, gliding with `glideOnFlip`).
    - Idle → Saving shows a progress bar in the button's place → Saved shows "<file> saved to Downloads", `revealLabel` and "Share…".
    - Failed shows the message and "Try again".
    - Unavailable shows "Not included in this build" and no button.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*CompanionApkSaverTest*' --tests '*ToolsSettingsTest*' --tests '*SettingsNarrowTest*' …`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - The dir is `~/Downloads/Scrcpy Vwr/Companion`, resolved like `BugReportSaveDir` (`AppModule.kt:187`).
  - Each card shows an icon (`Icons.Filled.PhoneAndroid` / `Icons.Filled.Watch`), the title, the floor line ("Android 10+ · v<version>" / "Wear OS 3+ · v<version>"), and the button slot via `AnimatedContent` keyed on state.
  - The result line expands with `layoutSpring()`.
- [ ] **Step 4: Run** the same command. Expected: PASS. Compare the wide Settings screenshots before and after; only the new entry differs.
- [ ] **Step 5: Commit** `feat(settings): download the companion apps from Tools`.

### Task 6: Spec, suites, hand check

**Files:**
- Modify: `docs/superpowers/specs/2026-12-03-remote-access-design.md` (append §5.11 as drafted, if not already committed with this plan).

- [ ] **Step 1: Run** `./gradlew :composeApp:jvmTest …` and `./gradlew :remote-protocol:test …` one after the other. Expected: green apart from the known `InAppTraceTest` flake.
- [ ] **Step 2: Hand check list for the PR body**, in a real app with the companion:
  - Phone Turn off → the row goes to "Not connected", the mirror closes, and `adb devices` doesn't list `127.0.0.1:<port>`.
  - Phone turns remote access on again → nothing until Connect.
  - Connect → back in the list.
  - Desktop Disconnect → the phone shows no session, while remote access stays on.
  - Restart the app → the device is still in "Not connected".
  - Settings › Tools → download both APKs, then Show in Finder and Share….
- [ ] **Step 3: Commit** `docs(remote): spec 5.11 chosen disconnects and companion download`.
