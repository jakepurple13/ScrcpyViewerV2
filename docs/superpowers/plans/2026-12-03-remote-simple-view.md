# Remote access: Simple view (sub-PR 4) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a Scrcpy Vwr Companion card to the Devices Simple view. The card installs the right edition with a split
button and sets up remote access in three visible steps, over USB or Wireless Debugging. It also turns remote access
off and back on. A bare `companion-wear` app ships so that the watch edition is real.

**Architecture:**
- A new Android app module, `companion-wear`, reuses `companion-core`, so the Wear APK carries `RemoteAccessService`
  and the setup socket. Its only UI is a status screen. It is bundled next to the phone APK.
- On the desktop, a `RemoteSetupFlow` runs the three setup steps as a `Flow<SetupProgress>`. This replaces the one-shot
  `RemoteAccess.setUp` from sub-PR 3.
- A `CompanionCardModel` reads the device's companion status, installed edition and detected kind. The Devices view
  model exposes it as card state for the selected device.
- The card's split install button is shared with the Network tab.

**Tech Stack:**
- Kotlin, Compose Multiplatform Desktop, Koin.
- AGP Android app modules: `companion`, plus the new `companion-wear`.
- `remote-protocol` (kotlinx.serialization).
- JUnit 4 scene tests (`ImageComposeScene`, `SceneDriver`).

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md`, sections 5.2, 5.3 and 5.10. The sub-PR list is
item 4 of the "Later plans" section in `docs/superpowers/plans/2026-12-03-remote-access-spikes.md`. The approved mockup
is the "Desktop" board of https://claude.ai/artifact/2moGPk9hEMXPmhkaHSXNHi.

**Branch:** `remote/simple-view`, cut from `feat/remote-access` after PR #137 merges. The PR goes into
`feat/remote-access`.

## Global Constraints

**Builds and tests**
- Run Gradle one build at a time: `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`.
- Every `runBlocking` test declares `: Unit`. composeApp tests use JUnit 4 (`org.junit.Assume`).
- Repo `CLAUDE.md` UI rules apply:
  - Size and position changes use `layoutSpring()`.
  - Read `LocalReduceMotion`. Under reduce motion, changes snap or fade.
  - Clamp spring-driven sizes with `coerceAtLeast(0)`.
  - When content reflows, the card's height animates too.
  - Add narrow tests at 360/520/700/1000 dp and pass `motion` explicitly.
  - Wide screenshots stay unchanged, except for the new card.
- Every UI state change animates (memory "Animations matter").

**Companion editions**
- Spec 3: both editions share the package `com.programmersbox.scrcpyviewer.capture`, are signed with the same key and
  are versioned from the desktop version.
- The phone & tablet APK keeps its bundled name `scrcpy-vwr-capture.apk`. The Wear APK is bundled as
  `scrcpy-vwr-companion-wear.apk`.
- Edition detection: `pm list features` lists `feature:android.hardware.type.watch` → Wear OS edition. Otherwise
  phone & tablet.
- The Wear edition's `versionName` is `<appVersion>-wear`. That suffix is how the desktop tells the installed edition.
  The `versionCode` formula is the same for both editions.

**Copy (spec 5.2 and 5.3, and the mockup)**
- Card title: "Scrcpy Vwr Companion".
- Installed chip: "Installed · Phone & tablet" or "Installed · Wear OS".
- Card body: "A small app for this {phone|tablet|watch}. With it you can reach the {kind} from anywhere once it is
  unplugged, and see its network requests."
- Install button:
  - Main part: "Install companion app", or "Install companion app (Wear OS)".
  - Menu heading: "DETECTED: PHONE OR TABLET" or "DETECTED: WATCH (WEAR OS)".
  - Other-edition item: "Install the Wear OS version", hint "For a watch that reports itself as a phone. Installs the
    round-screen app."
  - Or: "Install the phone & tablet version", hint "For a watch without Wear OS, or one set up like a phone."
- Progress: "Installing the {edition} edition…". Update: "Update companion app" (same split button).
- Remote access row: "Mirror and use this {kind} when it is unplugged, over Wi-Fi or mobile data, from anywhere." with
  the button "Set up remote access".
- Network capture row: "Ready. Start it from the mirror window's Network tab."
- Setup steps:
  1. "Turning on wireless debugging"
  2. "Linking to this computer (the cable proves it's yours, so no code)". Over Wireless Debugging the text is
     "Linking to this computer".
  3. "Testing the connection"
- On, plugged in: "Remote access is on" / "You can unplug it now. It stays reachable over Wi-Fi or mobile data."
- On, unplugged: "Connected over the internet" / "Mirroring uses the Remote (low data) preset. The {kind} shows a
  notification while you are connected."
- Buttons: "Turn off remote access", "Turn on remote access", "Try again".

**Safety**
- MCP agents can't set up, link or unlink (spec 5.10). Nothing new goes in agent tools.
- Never install, update or uninstall the companion through the MCP agent. Don't tap security prompts on the user's
  phone; ask the user.

## Review Focus

1. **Wrong edition offered** (a watch that reports itself as a phone, or a phone given the Wear APK): the menu's other
   edition installs over the current one with `install -r`, and the chip then names what is installed. The Wear APK
   must install on any device, so its watch `uses-feature` is `required="false"`. (Task 3
   `otherEditionReplacesInstalled`, Task 1 `wearApkHasOptionalWatchFeature`.)
2. **Cable pulled or Wireless Debugging dropped mid-setup:** the running step fails with a reason and the card offers
   "Try again". No step spins forever, and the selection doesn't jump. (Task 4 `deviceGoneFailsStep`, Task 5
   `failedStepShowsTryAgain`.)
3. **Wireless Debugging path:** after `tcpip 5555`, the mDNS or `ip:port` entry vanishes. The flow connects to
   `<wlan0 ip>:5555` and finishes over that entry. With no IP it fails step 1 with a reason. (Task 4
   `wirelessPathReconnectsOnPort5555`, `wirelessPathWithoutIpFails`.)
4. **Outdated companion** (no `RemoteAccessService` yet): the card shows Update, and "Set up remote access" stays
   disabled until the companion is Current. (Task 5 `setUpNeedsCurrentCompanion`.)
5. **Selection changes while setup runs:** progress is kept per device. Coming back shows the same step, and two
   devices can set up at once. (Task 5 `progressSurvivesSelectionChange`.)

---

### Task 1: Bare `companion-wear` app, bundled

**Files:**
- Create:
  - `companion-wear/build.gradle.kts`
  - `companion-wear/proguard-rules.pro`
  - `companion-wear/src/main/AndroidManifest.xml`
  - `companion-wear/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/wear/StatusActivity.kt`
- Modify:
  - `settings.gradle.kts`: include `:companion-wear`.
  - `companion-core/src/main/kotlin/.../capture/remote/DeviceInfo.kt`: edition from manifest meta-data.
  - `companion-core/.../remote/RemoteAccessService.kt`: pass the edition to `deviceHello`.
  - `companion/src/main/AndroidManifest.xml`: edition meta-data `Phone`.
  - `composeApp/build.gradle.kts`: `copyCompanionWearApk`, wired wherever `copyCompanionApk` is.
  - `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/tools/BundledTools.kt`
- Test:
  - `companion-core/src/test/kotlin/.../remote/EditionTest.kt`
  - `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/tools/WearApkTest.kt`

**Interfaces:**
- Produces:
  - `fun editionOf(meta: String?): Edition` (companion-core). It maps `"Wear"` → `Edition.Wear` and everything else →
    `Edition.Phone`.
  - `const val EDITION_META = "com.programmersbox.scrcpyviewer.EDITION"`.
  - `BundledTools.companionWearApk: Path` and `BundledTools.companionWearApkOrNull: Path?`.

- [ ] **Step 1: Write the failing tests**
  - `EditionTest`:
    - `wearMetaIsWear`: `assertEquals(Edition.Wear, editionOf("Wear"))`.
    - `missingMetaIsPhone`: `editionOf(null)` and `editionOf("Phone")` both give `Edition.Phone`.
  - `WearApkTest`, skipped with `Assume` when `BundledTools(...).companionWearApkOrNull` is null. Use
    `net.dongliu:apk-parser`, which is already a dependency.
    - `wearApkSharesPackageAndCode`:
      - The package is `com.programmersbox.scrcpyviewer.capture`.
      - `versionCode == BuildInfo.COMPANION_VERSION_CODE`.
      - `versionName` ends with `-wear`.
    - `wearApkHasOptionalWatchFeature`: the manifest XML has `android.hardware.type.watch` with
      `android:required="false"`, and meta-data `EDITION_META` = `Wear`.
- [ ] **Step 2: Run them.** Run `./gradlew :companion-core:testDebugUnitTest --tests '*EditionTest'`, then
  `./gradlew :composeApp:jvmTest --tests '*WearApkTest'`. Expected: compile failure (`editionOf` unresolved). Once it
  compiles, `WearApkTest` fails because the Wear APK isn't bundled.
- [ ] **Step 3: Implement.**
  - `companion-wear/build.gradle.kts` copies `companion`'s build file. It keeps:
    - The keystore decode and signing tasks. Note in a comment: "keep in step with companion/build.gradle.kts".
    - `applicationId` and `namespace` as `com.programmersbox.scrcpyviewer.capture`. The namespace can't clash, because
      the two apps are never in one build output.
  - It changes:
    - `minSdk = 30`.
    - `versionName = "$appVersion-wear"`.
    - Its dependencies: `project(":companion-core")` and `androidx.activity` only. No Wear Compose yet; sub-PR 7 adds
      it.
  - Manifest:
    - `<uses-feature android:name="android.hardware.type.watch" android:required="false"/>`.
    - `<meta-data android:name="com.google.android.wearable.standalone" android:value="true"/>`.
    - The `EDITION_META` meta-data set to `Wear`.
    - Launcher `StatusActivity`.
  - `StatusActivity` shows plain `TextView`s:
    - "Scrcpy Vwr Companion".
    - "Remote access on" or "Remote access off", from `RemoteStores`.
    - "Linked computers: N".
  - `deviceHello(context)` reads the edition with `editionOf(applicationInfo.metaData?.getString(EDITION_META))`.
  - `copyCompanionWearApk` copies `companion-wear-release.apk` to `scrcpy-vwr-companion-wear.apk` in `bundled/common`.
    It is wired to every task that `copyCompanionApk` is wired to: `prepareAppResources`, the package task and
    `jvmTest`.
  - CI needs no YAML change: the tasks depend on the copies. The tag job's signing secrets already reach both modules
    through the environment.
- [ ] **Step 4: Run both tests again.** Expected: PASS. Also run `./gradlew :companion-wear:assembleRelease`, then
  `unzip -l` the APK. Expected: `lib/arm64-v8a/` and `lib/x86_64/` hold the iroh libraries.
- [ ] **Step 5: Commit:** `feat(companion): bare Wear OS edition, bundled with the desktop app`.

### Task 2: Nonce on setup answers (deferred review minor from sub-PR 3)

**Files:**
- Modify:
  - `remote-protocol/.../LocalSetup.kt`: `Done(val ok: Boolean, val message: String = "", val nonce: String = "")`.
  - `companion-core/.../remote/LocalSetupHandler.kt`: echo the service's nonce in every `Done`.
  - `composeApp/.../remote/RemoteSetupClient.kt`: `done()` requires the expected nonce.
- Test:
  - `companion-core` `LocalSetupHandlerTest`.
  - `composeApp` `RemoteSetupClientTest`.

**Interfaces:** `RemoteSetupClient.disable` and `forget` return `false` on a `Done` whose nonce differs.

- [ ] **Step 1: Write the failing tests.**
  - `LocalSetupHandlerTest.doneEchoesNonce`: handling `Disable` with nonce `"N9"` returns
    `Done(true, nonce = "N9")`.
  - `RemoteSetupClientTest.disableRefusesWrongNonce`: the fake companion answers `Done(true, nonce = "x")`. Then
    `disable(usb)` is false and the record stays enabled.
- [ ] **Step 2: Run.** Expected: FAIL. `nonce` isn't a parameter yet.
- [ ] **Step 3: Implement.** An old companion sends `nonce = ""`. The desktop treats that as a failure, with the
  message "Update the companion app, then try again." — the card offers Update anyway.
- [ ] **Step 4: Run** `:remote-protocol:test`, `:companion-core:testDebugUnitTest` and the `RemoteSetupClientTest`.
  Expected: PASS.
- [ ] **Step 5: Commit:** `fix(remote): setup answers echo the request nonce`.

### Task 3: Editions in the installer

**Files:**
- Create: `composeApp/.../capture/CompanionEdition.kt`
- Modify:
  - `capture/CompanionInstaller.kt`.
  - The installer's construction in `ui/mirror/QuickActions.kt:1042`.
  - DI wherever an installer is made.
- Test: `capture/CompanionEditionTest.kt`, plus the existing `CompanionInstallerTest`.

**Interfaces:**
- `enum class CompanionEdition(val label: String) { PhoneTablet("Phone & tablet"), Wear("Wear OS") }`.
- `suspend fun detectEdition(runner: ShellRunner): CompanionEdition`.
- `CompanionInstaller(adb, runner, serial, apks: Map<CompanionEdition, Path>, bundledCode, setup)`:
  - `open suspend fun install(edition: CompanionEdition): InstallResult`.
  - `open suspend fun installedEdition(): CompanionEdition?`. It reads `versionName=` from `dumpsys package`, and
    `-wear` → Wear. It returns null when the companion is missing.
  - The existing `install()` installs `detectEdition(runner)`.

- [ ] **Step 1: Write the failing tests** (the fake `ShellRunner` returns scripted output):
  - `watchFeatureDetectsWear`: the output holds `feature:android.hardware.type.watch` → `Wear`.
  - `noWatchFeatureIsPhone`: → `PhoneTablet`.
  - `installedEditionFromVersionName`: `versionName=1.30.0-wear` → `Wear`; `versionName=1.30.0` → `PhoneTablet`; a
    missing package → null.
  - `otherEditionReplacesInstalled`: `install(Wear)` runs `install -r <wear apk>`, and a later
    `installedEdition()` reads Wear.
  - `missingWearApkFails`: with no Wear APK in `apks`, the result is `InstallResult.Failed("The Wear OS companion isn't
    bundled with this build.")`.
- [ ] **Step 2: Run.** Expected: FAIL (compile).
- [ ] **Step 3: Implement.** Update the constructor's callers, so that QuickActions passes both bundled APKs.
- [ ] **Step 4: Run** `--tests '*CompanionEditionTest' --tests '*CompanionInstallerTest' --tests '*NetworkController*'`.
  Expected: PASS.
- [ ] **Step 5: Commit:** `feat(companion): install either edition`.

### Task 4: Three-step setup flow

**Files:**
- Create: `composeApp/.../remote/RemoteSetupFlow.kt`
- Modify:
  - `remote/RemoteDevices.kt`: `setUp` becomes a flow.
  - DI in `di/AppModule.kt`.
- Test: `remote/RemoteSetupFlowTest.kt`. Replace `RemoteAccessTest` with these tests.

**Interfaces:**
- `enum class SetupStep { RemoteDebugging, Linking, Testing }`.
- `sealed interface SetupProgress`:
  - `Running(step: SetupStep, wireless: Boolean)`
  - `Failed(step: SetupStep, message: String)`
  - `Done(record: RemoteDeviceRecord)`
- `class RemoteSetupFlow(adb: AdbClient, wireless: WirelessAdb, setup: RemoteSetupClient, status: StateFlow<Map<PeerId,
  BridgeStatus>>, devices: StateFlow<List<Device>>, testTimeout: Duration = 60.seconds)`.
  `fun run(device: Device): Flow<SetupProgress>`.
- `RemoteDevices`:
  - `fun setUp(device: Device): Flow<SetupProgress>` replaces `suspend fun setUp(usb): String`.
  - `val progress: StateFlow<Map<String, SetupProgress>>` keeps progress by hardware serial, so it survives a change
    of selection.
  - `fun start(device: Device)` launches the flow in the app scope.

Behavior:
- **Step 1, RemoteDebugging.**
  - Over Wireless Debugging (`device.isWifi`): first read the IP with `ip -f inet addr show wlan0`, then run
    `adb tcpip 5555`. With no IP: `Failed(RemoteDebugging, "Couldn't find this device's Wi-Fi address. Connect it to
    Wi-Fi, then try again.")`.
  - On SDK 30+, run `pm grant <pkg> android.permission.WRITE_SECURE_SETTINGS`. A failed grant is ignored (spec 5.6
    uses it later).
- **Wait for the device to come back.**
  - USB: the same serial, `state == Device`, with a new `transportId`. This is sub-PR 3's fix.
  - Wireless: `wireless.connect("<ip>:5555")`, then wait for that serial in state `Device`.
  - Timeout 20 s: `Failed(RemoteDebugging, "{name} didn't come back. Plug it in again, then try again.")`. Over
    Wireless Debugging the text is "…didn't come back on Wi-Fi. Check it's on the same network, then try again."
- **Step 2, Linking:** `setup.link(back)`. A `SetupResult.Failed` becomes `Failed(Linking, message)`.
- **Step 3, Testing.**
  - Wait for `status[record.id] is Up`, then for `devices` to list `record.adbSerial` in state `Device`.
  - Then `adb -s <adbSerial> shell echo ok` must print `ok`.
  - On timeout, fail with the last `BridgeStatus.Down.reason`, or else "Couldn't reach {name} over the internet.
    Check it has a connection, then try again."
- If the device leaves `devices` during steps 1 or 2 (after the wait), the running step fails with "{name} was
  disconnected."

- [ ] **Step 1: Write the failing tests.** Use a scripted `AdbClient`, `FakeWirelessAdb`, the fake companion socket
  from `RemoteSetupClientTest`, and `MutableStateFlow`s for the status and devices. Each test asserts the emitted
  sequence:
  - `usbPathRunsThreeSteps`:
    - Emits `Running(RemoteDebugging)`, `Running(Linking)`, `Running(Testing)`, then `Done`.
    - The adb calls include `tcpip 5555`, `pm grant ... WRITE_SECURE_SETTINGS` (SDK 36) and `shell echo ok`.
  - `noSecureSettingsGrantBelow30`.
  - `waitsForNewTransport`: the same check as sub-PR 3's `setUpWaitsForAdbdToComeBack`.
  - `wirelessPathReconnectsOnPort5555`:
    - The device is `192.168.1.42:41234`, `isTcp`. The IP comes from scripted `ip addr` output.
    - `FakeWirelessAdb.calls` contains `connect 192.168.1.42:5555`.
    - Linking runs against `192.168.1.42:5555`.
  - `wirelessPathWithoutIpFails`: `Failed(RemoteDebugging, "Couldn't find this device's Wi-Fi address. …")`.
  - `deviceGoneFailsStep`: the device never comes back, so the flow ends `Failed(RemoteDebugging, …)` within the
    timeout (use 1 s in the test).
  - `testingFailsWithBridgeReason`: the status stays `Down("relay unreachable")`, so the flow ends
    `Failed(Testing, "relay unreachable")`.
- [ ] **Step 2: Run** `--tests '*RemoteSetupFlowTest'`. Expected: FAIL (compile).
- [ ] **Step 3: Implement.** Point the VM and right-click "Set up remote access" at `RemoteDevices.start`, and the
  snackbar at progress (`Done`, `Failed`). Delete `RemoteAccess.setUp`'s old body.
- [ ] **Step 4: Run** the new tests plus `DevicesViewModelTest`. Expected: PASS.
- [ ] **Step 5: Commit:** `feat(remote): three-step setup over USB or Wireless Debugging`.

### Task 5: Companion card in the Simple view

**Files:**
- Create:
  - `ui/devices/CompanionCard.kt`: the card and its states.
  - `ui/common/CompanionInstallButton.kt`: the split button, shared with the Network tab.
  - `ui/devices/CompanionCardModel.kt`: state loading.
- Modify:
  - `ui/devices/SimpleDevicePane.kt`: the card goes below the Mirror and bug report buttons, above
    "Advanced options".
  - `DevicesViewModel.kt`.
  - `DevicesScreen.kt`: pass the callbacks.
  - `di/AppModule.kt`.
- Test:
  - `ui/devices/CompanionCardTest.kt`.
  - `DevicesNarrowTest`: add the card at 360/520/700/1000.
  - `ui/NarrowWidthsTest.kt`, if it lists Simple view actions.

**Interfaces:**
- `sealed interface CompanionCardState`:
  - `Loading`
  - `NotInstalled(detected: CompanionEdition, kind: DeviceKindWord)`
  - `Installing(edition)`
  - `Installed(edition, status: CompanionStatus, remote: RemoteRow, kind)`
  - `RemoteRow`:
    - `Available(enabled: Boolean)`
    - `SettingUp(progress: SetupProgress)`
    - `On(unplugged: Boolean)`
    - `Off`
- `enum class DeviceKindWord(val word: String) { Phone("phone"), Tablet("tablet"), Watch("watch") }`. Watch comes from
  the detected edition, Tablet from `wm size` with smallest width ≥ 600 dp, or else Phone.
- `CompanionCardModel(installerFor: (Device) -> CompanionInstaller, remote: RemoteDevices, scope)`. It has
  `fun stateFor(device: Device?): StateFlow<CompanionCardState>`, cached by phone key.
- The DevicesViewModel gets:
  - `val companionCard: StateFlow<CompanionCardState?>`
  - `installCompanion(edition: CompanionEdition)`
  - `setUpRemote()`, `turnOffRemote()`, `turnOnRemote()` and `retrySetup()`, which act on the selected device.
- `@Composable fun CompanionInstallButton(detected: CompanionEdition, update: Boolean, busy: Boolean, onInstall:
  (CompanionEdition) -> Unit, motion: Boolean, modifier: Modifier = Modifier)`.

Layout and motion:
- The card's content switches with `AnimatedContent` on the state type, using a fade plus `SizeTransform(layoutSpring)`.
  Without motion, it snaps.
- Setup steps appear one by one. Each check mark scales in, and a failed step's reason expands under it with
  "Try again".
- The split button's chevron rotates 180° with its menu.
- The card stays when the cable is pulled. A remote-only selection shows the On state with "Connected over the
  internet".
- Narrow: the split button and "Set up remote access" fill the width below 520 dp (`AdaptiveRow`). The text wraps and
  is never squeezed under 40 px.

- [ ] **Step 1: Write the failing scene tests.** Pass `motion` explicitly.
  - `notInstalledShowsDetectedEdition`:
    - A watch device gives "Install companion app (Wear OS)".
    - The arrow opens "DETECTED: WATCH (WEAR OS)" and "Install the phone & tablet version", with its hint.
    - Clicking that item calls `onInstall(PhoneTablet)`.
  - `installedShowsEditionChipAndRows`: shows "Installed · Wear OS", the Remote access row with "Set up remote access",
    and the Network capture row's text.
  - `setUpNeedsCurrentCompanion`: with `Outdated`, the button says "Update companion app" and "Set up remote access"
    is disabled.
  - `stepsShowCheckMarks`: `SettingUp(Running(Testing))` shows two done marks (content description "Done") and one
    running step.
  - `failedStepShowsTryAgain`: `Failed(Linking, "The companion app didn't answer. …")` shows the message and
    "Try again", and the click calls `retrySetup`.
  - `onUnpluggedSaysInternet`: `On(unplugged = true)` shows "Connected over the internet" and its body.
  - `offShowsTurnOn`: `Off` shows "Turn on remote access" (enabled only on a cable).
  - `progressSurvivesSelectionChange` (VM test): start setup on A, select B, select A, and the card is still
    `SettingUp`.
  - `cardHeightAnimates`: going from `Installed` to `SettingUp` with motion, the card's height is strictly between the
    old and new heights on some frame, then settles. Without motion, it lands at once.
  - `DevicesNarrowTest`: `companionCardFitsAt360`, `…At520`, `…At700` and `…At1000`. The primary button is inside the
    window and no text is squeezed.
- [ ] **Step 2: Run.** Expected: FAIL (compile).
- [ ] **Step 3: Implement.** Model loading on selection:
  - Run `installer.status()`, `installedEdition()` and `detectEdition()` once per phone key, off the main thread.
  - Refresh after an install.
  - Hidden for an Offline or Unauthorized device. On an emulator, the card shows install only, with no Remote access row: an emulator has no remote access.
- [ ] **Step 4: Run** the card, narrow and VM tests, then the whole `:composeApp:jvmTest`. Also run `-Pscreenshots`
  for Devices and compare against the base commit: only renders that show the card may change. Expected: PASS.
- [ ] **Step 5: Commit:** `feat(remote): companion card in the Simple view`.

### Task 6: Split button in the Network tab

**Files:**
- Modify:
  - `ui/mirror/network/NetworkTab.kt` (`CompanionStep`, around line 379).
  - `NetworkController.kt`: `install(host, edition: CompanionEdition? = null)`.
- Test: `NetworkTab` tests (find with `grep -l CompanionStep composeApp/src/jvmTest`).

- [ ] **Step 1: Write the failing test** `networkTabInstallOffersOtherEdition`. Missing status, phone detected: the
  arrow lists "Install the Wear OS version", and the click installs Wear.
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.** In `CompanionStep`, the Install and Update buttons become `CompanionInstallButton`. Keep
  Reinstall and Uninstall as they are.
- [ ] **Step 4: Run** the Network tests and the Network screenshot comparison. Expected: PASS. Only the install
  button's render changes, by gaining an arrow.
- [ ] **Step 5: Commit:** `feat(network): split companion install button`.

### Task 7: Hand test and PR

- [ ] Run the app with `-PdevLabel="Simple view"`.
  - **S6003L on USB:** with the companion missing, install it. The chip should say "Phone & tablet". Run "Set up
    remote access" and watch the three steps. Unplug: the card should say "Connected over the internet". Then try
    Turn off and Turn on.
  - **Galaxy over Wireless Debugging:** run the setup with no cable. The user answers any prompt on the phone.
  - **Wear emulator** `heads_up_watch_api33`: it should detect Wear. Install the Wear edition, and the chip should say
    "Wear OS". There is no setup on an emulator.
  - Ask the user to hand test.
- [ ] Push `remote/simple-view` and open the PR into `feat/remote-access`. List what was deferred: the Wear UI (sub-PR
  7) and Settings › Remote access (sub-PR 8).
