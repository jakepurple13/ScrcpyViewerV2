# Remote access, sub-PR 3: desktop plumbing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The desktop keeps a linked phone reachable as `127.0.0.1:<port>`, shows it in the Devices list as a Remote link
(its own row, or a third badge on the phone's merged USB + Wi-Fi row), and mirrors it with its own options, starting
from a built-in Remote (low data) preset.

**Architecture:** `RemoteDeviceStore` keeps linked devices and the desktop's iroh identity. `RemoteBridge` binds one
iroh endpoint, keeps one link per enabled device, and serves a `ServerSocket` on each device's fixed local port that
pipes every accepted socket to a new stream. `RemoteConnector` runs `adb connect 127.0.0.1:<port>` when a link comes up.
`RemoteDirectory` turns store + bridge status into `RemoteInfo` per adb serial, which `DeviceTracker` attaches to
`Device.remote`, so every consumer (rows, mirror, tray, telemetry) sees one annotated list. `RemoteSetupClient` links a
plugged-in phone over the companion's setup socket; a right-click item exposes it until sub-PR 4's card replaces it.

**Tech Stack:** Kotlin/JVM, Compose Desktop, Koin annotations, kotlinx.serialization, `:remote-protocol`
(`RemoteTransport`, `IrohTransport`, `ControlChannel`, `pipe`, `LocalSetup`), its `InMemoryTransport` test fixture.

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md` (sections 3, 5.1 Desktop, 5.3 step 2, 5.7).
Row design approved by the user 2026-12-03: https://claude.ai/artifact/2GBfaytDXMekk8oJdLFYng (memory
`remote-row-decisions`).

## Global Constraints

- Branch `remote/desktop` off `feat/remote-access`; PR into `feat/remote-access`. Nothing here is behind a runtime flag.
- Relay: `RelayConfig.Public` (Settings › Remote access with a custom relay is sub-PR 8).
- ALPN for links: `ALPN_REMOTE`. Device Hello arrives first on the control stream (companion `RemoteAccessCore`).
- Remote options key: `remote:<hardware serial>`; USB and Wi-Fi keep sharing options by hardware serial.
- Remote (low data) preset: `video-bit-rate` = `2M`, `max-fps` = `30`, `max-size` = `1024`. First built-in preset;
  can't be deleted or edited; beats the global `defaultPresetId` for a remote key's first working set.
- Link order everywhere (Mirror main part, double-click, tray, MCP): USB, then Wi-Fi, then Remote. Arrow and
  right-click list every link that's up; the pick is one-time.
- Badges: USB icon, Wi-Fi badge with IP, Remote badge (globe icon, word "Remote", tertiary container). Narrow: the
  Wi-Fi badge drops its IP first, then Remote drops its word.
- Remote link down while another link is up: the Remote badge slides away. Every link down: the row stays greyed,
  "Not reachable · seen N min ago" (or "Remote access off" when disabled), Mirror disabled, sorted below reachable rows.
- No Wi-Fi button or "Connect over Wi-Fi" on a phone without a cable; `isOnWifi()` never counts a remote link.
- Setup over USB: START `RemoteAccessService` with a fresh `EXTRA_SETUP_NONCE`, `pm grant <pkg>
  android.permission.POST_NOTIFICATIONS` on SDK 33+, `adb forward tcp:0 localabstract:scrcpyvwr_remote_setup`, retry the
  socket for 10 s, refuse an answer whose nonce differs. The first dial of a fresh device id often fails: redial.
- Repo `CLAUDE.md`: every size change uses `layoutSpring()`, `LocalReduceMotion`, narrow tests at 360/520/700/1000 dp,
  pass `motion` explicitly in tests, wide screenshots unchanged.
- Gradle: `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`, one build at a time.
- Every `runBlocking` test returns `: Unit`.

## Review Focus

1. A phone plugged in over USB while its remote link is up: one row, Mirror uses USB with the shared options, Mirror
   over Remote uses `remote:<serial>` options. (Task 1 `remoteJoinsUsbRow`, Task 7 `mirrorMenuListsAllLinksInOrder`.)
2. adb still lists `127.0.0.1:<port>` as offline after the link comes back: the connector connects again.
   (Task 5 `reconnectsWhenAdbShowsOffline`.)
3. A device's local port is taken by another program: that device is Down with a reason; the others keep working.
   (Task 4 `portInUseIsDownNotFatal`.)
4. The link drops mid-mirror: open local sockets close so scrcpy ends, and the bridge redials with backoff, not in a
   tight loop. (Task 4 `linkDropClosesSocketsAndBacksOff`.)
5. A phone relinked (new device id, same hardware serial): the store replaces the old record and keeps its port, so
   its adb serial and options stay. (Task 3 `relinkKeepsPort`.)

---

### Task 1: Remote links on `Device`

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/adb/Device.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/adb/DeviceTracker.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DevicesViewModel.kt` (`isOnWifi`, `wifiDevices`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/telemetry/Connection.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/MirrorWindow.kt:527` and `ui/mirror/MirrorController.kt:177`, `ui/devices/SimpleDevicePane.kt:210-262`, `ui/devices/DevicesScreen.kt:626`, `ui/devices/DeviceMotion.kt:272`
- Modify: `composeApp/build.gradle.kts` (`jvmMain`: `implementation(project(":remote-protocol"))`; `jvmTest`: its test fixtures)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/adb/RemoteDeviceTest.kt`

**Interfaces:**
- Produces (package `adb`):
  - `data class RemoteInfo(val peer: PeerId, val name: String, val hardwareSerial: String, val kind: DeviceKind, val enabled: Boolean, val reachable: Boolean, val lastSeen: Long?, val path: LinkPath?, val busyWith: String? = null)`
  - `Device.remote: RemoteInfo? = null` (new last constructor parameter)
  - `val Device.isWifi: Boolean` = `isTcp && remote == null`
  - `Device.optionsKey()`: `remote:<hardwareSerial>` when `remote != null`, else as today
  - `fun Device.phoneKey(): String` = `remote?.hardwareSerial ?: optionsKey()` (merging identity)
  - `const val REMOTE_OPTIONS_PREFIX = "remote:"`
  - `DeviceTracker(..., remotes: StateFlow<Map<String, RemoteInfo>> = MutableStateFlow(emptyMap()))`: `devices` attaches
    `remotes[serial]`, and appends a placeholder `Device(serial, DeviceState.Offline, rawState = "not reachable", model = info.name, product = null, transportId = null, isTcp = true, remote = info)` for each key adb doesn't list.
  - `connectionOf(serial, isTcp, remote: Boolean = false)` returns `"remote"` first when `remote`.

Every `isTcp` use listed above that means "on Wi-Fi" becomes `isWifi`; `MirrorWindow` details and `SimpleDevicePane`'s
link label say "Remote" for a remote device.

- [ ] **Step 1: Write the failing tests** in `RemoteDeviceTest`:
  - `remoteOptionsKeyIsPrefixed`: a `127.0.0.1:41000` device with `remote = info(hardwareSerial = "3A28")` has
    `optionsKey() == "remote:3A28"` and `phoneKey() == "3A28"`; without `remote`, `optionsKey()` is unchanged.
  - `remoteIsNotWifi`: `isWifi` false for it; `isOnWifi(usb, listOf(usb, remote))` false.
  - `trackerAttachesRemoteInfo`: a fake `AdbClient` listing `127.0.0.1:41000 device` plus `remotes` with that key →
    `devices.value.single().remote == info`.
  - `trackerListsUnreachableRemote`: `remotes` has `127.0.0.1:41001` that adb doesn't list → a placeholder with
    `state == DeviceState.Offline`, `rawState == "not reachable"`, `remote.reachable == false`.
  - `telemetrySaysRemote`: `connectionOf("127.0.0.1:41000", isTcp = true, remote = true) == "remote"`.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*RemoteDeviceTest*'` — Expected: compile FAIL (`RemoteInfo` unresolved).
- [ ] **Step 3: Implement** the Interfaces block; replace the listed `isTcp` uses. `DeviceTracker` combines its merged list with `remotes` (`combine(...).stateIn(scope, Eagerly, ...)`).
- [ ] **Step 4: Run** the test class, then `:composeApp:jvmTest --tests '*Device*'` — Expected: PASS, no regressions in `MergedDevicesTest`, `DevicesViewModelTest`, `DeviceTrackerTest`.
- [ ] **Step 5: Commit** `feat(remote): remote links on Device, never counted as Wi-Fi`

### Task 2: Built-in Remote (low data) preset

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/presets/Preset.kt`, `presets/PresetStore.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/state/DeviceOptionsStore.kt` (`flowFor`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/presets/PresetsScreen.kt` (hide Edit and Delete for built-ins; a "Built-in" label)
- Test: `presets/PresetStoreTest.kt`, `state/DeviceOptionsStoreTest.kt`, `ui/presets/PresetsScreenTest.kt` (or the existing presets scene test)

**Interfaces:**
- Produces: `Preset.builtIn: Boolean` (`@Transient`, default false); `object BuiltInPresets { const val REMOTE_LOW_DATA_ID = "builtin-remote-low-data"; val remoteLowData: Preset; val all: List<Preset> }`.
- `PresetStore.presets` = built-ins first, then the file's presets; built-ins are never written. `delete`, `upsert`
  and `upsertAll` ignore a built-in id; `duplicate` of a built-in makes an ordinary preset; `isNameTaken` counts
  built-ins; `setDefault` may name a built-in.
- `DeviceOptionsStore.flowFor(key)`: a key starting with `REMOTE_OPTIONS_PREFIX` seeds from `remoteLowData`
  (`basePresetId = REMOTE_LOW_DATA_ID`), ignoring `defaultPresetId`.

- [ ] **Step 1: Write the failing tests:** `builtInComesFirstAndIsNotSaved` (file JSON has no built-in id),
  `builtInCannotBeDeletedOrOverwritten`, `duplicateOfBuiltInIsEditable` (copy `builtIn == false`),
  `remoteKeyStartsFromLowData` (`workingSet("remote:3A28").value` has `video-bit-rate=2M`, `max-fps=30`,
  `max-size=1024`, base id `REMOTE_LOW_DATA_ID`, with a different global default set), `usbKeyStillUsesDefault`, and a
  scene test `builtInPresetHasNoDelete` at 1000 dp (no "Delete" node for it, "Built-in" shown).
- [ ] **Step 2: Run** them — Expected: FAIL (`BuiltInPresets` unresolved).
- [ ] **Step 3: Implement** the Interfaces block.
- [ ] **Step 4: Run** `:composeApp:jvmTest --tests '*Preset*' --tests '*DeviceOptionsStore*'` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(presets): built-in Remote (low data) preset for remote links`

### Task 3: `RemoteDeviceStore` and the desktop identity

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteDeviceStore.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteDeviceStoreTest.kt`

**Interfaces:**
- `@Serializable data class RemoteDeviceRecord(val id: PeerId, val name: String, val hardwareSerial: String, val kind: DeviceKind, val edition: Edition, val port: Int, val enabled: Boolean = true, val linkedAt: Long, val lastSeen: Long? = null)` with `val adbSerial get() = "127.0.0.1:$port"`.
- `class RemoteDeviceStore(file: Path, clock: () -> Long = System::currentTimeMillis, portFree: (Int) -> Boolean = ::localPortFree)`:
  `devices: StateFlow<List<RemoteDeviceRecord>>`, `add(id, hello: RemoteControl.Hello, hardwareSerial): RemoteDeviceRecord`,
  `remove(id)`, `setEnabled(id, on)`, `touch(id, at)`, `byAdbSerial(serial): RemoteDeviceRecord?`. `JsonFile` at
  `<dataDir>/remote-devices.json`.
- Ports: `REMOTE_PORTS = 41000..41999`; `add` picks the lowest port no record uses and `portFree` accepts.
- `add` with a known `hardwareSerial` (relink) replaces that record's id, name, kind and edition and keeps its port
  and `linkedAt`; with a known id, renames.
- `class DesktopIdentityStore(file: Path)`: `loadOrCreate(): SecretIdentity`, `JsonFile(ownerOnly = true)` at
  `<dataDir>/remote-identity.json` holding the 32 secret bytes as base64.

- [ ] **Step 1: Write the failing tests:** `addAssignsLowestFreePort` (41000, then 41001; `portFree` refusing 41002
  skips it), `persistsAcrossInstances`, `relinkKeepsPort`, `removeFreesPort`, `touchUpdatesLastSeen`,
  `byAdbSerialFindsRecord`, `identityIsStableAndOwnerOnly` (same bytes twice; POSIX perms `rw-------` where supported).
- [ ] **Step 2: Run** `--tests '*RemoteDeviceStore*'` — Expected: FAIL (unresolved).
- [ ] **Step 3: Implement**; register both in `di/AppModule.kt` `StorageModule` as `@Singleton`.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): desktop store for linked devices and its identity`

### Task 4: `RemoteBridge`

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteBridge.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteBridgeTest.kt`

**Interfaces:**
- `sealed interface BridgeStatus { Connecting; data class Up(val path: LinkPath, val since: Long); data class Down(val reason: String, val since: Long); data class Busy(val computer: String); Off }`
- `class RemoteBridge(transport: RemoteTransport, identity: SecretIdentity, scope: CoroutineScope, relay: RelayConfig = RelayConfig.Public, backoff: List<Duration> = listOf(1.s, 2.s, 5.s, 10.s, 30.s, 60.s), helloTimeout: Duration = 10.s, clock: () -> Long)`
  - `status: StateFlow<Map<PeerId, BridgeStatus>>`
  - `fun follow(devices: Flow<List<RemoteDeviceRecord>>)`: runs one worker per enabled record; a removed or disabled
    record's worker stops, its sockets close, its status becomes `Off`.
  - `suspend fun sendDisable(peer: PeerId): Boolean` (sends `RemoteControl.Disable` on the live control channel).
  - `fun close()`.
- Worker: bind `ServerSocket(port, 50, InetAddress.getLoopbackAddress())` (failure → `Down("Port <n> is in use")`, retry
  on the backoff); dial with `connect(peer, alpn = ALPN_REMOTE)`, `openControl`, wait `helloTimeout` for `Hello` →
  `Up(link.path.value)`, backoff index reset. `Busy(name)` → status `Busy`, close link, retry after the last backoff
  step. `EndSession` or link closed → `Down(reason)`, close every piped socket, next backoff step. Accepted socket while
  Up → `pipe(link.openStream(), socket)` in the worker scope; while not Up → close the socket at once and dial now.

- [ ] **Step 1: Write the failing tests** with `InMemoryTransport` and a fake device side (`incoming()` → send Hello,
  accept streams, echo bytes):
  - `pipesBytesBothWays` (write 64 KiB to `127.0.0.1:port`, read it back), `statusGoesUpAfterHello`,
  - `linkDropClosesSocketsAndBacksOff` (`transport.cut`: open socket gets EOF, status `Down`, at most 2 dials in the
    first 1.5 s with `backoff = [1.s, 2.s]`),
  - `busyIsReported`, `portInUseIsDownNotFatal` (occupy one port; the other device still `Up`),
  - `disabledRecordStopsWorker` (status `Off`, port free again), `sendDisableReachesDevice`.
- [ ] **Step 2: Run** `--tests '*RemoteBridge*'` — Expected: FAIL (unresolved).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** — Expected: PASS; run 3 times to check timing stability.
- [ ] **Step 5: Commit** `feat(remote): bridge local ports to remote links`

### Task 5: `RemoteDirectory`, `RemoteConnector`, wiring

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteDirectory.kt`, `remote/RemoteConnector.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/di/AppModule.kt` (new `RemoteModule` in the root includes; `DeviceTracker` gets `directory.infos`)
- Test: `remote/RemoteDirectoryTest.kt`, `remote/RemoteConnectorTest.kt`

**Interfaces:**
- `class RemoteDirectory(store: RemoteDeviceStore, bridge: RemoteBridge, scope)`: `infos: StateFlow<Map<String, RemoteInfo>>`
  keyed by `adbSerial`; `reachable = status is Up`; `path` from `Up`; `busyWith` from `Busy`; `lastSeen` = record's.
  It calls `store.touch(id, now)` when a device goes Up and when it leaves Up.
- `class RemoteConnector(wireless: WirelessAdb, bridge: RemoteBridge, store: RemoteDeviceStore, devices: StateFlow<List<Device>>, scope, retryDelay: Duration = 2.s)`:
  on a device's status becoming `Up`, `wireless.connect(adbSerial)` unless adb lists it as `DeviceState.Device`; while
  `Up` and adb lists it `Offline` for `retryDelay`, connect again; on a record removed or disabled,
  `wireless.disconnect(adbSerial)`.
- DI: `RemoteModule` provides `RemoteTransport` (`IrohTransport()`), `DesktopIdentityStore`, `RemoteBridge` (`follow(store.devices)`,
  `createdAtStart = true`), `RemoteDirectory`, `RemoteConnector`. `FakeAppKoin` gets an `InMemoryTransport` binding.

- [ ] **Step 1: Write the failing tests:** `infoFollowsBridgeStatus`, `touchesLastSeenOnUpAndDown`,
  `connectsWhenLinkComesUp`, `reconnectsWhenAdbShowsOffline`, `skipsConnectWhenAlreadyListed`,
  `disconnectsRemovedDevice` (fake `WirelessAdb` recording calls).
- [ ] **Step 2: Run** `--tests '*RemoteDirectory*' --tests '*RemoteConnector*'` — Expected: FAIL.
- [ ] **Step 3: Implement** and wire DI.
- [ ] **Step 4: Run** them plus `--tests '*FakeAppKoin*' --tests '*AppModule*'` (Koin verify) — Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): connect adb to linked devices and annotate them`

### Task 6: `RemoteSetupClient` and the end-to-end probe

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteSetupClient.kt`
- Test: `remote/RemoteSetupClientTest.kt`, `remote/LiveRemoteDesktopProbeTest.kt` (gated on `REMOTE_PROBE_SERIAL`)

**Interfaces:**
- `sealed interface SetupResult { data class Linked(val record: RemoteDeviceRecord); data class Failed(val message: String) }`
- `class RemoteSetupClient(adb: AdbClient, store: RemoteDeviceStore, desktopId: PeerId, computerName: () -> String, nonce: () -> String = { UUID.randomUUID().toString() }, retryFor: Duration = 10.s, connectSocket: (Int) -> Socket = { Socket("127.0.0.1", it) })`
  - `suspend fun link(device: Device): SetupResult`: `adb tcpip 5555` is not here (sub-PR 4 step 1). Starts the service
    (`am start-foreground-service -n com.programmersbox.scrcpyviewer.capture/.remote.RemoteAccessService -a
    com.programmersbox.scrcpyviewer.capture.remote.START --es <EXTRA_SETUP_NONCE> <nonce>`), grants
    POST_NOTIFICATIONS on SDK ≥ 33 (failure ignored), forwards, sends `UsbLink`, checks `UsbLinked.nonce`, stores with
    `hardwareSerial = device.info?.serialNo ?: device.serial`, removes the forward in `finally`.
  - `suspend fun disable(device: Device): Boolean` and `suspend fun forget(device: Device): Boolean` over the setup socket.
- Copy for `Failed`: "The companion app didn't answer. Open it once on the phone, then try again." (no answer),
  "Another app answered for the companion. Remote access wasn't set up." (nonce mismatch), "Remote access needs a
  64-bit phone." (the companion's own `Done(false, …)` message is shown as it is).

- [ ] **Step 1: Write the failing tests** with a scripted `AdbClient` and a local `ServerSocket` playing the companion:
  `linkStoresDevice`, `wrongNonceIsRefused` (nothing stored), `retriesUntilSocketAnswers` (answers on the 3rd try),
  `noAnswerFails`, `forwardIsRemovedOnFailure`, `notificationsGrantedOnSdk33`.
- [ ] **Step 2: Run** `--tests '*RemoteSetupClient*'` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Write** `LiveRemoteDesktopProbeTest.linksBridgesAndRunsShell`: skipped unless `REMOTE_PROBE_SERIAL`;
  `adb tcpip 5555`, real `IrohTransport`, temp-dir stores, `link`, `RemoteBridge` + `RemoteConnector` with a real
  `WirelessAdb`, wait ≤ 90 s for `127.0.0.1:<port>` in state Device, `adb -s 127.0.0.1:<port> shell echo ok` == "ok",
  then `forget`, `adb disconnect`, `adb usb`.
- [ ] **Step 5: Run** unit tests — PASS; run the probe on the S6003L (`REMOTE_PROBE_SERIAL=MBX6P240401889`) — PASS.
- [ ] **Step 6: Commit** `feat(remote): link a plugged-in phone over the setup socket`

### Task 7: Remote in the Devices list

**Files:**
- Modify: `ui/devices/DeviceLinks.kt` (`LinkedDevice.remote`), `ui/devices/LinkChip.kt` (Remote badge), `ui/devices/MirrorSplitButton.kt` (menu), `ui/devices/DevicesScreen.kt` (right-click, sort, not-reachable row, setup/turn-off items), `ui/devices/SimpleDevicePane.kt` (facts, preset line, Wi-Fi button), `ui/devices/DevicesViewModel.kt` (actions), `ui/NarrowWidthsTest.kt`
- Test: `ui/devices/MergedDevicesTest.kt`, `ui/devices/DeviceLinksTest.kt`, `ui/devices/DevicesNarrowTest.kt`, `ui/devices/RemoteRowTest.kt`

**Interfaces:**
- `LinkedDevice(usb: Device?, wifi: Device?, remote: Device? = null)`; `links: List<Device>` in order USB, Wi-Fi, Remote;
  `primary` = first ready in that order, else first present; `key` = `usb?.optionsKey() ?: wifi?.optionsKey() ?: remote!!.phoneKey()`;
  `reachable` = any link in state Device.
- `linkDevices`: a remote entry joins the USB or Wi-Fi phone whose `phoneKey()` matches (else stands alone); the Wi-Fi
  pass uses `isWifi`. Rows with no reachable link sort after the others, keeping their relative order.
- `DevicesViewModel.setUpRemote(serial)` (runs `adb -s <serial> tcpip 5555`, waits for the USB entry to return, calls `RemoteSetupClient.link`, then snackbar "Remote access is on for
  <name>." or the `Failed` message) and `turnOffRemote(serial)` (`disable` over USB when plugged in, else
  `bridge.sendDisable`; then `store.setEnabled(id, false)`).
- Right-click: USB row with no remote record → "Set up remote access"; any row with an enabled remote record → "Turn
  off remote access". Sub-PR 4's card replaces the first.

Behaviour (approved mockup): Remote badge after Wi-Fi, sliding in and out on `layoutSpring()` (fade on reduce motion);
Wi-Fi badge drops its IP below the width where the name would get less than 40 px, then Remote drops its word. Split
Mirror shows when 2+ links are up; menu lists each link that's up, Remote with "Direct link" or "Through a relay" and
"Remote (low data) preset" (the base preset's name of the `remote:` working set). Details: a Remote fact ("Remote ·
direct" / "Remote · relay"); the Preset line shows the working set of `primary`. Not-reachable row: grey dot, text
"Not reachable · seen <n> min ago" (`lastSeen`, "never" when null) or "Remote access off" when `enabled == false`,
Mirror disabled. "In use by <computer>" when `busyWith != null`. No Wi-Fi button without USB.

- [ ] **Step 1: Write the failing tests:**
  - `DeviceLinksTest`: `remoteJoinsUsbRow`, `remoteJoinsWifiOnlyRow`, `remoteAloneIsOwnRow`,
    `primaryOrderUsbWifiRemote`, `unreachableSortsLast`.
  - `MergedDevicesTest`: `remoteBadgeSlidesInAndOut` (width strictly between, then settled; `motion = true`),
    `mirrorMenuListsAllLinksInOrder` (USB checked, Wi-Fi, Remote with preset name), `doubleClickUsesUsb`,
    `presetLineFollowsPrimary` (remote-only row shows "Remote (low data)").
  - `RemoteRowTest`: `notReachableRowDisablesMirror`, `disabledRowSaysRemoteAccessOff`, `busyRowSaysInUse`,
    `noWifiButtonWithoutCable`, `setUpItemOnlyOnUsbRow`.
  - `DevicesNarrowTest`: all three badges at 360/520/700/1000 dp: name ≥ 40 px, Mirror inside the window; at 360 the
    IP is gone first.
- [ ] **Step 2: Run** `--tests '*DeviceLinks*' --tests '*MergedDevices*' --tests '*RemoteRow*' --tests '*DevicesNarrow*'` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** them, then `:composeApp:jvmTest` whole, then `-Pscreenshots` wide renders compared with the
  feature branch (unchanged for rows without remote) — Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): Remote badge and rows in the Devices list`

### Task 8: Hand test and PR

- [ ] Run the app (`-PdevLabel="Remote desktop"`), plug in the S6003L with the companion, right-click → Set up remote
  access. Unplug: the row keeps its Remote badge; mirror over
  Remote uses the low-data preset. Ask the user to hand test.
- [ ] Push `remote/desktop`, open the PR into `feat/remote-access` with the deferred list and hand-test notes.
