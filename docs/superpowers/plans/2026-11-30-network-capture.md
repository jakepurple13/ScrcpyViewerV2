# Network Capture Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Network tab (and pop-out windows) in the mirror sheet that shows one app's HTTP, HTTPS and websocket
traffic live, through a companion Android app, "Scrcpy Vwr Capture", that the desktop installs on request.

**Architecture:** The companion opens a per-app VPN with no real routes whose only job is to set an HTTP proxy
(`VpnService.Builder.setHttpProxy`, API 29) pointing at its own loopback relay. The relay tags each connection with
the owning app's uid and forwards it over `adb reverse` to a desktop MITM proxy, which records exchanges per uid. A
per-mirror-window `NetworkController` owns capture; the sheet tab and each window are filtered views of it.

**Tech Stack:** Kotlin 2.3.21, Compose Multiplatform 1.12.2 (desktop), Android Gradle Plugin 9.x on Gradle 9.6.1
(companion, Jetpack Compose Material 3), JSSE + BouncyCastle `bcpkix-jdk18on` (certificates), kotlinx.serialization
(control protocol), Koin as already used.

**Spec:** `docs/superpowers/specs/2026-11-30-network-capture-design.md` (read it first; mockups linked at its top).

## Global Constraints

- Companion app name **"Scrcpy Vwr Capture"**, applicationId `com.programmersbox.scrcpyviewer.capture`, minSdk 29.
- Companion `versionName` = desktop `appVersion`; `versionCode` = major·1,000,000 + minor·1,000 + patch (1.29.0 → 1029000).
- Companion release build: R8 (`isMinifyEnabled = true`), `isShrinkResources = true`, target APK < 1 MB.
- A tagged release (`refs/tags/v*`) **fails** if `COMPANION_KEYSTORE`, `COMPANION_KEYSTORE_PASSWORD`, `COMPANION_KEY_ALIAS` are missing; other builds fall back to the debug key.
- Nothing is installed, updated, uninstalled or started on the phone without a button press.
- Tab order: **Actions, Apps, Files, Data, Network, Logcat, Links, Shell**.
- "Start watching when I open this tab" switch: **off by default**.
- Capture runs until Stop, mirror window close, or device disconnect; switching tabs or closing windows doesn't stop it (unless the auto-start switch is on and nothing watches).
- Companion heartbeat timeout: **5 s**, then it tears the VPN down ("Computer disconnected").
- Watched-set changes debounced **~500 ms** → one VPN re-establish.
- Body display cap **2 MB** per body (truncated with a note); ring buffer **5,000** exchanges per device.
- Proxy ALPN offers **`http/1.1` only**. Bytes are forwarded unchanged; decoding is for display only.
- Root CA trusted phone-wide while watching on rooted phones; **Stop and Uninstall remove it** from every namespace.
- Another active VPN → warn naming it, start only after confirm.
- Telemetry: feature events and count ranges only; never packages, hosts, URLs, headers or bodies.
- Desktop UI follows repo `CLAUDE.md`: `AdaptiveListDetail` (two panes from 840 dp), `PriorityBar`, `layoutSpring()`, `LocalReduceMotion`, narrow tests at 360/520/700/1000 dp, window min size 360×360.
- Never run Gradle builds in parallel on this machine (OOM). One agent at a time.
- **Gate:** if Task 2's spike fails risk 1 or 2, stop and report to the user. Do not start a full tunnel.

## Review Focus

1. Pulled USB cable mid-request → companion drops VPN within 5 s, app regains network; desktop marks the device's open exchanges "Interrupted", not spinning forever. (Tasks 4, 10)
2. App that pins certificates or doesn't trust our CA → TLS handshake fails, proxy falls back to blind tunnel, app's request still succeeds, row shows "Encrypted · host only". (Task 9)
3. Huge or streaming bodies (video, SSE, chunked never-ending) → forwarded without buffering whole body; display truncated at 2 MB; memory bounded. (Tasks 7, 9)
4. Companion installed with a different signature (dev build vs release) → Update fails cleanly and the tab offers Reinstall with the loss-of-certificate warning, not a raw adb error. (Task 10)
5. cURL copy of bodies or headers containing `'`, newlines, `%`, `"`, `^` → command is valid in bash and cmd. (Task 12)

---

### Task 1: Shared version, `:companion` module scaffold, bundling

**Files:**
- Modify: `gradle.properties` (add `appVersion=1.28.0`), `composeApp/build.gradle.kts` (read `appVersion` from it; add `COMPANION_VERSION_CODE` and `COMPANION_PACKAGE` to `buildInfo`; `copyCompanionApk` task into `bundled/common/scrcpy-vwr-capture.apk`, wired before `run`, `jvmTest` and packaging), `settings.gradle.kts` (`include(":companion", ":capture-protocol")`), `build.gradle.kts`, `gradle/libs.versions.toml` (AGP, androidx activity-compose, compose BOM, bcpkix)
- Create: `companion/build.gradle.kts`, `companion/proguard-rules.pro`, `companion/src/main/AndroidManifest.xml`, `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/MainActivity.kt` (placeholder screen), `capture-protocol/build.gradle.kts` (kotlin jvm + serialization), `capture-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/protocol/Versions.kt`
- Modify: `.gitignore` (`composeApp/bundled/common/scrcpy-vwr-capture.apk`, `*.jks`)
- Test: `capture-protocol/src/test/kotlin/.../VersionsTest.kt`

