# Settings › Remote Access, Relay, MCP Listing and Docs Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Sub-PR 8 of remote access. It adds:
- A companion button that turns on network adb with no cable (Android 11+), pulled out of sub-PR 6.
- A Settings › Remote access category, listing linked devices with Connect/Disconnect, Rename and Remove.
- A relay choice that the computer passes to its devices.
- Remote devices marked in MCP `list_devices`.
- A README section.

**Architecture:**
- **Protocol:** one new control message (`SetRelay`) and one new setup field carry the relay from the desktop to devices.
- **Companion:** stores the relay, rebinds its endpoint when it changes, and shows it on About.
- **Desktop:** keeps the relay in `Settings`, rebinds `RemoteBridge` on change, and pushes it to live links and USB setups.
- **Settings UI:** a new category. It reuses the park and status texts from the disconnect PR.

**Tech Stack:** Kotlin, kotlinx.serialization, coroutines, iroh (IrohTransport), Compose Desktop M3, Android companion (Compose), JUnit + Robolectric.

**No-cable mockup:** https://claude.ai/artifact/HZoosxPUxS75oTgLPBXb83. The deferred sub-PR 6 plan (`docs/superpowers/plans/2026-12-04-remote-stay-reachable.md`) and spike S3 (`docs/superpowers/specs/2026-12-03-remote-access-spike-report.md`) hold the Kadb and Wireless debugging findings this reuses.

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md` §5.9, as amended by this plan's §5.9 update (Task 7), §5.11 and §6. Mockup: https://claude.ai/artifact/B9JTN9mUVYkMjhZq3iJ9tj (rows option A, relay option 1).

Paths:
- `D/` = `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/`, `DT/` = its jvmTest.
- `RP/` = `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/`.
- `CC/` = `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/`.

## Global Constraints

- Branch `remote/settings` from `feat/remote-access`, after the disconnect PR has merged. The PR targets `feat/remote-access`.
- Repo `CLAUDE.md` UI rules: Settings is a browse screen, so the sidebar stays at every width. Use `layoutSpring()` and `LocalReduceMotion`. Narrow scene tests at 360, 520, 700 and 1000 dp. Every state change animates.
- Gradle one run at a time: `./gradlew <task> -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`. Every `runBlocking` test declares `: Unit`.
- `:companion-wear` gains no GMS, play-services or horologist dependency.
- Debug builds always use the public relay: `RelayConfig.effective(debugBuild)` (`RP/RelayConfig.kt:18`).
- Agents (MCP) can't link, unlink, disconnect, rename, remove or set the relay.
- Don't bump `REMOTE_PROTOCOL_VERSION`: new message types are skipped by older peers (`RP/RemoteControl.kt:21`).
- No cable (Tasks 7-9):
  - Kadb `com.flyfishxu:kadb-android:2.1.5`. JitPack is limited to `maven("https://jitpack.io") { content { includeGroup("com.github.Flyfish233") } }`.
  - Android 11+ (API 30) only.
  - No `WRITE_SECURE_SETTINGS`, no boot receiver, nothing runs by itself: those stay in sub-PR 6, on hold.
  - Never trust `tcpip:`'s reply. Success = 5555 listens.
  - Accept only `_adb-tls-pairing._tcp` / `_adb-tls-connect._tcp` services on one of this device's own addresses.
  - Everything touching NSD, sockets or Kadb runs off the main thread.
- Copy, verbatim (from the mockup):
  - Category "Remote access", described as "Reach linked phones and watches from anywhere. Link a new one from Devices (on its cable, or with a code)."
  - Relay group "Relay", described as "Helps a computer and a device find each other when they can't connect directly. Your screen and data stay end-to-end encrypted either way."
  - "Public": "Free and shared. It can be slow at busy times."
  - "Custom relay": "Your own iroh relay, or a paid one."
  - Button "Use this relay" / "Checking…". Error "Enter an https:// address." and "Couldn't reach that relay."
  - Debug note "Debug builds always use the public relay."
  - Toasts "Using the public relay. Linked devices reconnect." and "Using <url>. Linked devices reconnect."
  - Companion About line "Relay: Public" or "Relay: Custom (set by <computer>)".
  - Remove dialog "Remove <name>?", then:
    - Reachable: "It forgets this computer too. You'll need to link it again to connect."
    - Not reachable: "<name> keeps this computer in its list until its owner removes it there. You'll need to link it again to connect."
    - Buttons "Remove" / "Cancel".
  - No cable (mockup HZoosxPUxS75oTgLPBXb83):
    - Off line "Remote debugging is off, so computers can link but can't mirror."
    - Button "Turn on remote debugging", note "No cable needed. Needs Wi-Fi for this step."
    - Android 10: "Needs Android 11 or newer. Plug into a computer once instead."
    - Steps card "Turn on Wireless debugging" with 3 steps:
      1. "Turn on Developer options: Settings › About phone › tap Build number 7 times."
      2. "In Developer options, turn on Wireless debugging (on Wi-Fi), and allow this network."
      3. "Tap Pair device with pairing code, then type the code into the notification from this app."
    - Buttons "Open Developer options" / "Cancel".
    - Waiting lines "Waiting for Wireless debugging…" and "Waiting for the pairing code…", then "Paired. Turning on remote debugging…".
    - Notification title "Pair Scrcpy Vwr Companion", text "In Wireless debugging, tap Pair device with pairing code, then type the code here.", reply label "Pairing code". Wrong code: "That code didn't work. Check Wireless debugging still shows it, and type it again."
    - On line "Remote debugging is on until this phone restarts." (watch: "this watch").
    - After a restart, the note reads "Turn Wireless debugging on again, then tap the button. No new code needed."
    - Desktop: the adb-off row adds the hint "Open the companion and tap Turn on remote debugging."

## Review Focus

1. **A relay change while a session is live.** The device gets `SetRelay` before the computer's endpoint closes, both sides rebind, and the device comes back by itself; the link drop must not park it. Task 3 test `relayChangeSendsThenRebindsAndRedials`.
2. **An older companion** (no `SetRelay`) ignores the message and keeps working on the public relay. Task 1 test `olderPeerSkipsSetRelay`.
3. **Custom relay set to an address that answers but isn't a relay, or is down.** The setting isn't saved and an error shows. Task 4 tests `pingNot200Fails` and `timeoutFails`.
4. **Renaming to blank or whitespace** keeps the old name. Task 5 test `blankRenameKeepsName`.
5. **Turn on remote debugging is tapped, but Wireless debugging is never turned on, or the phone is on mobile data.** It waits, then gives up after 2 minutes with a clear line, and the button comes back. Task 8 test `givesUpWhenWirelessDebuggingNeverAppears`.
6. **A debug build with a custom relay saved in settings** (copied from a release install) uses the public relay. Task 3 test `debugBuildIgnoresCustomRelay`.

---

### Task 1: Protocol: SetRelay message and relay at USB setup

**Files:** `RP/RemoteControl.kt` (cases :55-99), `RP/LocalSetup.kt` (`UsbLink` :30). Tests: `remote-protocol/src/test/.../RemoteControlTest.kt` and `LocalSetupTest.kt`.

**Interfaces — Produces:**
- `@Serializable @SerialName("SetRelay") data class SetRelay(val urls: List<String>) : RemoteControl`. Empty `urls` means public.
- `LocalSetup.UsbLink(desktop, desktopId, relayUrls: List<String> = emptyList())`.
- `fun RelayConfig.toUrls(): List<String>` (Public → empty).
- `fun relayOf(urls: List<String>): RelayConfig` (empty → Public).

- [ ] **Step 1: Failing tests:**
  - `setRelayRoundTrips`.
  - `olderPeerSkipsSetRelay`: decode with a `knownTypes` that lacks it → `Unknown("SetRelay")`, the way the existing Unknown test does.
  - `usbLinkWithoutRelayDecodes`: old JSON → `relayUrls == emptyList()`.
  - `relayUrlsRoundTrip`.
- [ ] **Step 2: Run** `./gradlew :remote-protocol:test …`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote-protocol): carry the relay to devices`.

