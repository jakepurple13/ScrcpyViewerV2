# Network capture, phase 2: full tunnel — design

Date: 2026-11-30. Status: approved by the user 2026-11-30.
Builds on: `2026-11-30-network-capture-design.md` (phase 1, approach C, PR #108).
Research: `2026-11-30-full-tunnel-research.md`. Mockup: https://claude.ai/artifact/Nku3MfMmuKsjhFyeunWsQd

## 1. Intent

Phase 1 sees only traffic that goes through Android's HTTP proxy setting: HTTP, HTTPS and websockets. The user found
MQTT missing and asked to see "all network requests of any kind". Phase 2 carries every TCP and UDP connection of the
watched apps through the desktop, decodes MQTT, shows DNS, and shows anything else as raw TCP or UDP. It also adds an
**All apps** mode: capture every app on the phone and narrow the list with a filter that takes any number of apps.

Users: the user's team watching their own builds (MQTT-heavy IoT apps among them), QA, and anyone curious about an
app's traffic.

## 2. Goals, non-goals, anti-goals

**Goals**
- Every TCP and UDP connection of the watched apps reaches the desktop and back, IPv4 and IPv6.
- MQTT 3.1, 3.1.1 and 5.0 decoded (plain, TLS on 8883, and over websockets): CONNECT, SUBSCRIBE, PUBLISH (topic, QoS,
  retain, payload with the same Preview as HTTP bodies), PUBACK/SUBACK, PINGs, DISCONNECT.
- HTTP/HTTPS/websocket behave exactly as in phase 1, now also for apps that ignore the proxy setting.
- DNS questions and answers recorded; IP-only rows labelled with the name that resolved to them.
- Anything else: a raw TCP or UDP row with bytes each way, duration and a hex + text view of the first bytes.
- **All apps** mode with the mockup's multi-app filter, traffic-kind chips and App column.
- An **Unknown app** entry for connections Android can't tie to an app, each with its reason.

**Non-goals**
- Decrypting QUIC (HTTP/3). Shown as raw UDP; a "Block QUIC" option makes apps fall back to TCP (decryptable).
- HTTP/2 toward the app (ALPN stays `http/1.1`, plus `mqtt` where offered).
- Editing, replaying or mocking traffic.
- Android 9 and older (minSdk stays 29; full tunnel could go lower later, YAGNI now).

**Anti-goals**
- A crash or stall in the tunnel leaving the phone without network for longer than the 5 s watchdog.
- Any app traffic reaching services on this computer (phase 1's upstream guard stays; see 5.6 for emulators).
- Recording traffic of apps the user didn't pick in **Picked apps** mode.
- A tunnel stack under a GPL/AGPL license.

## 3. Decisions the user made

- Full tunnel is its own phase and branch, after PR #108 (2026-11-30).
- Connections we can't tie to an app get an "Unknown app (one of your watched apps)" entry with the reason.
- **All apps** mode: VPN takes every app except the companion; confirm once per switch. Multi-app filter: checklist with
  live counts, search, Select all / None, chips with ×, no chips = all apps; filter per tab or window.
- The All apps filter **starts with every app each session** (not remembered).
- System apps **always shown** in the filter list.
- Traffic-kind chips can be combined.

## 4. Approaches considered

- **hev-socks5-tunnel (MIT, C on lwIP) + small patch + Kotlin SOCKS5 server in the companion.** ~0.25 MB per ABI,
  TCP/UDP/IPv6, maintained. The patch puts each flow's original src/dst in the SOCKS username so the companion can
  call `getConnectionOwnerUid`. **Recommended** (research §1).
- **Go tun2socks (gVisor netstack) via gomobile.** Permissive, complete, but several MB per ABI and a Go toolchain in
  CI. Fallback if hev fails the spike.
- **Own Kotlin TCP/IP stack.** No native code, but weeks of TCP state-machine work and the riskiest option for the
  "never break the app's network" anti-goal.
- Excluded for license: HTTP Toolkit Android (AGPL-3.0), NetGuard, PCAPdroid, Shadowsocks (GPL-3.0).

## 5. How it works

### 5.1 Phone
- `VpnService.Builder`: routes `0.0.0.0/0` and `::/0`, a DNS server inside the tun subnet, MTU 1500.
  - Picked apps: `addAllowedApplication` per watched package (as phase 1).
  - All apps: `addDisallowedApplication(companion)` only.
- hev-socks5-tunnel reads the tun fd (JNI), turns packets into TCP flows and UDP-in-TCP streams, and connects to a
  SOCKS5 server on the companion's loopback with the patched username `src|dst`.
- The companion SOCKS server: looks up the uid (`getConnectionOwnerUid`, TCP with src+dst, UDP with src+dst then
  src+wildcard; one retry), then opens the relay to the desktop with **relay header v3** (phase 1's v2 token + proto,
  src, dst, dst name if any). Uid -1 is relayed only in All apps mode (where it's still a watched app's flow by
  construction) and tagged with a reason; in Picked apps mode the tunnel only carries picked apps, so -1 there is also
  one of them — tag it, never drop it (unlike phase 1's proxy relay, nothing else can reach the tunnel).
- Private DNS: in "Automatic", refuse TCP 853 so Android falls back to port 53 (recorded); in strict mode, DNS shows as
  an encrypted flow and the tab says so.
- Native crash safety: hev runs in the companion process; a crash kills the VPN with the process, and Android restores
  normal networking. The desktop marks open rows "Interrupted" and shows "The capture app stopped".

### 5.2 Desktop
- Relay accepts v3 streams (v2 keeps phase 1's proxy path for HTTP-proxy mode if ever needed; v1 rejected).
- TCP: sniff the first bytes (≤16, 300 ms): TLS → existing MITM path (then sniff the plaintext again: HTTP or MQTT);
  HTTP → existing HttpRelay with the fixed destination; MQTT CONNECT → MQTT relay with a parser tap; nothing in time →
  server-speaks-first raw relay; else raw.
- UDP: one `DatagramChannel` per destination per stream, 60 s idle; port 53 decoded as DNS and fed to a per-device
  `ip → name` map (TTL-bound); QUIC recorded as raw UDP.
- **Block QUIC** option (default **on**): UDP 443 is dropped so apps fall back to TCP/TLS. My call: decryptable
  traffic matters more to this audience than HTTP/3 fidelity; the switch lets a user turn it off.
- New exchange kinds: `Mqtt`, `Dns`, `Tcp`, `Udp` alongside `Http`, `WebSocket`, `Encrypted`; the 256 MB body budget
  covers MQTT payloads and raw byte captures (first 64 KB per direction for raw flows).
- Upstream guard (phase 1 C1) applies to every flow.

### 5.3 UI (mockup)
- Capture bar: **Picked apps | All apps** segmented control; All apps asks once ("Watch every app?") and shows a
  "Whole phone" chip while on.
- All apps: App column, multi-app filter (checklist with counts, search, Select all / None, chips), filter starts
  with every app, system apps always listed, "Unknown app" listed when it has rows.
- Kind chips: All, HTTP, WS, MQTT, DNS, TCP, UDP, Errors — multi-select.
- Detail: MQTT timeline (like websocket Messages) with topic, QoS, retain, payload Preview; DNS question/answers;
  raw TCP/UDP hex + text view; Unknown app rows explain the reason.
- Copy as cURL stays HTTP-only; MQTT rows get "Copy as mosquitto_pub" (topic, payload, QoS, retain, host/port).
- Windows: each window has its own mode-independent app filter in All apps mode.
- Adaptive at 360/520/700/1000 dp; every state change animates; reduce motion snaps or fades.

### 5.4 Settings
- Network section: Block QUIC (on), Let emulator apps reach this computer via 10.0.2.2 (off — see 5.6).

### 5.5 MCP readiness
- New kinds and the app filter go through `NetworkController`/`CaptureRegistry`, so the MCP phase can expose them.

### 5.6 Emulators
- Inside the emulator, `10.0.2.2` is the host's loopback. With a full tunnel the desktop makes the upstream
  connection, so `10.0.2.2` would have to map to `127.0.0.1`, which phase 1's guard blocks. My call: a setting, off by
  default, "Let emulator apps reach this computer", applies only to emulator serials and only maps `10.0.2.2`;
  `10.0.2.3` (emulator DNS) maps to the computer's resolver always.

## 6. Risks and spike first

The plan's first task is the throwaway spike from research §6 (emulator, ~1.5–2 h), gating the build:
1. hev builds with the NDK for arm64-v8a and x86_64, the patch carries src/dst, the companion SOCKS server gets every
   TCP and UDP flow of an allowed test app.
2. Per-flow uid attribution rate for TCP and UDP (and whether the emulator kernel has `CONFIG_INET_UDP_DIAG`).
3. Flows reach the desktop and back; the app works; MQTT PUBLISH decoded.
4. DNS forward-and-record labels flows; fake-IP mode compared.
5. Teardown, and killing the companion process, restore networking within 5 s.
If 1 or 3 fail: stop and bring results back (fallback: Go tun2socks).

## 7. Left to the builder
- Exact JNI glue and Gradle/CMake setup for hev; ABIs beyond arm64-v8a/x86_64.
- Relay v3 byte layout details; MQTT parser structure; raw hex view layout.
- Ring-buffer and per-flow caps beyond the stated ones.