**Interfaces:**
- Produces: `fun companionVersionCode(appVersion: String): Int` in `capture-protocol` (Gradle scripts can't call it; `companion/build.gradle.kts` and `composeApp/build.gradle.kts` repeat the one-line formula, and Task 10's `CompanionInstallerTest` asserts `BuildInfo.COMPANION_VERSION_CODE == companionVersionCode(APP_VERSION)`); `BuildInfo.COMPANION_VERSION_CODE: String`, `BuildInfo.COMPANION_PACKAGE: String`; `BundledTools.companionApk: Path` (via existing `find("scrcpy-vwr-capture.apk")`).

- [ ] **Step 1: Write failing test** `VersionsTest`: `companionVersionCode("1.29.0") == 1029000`, `("2.0.13") == 2000013`, `("1.28.0") == 1028000`; non-numeric parts (`"1.29.0-beta"`) throw `IllegalArgumentException`.
- [ ] **Step 2: Run** `./gradlew :capture-protocol:test` → FAIL (unresolved).
- [ ] **Step 3: Implement** `companionVersionCode` and the module scaffolds. Companion: AGP application, namespace = applicationId, `compileSdk`/`targetSdk` latest installed (36+), `minSdk = 29`, versionName/versionCode from root `gradle.properties` `appVersion` with the same formula, release `isMinifyEnabled = true`, `isShrinkResources = true`, `proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")`. Signing: `signingConfigs.release` from env `COMPANION_KEYSTORE` (base64 → temp file), `COMPANION_KEYSTORE_PASSWORD`, `COMPANION_KEY_ALIAS`; if absent and env `GITHUB_REF` starts with `refs/tags/v`, `throw GradleException("Companion signing secrets missing for a release build")`; else use debug signing. `copyCompanionApk` depends on `:companion:assembleRelease`.
- [ ] **Step 4: Run** `./gradlew :capture-protocol:test :companion:assembleRelease` → PASS; then `ls -l composeApp/bundled/common/scrcpy-vwr-capture.apk` after `./gradlew :composeApp:copyCompanionApk` shows < 1 MB.
- [ ] **Step 5: Run** `./gradlew :composeApp:jvmTest --tests '*AboutDialog*'` → PASS (build still works with the moved version).
- [ ] **Step 6: Commit** `feat(companion): add capture companion module, shared app version and bundling`.

### Task 2: Spike on device (GATE)

**Files:**
- Create (throwaway, debug source set only): `companion/src/debug/kotlin/.../spike/SpikeVpnService.kt`, `companion/src/debug/AndroidManifest.xml`
- Create: `docs/superpowers/plans/2026-11-30-network-capture-spike-results.md`

**Interfaces:** none produced; results decide whether Tasks 3+ proceed.

- [ ] **Step 1:** Write `SpikeVpnService`: `Builder().addAllowedApplication(<pkg from intent extra>).addAddress("10.111.222.1", 32).addRoute("10.111.222.0", 30).setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", 8899)).establish()`; a `ServerSocket(8899, 50, InetAddress.getLoopbackAddress())` that, per accepted socket, logs `getConnectionOwnerUid(IPPROTO_TCP, remote=socket.localSocketAddress, local=socket.remoteSocketAddress)` with tag `CaptureSpike`, then reads the first line (`CONNECT host:443 HTTP/1.1`) and logs it.
- [ ] **Step 2:** Install the debug APK on Samsung `R5CX12GDWPZ` (`adb -s R5CX12GDWPZ install -r`), grant `adb shell appops set com.programmersbox.scrcpyviewer.capture ACTIVATE_VPN allow`, start with `am start-foreground-service -n …/.spike.SpikeVpnService --es pkg com.android.chrome`. Open a page in Chrome.
- [ ] **Step 3:** `adb logcat -s CaptureSpike` must show (risk 2) CONNECT lines from Chrome, and (risk 1) the uid equal to `adb shell cmd package list packages -U com.android.chrome`. Also record: a non-allowed app's traffic does not arrive; `dumpsys connectivity` shows the VPN; with a second VPN app running, what `dumpsys connectivity | grep -i vpn` prints (for Task 10's check). If risk 1 fails, try the fallback: `adb shell cat /proc/net/tcp6` from the desktop, match the app socket's local port (the spike logs `socket.port`), record whether shell can read it.
- [ ] **Step 4:** Repeat on an Android 14 emulator with `adb root` (also note `/apex/com.android.conscrypt/cacerts` exists).
- [ ] **Step 5:** Write results file (each risk: pass/fail with log excerpt). **If risk 1 (and its fallback) or risk 2 fails: STOP, report to the user, do not continue.**
- [ ] **Step 6: Commit** results file only; delete the spike sources (`git rm`) in the same commit: `docs: network capture spike results`.

### Task 3: Capture protocol (relay header + control messages)