### Task 2: Companion: store, apply and show the relay

**Files:**
- `CC/RemoteStores.kt`: `RemotePrefs` :109-119 gets `relayUrls: List<String> = emptyList()` and `relaySetBy: String? = null`.
- `CC/RemoteAccessCore.kt`:
  - `relay` becomes `relay: () -> RelayConfig`.
  - New `suspend fun restart()`: stop, wait for the endpoint to close, then start.
  - The `when` at :128-138 handles `SetRelay`.
- `CC/LocalSetupHandler.kt`: UsbLink saves the relay.
- `CC/CodeLinkHost.kt:30`: reads the relay from prefs.
- `.../RemoteAccessService.kt`: `ensureCore` :141 passes the relay; it collects the new event at :147 and calls `core.restart()`.
- `CC/RemoteText.kt`: `aboutText(kind, relayLine)` at :101.
- `CC/RemoteStatus.kt`: `RemoteView` gains a `relay: String` line.
- `companion/.../TwoPane.kt:143` and `CaptureScreen.kt:186` show the line.
- Tests: `RemoteAccessCoreTest`, `LocalSetupHandlerTest`, `RemoteStoresTest`, `RemoteTextTest`.

**Interfaces:**
- Consumes: Task 1 `SetRelay`, `UsbLink.relayUrls` and `relayOf`.
- Produces:
  - `RemoteEvent.RelayChanged`.
  - `fun relayLine(urls: List<String>, setBy: String?): String` → "Relay: Public" or "Relay: Custom (set by <setBy>)".
  - The relay in use is `relayOf(prefs.relayUrls).effective(debuggable)`, where `debuggable` = `ApplicationInfo.FLAG_DEBUGGABLE`, as at `CaptureVpnService.kt:225`.

