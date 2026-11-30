# Full Tunnel (Network capture phase 2) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Carry every TCP and UDP connection of the watched apps (or all apps) through the desktop, decode MQTT and DNS, show other traffic raw, and add an All apps mode with a multi-app filter.

**Architecture:** The companion's VPN routes all traffic of the watched apps into hev-socks5-tunnel (vendored C, built with the NDK, patched to put each flow's original src/dst in the SOCKS username). A Kotlin SOCKS5 server in the companion looks up the owning uid and forwards each flow to the desktop with relay header v3. The desktop sniffs each TCP flow (TLS → existing MITM, HTTP → existing relay, MQTT → MQTT tap, else raw) and relays UDP-in-TCP datagrams (DNS decoded, QUIC raw or blocked).

**Tech Stack:** Kotlin 2.3.21, Compose Multiplatform 1.12.2, AGP 9.x + NDK/CMake (companion), hev-socks5-tunnel (MIT), existing capture core (Tasks of phase 1).

**Spec:** `docs/superpowers/specs/2026-11-30-full-tunnel-design.md` (approved). Research: `docs/superpowers/specs/2026-11-30-full-tunnel-research.md`. Mockup: https://claude.ai/artifact/Nku3MfMmuKsjhFyeunWsQd

## Global Constraints