**Files:**
- Create: `capture-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/protocol/RelayHeader.kt`, `Control.kt`
- Test: `capture-protocol/src/test/kotlin/.../RelayHeaderTest.kt`, `ControlTest.kt`

**Interfaces:**
- Produces:
  - `data class RelayHeader(val uid: Int, val connId: Long, val localPort: Int)`; `fun RelayHeader.write(out: OutputStream)`; `fun readRelayHeader(input: InputStream): RelayHeader` (magic `"SVR1"`, then big-endian fields; throws `IOException("bad relay magic")`). A transport field is not needed now; leave a `version` byte = 1 for approach B later.
  - `@Serializable sealed interface ControlMessage` with `Hello(appVersion: String)`, `Start(packages: List<String>, computerName: String)`, `Update(packages: List<String>)`, `Stop`, `Heartbeat(at: Long)`, `Status(state: String, packages: List<String>, counts: Map<String, Int>)`, `StoppedOnPhone`; framing `fun writeControl(out: OutputStream, m: ControlMessage)` / `fun readControl(input: InputStream): ControlMessage?` (one JSON per line; null at EOF).
  - Constants: `RELAY_DEVICE_PORT = 8899`, `CONTROL_SOCKET = "scrcpyvwr_capture_control"` (localabstract), `HEARTBEAT_MS = 1_000`, `HEARTBEAT_TIMEOUT_MS = 5_000`.

- [ ] **Step 1: Failing tests:** header round-trip for uid 10234/connId 7/port 51234; bad magic throws; each `ControlMessage` round-trips; two messages in one stream read back in order; EOF → null.
- [ ] **Step 2: Run** `./gradlew :capture-protocol:test` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(capture): relay header and control protocol`.

### Task 4: Companion service, relay, control, watchdog

**Files:**
- Create: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/CaptureVpnService.kt`, `Relay.kt`, `ControlLink.kt`, `Watchdog.kt`, `CaptureState.kt`
- Modify: `companion/src/main/AndroidManifest.xml` (service with `BIND_VPN_SERVICE`, `foregroundServiceType="specialUse"` + property, `FOREGROUND_SERVICE`, `POST_NOTIFICATIONS`)
- Test: `companion/src/test/kotlin/.../WatchdogTest.kt`, `CaptureStateTest.kt`