- [ ] **Step 1: Failing tests:**
  - `setRelayFromComputerSavesAndRestarts`: InMemoryTransport; after `SetRelay(["https://r.example"])`, prefs hold it with `setBy = computer name`, and `transport.bind` is called a second time with Custom.
  - `usbLinkSavesRelay`.
  - `oldPrefsLoad`.
  - `relayLineTexts`.
  - `restartKeepsLinkedComputers`.
- [ ] **Step 2: Run** `./gradlew :companion-core:testDebugUnitTest …`. Expected: FAIL.
- [ ] **Step 3: Implement.** The service restarts the core on `RelayChanged`. A live session ends because its link drops; the desktop then redials, as for a link that drops by itself.
- [ ] **Step 4: Run** the same command, then `:companion:testDebugUnitTest` and `:companion-wear:testDebugUnitTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(companion): use the relay the computer sets`.

### Task 3: Desktop: relay setting, bridge rebind, push to devices

**Files:**
- `D/state/AppSettings.kt`: `Settings.remoteRelay: RelayConfig = RelayConfig.Public`.
- `composeApp/build.gradle.kts`: `buildInfo` :39-46 adds `"DEBUG_BUILD"` = `(posthog channel != "release")`. Its type is a string; parse it with `toBoolean()`.
- `D/remote/RemoteBridge.kt`:
  - `relay: () -> RelayConfig`.
  - `endpoint` becomes a replaceable `@Volatile` Deferred.
  - New `suspend fun setRelay(relay: RelayConfig)`.
  - New `suspend fun sendForget(peer: PeerId): Boolean`, the same shape as `sendDisable`.
- `D/remote/RemoteSetupClient.kt:48`: `UsbLink(…, relayUrls = relay().toUrls())`.
- `D/di/AppModule.kt` :533-545: wiring, plus a collector on `appSettings.settings.map { it.remoteRelay }.distinctUntilChanged().drop(1)` that calls `bridge.setRelay`.
- Tests: `DT/remote/RemoteBridgeTest.kt`, `RemoteSetupClientTest.kt`, `DT/state/…` settings tests.