- Branch `feat/full-tunnel`, based on `feat/network-capture` (PR #108); rebase onto main after #108 merges.
- Tunnel stack: hev-socks5-tunnel only (MIT); no GPL/AGPL code. Fallback (only if the spike fails, with user approval): Go tun2socks.
- minSdk stays 29. ABIs: arm64-v8a and x86_64 (emulator).
- Modes: **Picked apps** (`addAllowedApplication` per package) and **All apps** (`addDisallowedApplication(companion)` only). All apps asks once per switch; "Whole phone" chip while on.
- All apps filter: multi-select, starts with every app each session (not remembered), system apps always listed, "Unknown app (one of your watched apps)" listed when it has rows; filter per tab or window.
- Kind chips: All, HTTP, WS, MQTT, DNS, TCP, UDP, Errors — multi-select.
- Unknown-uid flows in the tunnel are kept and tagged with a reason (short-lived, unconnected UDP, system DNS) — never dropped.
- Block QUIC: default **on** (drop UDP 443). Setting "Let emulator apps reach this computer (10.0.2.2)": default **off**, emulator serials only; `10.0.2.3` always maps to the computer's resolver.
- Private DNS "Automatic": refuse TCP 853 so DNS falls back to 53; strict mode shown as encrypted with a note.
- Upstream guard (phase 1 C1) applies to every flow; relay header v3 carries the per-run token; v1 rejected.
- Raw flows keep the first 64 KB per direction; MQTT payloads and raw bytes count toward the 256 MB per-device budget.
- MQTT rows: "Copy as mosquitto_pub". cURL stays HTTP-only.
- Phone recovers network within 5 s of the desktop going away or the companion process dying.
- UI rules from CLAUDE.md: 360/520/700/1000 dp narrow tests, motion passed explicitly, every state change animates.
- Gradle serial only (`-Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx4g`).
- **Gate:** if the spike (Task 1) fails flow capture or round trip, stop and report to the user.

## Review Focus

1. A watched app with heavy traffic (video streaming) while the desktop is slow → the app slows but never stalls forever; memory stays bounded (raw caps, body budget). (Tasks 4, 6, 7)
2. Companion process killed mid-capture (`am force-stop`) → Android drops the VPN, network returns, desktop marks rows Interrupted. (Tasks 4, 14)
3. UDP DNS from the system resolver (uid -1) and QUIC with Block QUIC on → DNS still works and is recorded; apps fall back to TCP and keep working. (Tasks 4, 6)
4. MQTT with a 1 MB retained payload or a malformed remaining-length → relayed unchanged, parser caps and goes inert without breaking the connection. (Task 7)
5. Switching Picked ↔ All apps while flows are open → open flows end cleanly, VPN re-established once, no app left without network. (Tasks 4, 10)

---

### Task 1: Spike on the emulator (GATE, throwaway)

**Files:** scratch dir outside the repo; results `docs/superpowers/plans/2026-11-30-full-tunnel-spike-results.md`.

- [ ] **Step 1:** Follow research §6 exactly: build hev for arm64/x86_64 with the src/dst-username patch, a minimal companion VPN + Kotlin SOCKS5 server + raw-socket probe APK (MQTT 3.1.1/5.0 to mosquitto on the Mac via 10.0.2.2:1883, a UDP echo, a DNS lookup, an HTTPS GET), and a tiny desktop relay that logs flows and decodes one MQTT PUBLISH.
- [ ] **Step 2:** Record for each research §6 criterion (i)–(vi): pass/fail with log excerpts; uid attribution rates for TCP and UDP; whether `CONFIG_INET_UDP_DIAG` works; DNS fake-IP vs forward comparison; teardown and `am force-stop` recovery time; APK size delta.
- [ ] **Step 3:** If (i) or (iii) fails: STOP and report. Otherwise commit the results file only: `docs: full tunnel spike results`.

### Task 2: Vendored hev-socks5-tunnel + JNI

**Files:** Create `companion/src/main/cpp/hev-socks5-tunnel/` (git subtree or vendored at a pinned tag, with LICENSE), `companion/src/main/cpp/patches/0001-src-dst-username.patch` (applied in the vendored copy, documented), `companion/src/main/cpp/CMakeLists.txt`, `companion/src/main/cpp/tunnel_jni.c`, `companion/src/main/kotlin/.../capture/tunnel/HevTunnel.kt`; Modify `companion/build.gradle.kts` (externalNativeBuild, ndkVersion, abiFilters arm64-v8a + x86_64), `composeApp/config/libraries` (license entry), README Acknowledgements.
**Interfaces — Produces:** `object HevTunnel { fun start(tunFd: Int, socksPort: Int, mtu: Int): Unit; fun stop(): Unit; val running: Boolean }`; username format `"<srcIp>|<srcPort>|<dstIp>|<dstPort>"` (IPv6 in brackets).

- [ ] **Step 1: Failing test:** JVM unit test for a Kotlin `parseFlowUsername(s: String): FlowTuple` (`data class FlowTuple(src: InetSocketAddress, dst: InetSocketAddress)`) covering IPv4, IPv6, malformed → null.
- [ ] **Step 2–4:** RED, implement parser + native build + JNI, GREEN; `./gradlew :companion:assembleRelease` succeeds for both ABIs; record APK size.
- [ ] **Step 5: Commit** `feat(companion): vendored hev-socks5-tunnel with flow-tuple patch`.

### Task 3: Protocol v3 and start options

**Files:** Modify `capture-protocol/.../RelayHeader.kt`, `Control.kt`; tests.
**Interfaces — Produces:** `RelayHeader` v3 = v2 fields (token, uid, connId) + `proto: Proto { TCP, UDP }` + `src: InetSocketAddress` + `dst: Destination(ip: InetAddress?, name: String?, port: Int)` + `reason: UidReason { Resolved, ShortLived, UnconnectedUdp, SystemDns, Unknown }`; `ControlMessage.Start` gains `mode: CaptureMode { Picked, All }`, `blockQuic: Boolean`; `Status` gains `privateDns: String?` ("off" | "automatic" | "strict:<host>").
- [ ] **Steps:** round-trip tests for v3 with IPv4/IPv6/name destinations; v1 still rejected; v2 still readable; Start/Status JSON with new fields and defaults (old JSON without them decodes). RED → implement → GREEN → commit `feat(capture): relay header v3 and full-tunnel start options`.

### Task 4: Companion full-tunnel service

**Files:** Modify `CaptureVpnService.kt`, `CaptureState.kt`; Create `tunnel/SocksServer.kt`, `tunnel/FlowAttribution.kt`, `tunnel/TunnelConfig.kt`; tests.
**Interfaces — Consumes:** Tasks 2, 3. **Produces:** `fun vpnPlan(mode: CaptureMode, packages: List<String>, self: String): VpnPlan` (routes, DNS addr, allowed/disallowed lists); `class SocksServer(port, onFlow: (FlowTuple, Socket) -> Unit)`; `fun attribute(lookup: (Int, InetSocketAddress, InetSocketAddress) -> Int, t: FlowTuple, proto): Pair<Int, UidReason>`.
- Behavior: VPN per `vpnPlan`; `HevTunnel.start` on the tun fd; SOCKS server on 127.0.0.1 (IPv4 literal); per flow: attribute (TCP src+dst; UDP src+dst then src+wildcard; one 50 ms retry; port 53 from netd → SystemDns), relay v3 with token; Block QUIC drops UDP dst port 443 at the SOCKS UDP associate; TCP 853 refused when Private DNS is automatic; teardown stops hev before closing the fd; watchdog unchanged (5 s).
- [ ] **Steps:** unit tests for `vpnPlan` (Picked: allowed list exactly the packages, never empty; All: only the companion disallowed), `attribute` (resolved, retry, UDP wildcard, port 53 SystemDns), QUIC drop rule, 853 rule. RED → implement → GREEN; on emulator: start in Picked with the probe app, all four probe protocols reach the desktop test relay; `am force-stop` companion → network back < 5 s. Commit `feat(companion): full tunnel with per-flow attribution`.

### Task 5: Desktop relay v3 and TCP router

**Files:** Modify `CaptureSession.kt`, `CaptureProxy.kt`, `HttpRelay.kt`, `TlsSniff.kt`; Create `capture/FlowRouter.kt`, `capture/RawRelay.kt`; tests.
**Interfaces — Produces:** `sealed interface Sniffed { Tls; Http; Mqtt; ServerFirst; Raw }`; `fun sniff(peek: ByteArray, n: Int, timedOut: Boolean): Sniffed`; `class FlowRouter(proxy: CaptureProxy, mqtt: MqttRelay, raw: RawRelay, guard: UpstreamGuard)` with `fun route(header: RelayHeader, socket: Socket)`.
- Behavior per spec 5.2: 16-byte / 300 ms sniff with `mark/reset`; TLS → MITM with SNI or header name/ip, ALPN `http/1.1` + `mqtt`, then plaintext re-sniff (HTTP or MQTT); HTTP → HttpRelay with fixed destination; ServerFirst/Raw → RawRelay (bytes each way, first 64 KB per direction kept, duration); guard on every destination; emulator mapping per Global Constraints.
- [ ] **Steps:** tests for `sniff` (TLS ClientHello, each HTTP method, `PRI *` → Raw, MQTT 3.1/3.1.1/5.0 CONNECT, timeout → ServerFirst); router integration with local servers: HTTPS via v3 recorded like phase 1; plain TCP echo recorded as Raw; SMTP-style server-first recorded; guard blocks 127.0.0.1; emulator mapping only with the setting on. RED → GREEN → commit `feat(capture): relay v3 TCP router with protocol sniffing`.

### Task 6: UDP relay, DNS and QUIC

**Files:** Create `capture/UdpRelay.kt`, `capture/Dns.kt`, `capture/NameMap.kt`; tests.
**Interfaces — Produces:** `fun parseUdpFrame(input): UdpFrame?` / `fun writeUdpFrame(out, UdpFrame)` (hev UDP-in-TCP format `DATLEN HDRLEN ATYP ADDR PORT DATA`); `fun decodeDns(bytes): DnsMessage?` (questions, answers A/AAAA/CNAME, rcode); `class NameMap(ttlCap: Duration)` with `fun record(answers)`, `fun nameFor(ip): String?`.
- Behavior: one `DatagramChannel` per destination per stream, 60 s idle close; port 53 → `Dns` exchange + NameMap; QUIC long header → Raw UDP exchange (when Block QUIC is off; the phone drops it when on).
- [ ] **Steps:** frame round-trip tests (v4/v6/name), DNS decode with real captured fixtures (A, AAAA, CNAME chain, NXDOMAIN), NameMap TTL expiry and "last name wins", UDP echo integration test, idle close. RED → GREEN → commit `feat(capture): UDP relay with DNS decoding`.

### Task 7: MQTT parser and relay

**Files:** Create `capture/Mqtt.kt` (parser), `capture/MqttRelay.kt`; Modify `WebSocketFrames.kt` consumer for `Sec-WebSocket-Protocol: mqtt`; tests.
**Interfaces — Produces:** `data class MqttPacket(type: MqttType, outgoing: Boolean, at: Long, topic: String?, qos: Int?, retain: Boolean?, packetId: Int?, payload: BodyTap?, properties: Map<String,String>, reasonCode: Int?)`; `class MqttTap(outgoing, version: Int, clock, onPacket)` with `fun feed(bytes, off, len)` (incremental, never throws, inert on violation, payload capped by BodyTap 2 MB).
- [ ] **Steps:** tests: CONNECT 3.1/3.1.1/5.0 (with properties), PUBLISH QoS 0/1/2 with retain, SUBSCRIBE/SUBACK, PING, DISCONNECT, packets split across feeds at every byte, remaining-length 4 bytes, malformed varint → inert, 1 MB payload capped/total counted; MqttRelay integration against a local test broker (a tiny in-test MQTT echo server). RED → GREEN → commit `feat(capture): MQTT decoding`.

### Task 8: Exchange kinds, budget and exports

**Files:** Modify `Exchange.kt`, `Exports.kt`, `NetworkController.kt` (budget accounting); tests.
**Interfaces — Produces:** `Kind` adds `Mqtt, Dns, Tcp, Udp`; `Exchange` adds `proto`, `mqtt: List<MqttPacket>`, `dns: DnsMessage?`, `raw: RawCapture?(upFirst64k, downFirst64k)`, `uidReason`; `fun mosquittoPub(e: Exchange, packet: MqttPacket): String`; HAR: non-HTTP exchanges included as entries with `_kind` and comments (documented).
- [ ] **Steps:** tests for mosquitto_pub quoting (bash), HAR includes new kinds without breaking HAR 1.2 required fields, budget counts MQTT payloads and raw captures and drops oldest. RED → GREEN → commit `feat(capture): exchange kinds for MQTT, DNS and raw flows`.

### Task 9: Settings and emulator host access

**Files:** Modify the app settings model + Settings › Network UI (find the existing settings registry), `CaptureSession.kt` (pass blockQuic, emulator flag); tests incl. Settings narrow tests.
- [ ] **Steps:** settings persisted with defaults Block QUIC on, emulator host access off; Start carries `blockQuic`; emulator mapping applied only for `emulator-*` serials with the setting on; UI rows with AdaptiveRow at 360–1000 dp. RED → GREEN → commit `feat(network): Block QUIC and emulator host access settings`.

### Task 10: Controller — modes, multi-app filter, unknown app

**Files:** Modify `NetworkController.kt`, `NetworkView.kt`, `CaptureRegistry.kt`; tests.
**Interfaces — Produces:** `enum class CaptureMode { Picked, All }` on the controller (`var mode`, `fun requestMode(m)`, `NetConfirm.WholePhone`); `NetworkView.appFilter: Set<String>` (empty = all; reset to empty each session start); `NetworkView.kinds: Set<KindChip>`; pseudo-package `UNKNOWN_APP`; `fun appsSeen(): List<AppSeen(pkg, label, count, system)>`.
- [ ] **Steps:** tests: switching to All asks once then sends Start/Update with mode All; switching back re-establishes once; filter empty shows all, multi-select subset, starts empty each session; unknown-uid exchanges listed under UNKNOWN_APP with reason; kinds multi-select combine; Picked mode never stores another app's flows (only possible via unknown flows — kept and tagged per ruling). RED → GREEN → commit `feat(network): All apps mode with a multi-app filter`.

### Task 11: UI — mode switch, App column, filter, kind chips

**Files:** Modify `NetworkBars.kt`, `NetworkList.kt`, `NetworkTab.kt`, `NetworkWindow.kt`; Create `AppFilterMenu.kt`; tests (`NetworkAllAppsTest`, narrow tests).
- Per mockup: segmented Picked | All apps, confirm dialog copy from the mockup, "Whole phone" chip, Apps button with count badge, checklist (search, Select all / None, counts, system apps listed, Unknown app), chips with × (fade/scale in/out), App column (dot + label; drops label < 460 dp), kind chips with counts; rows leaving/joining the filter fade and glide (existing animateItem rules).
- [ ] **Steps:** tests per mockup behaviors + narrow 360/520/700/1000 + motion on/off; screenshots to the sdd folder and Read them. RED → GREEN → commit `feat(network): All apps UI`.

### Task 12: UI — detail views for new kinds

**Files:** Modify `NetworkDetail.kt`, `BodyRender.kt`; Create `MqttTimeline.kt`, `DnsView.kt`, `RawView.kt`; tests.
- MQTT timeline (like websocket Messages: direction, type badge, topic, QoS, retain, payload preview via BodyRender, timestamps), "Copy as mosquitto_pub" on PUBLISH rows; DNS question/answers table; raw hex + text side by side (lazy, 16 bytes per line); Unknown app reason text from the mockup.
- [ ] **Steps:** scene tests for each view, narrow tests, motion. RED → GREEN → commit `feat(network): MQTT, DNS and raw detail views`.

### Task 13: CI and docs

**Files:** `.github/workflows/build.yml` + `.github/actions/setup-android-sdk` (NDK + CMake install), README (Network section: full tunnel, All apps, MQTT/DNS/raw, Block QUIC, emulator setting, privacy note that All apps routes the whole phone through this computer), `site/index.html`.
- [ ] **Steps:** actionlint clean; local `:companion:assembleRelease` with the NDK; docs reviewed for plain language. Commit `ci,docs: NDK build and full tunnel docs`.

### Task 14: Device test

**Files:** Extend `NetworkCaptureDeviceTest.kt` (or a new `FullTunnelDeviceTest.kt`); the probe APK lives in the scratch dir (not committed).
- [ ] **Steps:** on emulator-5554 and R5CX12GDWPZ: MQTT PUBLISH decoded; DNS recorded; UDP echo raw; HTTPS still decrypted; All apps mode captures two apps with the filter; Block QUIC on → QUIC dropped and the app falls back; `am force-stop` companion → network back < 5 s. Commit `test(capture): full tunnel device test`.