**Interfaces:**
- Consumes: Task 3 protocol.
- Produces:
  - `sealed interface CaptureState { Idle; data class Watching(packages: List<String>, computer: String, counts: Map<String,Int>); data class Disconnected(at: Long, packages: List<String>) }` exposed as `object CaptureStateHolder { val state: StateFlow<CaptureState> }`.
  - `class Watchdog(timeoutMs: Long, now: () -> Long, onExpire: () -> Unit) { fun beat(); fun check() }`.
  - Service: `am start-foreground-service` only brings it up listening on the control socket; it routes nothing until a `Start` arrives over that socket, which only adb (shell uid, via `adb forward`) can reach in practice. Service stops itself if no `Start` within 10 s. Notification action Stop → `Stop` handling locally plus `StoppedOnPhone` to the desktop.
  - Relay: listens on `127.0.0.1:RELAY_DEVICE_PORT` (8899); per accept, uid via `ConnectivityManager.getConnectionOwnerUid` (or Task 2's fallback, sending the app socket's port in `RelayHeader.localPort`), then connects to `127.0.0.1:RELAY_UPSTREAM_PORT` (8898, made by the desktop's `adb reverse tcp:8898 tcp:<desktopPort>`), writes `RelayHeader`, pipes both ways. Add `RELAY_UPSTREAM_PORT = 8898` to Task 3's constants.
  - Control: a `LocalServerSocket(CONTROL_SOCKET)`; the desktop connects with `adb forward tcp:<p> localabstract:scrcpyvwr_capture_control`. On `Start`/`Update`, (re)establish VPN with debounce handled desktop-side. On watchdog expiry: close VPN, `Disconnected`.
  - Counts: increment per relay connection's first request line per package.

- [ ] **Step 1: Failing tests:** `WatchdogTest` — no beat for 5,001 ms → `onExpire` once; beat at 4,000 then check at 8,000 → not expired; expire fires once only. `CaptureStateTest` — reducer `fun reduce(s: CaptureState, m: ControlMessage, now: Long): CaptureState`: Start → Watching; Update changes packages keeping counts for kept packages; Stop → Idle; expiry → Disconnected keeping packages.
- [ ] **Step 2: Run** `./gradlew :companion:testDebugUnitTest` → FAIL.
- [ ] **Step 3: Implement** reducer, watchdog, then service/relay/control around them (VPN builder exactly as the spike).
- [ ] **Step 4: Run** → PASS; `./gradlew :companion:assembleRelease` → PASS; `adb install -r` on the Samsung and `adb forward` + `nc` a `{"type":"Start",...}` line → notification shows.
- [ ] **Step 5: Commit** `feat(companion): VPN proxy relay, control link and disconnect watchdog`.

### Task 5: Companion screen, notification, certificate help

**Files:**
- Create: `companion/src/main/kotlin/.../ui/CaptureScreen.kt`, `CertHelpScreen.kt`, `Theme.kt`, `CaptureNotification.kt`
- Modify: `MainActivity.kt`
- Test: `companion/src/test/kotlin/.../ui/StatusTextTest.kt`

**Interfaces:**
- Consumes: `CaptureStateHolder.state`.
- Produces: `fun statusText(s: CaptureState, certInstalled: CertState): StatusText` (`data class StatusText(val title: String, val body: String)`); `enum class CertState { System, User, Missing }` read from `KeyStore.getInstance("AndroidCAStore")` matching our CA subject `CN=Scrcpy Vwr Capture CA`.

Copy, exact (from mockup 2): "Not watching" / "Start from the Network tab in Scrcpy Vwr on your computer."; "Watching N apps" (1 → "Watching 1 app") / "Sending to Scrcpy Vwr on <computer> over USB"; "Computer disconnected" / "Lost Scrcpy Vwr at <h:mm>. Watching stopped, so <apps> use the network normally again."; notification "Watching N apps for Scrcpy Vwr" with actions Stop, Open. Counts only, no request list. Cert help: 4 steps and the `debug-overrides` snippet as in the mockup; "Save certificate" writes `scrcpy-vwr-ca.crt` to Downloads via `MediaStore`; "Open Settings" launches `Settings.ACTION_SECURITY_SETTINGS`. Uninstall → `Intent.ACTION_DELETE` with `package:` URI. Light and dark teal M3 palette from the mockup; layout must work at 320 dp width and font scale 1.3; state changes animate (`AnimatedContent`, `animateContentSize`).

- [ ] **Step 1: Failing tests** for `statusText` (the three states, singular/plural).
- [ ] **Step 2: Run** `./gradlew :companion:testDebugUnitTest` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** → PASS; install on the Samsung, screenshot each state with `adb exec-out screencap -p`.
- [ ] **Step 5: Commit** `feat(companion): status screen, notification and certificate help`.

### Task 6: Certificate authority (desktop)

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/capture/CertAuthority.kt`
- Modify: `composeApp/build.gradle.kts` (bcpkix dependency), `composeApp/config/libraries` only if AboutLibraries needs it
- Test: `composeApp/src/jvmTest/kotlin/.../capture/CertAuthorityTest.kt`

**Interfaces:**
- Produces: `class CertAuthority(dir: Path) { val caCert: X509Certificate; fun caPem(): String; fun caHashName(): String /* OpenSSL subject_hash_old + ".0" for cacerts */; fun leafFor(host: String): KeyManager /* cached, LRU 256 */ ; fun serverContext(host: String): SSLContext }`. CA stored at `AppDataDir.root()/capture/ca.p12` (key never leaves); subject `CN=Scrcpy Vwr Capture CA`; RSA 2048; CA valid 10 years; leaf 1 year, SAN = host (IP SAN when host is an IP).

- [ ] **Step 1: Failing tests:** CA created once and reloaded identically (same serial) from the same dir; leaf for `api.example.com` chains to CA and has SAN `api.example.com`; leaf for `10.0.2.2` has IP SAN; `caHashName()` of a fixed test cert equals the value `openssl x509 -subject_hash_old` prints for it (hard-code expected after computing once with openssl in the step); same host twice returns cached leaf.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*CertAuthorityTest'` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(capture): certificate authority with per-host leaf certificates`.

### Task 7: HTTP/1.1 message parser

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/.../capture/Http1.kt`, `Bodies.kt`
- Test: `.../capture/Http1Test.kt`, `BodiesTest.kt`

**Interfaces:**
- Produces: `data class HttpHead(val startLine: String, val headers: List<Pair<String,String>>)`; `fun readHead(input: InputStream): HttpHead?` (null at clean EOF; max 64 KB head); `sealed interface BodyFraming { None; data class Length(n: Long); Chunked; UntilClose }` with `fun framingFor(head: HttpHead, isResponse: Boolean, requestMethod: String?): BodyFraming`; `fun copyBody(framing: BodyFraming, input: InputStream, out: OutputStream, tap: BodyTap)` copying bytes unchanged; `class BodyTap(cap: Int = 2 * 1024 * 1024) { val bytes: ByteArray; val total: Long; val truncated: Boolean }`; `fun decodeForDisplay(raw: ByteArray, contentEncoding: String?): ByteArray` (gzip, deflate, br via `org.brotli:dec` or skip br → return raw with note; builder's call).

- [ ] **Step 1: Failing tests:** content-length body; chunked with extensions and trailers copied byte-identical; HEAD/204/304 → None; response without length on keep-alive=close → UntilClose; 3 MB body → tap holds 2 MB, `truncated`, `total == 3 MB`, output has all 3 MB; gzip decode; header names case-insensitive lookup; head over 64 KB → `IOException`.
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(capture): HTTP/1.1 head parsing and body framing`.

### Task 8: WebSocket frame parser

**Files:** Create `.../capture/WebSocketFrames.kt`; Test `.../capture/WebSocketFramesTest.kt`

**Interfaces:**
- Produces: `data class WsMessage(val outgoing: Boolean, val opcode: Int, val text: String?, val size: Long, val at: Long)`; `class WsTap(outgoing: Boolean, clock: () -> Long, onMessage: (WsMessage) -> Unit) { fun feed(bytes: ByteArray, off: Int, len: Int) }` — incremental, unmasks, joins continuation frames, text decoded UTF-8, binary → `text = null`, per-message cap 64 KB of text kept; control frames (ping/pong/close) reported with their opcode.

- [ ] **Step 1: Failing tests:** masked client text frame; server unmasked frame; fragmented message across 3 frames fed 1 byte at a time; 16-bit and 64-bit lengths; close frame with code 1000; binary frame.
- [ ] **Step 2–4:** run FAIL, implement, run PASS (`--tests '*WebSocketFramesTest'`).
- [ ] **Step 5: Commit** `feat(capture): websocket frame tap`.

### Task 9: Capture proxy

**Files:**
- Create: `.../capture/CaptureProxy.kt`, `.../capture/Exchange.kt`
- Test: `.../capture/CaptureProxyTest.kt`

**Interfaces:**
- Consumes: Tasks 6–8.
- Produces:
  - `data class Exchange(val id: Long, val uid: Int, val method: String, val url: String, val host: String, val status: Int?, val kind: Kind, val requestHeaders: List<Pair<String,String>>, val responseHeaders: List<Pair<String,String>>, val requestBody: BodyTap?, val responseBody: BodyTap?, val wsMessages: List<WsMessage>, val startedAt: Long, val timing: Timing, val bytesUp: Long, val bytesDown: Long, val error: String?)`; `enum class Kind { Http, WebSocket, Encrypted }`; `data class Timing(val connectMs: Long?, val tlsMs: Long?, val ttfbMs: Long?, val totalMs: Long?)`.
  - `class CaptureProxy(ca: CertAuthority, scope: CoroutineScope, onExchange: (Exchange) -> Unit, upstreamTrust: X509TrustManager = default) { fun handle(header: RelayHeader, socket: Socket) }` — `onExchange` is called on start (status null) and again on each update with the same `id`.
  - Behavior: plain HTTP absolute-form requests; `CONNECT` → reply `200`, peek ClientHello SNI, TLS server with `leafFor(sni)` and ALPN `["http/1.1"]`; on client handshake failure → reconnect upstream raw and tunnel the buffered ClientHello plus rest, emit `Kind.Encrypted` with bytes and timing; upstream TLS via `SSLSocketFactory` with SNI; `Upgrade: websocket` + 101 → `WsTap` on both directions; keep-alive loops per connection; any socket error ends the exchange with `error` set ("Interrupted").

- [ ] **Step 1: Failing tests** (local servers on ephemeral ports, test CA trusted by a JDK `HttpClient`/raw socket client configured to use the proxy): GET over CONNECT+TLS recorded with status 200, headers, body; POST JSON body captured; two requests on one keep-alive connection → two exchanges; client that does not trust the CA → request still completes through the tunnel and one `Encrypted` exchange with `host` and nonzero bytes; websocket echo server → 2 messages recorded; upstream closes mid-body → exchange has `error = "Interrupted"`; 3 MB response → client receives 3 MB, exchange body truncated.
- [ ] **Step 2: Run** `--tests '*CaptureProxyTest'` → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(capture): MITM capture proxy with encrypted fallback and websocket taps`.

### Task 10: Device session: companion lifecycle, setup, relay and control servers

**Files:**
- Create: `.../capture/CompanionInstaller.kt`, `.../capture/CaptureSession.kt`, `.../capture/PhoneSetup.kt`
- Test: `.../capture/CompanionInstallerTest.kt`, `PhoneSetupTest.kt`, `CaptureSessionTest.kt`

**Interfaces:**
- Consumes: `AdbClient` (`shell`, `exec`-style runs like `ServerLauncher` uses), `ShellRunner`, `BundledTools.companionApk`, `BuildInfo.COMPANION_VERSION_CODE`, Tasks 3, 9.
- Produces:
  - `enum class CompanionStatus { Missing, Outdated, Newer, Current }`; `class CompanionInstaller(adb, runner, serial, apk: Path, bundledCode: Int) { suspend fun status(): CompanionStatus /* dumpsys package versionCode */; suspend fun install(): InstallResult; suspend fun reinstall(): InstallResult; suspend fun uninstall() }`; `sealed interface InstallResult { Ok; SignatureMismatch; data class Failed(msg: String) }` (maps `INSTALL_FAILED_UPDATE_INCOMPATIBLE`).
  - `class PhoneSetup(runner, serial) { suspend fun otherVpn(): String? /* name from dumpsys connectivity, null if none or ours */; suspend fun grantVpn(); suspend fun installRootCa(pem: String, hashName: String, su: SuStyle?); suspend fun removeRootCa(su: SuStyle?); fun rootCaScript(...): String; fun removeScript(...): String }` — scripts: tmpfs over `/system/etc/security/cacerts` with copies + ours; on API ≥ 34 also bind into `/apex/com.android.conscrypt/cacerts` for zygote/zygote64 pids and each child (`nsenter --mount=/proc/<pid>/ns/mnt`); remove = `umount` in the same namespaces.
  - `class CaptureSession(serial, adb, setup: PhoneSetup, proxy: CaptureProxy, scope) { val state: StateFlow<SessionState>; suspend fun start(packages: Set<String>, computerName: String); fun setPackages(packages: Set<String>) /* debounced 500 ms */; suspend fun stop(); }`; `sealed interface SessionState { Off; Starting; Watching(packages); StoppedOnPhone; Failed(message) }`. `start` runs: grant → (root CA if rooted) → `adb reverse tcp:8898 tcp:<local relay port>` → `adb forward tcp:<p> localabstract:scrcpyvwr_capture_control` → `am start-foreground-service -n com.programmersbox.scrcpyviewer.capture/.CaptureVpnService` → `Start`; heartbeat every 1 s; relay server accepts, reads `RelayHeader`, hands to `proxy.handle`. `stop` sends `Stop`, removes root CA, removes reverse/forward. Device disconnect → all open exchanges get `error = "Interrupted"`.

- [ ] **Step 1: Failing tests** with a fake runner recording commands: `status()` parses `versionCode=1028000 minSdk=29` → Outdated when bundled 1029000, Newer when bundled lower, Missing when `Unable to find package`; install output with `INSTALL_FAILED_UPDATE_INCOMPATIBLE` → `SignatureMismatch`; `otherVpn()` on captured `dumpsys` text from Task 2's results (add as fixture) returns the other VPN's package, and null for ours; `rootCaScript` for API 33 has no `/apex` mount, for API 34 has it and the `nsenter` loop; `start` issues commands in the order above; three `setPackages` calls within 300 ms send one `Update`; `stop` sends `Stop` and issues `reverse --remove`.
- [ ] **Step 2–4:** FAIL, implement, PASS (`--tests '*CompanionInstallerTest' --tests '*PhoneSetupTest' --tests '*CaptureSessionTest'`).
- [ ] **Step 5: Commit** `feat(capture): companion install/update, phone setup and capture session`.

### Task 11: cURL, HAR and copy helpers

**Files:** Create `.../capture/Exports.kt`; Test `.../capture/ExportsTest.kt`

**Interfaces:**
- Produces: `fun curlBash(e: Exchange): String`; `fun curlCmd(e: Exchange): String`; `fun harJson(exchanges: List<Exchange>, creatorVersion: String): String` (HAR 1.2, `creator.name = "Scrcpy Vwr"`); `fun responseText(e: Exchange): String?`.
- Rules: bash single-quote with `'\''`; `-X` omitted for GET; `--data-raw` for bodies; skip `Content-Length`, `Host` when it matches URL, hop-by-hop headers; `--compressed` when `Accept-Encoding` present. cmd: `curl.exe`, double quotes, `"` → `\"`, `%` → `%%`, `^` escaped, line continuation `^`.

- [ ] **Step 1: Failing tests:** GET with query; POST JSON containing `it's "ok" 100% ^x\nnext` for both shells (assert exact strings); HAR of one HTTP and one websocket exchange validates required fields (`log.version == "1.2"`, entries count 2, `_webSocketMessages` present); truncated body sets HAR `comment = "truncated at 2 MB"`.
- [ ] **Step 2–4:** FAIL, implement, PASS.
- [ ] **Step 5: Commit** `feat(capture): cURL and HAR export`.

### Task 12: NetworkController

**Files:**
- Create: `.../ui/mirror/network/NetworkController.kt`, `.../ui/mirror/network/NetworkView.kt` (per-view state)
- Modify: `.../telemetry/TelemetryEvent.kt` (add `NetworkCaptureStarted(rooted: Boolean, appsWatched: String /* bucket */)` and `NetworkCaptureStopped(minutes: Long, reason: String)`)
- Test: `.../ui/mirror/network/NetworkControllerTest.kt`

**Interfaces:**
- Consumes: Tasks 9–11, `RootProbe`, `DeviceApp` list (`apps.listed`), `Telemetry`.
- Produces:
  - `@Stable class NetworkView(val id: Int) { var app: DeviceApp?; var filter: NetFilter; var query: String; var paused: Boolean; var selected: Long?; var detailTab: DetailTab; val rows: List<Exchange> /* filtered by app uid, frozen while paused */ }`; `enum class NetFilter { All, Http, WebSocket, Errors }`; `enum class DetailTab { Headers, Payload, Preview, Response, Timing, Messages, Overview }`; `fun tabsFor(e: Exchange): List<DetailTab>` (encrypted → Overview, Timing; ws → Messages, Headers, Timing; else Headers, Payload when request body, Preview, Response, Timing).
  - `@Stable class NetworkController(installer, setup, sessionFactory, probe, apps: () -> List<DeviceApp>?, scope, notify, telemetry, autoStart: Boolean, saveAutoStart: (Boolean) -> Unit) { var companion: CompanionStatus?; var session: SessionState; var autoStart: Boolean; var confirm: NetConfirm?; val sheet: NetworkView; val windows: List<NetworkView>; fun install(); fun update(); fun reinstall(); fun requestUninstall(); fun start(); fun confirmOtherVpn(); fun stop(); fun popOut(): NetworkView; fun dock(id: Int); fun closeWindow(id: Int); fun clear(view: NetworkView); fun onTabVisible(visible: Boolean); fun close() }`; `sealed interface NetConfirm { data class OtherVpn(name: String); Uninstall; Reinstall }`.
  - Watched set = union of `sheet.app` (unless sheet is docked-away) and all windows' apps → `session.setPackages`. Store: ring buffer 5,000 per device, keyed by `Exchange.id`, uid → package from `cmd package list packages -U`.
  - `autoStart` persisted like the sheet widths (find the `SheetWidths` save path in `QuickActions.kt`/`MirrorWindow.kt` and add an `autoStartNetwork` field beside it), default false. `onTabVisible(true)` starts only when `autoStart`; when `autoStart` and no view is watching, stop.
  - `close()` (mirror window closing) stops capture.
  - `enum class HttpsMode { AllApps, Decrypted, HostOnly }`; `fun httpsMode(view: NetworkView): HttpsMode` — AllApps when rooted and the root CA is installed; Decrypted when any non-`Encrypted` HTTPS exchange exists for the view's uid; otherwise HostOnly. Computer name for `Start` = `InetAddress.getLocalHost().hostName` stripped of `.local`.

- [ ] **Step 1: Failing tests** with fakes: start when another VPN exists sets `confirm = OtherVpn("…")` and doesn't start until `confirmOtherVpn()`; start with companion `Outdated` does nothing (UI shows Update); two windows on two apps → `setPackages(setOf(a, b))`; closing one window → `setPackages(setOf(a))` and capture keeps running; `autoStart=false` + `onTabVisible(false)` keeps running; `autoStart=true` + all views gone → stop; paused view's rows don't change while new exchanges arrive, resume shows them; ring buffer drops oldest at 5,001; `close()` → `stop()` called; telemetry event contains no package or host strings (assert on `TelemetryEvent` properties); `httpsMode` returns HostOnly with only encrypted rows, Decrypted after one decrypted HTTPS row.
- [ ] **Step 2–4:** FAIL, implement, PASS (`--tests '*NetworkControllerTest'`).
- [ ] **Step 5: Commit** `feat(network): per-window network capture controller`.

### Task 13: Tab order and the Network tab UI

**Files:**
- Modify: `.../ui/mirror/QuickActions.kt:187` (`enum class SheetTab { Actions, Apps, Files, Database, Network, Logcat, Links, Shell }`, label "Network"; add `networkWidth` to `SheetWidths` and its `when` branches near line 940; construct `NetworkController` beside `DatabaseController` near line 953 and close it in the same `DisposableEffect`), `.../ui/mirror/QuickActionsSheet.kt` (tab content, icon `Icons.Filled.SwapHoriz`, live dot like Logcat's), `.../ui/mirror/SheetWidths.kt` (default and min width for Network: 560 dp default, 360 min — match Logcat's pattern), existing tests that assert tab order or `SheetWidths` (`SheetWidthTest`, `SheetTabsTest`, `MirrorScreenshotTest`)
- Create: `.../ui/mirror/network/NetworkTab.kt` (setup state + watching state), `NetworkList.kt`, `NetworkDetail.kt`, `NetworkBars.kt`, `JsonTree.kt`
- Test: `.../ui/mirror/network/NetworkTabTest.kt`, `NetworkNarrowTest.kt`; modify `.../ui/NarrowWidthsTest.kt`

**Interfaces:**
- Consumes: `NetworkController`, `NetworkView`, Task 11 exports, `AdaptiveListDetail`, `PriorityBar`/`BarItem`, `AdaptiveSegmentedButtons`, `SelectionHighlight`, `layoutSpring()`.
- Produces: `@Composable fun NetworkPanel(controller: NetworkController, view: NetworkView, width: Dp, motion: Boolean, inWindow: Boolean)` (reused by Task 14); `@Composable fun NetworkSetup(controller: NetworkController)`.
- Copy and layout exactly per mockup 1: setup steps "Install the companion app" / "Companion app installed" (Uninstall) / "Turn on capture" / "HTTPS certificate"; button "Start watching"; switch "Start watching when I open this tab" with "Stops again when no tab or window is watching."; fine print "Nothing installs until you press Install. Uninstall removes the app and its certificate."; Update state "Companion update available"; HTTPS chip "HTTPS: all apps" / "HTTPS: decrypted" / "HTTPS: host only" with the mockup tooltips; filter chips All/HTTP/WS/Errors with counts (menu when narrow); list columns Method/Path/Status/Size/Time dropping Time < 640 dp and Size < 460 dp; detail "Copy as cURL" + menu (Copy as cURL (Windows), Copy URL, Copy response, Save all as HAR); encrypted entries' text "Only the host, timing, and size are visible…"; banner "Stopped on the phone"; sheet ⋮ items Stop capture / Start when this tab opens / Uninstall companion app. New rows enter with a slide and fading accent; spinners on pending; all under `LocalReduceMotion`.

- [ ] **Step 1: Failing tests:** `SheetTab.entries` order equals the global constraint; `NetworkTabTest` — setup state shows "Install" and no install command runs until clicked (fake installer records calls); after install, "Start watching" enabled; other-VPN confirm dialog text names the VPN; detail tabs for ws exchange are Messages/Headers/Timing; `NetworkNarrowTest` at 360/520/700/1000 dp: primary action visible and inside window, no text < 40 px, detail slides over list < 840 dp with "Back to list"; add Network to `NarrowWidthsTest`.
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest --tests '*Network*' --tests '*SheetTab*' --tests '*SheetWidthTest' --tests '*NarrowWidthsTest'` → FAIL.
- [ ] **Step 3: Implement.** Update existing order-dependent tests.
- [ ] **Step 4: Run** same command → PASS; then full `./gradlew :composeApp:jvmTest` → PASS; `-Pscreenshots` wide renders of other tabs unchanged.
- [ ] **Step 5: Commit** `feat(network): Network tab in the quick actions sheet; reorder tabs`.

### Task 14: Network windows

**Files:**
- Create: `.../ui/mirror/network/NetworkWindow.kt`, `.../ui/mirror/network/NetworkPoppedCard.kt`
- Modify: `.../ui/mirror/MirrorWindow.kt:1257-1258` (compose one `NetworkWindow` per `controller.windows` entry), `QuickActionsSheet.kt` (↗ header button for Network)
- Test: `.../ui/mirror/network/NetworkWindowTest.kt`

**Interfaces:**
- Consumes: `NetworkPanel`, `NetworkController.popOut/dock/closeWindow`, `AppWindow(minSize = DpSize(360.dp, 360.dp))`, `DatabaseWindow` as the pattern (fade, `bringToFront`).
- Produces: `@Composable fun NetworkWindow(controller: NetworkController, view: NetworkView, deviceName: String, theme: AppTheme)`; title `"Network · ${view.app?.label ?: "Pick an app"} · $deviceName"`; default size 900×640.
- Popped card copy: "Network is open in its own window" / "Network is open in N windows", rows with "Put back", button "Watch another app".

- [ ] **Step 1: Failing tests:** `popOut()` twice → two windows, second preselects an app not yet watched; card lists both; Put back moves that view into the sheet and closes its window; closing a window keeps capture running.
- [ ] **Step 2–4:** FAIL, implement, PASS.
- [ ] **Step 5: Commit** `feat(network): pop-out windows, one app per window`.

### Task 15: CI, release signing, docs

**Files:**
- Modify: `.github/workflows/build.yml` (Android SDK available on all runners; pass `COMPANION_KEYSTORE*` secrets to the package job env only on tags; ensure `:companion:assembleRelease` runs before packaging — via `copyCompanionApk` dependency), `README.md` (Features › Quick actions sheet: Network entry; companion app; certificate steps and `debug-overrides` snippet; tab order; Privacy: "Network captures (URLs, headers, bodies)" under "What is never sent" and a paragraph that captures stay on the computer; Project layout: `companion/`, `capture-protocol/`; Building from source: Android SDK needed; Acknowledgements: BouncyCastle), `site/index.html` (Network card in the cards grid near line 426; Developers panel line near 396–397), `CLAUDE.md` (window min sizes list adds "network 360×360")
- Hand step (user): generate keystore and add secrets.

- [ ] **Step 1:** Generate the keystore locally *only with the user's go-ahead*: `keytool -genkeypair -v -keystore ~/scrcpy-vwr-capture.jks -alias capture -keyalg RSA -keysize 4096 -validity 36500`; tell the user to back it up outside the repo; with approval run `gh secret set COMPANION_KEYSTORE < <(base64 -i ~/scrcpy-vwr-capture.jks)` and the password/alias secrets, or give the user the commands.
- [ ] **Step 2:** Edit workflow and docs.
- [ ] **Step 3: Verify:** `actionlint .github/workflows/build.yml` → no errors; `bash site/build.sh` (if it builds the page) succeeds; push branch and the PR's Build run is green on all three OS.
- [ ] **Step 4: Commit** `ci,docs: build and sign the capture companion; document the Network tab`.

### Task 16: Real-device test

**Files:** Create `composeApp/src/jvmTest/kotlin/.../capture/NetworkCaptureDeviceTest.kt`

**Interfaces:** Consumes everything; runs only with `-PdeviceTests`.

- [ ] **Step 1: Write test:** install companion on `scrcpyviewer.deviceSerials` device; start session watching `scrcpyviewer.debugPackage`; trigger the app via `am start`; assert an `Exchange` with `Kind.Http` for that uid arrives within 20 s; `stop()` and assert `dumpsys connectivity` shows no VPN of ours; start again, kill adb forward (simulated disconnect) and assert companion state reaches Disconnected within 6 s (read via `dumpsys activity services` or the companion's logcat line).
- [ ] **Step 2: Run** `./gradlew :composeApp:jvmTest -PdeviceTests -PdeviceSerials=R5CX12GDWPZ -PdebugPackage=<a debug app using OkHttp>` → PASS. Record any failures to the user verbatim.
- [ ] **Step 3: Commit** `test(capture): real-device network capture test`.
