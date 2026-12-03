# Remote access, part 1: spikes — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Answer the five go/no-go questions in the spec's section 9 with working throwaway code and measured
numbers, and bring a written report back to the user before any product code is written.

**Architecture:** Throwaway apps under `spikes/remote-access/` on branch `spike/remote-access` (cut from
`feat/remote-access`). An Android spike app and a desktop JVM spike app talk over iroh; the Android side pipes iroh
streams into the device's own adbd on `127.0.0.1:5555`, the desktop side exposes `127.0.0.1:<port>` for
`adb connect`, exactly as the spec's section 4 describes. Only the report merges into `feat/remote-access`.

**Tech Stack:** Kotlin, iroh Kotlin bindings (`computer.iroh:iroh` 1.2.0 on the JVM; Android bindings generated from
`n0-computer/iroh-ffi` with Rust + cargo-make + NDK 29), Android SDK 37 / minSdk 29, OkHttp-free plain sockets.

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md` (sections 4, 5.4, 5.6, 5.8, 9).

## Global Constraints

- Spikes are throwaway: no tests beyond what proves the pass criteria, no product code, nothing under `composeApp/`,
  `companion/` or `capture-protocol/` changes. Nothing from `spikes/` merges into `feat/remote-access`.
- Order is fixed: Task 1 → 2 → 3 → 4 → 5 → 6 → 7. **Any failed gate: stop, write what happened into the report
  (Task 7) and bring it to the user. Do not try another transport or redesign without asking.**
- Relay: n0 public relays only (`presetN0()`), as decided for development.
- ALPNs: `scrcpyvwr/remote/0` for adb streams, `scrcpyvwr/pair/0` for code linking.
- Devices: an attached phone if one is plugged in, else boot an emulator (`heads_up_api34` for phone,
  `heads_up_watch_api33` for Wear). The mobile-data runs need the user's physical phone; ask them when you get there.
- Gradle: run with `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`; one Gradle build at
  a time (this machine runs out of memory with parallel builds).
- The old WebSocket spike (`spike-remote-adb/`, uncommitted, plus its `settings.gradle.kts` line) is reference only.
  Don't commit it.

## Review Focus

Things the spikes must also look at, because the product will meet them (record each in the report):
1. **Network switch mid-session** (Wi-Fi → mobile data on the phone): does the iroh connection survive or reconnect,
   and does `adb` see the device go offline? Expected: the stream survives or the device comes back within ~10 s.
2. **App in the background / screen off for 10 minutes** with the endpoint in a foreground service: still
   reachable? Expected: yes.
3. **Endpoint identity is stable across app restarts** when the secret key is persisted (`ep.secretKey().toBytes()`).
   Expected: same `NodeId`.
4. **adbd not in network mode** (port 5555 closed): the phone side must fail the stream cleanly, not hang. Expected:
   desktop `adb connect` fails within a few seconds.
5. **Public relay throttling:** note any rate-limit errors or throughput collapse during the 10 MB transfers.

---

### Task 1: Toolchain and iroh bindings for Android and desktop

**Files:**
- Create: `spikes/remote-access/README.md` (how to rebuild the bindings)
- Create: `spikes/remote-access/bindings/` (generated Kotlin sources and `jniLibs/`, gitignored if over 20 MB; then
  the README says how to regenerate)

**Interfaces:**
- Produces: an Android-usable copy of the iroh Kotlin bindings (`package computer.iroh`) with `libiroh_ffi.so` for
  `arm64-v8a` and `x86_64`; the JVM uses Maven `computer.iroh:iroh:1.2.0`.

- [ ] **Step 1: Cut the spike branch**

```bash
git switch -c spike/remote-access feat/remote-access
```

- [ ] **Step 2: Install Rust and cargo-make** (none are installed on this machine)

Run: `brew install rustup && rustup-init -y && rustup target add aarch64-linux-android x86_64-linux-android && cargo install cargo-make`
Expected: `rustc --version` and `cargo make --version` print versions.

- [ ] **Step 3: Generate Android bindings from `n0-computer/iroh-ffi` at the tag matching 1.2.0**

Follow the iroh-ffi README's Kotlin/Android section (`cargo make bindgen-kotlin`, NDK at
`~/Library/Android/sdk/ndk/29.0.13113456` via `.cargo/config.toml`). Build `aarch64-linux-android` and
`x86_64-linux-android` only.
Expected: Kotlin sources plus two `libiroh_ffi.so` files. Record the build time and each `.so` size.

- [ ] **Step 4: Check the desktop artifact's natives**

Run: `unzip -l ~/.gradle/caches/**/computer.iroh/iroh/1.2.0/**/*.jar | grep -E '\.(dylib|so|dll)$'` (after a Gradle
resolve in Task 2).
Expected: record which OS/arch natives ship. The spec needs macOS arm64 + x86_64, Windows x64, Linux x64; any
missing one is a finding for the report, not a blocker.

- [ ] **Step 5: Commit**

```bash
git add spikes/remote-access/README.md spikes/remote-access/bindings
git commit -m "spike: iroh bindings for Android and JVM"
```

### Task 2: Spike S1 — adb through iroh, phone ↔ desktop

**Files:**
- Create: `spikes/remote-access/android/` (Android app module, applicationId `com.programmersbox.scrcpyviewer.irohspike`, minSdk 29)
- Create: `spikes/remote-access/desktop/` (Kotlin JVM application module)
- Modify: `settings.gradle.kts` (include both spike modules, on this branch only)

**Interfaces:**
- Produces: `fun pipe(a: java.io.InputStream, b: java.io.OutputStream)` style helpers duplicated in each app (spike);
  Android logs `RemoteSpike: id=<NodeId>` on start; desktop CLI `desktop <nodeId> [--port 15556]`.

- [ ] **Step 1: Android app**

A foreground service binds `Endpoint.bind(EndpointOptions(preset = presetN0(), alpns = listOf("scrcpyvwr/remote/0".toByteArray()), secretKey = <persisted>))`, logs its id, and for each accepted connection and each
accepted bidirectional stream opens `Socket("127.0.0.1", 5555)` and pipes both ways; closing either side closes both.
Persist the secret key in app storage (Review Focus 3). A start activity with a Start/Stop button.

- [ ] **Step 2: Desktop app**

Binds an endpoint with the same ALPN, connects to the id from argv, listens on `127.0.0.1:15556`; each accepted TCP
socket opens one bidirectional stream and pipes. Logs the connection type (direct or relay) when iroh exposes it.

- [ ] **Step 3: Device setup**

Run: `adb install -r <spike apk> && adb tcpip 5555`, then start the app and read the id from logcat.
Expected: `RemoteSpike: id=...` within 10 s. **Gate:** if `Endpoint.bind` never returns on Android (the reported
hang), try bindings generated with Gobley as the iroh-kmp project does. If that also fails, stop (Global
Constraints).

- [ ] **Step 4: Prove it**

Run on the desktop: `adb connect 127.0.0.1:15556 && adb -s 127.0.0.1:15556 shell echo ok` then a 10 MB `adb push`
and `adb pull`, then `scrcpy -s 127.0.0.1:15556 -b 2M --max-fps 30 -m 1024 --print-fps` for 60 s.
Expected: `ok`; both transfers complete; scrcpy shows frames. Record throughput, fps, direct vs relay.

- [ ] **Step 5: Review Focus checks 1–5** (ask the user for the physical phone and a mobile-data run)

Record each result in a scratch note for Task 7.

- [ ] **Step 6: Commit**

```bash
git add settings.gradle.kts spikes/remote-access/android spikes/remote-access/desktop
git commit -m "spike: adb over iroh between desktop and phone"
```

### Task 3: Spike S2 — VpnService on Wear OS

**Files:**
- Create: `spikes/remote-access/notes/wear-vpn.md` (commands and output)

**Interfaces:**
- Consumes: the existing `companion` debug APK (`./gradlew :companion:assembleDebug`); no code changes.

- [ ] **Step 1: Boot the Wear emulator** `heads_up_watch_api33` and confirm `adb shell pm list features | grep watch`
prints `feature:android.hardware.type.watch`.

- [ ] **Step 2: Install the companion and start a capture the way the desktop does**

Use the same commands `CaptureSession` runs (`composeApp/.../capture/CaptureSession.kt`: appops grant for
`ACTIVATE_VPN`, `adb reverse tcp:8898`, `adb forward ... localabstract:scrcpyvwr_capture_control`, `am start` of
`StartActivity`), or run the desktop app in dev against the watch and press **Start watching** on a watch app.
Expected: `adb shell dumpsys connectivity | grep -i vpn` shows a VPN network owned by the companion, and a request
from a watched app reaches the desktop. **Gate:** if the VPN can't be established, record the exact error; the spec
then shows "Network capture isn't available on this watch" (not a stop, the spec already covers it). Note it for
the report.

- [ ] **Step 3: Commit** `spikes/remote-access/notes/wear-vpn.md` with message `spike: VpnService on Wear OS`.

### Task 4: Spike S3 — restore network adb after a restart

**Files:**
- Modify: `spikes/remote-access/android/` (add a `BootReceiver` and a "Restore now" button)

**Interfaces:**
- Consumes: Task 2's app. Adds an Android adb client: try `io.github.muntashirakon:libadb-android` (pairing + TLS)
  first.

- [ ] **Step 1:** With the device plugged in: `adb shell pm grant com.programmersbox.scrcpyviewer.irohspike android.permission.WRITE_SECURE_SETTINGS`.
- [ ] **Step 2:** One-time pairing: the app shows a field for the Wireless debugging pairing code and port (Developer
  options › Wireless debugging › Pair device with pairing code) and pairs its own adb key over loopback.
- [ ] **Step 3:** Restore: `Settings.Global.putInt(resolver, "adb_wifi_enabled", 1)`, discover
  `_adb-tls-connect._tcp` on loopback with `NsdManager`, connect with the paired key, send the `tcpip:5555` service.
- [ ] **Step 4: Prove it**

Run: `adb reboot`, wait for boot with Wi-Fi on, let `BootReceiver` run, then
`adb shell getprop service.adb.tcp.port` (over USB) and, unplugged, Task 2's desktop path.
Expected: `5555`, and `adb connect` through iroh works with no cable used after the reboot. Run on the API 34
emulator and on a Samsung if one is attached (One UI may block `adb_wifi_enabled`). **Gate:** failure here is
recorded, not a stop; the spec then drops "Stay reachable after restart".

- [ ] **Step 5: Commit** with message `spike: restore network adb after restart`.

### Task 5: Spike S4 — find a device by its 6-digit code

**Files:**
- Modify: `spikes/remote-access/android/` and `spikes/remote-access/desktop/` (a "pair" mode in each)

**Interfaces:**
- Produces (spike only): `fun codeSecretKey(code: String): ByteArray` — 32 bytes from a slow KDF over
  `code + "scrcpyvwr-pair-v0"` (Argon2id via Bouncy Castle, memory 64 MiB, 3 passes; record the time it takes on
  the phone and on the watch emulator), used as the secret key of a **second, temporary iroh endpoint**.

- [ ] **Step 1:** Device "Link" button: generate a random 6-digit code, derive the key, bind a second endpoint with
  `secretKey = codeSecretKey(code)` and ALPN `scrcpyvwr/pair/0`, show the code. Its `NodeId` is published by iroh's
  own discovery, so no lookup service is needed.
- [ ] **Step 2:** Desktop `desktop pair <code>`: derive the same key, compute its public `NodeId`, connect with ALPN
  `scrcpyvwr/pair/0`; the device answers with its real `NodeId` on one stream, then closes the temporary endpoint.
- [ ] **Step 3: Prove it**

Run with the phone on mobile data and the desktop on Wi-Fi.
Expected: the desktop prints the device's real `NodeId` within 5 s of typing the code; a wrong code fails within
10 s. Record both times and the KDF time.

- [ ] **Step 4: Commit** with message `spike: link by 6-digit code via a code-derived endpoint`.

### Task 6: Spike S5 — latency on mobile data

**Files:**
- Create: `spikes/remote-access/notes/latency.md`

- [ ] **Step 1:** Physical phone on mobile data (ask the user), desktop on home Wi-Fi, Task 2's path.
- [ ] **Step 2: Measure**

Run: 20 × `time adb -s 127.0.0.1:15556 shell true` (median and p90); `adb push` 10 MB (MB/s);
`scrcpy -s 127.0.0.1:15556 -b 2M --max-fps 30 -m 1024 --print-fps` for 2 minutes (average fps), also with
`-b 1M`; direct vs relay.
Expected: numbers recorded side by side with the Cloudflare WebSocket spike (0.55 s shell, 4.5 MB/s push, "stutters
and lags"). Ask the user how the mirror feels.

- [ ] **Step 3: Commit** the notes with message `spike: latency over iroh on mobile data`.

### Task 7: Report and gate

**Files:**
- Create (on `feat/remote-access`, not the spike branch):
  `docs/superpowers/specs/2026-12-03-remote-access-spike-report.md`

- [ ] **Step 1:** Write one section per spike: what was run, pass/fail against its expected line, the numbers, and
  what it changes in the spec (for example "drop Stay reachable after restart on Samsung"). Add the Review Focus
  results and the Task 1 findings (binding build time, `.so` sizes, missing desktop natives, Rust needed on CI).
- [ ] **Step 2:** Commit it on `feat/remote-access`:

```bash
git switch feat/remote-access
git add docs/superpowers/specs/2026-12-03-remote-access-spike-report.md
git commit -m "docs: remote access spike report"
```

- [ ] **Step 3:** Bring the report to the user and stop. The next plan is written only after they read it.

---

## Later plans (written after the spike report, one sub-PR into `feat/remote-access` each)

1. `remote-protocol`: `RemoteTransport`, `RelayConfig`, `IrohTransport` (JVM and Android), control messages
   (`Hello`, `Ping`, `EndSession`, `SessionInfo`, `Busy`, `Disable`, `Forget`), `PairingCode`.
2. Companion split: `companion-core`, `RemoteAccessService`, `LinkedComputers`, always-on control socket, rename to
   "Scrcpy Vwr Companion".
3. Desktop plumbing: `RemoteDeviceStore`, `RemoteBridge`, `RemoteConnector`, Remote rows and tag, `remote:<serial>`
   options key, built-in "Remote (low data)" preset.
4. Simple view: companion card, split install button (edition detection, both APKs bundled), set up over USB and
   over Wireless Debugging, Turn off.
5. Link with a code: Remote tab in the Wi-Fi pairing dialog, PAKE, Allow prompts on the device.
6. Stay reachable after restart (if spike S3 passed).
7. Companion UIs: phone, tablet two-pane, `companion-wear` (capture page only if spike S2 passed).
8. Settings › Remote access (linked devices, relay), docs, MCP listing, final whole-branch review.