**Interfaces:**
- Consumes: Task 1.
- Produces:
  - `RemoteBridge.setRelay(relay)`: send `SetRelay(relay.toUrls())` on every live control (best effort, 2 s cap each). Then close the old endpoint, make a new lazy Deferred bound with the new relay, and stop and restart every worker. Workers redial; this is not a park.
  - `RemoteBridge.sendForget(peer)`.
  - `fun desktopRelay(settings: Settings): RelayConfig = settings.remoteRelay.effective(BuildInfo.DEBUG_BUILD.toBoolean())`.

- [ ] **Step 1: Failing tests:**
  - `relayChangeSendsThenRebindsAndRedials`: the FakeDevice receives `SetRelay` before its link closes, a second `bind` uses Custom, and the worker is Up again with no `onPark`.
  - `debugBuildIgnoresCustomRelay`.
  - `usbLinkCarriesRelay`.
  - `sendForgetReachesDevice`.
  - `oldSettingsFileLoadsPublic`.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests 'com.programmersbox.scrcpyviewer.remote.*' --tests '*AppSettings*' …`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): relay setting on the computer, passed to devices`.

### Task 4: Relay check and the Relay settings group

**Files:**
- Create: `D/remote/RelayCheck.kt`.
- Create: `D/ui/settings/RemoteAccessSection.kt` (the Relay half).
- Modify: `D/ui/settings/SettingsRegistry.kt`:
  - :33, add `SettingsCategoryId.RemoteAccess` after `Adb`.
  - :144 literal, add `SettingsCategory(RemoteAccess, "Remote access", Icons.Outlined.Public, …)` after Adb.
  - `SettingsActions`: `onRemoteRelay: (RelayConfig) -> Unit`.
- Modify: `SettingsViewModel.kt` (`SettingsUiState` adds `remote: RemoteSettingsUiState`) and `SettingsScreen.kt` (wiring).
- Tests:
  - New `DT/remote/RelayCheckTest.kt` and `DT/ui/settings/RemoteAccessSettingsTest.kt`.
  - Update `SettingsRegistryTest` (the order at :18), `SettingsNarrowTest` and `NarrowWidthsTest`.

**Interfaces:**
- Consumes: Task 3 `Settings.remoteRelay` and `desktopRelay`.
- Produces:
  - `class RelayCheck(client: HttpClient = …, timeout: Duration = 5.seconds)` with `suspend fun check(url: String): RelayCheckResult`.
  - `sealed interface RelayCheckResult { Ok; NotHttps; Unreachable(message) }`.
  - The check is an HTTP GET to `<url without trailing slash>/ping`; 200 means Ok, anything else is Unreachable. The `/ping` path is iroh-relay's probe path; check it against the iroh-relay docs while implementing, and record it in the report.
  - Saving custom: `check` → Ok → `onRemoteRelay(RelayConfig.Custom(listOf(url)))` → toast.

- [ ] **Step 1: Failing tests:**
  - RelayCheck against a local `HttpServer`: `ping200Ok`, `pingNot200Fails`, `timeoutFails`, `httpRejected`.
  - Scene tests:
    - Radio Public/Custom: Custom expands the URL row with `layoutSpring()`.
    - "Checking…" while checking.
    - The error line shows and the setting is unchanged.
    - Under a debug build, the radios are disabled and the note shows.
  - Narrow 360/520/700/1000: the URL field and button stack at 360, and "Use this relay" stays inside the window.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*RelayCheckTest*' --tests '*RemoteAccessSettingsTest*' --tests '*SettingsRegistryTest*' --tests '*SettingsNarrowTest*' --tests '*NarrowWidthsTest*' …`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(settings): Remote access category with the relay choice`.

### Task 5: Linked devices in Settings (rows A)

