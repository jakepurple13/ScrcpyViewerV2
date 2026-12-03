# Remote companion (sub-PR 2) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The companion app can be linked to a computer over USB and then serves that computer's adb connections
over iroh from anywhere, with a notification and End session now while a computer is connected.

**Architecture:** Split the companion into a `companion-core` Android library (capture code moved as is, plus the new
remote-access code) and the `companion` app (UI). The remote logic is plain Kotlin over `RemoteTransport`
(`RemoteAccessCore`, stores, setup handler), so it is unit-tested on the JVM with `InMemoryTransport`. Only thin
Android shells (`RemoteAccessService`, `LocalSetupServer`) touch the platform. A gated live probe checks the whole
path on an emulator.

**Tech Stack:** Kotlin, Android (AGP, minSdk 29), `computer.iroh:iroh-android:1.2.0`, `:remote-protocol`
(PR #129), kotlinx.coroutines, kotlinx.serialization.

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md` (sections 3, 5.1 Companion, 5.3, 5.5, 5.10,
6), with `docs/superpowers/specs/2026-12-03-remote-access-spike-report.md`. Sub-PR list: item 2 of "Later plans" in
`docs/superpowers/plans/2026-12-03-remote-access-spikes.md`.

## Global Constraints

- Branch `remote/companion` off `feat/remote-access`; PR into `feat/remote-access`. Nothing reaches `main`.
- applicationId stays `com.programmersbox.scrcpyviewer.capture`; versionCode formula unchanged; minSdk 29,
  targetSdk 36.
- Moved classes keep their package `com.programmersbox.scrcpyviewer.capture[.tunnel|.ui]`: the desktop starts
  `.StartActivity` and `.CaptureVpnService` by name, and `tunnel_jni.c` binds JNI by class name.
- Native ABIs: arm64-v8a and x86_64 only (as hev-socks5-tunnel).
- Display name becomes **"Scrcpy Vwr Companion"** (spec 5.1). File names such as `scrcpy-vwr-capture.apk` stay.
- `RemoteAccessService` is a foreground service of type `specialUse` (as `CaptureVpnService`).
- The companion accepts links only from `NodeId`s in `LinkedComputers` (spec 6). One computer at a time: another
  linked computer gets `Busy(computerName)` (spec 5.5).
- adbd target: `Socket("127.0.0.1", 5555)` (legacy `adb tcpip 5555` mode, spec 4).
- Gradle: `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`, one build at a time.
- Device checks: an emulator (no cdm). Do not install anything on the user's phone; never tap its security prompts.

## Review Focus

1. Another app on the device connects to the setup socket and sends `UsbLink` with its own computer id: refused by
   peer uid, nothing stored (Task 5, `untrustedUidIsRefused`).
2. A linked computer redials after a network switch while its old link is not yet dead: the new link replaces the
   old one; it is never told it is `Busy` with itself (Task 4, `sameComputerRedialReplacesOldLink`).
3. adbd is not in network mode (nothing on 5555): the stream closes at once, the link and the service stay up
   (Task 4, `adbdDownClosesStreamOnly`).
4. The linked-computers file is cut short by a crash mid-write: the store keeps the last good list; it never
   crashes and never silently comes back empty after a good write (Task 3, `writesAreAtomic`).
5. Android restarts the service with a null intent (START_STICKY after a kill): it comes back up only if remote
   access was on (Task 6, `restartDecision`).

---

### Task 1: `companion-core` library (pure move)

**Files:**
- Create: `companion-core/build.gradle.kts`, `companion-core/src/main/AndroidManifest.xml`,
  `companion-core/proguard-rules.pro` (consumer rules, copied from the app's where they concern moved classes)
- Move (`git mv`, packages unchanged) from `companion/src/main` to `companion-core/src/main`: `cpp/` (whole tree),
  every `kotlin/.../capture/*.kt` except `MainActivity.kt` and `StartActivity.kt`, all of `kotlin/.../capture/tunnel/`,
  and from `kotlin/.../capture/ui/` only `CaptureNotification.kt` plus whatever it needs to compile (for example
  `StatusText.kt`). Move each file's tests from `companion/src/test` to `companion-core/src/test`.
- Modify: `settings.gradle.kts` (include `:companion-core`), `companion/build.gradle.kts` (drop the ndk block and
  native settings, add `implementation(project(":companion-core"))`), `companion/src/main/AndroidManifest.xml`
  (service and permissions move to the library manifest; activities stay), CI workflow lines that name companion
  test tasks (grep `.github/workflows` for `:companion:`).

**Interfaces:**
- Produces: module `:companion-core`, namespace `com.programmersbox.scrcpyviewer.capture.core`; the ndk build
  (`ndkVersion = "29.0.13113456"`, `abiFilters("arm64-v8a", "x86_64")`) lives here now.

- [ ] **Step 1: Record the baseline:** `./gradlew <flags> :companion:testDebugUnitTest :companion:assembleDebug`.
  Expected: PASS. Note the test count from `companion/build/test-results`.
- [ ] **Step 2: Do the move** as listed. No code edits beyond imports of the app's own `R` (if any) and Gradle wiring.
- [ ] **Step 3: Run** `./gradlew <flags> :companion-core:testDebugUnitTest :companion:testDebugUnitTest
  :companion:assembleDebug :companion:assembleRelease`. Expected: PASS; test count across both modules equals the
  baseline; `unzip -l` of the debug APK lists `lib/arm64-v8a/libhevtunnel.so` and `lib/x86_64/libhevtunnel.so`.
- [ ] **Step 4: Commit** `refactor(companion): move capture code into companion-core`.

### Task 2: iroh on Android

**Files:**
- Modify: `gradle/libs.versions.toml` (`iroh-android = { module = "computer.iroh:iroh-android", version.ref =
  "iroh" }`, `kotlinx-coroutines-android` if absent), `companion-core/build.gradle.kts`,
  `companion-core/proguard-rules.pro`, `companion/build.gradle.kts` (packaging excludes)
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/AndroidIroh.kt`

**Interfaces:**
- Produces: `object AndroidIroh { fun transport(context: Context): RemoteTransport }`: calls
  `IrohAndroid.installAndroidContext(context.applicationContext)` once, returns `IrohTransport()`.

- [ ] **Step 1: Wire dependencies:** `api(project(":remote-protocol")) { exclude(group = "computer.iroh", module =
  "iroh"); exclude(group = "net.java.dev.jna") }` plus `implementation(libs.iroh.android)` (brings the JNA AAR) and
  coroutines-android. Kotlin `jvmTarget` and Java compile options 21 in both companion modules (remote-protocol is
  bytecode 21 and has inline functions). Packaging excludes for the duplicate `META-INF` files the spike needed
  (`META-INF/LICENSE.md`, `META-INF/NOTICE.md`, `META-INF/versions/9/OSGI-INF/MANIFEST.MF`).
- [ ] **Step 2: Keep rules** in `companion-core/proguard-rules.pro` (consumer): `-keep class computer.iroh.** { *; }`,
  `-keep class com.sun.jna.** { *; }`, `-dontwarn java.awt.**` (JNA references AWT).
- [ ] **Step 3: Run** `./gradlew <flags> :companion:assembleRelease`. Expected: PASS. Record the release APK size
  before (Task 1) and after in the ledger (spike: about +13 MB per ABI).
- [ ] **Step 4: Commit** `build(companion): iroh-android and remote-protocol in companion-core`.

### Task 3: Identity and linked-computers stores

**Files:**
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteStores.kt`
- Test: `companion-core/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteStoresTest.kt`

**Interfaces:**
- Produces:
  - `class IdentityStore(dir: File) { fun loadOrCreate(): SecretIdentity }` (file `identity.key`, 32 bytes).
  - `enum class LinkVia { Usb, Code }`
  - `@Serializable data class LinkedComputer(val id: PeerId, val name: String, val linkedAt: Long, val via: LinkVia)`
  - `class LinkedComputers(dir: File, clock: () -> Long = System::currentTimeMillis) { val all: StateFlow<List<LinkedComputer>>; fun add(id: PeerId, name: String, via: LinkVia); fun remove(id: PeerId); fun find(id: PeerId): LinkedComputer? }`
    (file `linked.json`; `add` of a known id updates its name and keeps `linkedAt`).
  - `class RemotePrefs(dir: File) { var enabled: Boolean }` (file `remote.json`).

- [ ] **Step 1: Write the failing tests** (JUnit `TemporaryFolder` or `createTempDirectory`):

```kotlin
@Test fun identityIsStable() // loadOrCreate twice, and from a new IdentityStore on the same dir: same bytes
@Test fun addFindRemovePersist() // add A (Usb), B (Code); new LinkedComputers(dir).all == [A, B]; remove(A) persists
@Test fun relinkKeepsLinkedAtUpdatesName() // add(A,"Old") at t=1, add(A,"New") at t=2 -> one entry, name New, linkedAt 1
@Test fun writesAreAtomic() // after a good add, write "{\"trunc" to linked.json.tmp (a crashed write); reload -> still [A]
@Test fun corruptFileReadsEmpty() // linked.json = "not json" -> all == [] and no exception
@Test fun prefsPersist() // enabled = true; new RemotePrefs(dir).enabled == true; default false
```

- [ ] **Step 2: Run** `./gradlew <flags> :companion-core:testDebugUnitTest --tests '*RemoteStoresTest*'`.
  Expected: FAIL (unresolved references).
- [ ] **Step 3: Implement.** Writes go to `<name>.tmp` then `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`. Methods are
  synchronized; `all` is a `MutableStateFlow`.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(companion): identity and linked computers stores`.

### Task 4: `RemoteAccessCore`

**Files:**
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteAccessCore.kt`
- Modify: `companion-core/build.gradle.kts` (`testImplementation(testFixtures(project(":remote-protocol")))`,
  `testImplementation(libs.kotlinx.coroutines.test)`)
- Test: `companion-core/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteAccessCoreTest.kt`

**Interfaces:**
- Consumes: `RemoteTransport`, `RemoteEndpoint.incoming()`, `RemoteLink.acceptControl(scope)`, `ControlChannel`,
  `pipe(stream, socket)`, `RemoteControl.*`, `ALPN_REMOTE` (remote-protocol); `LinkedComputers` (Task 3).
- Produces:
  - `sealed interface RemoteState { data object Off; data object Starting; data class Online(val id: PeerId); data class InSession(val id: PeerId, val computer: LinkedComputer, val since: Long) }`
  - `class RemoteAccessCore(transport: RemoteTransport, identity: SecretIdentity, linked: LinkedComputers, hello: () -> RemoteControl.Hello, scope: CoroutineScope, relay: RelayConfig = RelayConfig.Public, adbd: () -> Socket = { Socket("127.0.0.1", 5555) }, clock: () -> Long = System::currentTimeMillis)`
    with `val state: StateFlow<RemoteState>`, `val events: Flow<RemoteEvent>`, `suspend fun start()`,
    `fun endSession()`, `fun stop()`.
  - `sealed interface RemoteEvent { data object DisableRequested; data class Forgotten(val id: PeerId) }`: the
    service reacts (stops itself; nothing else to do for Forget).

Behavior: `start()` binds with `ALPN_REMOTE` and collects `incoming()`. A link from an id not in `linked` is closed
with reason `"not linked"`. Otherwise it takes the control stream (`acceptControl`), sends `Hello`, and:
another computer in session gets `Busy(name of the current one)` and its link is closed; the same computer replaces
its old session (old link closed `"replaced"`); else the session starts. Each further `acceptStream()` is piped to
`adbd()` on `Dispatchers.IO`; a failing `adbd()` closes only that stream. When the session's control channel ends,
state returns to `Online`. `endSession()` sends `EndSession("ended by owner")`, then closes the link. Received
`Disable` emits `DisableRequested`; received `Forget` removes the computer, emits `Forgotten`, closes the link.
`stop()` ends any session and closes the endpoint; state `Off`.

- [ ] **Step 1: Write the failing tests** (InMemoryTransport; a fake adbd is a `ServerSocket(0)` on loopback
  echoing bytes, passed as `adbd = { Socket(loopback, port) }`; the desktop side uses `endpoint.connect(deviceId)`
  then `openControl(scope)`; real time with `withTimeout(5.seconds)`):

```kotlin
@Test fun unlinkedComputerIsClosed()          // awaitClosed() == "closed by peer: not linked"; state stays Online
@Test fun linkedComputerGetsHelloAndSession() // first message == hello(); state is InSession(computer = A)
@Test fun streamsArePipedToAdbd()             // openStream, write "ping", read "ping" back from the echo adbd
@Test fun adbdDownClosesStreamOnly()          // adbd throws ConnectException: stream reads -1 or throws; control still alive; state InSession
@Test fun secondComputerIsBusy()              // B linked, A in session: B's first message Busy(A.name), B's link closes; A unaffected
@Test fun sameComputerRedialReplacesOldLink() // A dials twice: old link awaitClosed() == "closed by peer: replaced"; new one InSession
@Test fun endSessionTellsTheComputer()        // desktop receives EndSession("ended by owner"), link closes; state Online
@Test fun disableEmitsEvent()                 // desktop sends Disable -> events.first() == DisableRequested
@Test fun forgetRemovesComputer()             // desktop sends Forget -> linked.find(A) == null, Forgotten(A), link closed
@Test fun sessionEndsWhenComputerLeaves()     // desktop closes its link -> state back to Online within 5 s
```

- [ ] **Step 2: Run** `./gradlew <flags> :companion-core:testDebugUnitTest --tests '*RemoteAccessCoreTest*'`.
  Expected: FAIL (unresolved references).
- [ ] **Step 3: Implement** `RemoteAccessCore` as above. One `Mutex` guards the current session.
- [ ] **Step 4: Run** the same command three times. Expected: PASS each time.
- [ ] **Step 5: Commit** `feat(companion): remote access core`.

### Task 5: USB setup over a local socket

**Files:**
- Create: `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/LocalSetup.kt` (shared with the
  desktop's sub-PR 4)
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/LocalSetupServer.kt`
- Test: `remote-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/remote/LocalSetupTest.kt`,
  `companion-core/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/remote/LocalSetupHandlerTest.kt`

**Interfaces:**
- Produces (remote-protocol):
  - `const val REMOTE_SETUP_SOCKET = "scrcpyvwr_remote_setup"`
  - `@Serializable sealed interface LocalSetup { data class UsbLink(val desktop: RemoteControl.Hello, val desktopId: PeerId); data class UsbLinked(val device: RemoteControl.Hello, val deviceId: PeerId); data object Status; data class StatusReply(val enabled: Boolean, val deviceId: PeerId, val linked: List<PeerId>); data object Disable; data class Forget(val desktopId: PeerId); data class Done(val ok: Boolean, val message: String = "") }`
  - `fun writeLocalSetup(out: OutputStream, m: LocalSetup)`, `fun readLocalSetup(input: InputStream): LocalSetup?`
    (JSON lines, `MAX_REMOTE_CONTROL_LINE`, `IOException` on bad input; unknown `type` is an `IOException` here: both
    ends ship together).
- Produces (companion-core):
  - `class LocalSetupHandler(deviceId: PeerId, linked: LinkedComputers, prefs: RemotePrefs, hello: () -> RemoteControl.Hello, onEnable: () -> Unit, onDisable: () -> Unit) { fun handle(m: LocalSetup): LocalSetup }`
    `UsbLink` adds the computer (`LinkVia.Usb`), sets `enabled = true`, calls `onEnable`, answers `UsbLinked`.
    `Disable` sets `enabled = false`, calls `onDisable`, answers `Done(true)`. `Forget` removes, answers `Done(true)`.
    `Status` answers `StatusReply`.
  - `class LocalSetupServer(handler: LocalSetupHandler)`: `LocalServerSocket(REMOTE_SETUP_SOCKET)`, accepts while the
    service runs, one request line per connection, peer uid checked with the existing `isTrustedControlPeer(uid)`
    (shell or root); an untrusted peer is closed without an answer. `close()` shuts the fd down, as `ControlLink`.

- [ ] **Step 1: Write the failing tests:**

```kotlin
// LocalSetupTest
@Test fun roundTripsEveryMessage()  // all 7 kinds written then read back equal
@Test fun badLineFails()            // "not json\n" -> IOException
// LocalSetupHandlerTest
@Test fun usbLinkStoresAndEnables() // reply UsbLinked(hello(), deviceId); linked.find(desk) via Usb; prefs.enabled; onEnable called once
@Test fun disableKeepsLink()        // reply Done(true); prefs.enabled false; onDisable called; linked still has desk
@Test fun forgetRemoves()           // linked.find(desk) == null
@Test fun statusReports()           // StatusReply(enabled, deviceId, [desk])
@Test fun untrustedUidIsRefused()   // isTrustedControlPeer(10123) == false; isTrustedControlPeer(2000) and (0) true
```

- [ ] **Step 2: Run** `./gradlew <flags> :remote-protocol:test --tests '*LocalSetupTest*'
  :companion-core:testDebugUnitTest --tests '*LocalSetupHandlerTest*'`. Expected: FAIL (unresolved references).
- [ ] **Step 3: Implement** `LocalSetup.kt`, `LocalSetupHandler`, `LocalSetupServer` (the server is not unit-tested;
  Task 8 covers it on a device).
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): USB setup over a local socket`.

### Task 6: `RemoteAccessService` and notifications

**Files:**
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteAccessService.kt`,
  `.../remote/RemoteNotification.kt`, `.../remote/DeviceInfo.kt`
- Modify: `companion-core/src/main/AndroidManifest.xml`
- Test: `companion-core/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteServiceLogicTest.kt`

**Interfaces:**
- Consumes: Tasks 2-5.
- Produces:
  - Service `com.programmersbox.scrcpyviewer.capture.remote.RemoteAccessService`, exported `true` with
    `android:permission="android.permission.DUMP"`: shell holds DUMP and normal apps can't, so only adb (and the
    companion itself, whose own calls skip the check) can start or stop it. Linking happens only on the
    uid-checked setup socket. Actions:
    `com.programmersbox.scrcpyviewer.capture.remote.START` (start if `prefs.enabled`, else open only the setup
    socket for 2 minutes, then stop), `.STOP` (disable: `prefs.enabled = false`, stop),
    `.END_SESSION` (from the notification).
  - `fun restartDecision(intentAction: String?, enabled: Boolean): Boolean`: true when the service should keep
    running (null action after a kill: `enabled`).
  - `fun deviceKind(isWatch: Boolean, smallestWidthDp: Int): DeviceKind`: Watch, else Tablet from 600 dp, else Phone.
  - `fun deviceHello(context: Context): RemoteControl.Hello`: `REMOTE_PROTOCOL_VERSION`, `deviceKind(...)`,
    `Edition.Phone` (the Wear app passes `Edition.Wear` in sub-PR 7), name `Settings.Global.DEVICE_NAME` else
    `Build.MODEL`, serial `null` (the desktop knows it from adb).
  - Notifications on channel `remote_access`: while `Online`, "Remote access is on" (silent, low importance);
    while `InSession`, "*Computer* is connected" with action **End session now** (`.END_SESSION`).
- Manifest: `<service android:name=".remote.RemoteAccessService" android:foregroundServiceType="specialUse">` with
  `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` = "Lets a linked computer reach this device's adb over an encrypted link for
  remote debugging".

- [ ] **Step 1: Write the failing tests:**

```kotlin
@Test fun restartDecision() // (null, true) -> true; (null, false) -> false; (STOP, true) -> false; (START, false) -> true
@Test fun deviceKind()      // (true, 200) Watch; (false, 600) Tablet; (false, 599) Phone
```

- [ ] **Step 2: Run** `./gradlew <flags> :companion-core:testDebugUnitTest --tests '*RemoteServiceLogicTest*'`.
  Expected: FAIL.
- [ ] **Step 3: Implement** the service: on create, `IdentityStore`/`LinkedComputers`/`RemotePrefs` in
  `filesDir/remote`, `RemoteAccessCore` on `AndroidIroh.transport(this)`, `LocalSetupServer` always open while the
  service runs; `state` drives the notification; `DisableRequested` → same as `.STOP`. A partial wake lock is held
  only while `InSession` (spike held one; ruling if the device check shows it is not needed).
- [ ] **Step 4: Run** `./gradlew <flags> :companion-core:testDebugUnitTest :companion:assembleDebug`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(companion): remote access service`.

### Task 7: "Scrcpy Vwr Companion"

**Files:**
- Modify: every user-visible "Scrcpy Vwr Capture" outside `docs/` and build outputs (20 today: companion manifest
  label and UI strings, desktop UI and tests, `AgentServer.kt`/`AgentToolsImpl.kt` MCP text, `ai-skill/SKILL.md`,
  `README.md`, `BundledTools.kt` comments, `libs.versions.toml` comment).

- [ ] **Step 1: Replace** the display name only. Ids, file names (`scrcpy-vwr-capture.apk`), package names and
  socket names stay. Tests that assert the old text change with it.
- [ ] **Step 2: Run** `grep -rn "Scrcpy Vwr Capture" --exclude-dir=build --exclude-dir=.git --exclude-dir=docs .`.
  Expected: no output. Then `./gradlew <flags> :composeApp:jvmTest :companion:assembleDebug`. Expected: PASS.
- [ ] **Step 3: Commit** `chore: rename the companion to Scrcpy Vwr Companion`.

### Task 8: Live device probe

**Files:**
- Create: `remote-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/remote/LiveCompanionProbeTest.kt`

**Interfaces:**
- Consumes: `LocalSetup` (Task 5), `IrohTransport`, `openControl`.

The test is skipped (`assumeTrue`) unless env `REMOTE_PROBE_SERIAL` is set. It runs `adb -s $serial forward tcp:0
localabstract:scrcpyvwr_remote_setup`, sends `UsbLink` with a fresh desktop identity, reads `UsbLinked`, connects
with `IrohTransport()` (public relays) to `deviceId`, opens control, asserts the first message is a `Hello` with
`edition == Edition.Phone`, opens a stream, writes an adb `CNXN` packet (24-byte header + `host::\0` payload,
version `0x01000001`, maxdata 256 KiB), and asserts the 24-byte reply starts with `CNXN` or `AUTH`. It ends with
`Forget` over the setup socket and removes the forward.

- [ ] **Step 1: Prepare an emulator** (API 34+ x86_64), `adb -s emulator-5554 tcpip 5555`, then `adb -s
  emulator-5554 install -r companion/build/outputs/apk/debug/companion-debug.apk`, then `adb -s emulator-5554 shell
  am start-foreground-service -n com.programmersbox.scrcpyviewer.capture/.remote.RemoteAccessService -a
  com.programmersbox.scrcpyviewer.capture.remote.START`.
- [ ] **Step 2: Run** `REMOTE_PROBE_SERIAL=emulator-5554 ./gradlew <flags> :remote-protocol:test --tests
  '*LiveCompanionProbeTest*' --rerun`. Expected: PASS, and while it runs the emulator shows the "is connected"
  notification (screenshot to the ledger).
- [ ] **Step 3: Run** `./gradlew <flags> :remote-protocol:test` without the env. Expected: PASS with the probe
  skipped.
- [ ] **Step 4: Commit** `test(remote): live companion probe`. Push, open the PR into `feat/remote-access`
  ("feat(remote): companion remote access"), check CI.