**Files:**
- `D/ui/settings/RemoteAccessSection.kt` (the Linked devices half).
- `D/remote/RemoteDeviceStore.kt`: `fun rename(id: PeerId, name: String)`.
- `D/remote/RemoteDevices.kt`:
  - `fun rename(hardwareSerial, name)`.
  - `suspend fun remove(hardwareSerial): String`: `sendForget` when Up, then `store.remove`; returns "<name> removed."
- `SettingsViewModel` (the linked list state from `store.devices` + bridge status, reusing `RemoteInfo`) and `SettingsActions` (`onRemoteConnect`, `onRemoteDisconnect`, `onRemoteRename`, `onRemoteRemove`).
- Tests: `DT/remote/RemoteDeviceStoreTest.kt`, `RemoteAccessDisconnectTest.kt`, `RemoteAccessSettingsTest.kt`, the narrow tests.

**Interfaces:**
- Consumes:
  - From the disconnect PR: `RemoteDevices.connect`, `disconnect`, `notConnectedLine(info, now)` (`D/ui/devices/NotConnectedSection.kt`), `seenAgo`, `remoteChip` texts.
  - From Task 3: `sendForget`.
- Produces: `internal fun linkedStatusLine(info: RemoteInfo, now: Long): String`:
  - Up → "Connected · direct" or "Connected · relay" (from `info.path`).
  - Busy → "In use by <computer>".
  - Parked or off → `notConnectedLine`.
  - Otherwise "Not reachable · seen <seenAgo>".
- Row:
  - Kind icon, name, status line.
  - Main action: `TextButton("Disconnect")` when Up; `OutlinedButton("Connect")` → "Connecting…" when parked or off; none when Not reachable or Busy.
  - ⋮ menu: "Rename…" (inline field: Enter saves, Esc cancels, blank keeps the old name) and "Remove…" (the dialog copy in Global Constraints).
  - Rows leaving or arriving animate their height.

- [ ] **Step 1: Failing tests:**
  - `renamePersists`.
  - `blankRenameKeepsName`.
  - `removeReachableSendsForget`.
  - `removeUnreachableOnlyLocal`.
  - `linkedStatusLines`: one per state.
  - Scene tests:
    - The Disconnect → Connect swap.
    - Rename via Enter.
    - The Remove dialog text for reachable and for not reachable.
  - Narrow tests: the main action and ⋮ stay inside the window at 360.
- [ ] **Step 2: Run** the focused tests. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the focused tests, then `ui.settings.*` and `remote.*`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(settings): linked remote devices with connect, rename and remove`.

### Task 6: MCP list_devices marks remote devices

**Files:**
- `D/agent/AgentDto.kt:21-37`: `DeviceDto.connection: String? = null`.
- `D/agent/AgentCaptures.kt:94-115`: `"remote"` when `Device.remote != null` or the serial matches a record's `adbSerial`; `"wifi"` for TCP; `"usb"` otherwise. A remote device's `name` uses the record name.
- Tests: `DT/agent/AgentCapturesTest.kt`, `ToolNamesTest.kt`.

**Interfaces — Produces:**
- The `connection` field.
- `ToolNamesTest` asserts that no tool name contains "link", "relay", "forget" or "remote".

- [ ] **Step 1: Failing tests:**
  - `remoteDeviceListedAsRemote`.
  - `usbAndWifiConnections`.
  - `noRemoteAccessTools`.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests 'com.programmersbox.scrcpyviewer.agent.*' …`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(agent): list_devices says which devices are remote`.

### Task 7: Kadb and the pairing receiver (no-cable groundwork)

**Files:**
- `settings.gradle.kts`: the JitPack repo, limited to the one group.
- `gradle/libs.versions.toml`: `kadb-android`.
- `companion-core/build.gradle.kts`: `implementation(libs.kadb.android)`.
- `companion/build.gradle.kts` and `companion-wear/build.gradle.kts`: packaging excludes `META-INF/LICENSE.md`, `META-INF/NOTICE.md`, `META-INF/versions/9/OSGI-INF/MANIFEST.MF`.
- `companion-core/src/main/AndroidManifest.xml`: receiver `com.programmersbox.scrcpyviewer.capture.remote.PairCodeReceiver`, `exported="false"`, with an empty stub class.
- Test: `companion/src/test/.../ManifestTest.kt`.

- [ ] **Step 1: Failing tests:**
  - `pairCodeReceiverIsPrivate`.
  - `noBootOrSecureSettings`: the manifest holds neither `RECEIVE_BOOT_COMPLETED` nor `WRITE_SECURE_SETTINGS`.
- [ ] **Step 2: Run** `:companion:testDebugUnitTest --tests '*ManifestTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same test. Expected: PASS. Then `:companion:assembleDebug :companion-wear:assembleDebug` → BUILD SUCCESSFUL, and the GMS grep on `:companion-wear:dependencies` → no output.
- [ ] **Step 5: Commit** `build(companion): add Kadb for turning on remote debugging`.

### Task 8: AdbTurnOn, the one-shot logic

**Files:**
- Create: `CC/restore/AdbTurnOn.kt`.
- Modify: `CC/RemoteStores.kt` (`RemotePrefs.adbPaired: Boolean = false`).
- Test: `companion-core/src/test/.../restore/AdbTurnOnTest.kt`.

**Interfaces — Produces:**
- `interface SelfAdb`:
  - `suspend fun pairingPort(): Int?` and `suspend fun connectPort(): Int?` (own address only).
  - `suspend fun pair(port: Int, code: String): Boolean`.
  - `suspend fun tcpip(port: Int)`.
  - `suspend fun adbListening(): Boolean`.
- `sealed interface TurnOnState`: `Idle`, `WaitingForWirelessDebugging`, `WaitingForCode(problem: String?)`, `TurningOn`, `On`, `Failed(message: String)`, `Unsupported`.
- `class AdbTurnOn(adb: SelfAdb, prefs: RemotePrefs, sdk: Int, scope: CoroutineScope, poll: Duration = 2.seconds, giveUpAfter: Duration = 2.minutes)`:
  - `val state: StateFlow<TurnOnState>`.
  - `fun start()`, `fun cancel()`, `fun code(code: String)`.
- The flow:
  - If `adbListening()` → `On`.
  - If `sdk < 30` → `Unsupported`.
  - Poll for `connectPort()`. When it appears:
    - If paired → `tcpip(5555)`, then poll `adbListening()` (10 s).
    - Otherwise → `WaitingForCode`. `code` calls `pair(pairingPort, code)`; on false → `WaitingForCode(wrong-code copy)`; on success it sets `prefs.adbPaired = true` and continues.
  - A `tcpip` that fails with paired = true, but auth fails → set `adbPaired = false` and go to `WaitingForCode`.

- [ ] **Step 1: Failing tests (fake SelfAdb, virtual time):**
  - `alreadyListeningIsOn`.
  - `android10Unsupported`.
  - `pairsThenTurnsOn`.
  - `wrongCodeAsksAgain`.
  - `pairedSkipsCode`.
  - `lostPairingAsksAgain`.
  - `tcpipReplyNotTrusted`: tcpip throws, but 5555 listens → `On`.
  - `givesUpWhenWirelessDebuggingNeverAppears` → `Failed` after 2 min.
  - `cancelStopsWithoutWrites`.
- [ ] **Step 2: Run** `:companion-core:testDebugUnitTest --tests '*AdbTurnOnTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(companion): turn on network adb without a cable`.

### Task 9: Android glue and the screens

**Files:**
- Create: `CC/restore/AndroidSelfAdb.kt`:
  - NSD discovery of both services.
  - Own-address filter via `ConnectivityManager` link addresses.
  - A Kadb key stored in `remoteDir(context)`.
  - `adbListening` = connect to `127.0.0.1:5555`.
- Create: `CC/restore/PairNotification.kt`:
  - Channel "Remote access setup".
  - `RemoteInput` key `pair_code`, label "Pairing code".
  - `FLAG_MUTABLE` intent to `PairCodeReceiver`.
- Implement `PairCodeReceiver` (`goAsync`, then `adbTurnOn(context).code(code)`).
- `CC/RemoteText.kt`: `turnOnLines(state, kind): TurnOnLines`, with the copy in Global Constraints.
- `CC/RemoteStatus.kt`: `RemoteView.turnOn`.
- Phone/tablet: `companion/.../RemoteCards.kt` status card. Add the button, and a steps card that folds open with `animateContentSize` and crossfading lines. "Open Developer options" sends `Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS`, falling back to `ACTION_DEVICE_INFO_SETTINGS`.
- Watch: `companion-wear/.../RemotePage.kt`. A "Turn on" button and short lines; it fits round screens.
- `MainActivity` asks for `POST_NOTIFICATIONS` before starting, the way capture does.
- Desktop: `D/ui/devices/DeviceMotion.kt` (the `ADB_OFF` row gets the hint line).
- Tests: `RemoteTextTest` (`turnOnLinesTexts`), companion Robolectric `RemoteSectionTest` (the button shows when adb is off and is disabled on API 29), `WearHomeTest` (the watch turn-on fits), desktop `DeviceMotionTest` (hint).

- [ ] **Step 1: Failing tests** as listed.
- [ ] **Step 2: Run** them. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `:companion-core:testDebugUnitTest`, `:companion:testDebugUnitTest`, `:companion-wear:testDebugUnitTest` and `:composeApp:jvmTest --tests '*DeviceMotionTest*'`. Expected: PASS. Then `:companion:assembleDebug :companion-wear:assembleDebug`.
- [ ] **Step 5: Emulator check, if an emulator is free.** Never touch the physical devices.
  - On an API 34 phone emulator, open Developer options › Wireless debugging and pair with the shown code.
  - Then `adb -s emulator-XXXX shell getprop service.adb.tcp.port` → 5555.
  - Screenshot each state.
- [ ] **Step 6: Commit** `feat(companion): Turn on remote debugging on phone, tablet and watch`.

### Task 10: README, spec, suites

**Files:**
- `README.md`: a new `### Remote access` under Features, after Devices (:26). It covers:
  - What it is.
  - Install the companion (Settings › Tools download, or Install from Devices).
  - Link on the cable or with a code (the match code, "Allow debugging?").
  - Connect / Disconnect / "Not connected".
  - Relay: public vs custom, and running your own `iroh-relay` (link to the iroh docs, not copied steps).
  - No cable: Turn on remote debugging (Android 11+, Wi-Fi for that step, once per restart). On Android 10, plug in once.
  - Privacy: end-to-end encrypted, the relay sees only encrypted traffic.
  - Watch notes.
  - Agents can only see remote devices.
- Spec §5.9: append the decisions (rows A, relay pushed via `SetRelay` and `UsbLink.relayUrls`, `/ping` check, About line, remove-when-unreachable copy, no-cable turn-on moved from 5.6; enterprise relay and automatic restore on hold until after main).

- [ ] **Step 1: Run** these one after the other: `:composeApp:jvmTest`, `:remote-protocol:test`, `:companion-core:testDebugUnitTest`, `:companion:testDebugUnitTest`, `:companion-wear:testDebugUnitTest`. Expected: green, apart from known flakes (InAppTraceTest, AgentServerTest, AppShutdownTest).
- [ ] **Step 2: GMS check.** `./gradlew :companion-wear:dependencies --configuration releaseRuntimeClasspath | grep -iE "gms|play-services|horologist"`. Expected: no output.
- [ ] **Step 3: Commit** `docs: remote access in the README; spec 5.9 decisions`.

After this PR merges, the controller runs the whole-branch review of `feat/remote-access` against `main` (the last item of sub-PR 8). Sub-PR 6 and the enterprise relay are on hold until after `feat/remote-access` merges to main.
