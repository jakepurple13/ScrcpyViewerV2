# Network capture: full tunnel (approach B) research

Date: 2026-11-30. Research only; nothing here was built or run. Inputs: design
`docs/superpowers/specs/2026-11-30-network-capture-design.md` (sections 4, 5.1, 5.7) and spike results
`docs/superpowers/plans/2026-11-30-network-capture-spike-results.md`.

Goal of approach B: every packet of the watched apps (TCP and UDP, IPv4 and IPv6) enters the companion's tun, is
turned back into flows, attributed to a uid, and carried to the desktop over `adb reverse`. The desktop decodes HTTP(S)
as today, decodes MQTT, and records everything else as raw flows. The app must keep working.

Licensing ground rule: the repo has no LICENSE file, so the project is "all rights reserved" by default. Anything
bundled into the companion must be permissive (MIT, BSD, Apache-2.0) or file-level copyleft at most (MPL-2.0, with
its source-offer duties). GPL and AGPL code is excluded: it would force the whole companion (and arguably the
bundle) under GPL terms.

**Recommendation in one line:** hev-socks5-tunnel (MIT, C, lwIP) built from source with a ~20-line patch that puts
each flow's original 4-tuple into the SOCKS5 username, pointed at a tiny Kotlin SOCKS5 server inside the companion
that does the uid lookup and re-emits each flow on the existing relay with a version 2 header.

---

## 1. Userspace TCP/IP stack options

### 1a. hev-socks5-tunnel (heiher)

- Repo: https://github.com/heiher/hev-socks5-tunnel. **MIT**. Very active (push 2026-11-29, ~2.1k stars, release
  2.20.0 on 2026-11-13). C, built on heiher's lwIP fork (`third-part/lwip`, lwIP is BSD-3-clause:
  https://savannah.nongnu.org/projects/lwip/) and hev-task-system (MIT). hev-socks5-core is MIT.
- Features (README): IPv4/IPv6 dual stack, TCP redirect, UDP redirect (full-cone NAT, UDP-in-UDP via standard SOCKS5
  UDP ASSOCIATE, or **UDP-in-TCP**, a hev extension), optional local ICMP echo, "mapdns" fake-IP DNS.
- Android integration: `ndk-build` with the repo cloned as `jni/` (README "Android"). JNI surface is four static
  natives: `TProxyStartService(configPath, fd)`, `TProxyStopService()`, `TProxyIsRunning()`, `TProxyGetStats()`. The
  Java class/package the natives register to is set by `-DPKGNAME=... -DCLSNAME=...` in `Application.mk`.
- Prebuilt: each release ships `hev-socks5-tunnel.aar` (617,551 bytes, four ABIs, natives bound to
  `hev.htproxy.TProxyService`, with its own `proguard.txt`). **We cannot use the prebuilt** because of the patch
  below; we build it ourselves with the NDK (one more native build step in the companion's Gradle, `externalNativeBuild
  { ndkBuild }`).
- Size per ABI (2.20.0 release binaries, stripped executables, a good proxy for the `.so`): arm64-v8a 252,656 B,
  armeabi-v7a 170,596 B, x86 277,464 B, x86_64 252,704 B. Shipping arm64-v8a + x86_64 (emulators) adds about 0.5 MB
  uncompressed, less in the APK.
- Users on Android: SocksTun (heiher/sockstun, MIT, the reference VpnService app), Orbot, EasyssTun. Mature.
- How flows exit: hev opens one SOCKS5 connection per TCP flow (and one per UDP source endpoint) to the configured
  SOCKS server. The SOCKS request carries only the destination: `hev_socks5_session_tcp_construct` builds it from
  `pcb->local_ip/local_port` (the app's destination) and drops `pcb->remote_ip/remote_port` (the app's source)
  (`src/hev-socks5-session-tcp.c`). With mapdns on, the destination becomes a **domain name** when the IPv4 address is
  a mapped fake IP (`hev_socks5_addr_from_lwip` in `src/misc/hev-utils.c`).
- **The attribution gap and the patch.** The uid lookup needs the app's source address and port, which hev does not
  forward. hev-socks5-core already supports per-client auth (`hev_socks5_client_set_auth(client, user, pass)`,
  `include/hev-socks5-client.h`), and the session code calls it from the global config
  (`src/hev-socks5-session.c`). Patch: in the TCP and UDP session constructors, format
  `"<proto>|<srcIp>|<srcPort>|<dstIp>|<dstPort>"` from the lwIP pcb into a buffer owned by the session and call
  `hev_socks5_client_set_auth` with it (password any fixed string). RFC 1929 allows 255-byte usernames, enough for
  two IPv6 addresses. Estimate 20-40 lines of C. MIT allows modifying and shipping it; keep the notice.
- Where the SOCKS server lives: **inside the companion**, on `127.0.0.1:<port>`. hev runs in the companion's process,
  so its sockets are the companion's; the companion is not in `addAllowedApplication`, so they never re-enter the tun
  (no `protect()` loop). The Kotlin SOCKS server reads the username, calls `getConnectionOwnerUid` at once (while the
  app's socket is alive), then opens the existing `adb reverse` relay stream with a new header (section 4). Putting
  the SOCKS server on the desktop instead would need a control-channel round trip per flow for the uid, racing the
  app's socket lifetime (the A spike already saw one miss on a short-lived Chrome preconnect).
- UDP: use `udp: 'tcp'` (UDP-in-TCP). `adb reverse` forwards TCP only, so UDP has to ride in a TCP stream anyway.
  Spec (hev-socks5-core README, "UDP-in-TCP"): request `CMD = 0x05`; each datagram is framed as
  `DATLEN(2) HDRLEN(1) ATYP DST.ADDR DST.PORT DATA`. The companion passes the framed stream through unchanged; the
  desktop parses it.

### 1b. tun2socks variants and other stacks

- **xjasonlyu/tun2socks**: MIT, Go, gVisor netstack (Apache-2.0), very active (push 2026-11-30, 5.6k stars). Full
  IPv6, TCP and UDP. Release `tun2socks-linux-arm64.zip` is 4,166,805 B zipped; a Go binary like this is ~10+ MB
  uncompressed per ABI (estimate; measure before choosing). Android would need gomobile or a JNI shim around a cgo
  `c-shared` build. Same uid gap as hev (SOCKS carries only the destination), but in Go it is easy to plug a custom
  dialer instead of SOCKS. Rethink DNS (celzero/rethink-app, Apache-2.0, with celzero/firestack, MPL-2.0, gVisor) is
  a production Android example of this design including per-flow uid lookup.
- **badvpn tun2socks** (ambrop72/badvpn): BSD-3-clause, C, lwIP. **Repo archived** (last push 2021-08). UDP needs the
  separate `badvpn-udpgw` helper protocol. Not recommended (unmaintained).
- **eycorsican/go-tun2socks**: MIT, Go + cgo lwIP. **Archived** (2021-02). Not recommended.
- **Shadowsocks Android**: GPL-3.0 (LICENSE). Excluded. (Historically used badvpn tun2socks; now shadowsocks-rust.)
- **NetGuard** (M66B/NetGuard): GPL-3.0. Excluded.
- **PCAPdroid** (emanuele-f/PCAPdroid, own C stack "zdtun"): GPL-3.0. Excluded. Its docs are still useful reading on
  how an L4 proxy fakes SEQ/ACK and windows (`docs/how_it_works.md`).
- **HTTP Toolkit Android** (httptoolkit/httptoolkit-android): **AGPL-3.0**, not Apache. Excluded. Its stack is the
  Java package `tech.httptoolkit.android.vpn` (`SessionHandler`, `SessionManager`, `Session`,
  `socket/SocketNIODataService`, `ClientPacketWriter`, `transport/tcp/TCPPacketFactory`, `transport/udp/...`,
  `transport/ip/IPv4Header` - IPv4 only). Its README says it was "originally based on ToyShark ... based on AT&T's ARO
  project, all used under the Apache 2 license".
- **ToyShark** (LipiLee/ToyShark): **Apache-2.0**, Java, the permissive ancestor of HTTP Toolkit's stack (classes
  `SessionHandler`, `SessionManager`, `TCPPacketFactory`, `UDPPacketFactory`, `IPv4Header`, `SocketNIODataService`).
  Stale (2019), IPv4 only, rough edges that HTTP Toolkit later fixed under AGPL (we must not copy those fixes).
- **hexene/LocalVPN**: Apache-2.0, Java, stale (2019), IPv4, minimal TCP state machine. A teaching example.
- **eycorsican/leaf** (Apache-2.0, Rust) and others exist but add a Rust toolchain for no gain over hev.

### 1c. Writing a minimal TCP state machine in Kotlin

What it takes (from the ToyShark / LocalVPN / PCAPdroid designs): parse IPv4 and IPv6 headers (extension headers for
v6), TCP options (MSS, window scale, SACK-permitted; we may decline SACK and scaling), compute checksums with the
pseudo-header; per-flow state (SYN_RECEIVED, ESTABLISHED, FIN_WAIT, CLOSE_WAIT, LAST_ACK, TIME_WAIT); answer SYN with
SYN-ACK only after the upstream connect succeeds (else RST); track our SEQ and the app's ACK; segment upstream data
by the app's MSS and **advertised window** (do not overrun it, or apps stall); retransmit our unacked data on a timer
because the tun can drop (a full packet queue drops silently); handle the app's retransmits and out-of-order segments
(simplest: drop out-of-order and re-ACK the last in-order byte); half-close (FIN one way, data the other); RST both
ways; idle timeouts; IP fragmentation (rare, but UDP DNS/QUIC can hit it); ICMP unreachable for refused UDP. Plus UDP
flow table with idle expiry.

Estimate: 2,000-3,500 lines of Kotlin plus a packet-level test harness, 2-4 weeks to reach "browsers and streaming
apps do not stall". The failure mode is the one the design warned about: a bug breaks the watched app's networking,
often only under load (window/ack bugs) or on IPv6. Throughput in Kotlin with a single tun reader is fine for
debugging but well below lwIP/gVisor.

### Comparison

| Option | License | Language | APK size impact | TCP / UDP / IPv6 | uid attribution story | Effort | Risk |
|---|---|---|---|---|---|---|---|
| hev-socks5-tunnel, patched | MIT (+ lwIP BSD) | C via NDK, 4 JNI calls | ~0.25 MB per ABI | yes / yes (UDP-in-TCP) / yes | 20-40 line C patch puts 4-tuple in SOCKS username; companion SOCKS server looks up uid | Low-medium (NDK build + patch + Kotlin SOCKS server) | Low: mature stack; risk is our patch and the NDK build in CI |
| hev-socks5-tunnel, prebuilt AAR | MIT | C (AAR) | ~0.6 MB all ABIs | yes / yes / yes | **None per flow** (destination only) | Low | Fails the attribution requirement |
| xjasonlyu/tun2socks (gVisor) | MIT + Apache-2.0 | Go (gomobile/cgo) | est. 10+ MB per ABI | yes / yes / yes | Custom Go dialer can pass the tuple | Medium (Go toolchain in CI, JNI/gomobile) | Medium: size, Go toolchain, GC pauses |
| firestack (Rethink) | MPL-2.0 | Go | similar to above | yes / yes / yes | Built-in uid callback design | Medium-high (large, DNS-firewall oriented) | Medium: much unneeded code; MPL duties |
| badvpn tun2socks | BSD-3 | C | small | yes / via udpgw / partial | none | Medium | High: archived 2021 |
| go-tun2socks | MIT | Go + cgo lwIP | large | yes / yes / yes | dialer | Medium | High: archived 2021 |
| ToyShark / LocalVPN derived | Apache-2.0 | Java | tiny | yes / yes / **no IPv6** | Full tuple in hand | High (must fix and extend it) | High: stale, IPv4 only, known stalls |
| Own Kotlin stack | ours | Kotlin | tiny | all, if we build it | Full tuple in hand | High (2-4 weeks) | High: subtle TCP bugs break apps |
| NetGuard, PCAPdroid, HTTP Toolkit, Shadowsocks | GPL-3.0 / AGPL-3.0 | - | - | - | - | - | **Excluded: license** |

**Recommended: patched hev-socks5-tunnel.** It is the only small, permissive, actively maintained stack with TCP,
UDP and IPv6, and the attribution gap is closed with a small, reviewable patch at the one place the original tuple
is known. Fallback if the patch or NDK build turns out costly: xjasonlyu/tun2socks with a custom dialer.

## 2. Per-flow uid attribution in a full tunnel

- API: `ConnectivityManager.getConnectionOwnerUid(protocol, local, remote)`, API 29 (matches the companion's minSdk
  29). Only `IPPROTO_TCP` and `IPPROTO_UDP`. Returns `Process.INVALID_UID` if not found; throws `SecurityException` if
  the caller is not the active VpnService for the current user
  (https://developer.android.com/reference/android/net/ConnectivityManager#getConnectionOwnerUid(int,%20java.net.InetSocketAddress,%20java.net.InetSocketAddress)).
- Origin commit (AOSP frameworks/base `0ac2c094`): implemented with netlink `inet_diag`; "Only connections for UIDs
  that apply to the calling VPN app will be resolved"; TCP needs source and destination; UDP needs source and
  destination **or just the source**; UDP depends on the kernel having `CONFIG_INET_UDP_DIAG=y`
  (https://android.googlesource.com/platform/frameworks/base/+/0ac2c0945b00d7716319bc5aa86ce0b249f14cea).
- Arguments in the full tunnel, from the app's point of view (same rule the A spike proved: `local` = the app's end):
  - TCP: `local = srcIp:srcPort` from the IP packet (the VPN interface address, for example `198.18.0.1:43210`, or
    the v6 address), `remote = dstIp:dstPort` exactly as the app connected, **including a mapdns fake IP** (the
    kernel socket is connected to the fake IP). This is why the patched username carries the original `dstIp`, not
    the domain name hev puts in the SOCKS request.
  - UDP: `local = srcIp:srcPort`, `remote = dstIp:dstPort` for connected sockets; for unconnected sockets (DNS
    libraries, QUIC before connect, MQTT-SN) retry with `remote = 0.0.0.0:0` / `[::]:0` (the partial match).
- Known issues: lookups race with short-lived sockets (the A spike: 75 of 76 hit, one cancelled preconnect missed).
  Look up on the first SOCKS byte, retry once, then tag "unknown app". UDP depends on the kernel config (assume
  present on modern GKI kernels; the spike must check). DNS queries made by the system resolver (netd) on an app's
  behalf are owned by the DNS uid, not the app, and are outside the VPN's uid range, so expect `INVALID_UID` for UDP
  53 when the app uses `getaddrinfo`; attribute DNS by answer (section 3) rather than by uid.
- Carrying the uid to the desktop: the companion SOCKS server does the lookup and writes the relay header, so the
  desktop never sees SOCKS. If later the SOCKS server moves to the desktop, the same username format plus a control
  message `uid?(tuple)` would work, at the race cost noted above.
- Note: `Uids:` in the A spike's `dumpsys connectivity` listed `10243` and `20243` (a second user); per-user uids
  must be mapped back to packages per user.

## 3. DNS

VPN setup: `addDnsServer(<address inside the tun subnet>)`, routes `0.0.0.0/0` and `::/0`, so all DNS of allowed
apps enters the tun as UDP/TCP port 53.

- **Option A, fake IP (hev mapdns).** hev answers A queries for the mapdns address itself with addresses from a pool
  (default `100.64.0.0/10`, TTL 1 s; `src/hev-mapped-dns.c` answers only QTYPE 1 / class IN; AAAA, HTTPS (65) and
  others get an empty NOERROR answer, so apps fall back to IPv4). A later TCP connect to a fake IP leaves hev as a
  SOCKS CONNECT **with the hostname**. Pros: every TCP flow carries its name even without SNI (MQTT on 1883 to a
  hostname, plain sockets), and the desktop resolves names from the computer, which is what the MITM wants anyway.
  Cons: IPv4 only (IPv6 resolution suppressed for watched apps), fake IPs show in app logs, UDP flows to a fake IP
  carry the name only if the desktop maps it back (the desktop must keep the same table, or the companion must
  rewrite: hev's UDP-in-TCP frames use the destination via the same `addr_from_lwip`, so they carry the name too);
  DNS queries themselves are not recorded unless we log them in the patch.
- **Option B, forward and record.** Let DNS through as ordinary UDP-in-TCP flows to the desktop; the desktop sends
  them to the computer's resolver (or a configured one), decodes question and answers, records them as DNS entries,
  and keeps a per-device `ip -> name` map with TTL to label later flows. Pros: real IPs, IPv6 kept, DNS visible as
  its own entries. Cons: names are guesses when several names share an IP (CDNs); labels are "last name that
  resolved to this IP".
- Recommendation: **Option B for the product** (truthful, IPv6, DNS visible), with SNI / HTTP `Host` / MQTT
  broker-from-DNS as the primary name and the DNS map as fallback. Option A is a one-line config switch and is a good
  spike baseline. The spike should try both.
- Private DNS (DoT, port 853) and DoH: Android sends DNS over TLS when Private DNS is on (Android 9+, "Automatic" is
  opportunistic, "Private DNS provider hostname" is strict and marks the network "No internet access" if unreachable;
  https://android-developers.googleblog.com/2018/04/dns-over-tls-support-in-android-p.html). In automatic mode the
  resolver probes TCP 853 at the VPN's DNS server; refusing it (RST) makes Android fall back to plain port 53 (this is
  what PCAPdroid's "block private DNS" option does; its CHANGELOG has "Add ability to disable blocking of private
  DNS" and "Fix no Internet when a custom private DNS is set"). Strict mode cannot be downgraded: DNS then appears as
  a TLS flow to the provider host (recorded as encrypted), and names come only from SNI. Apps doing their own DoH
  (Chrome "secure DNS", some SDKs) look like HTTPS to a resolver host; MITM may decrypt it if the app trusts our CA.
  The companion can read `LinkProperties.isPrivateDnsActive()` / `getPrivateDnsServerName()` (API 28) of the
  underlying network to tell the user.

## 4. Desktop side

### Relay header version 2

Today `RelayHeader` is `"SVR1" + version 1 + uid + connId + localPort` (`capture-protocol/.../RelayHeader.kt`), and
`CaptureProxy.serve` assumes an HTTP proxy request first. Add version 2:

```
"SVR1" | 2 | uid:i32 | connId:i64 | proto:u8 (6 = TCP, 17 = UDP-in-TCP) | srcPort:u16 |
dstAtyp:u8 (1 IPv4, 3 name, 4 IPv6) | dst | dstPort:u16 | [origDstIp when atyp = name]
```

`readRelayHeader` dispatches on the version; version 1 keeps today's proxy path, so A and B can coexist.

### TCP: sniff, then route

Read up to the first ~16 bytes with a short timeout (about 300 ms) without consuming them (`BufferedInputStream.mark`):

- **No bytes in time**: server-speaks-first protocol (SMTP, FTP, POP3; SSH servers also send a banner first). MQTT is always
  client-first. Connect upstream and relay raw both ways, recording bytes and timing.
- **TLS**: `0x16 0x03 0x0[0-4]`, then handshake type `0x01` at offset 5 (existing `TlsSniff.kt` already knows the
  record type). Use today's MITM path with SNI, or the header's hostname/IP when SNI is absent (MQTT clients that
  connect by IP). After the handshake, **sniff again on the plaintext** (HTTP or MQTT inside TLS, for 443 and 8883),
  and offer ALPN `http/1.1` plus `mqtt` when the client offers it. Keep the existing "App rejected the certificate"
  fallback to blind tunneling.
- **HTTP/1.x**: a method token and space (`GET `, `POST `, `PUT `, `HEAD `, `DELETE `, `OPTIONS `, `PATCH `,
  `CONNECT `). Origin-form request line (`GET /path HTTP/1.1`), so `HttpSession` needs the fixed destination from the
  header (it already has a `fixed` parameter). `PRI * HTTP/2.0` (h2c prior knowledge): raw.
- **MQTT**: byte 0 = `0x10` (CONNECT, flags 0), a remaining-length varint (1-4 bytes), then protocol name
  `00 04 'M' 'Q' 'T' 'T'` with level `04` (3.1.1) or `05` (5.0), or `00 06 "MQIsdp"` level `03` (3.1). Relay both
  directions unchanged and parse a copy of each direction.
- **MQTT over WebSocket**: an HTTP upgrade with `Sec-WebSocket-Protocol: mqtt`; reuse `WebSocketFrames.kt`, feed
  binary frame payloads into the MQTT parser.
- **Anything else**: raw entry (proto, src/dst, uid, bytes each way, duration, first 256 bytes hex).

Emulator gotcha: destinations `10.0.2.2` (host loopback) and `10.0.2.3` (emulator DNS) only exist inside the
emulator. With a full tunnel the desktop makes the upstream connection, so it must map `10.0.2.2 -> 127.0.0.1` and
`10.0.2.3 -> the computer's resolver` for emulator serials (https://developer.android.com/studio/run/emulator-networking).

### UDP

Per UDP-in-TCP stream (one per app source endpoint): parse frames `DATLEN HDRLEN ATYP ADDR PORT DATA`, keep one
`DatagramChannel` per destination, send, frame replies back with the replying address, idle timeout about 60 s
(hev's default `udp-read-write-timeout` is 60,000 ms). Decode port 53 as DNS (record + feed the ip-to-name map).
QUIC (UDP 443, long-header first byte with bits `0xC0` set) cannot be MITMed: record as raw, and offer "block QUIC"
(drop UDP 443) so apps fall back to TCP/TLS, which we can decrypt. That is also what HTTP Toolkit and mitmproxy users
do.

### MQTT essentials (3.1.1 and 5.0)

Specs: MQTT 3.1.1 OASIS Standard (https://docs.oasis-open.org/mqtt/mqtt/v3.1.1/mqtt-v3.1.1.html) and MQTT 5.0
(https://docs.oasis-open.org/mqtt/mqtt/v5.0/mqtt-v5.0.html).

- Fixed header: byte 0 = packet type (high nibble) | flags (low nibble). Remaining Length: varint, 7 bits per byte,
  continuation bit `0x80`, at most 4 bytes, max 268,435,455.
- Types: 1 CONNECT, 2 CONNACK, 3 PUBLISH, 4 PUBACK, 5 PUBREC, 6 PUBREL (flags 0010), 7 PUBCOMP, 8 SUBSCRIBE (flags
  0010), 9 SUBACK, 10 UNSUBSCRIBE (flags 0010), 11 UNSUBACK, 12 PINGREQ (`C0 00`), 13 PINGRESP (`D0 00`), 14
  DISCONNECT, 15 AUTH (5.0 only).
- Strings: 2-byte big-endian length + UTF-8. Binary data the same.
- CONNECT: protocol name, level, connect flags (username, password, will retain, will QoS, will flag, clean
  start), keep alive (2 bytes); 5.0 adds properties (varint length + properties); payload: client id, [will
  properties (5.0), will topic, will payload], [username], [password]. Mask the password in the UI.
- PUBLISH: flags DUP (bit 3), QoS (bits 2-1), RETAIN (bit 0); topic name; packet id only if QoS > 0; 5.0 properties;
  payload = the rest of Remaining Length. **5.0 Topic Alias** (property `0x23`): a PUBLISH may carry an empty topic
  and an alias; keep a per-connection, per-direction alias table to show the real topic.
- SUBSCRIBE: packet id, 5.0 properties, then repeated (topic filter, options byte: QoS bits 0-1, and in 5.0 No Local,
  Retain As Published, Retain Handling). SUBACK: packet id, [properties], reason codes.
- The version comes from CONNECT's level and applies to the whole connection; parse the server direction with the
  same version.
- A small Kotlin parser is enough: we only decode (never encode or keep session state beyond topic aliases), the
  grammar is fixed, and it is about 300-500 lines with tests. Libraries for comparison:
  - Netty `codec-mqtt` (Apache-2.0, https://github.com/netty/netty/tree/4.1/codec-mqtt): full 3.1/3.1.1/5.0
    decoder, but pulls netty-buffer, -common, -codec, -transport (a few MB) and Netty's pipeline model; the desktop
    uses plain sockets and virtual threads.
  - HiveMQ MQTT Client (Apache-2.0): a client; its codec is internal, not a supported API.
  - Eclipse Paho Java (EPL-2.0 and EDL-1.0 dual; EDL is BSD-style, so usable): client-oriented wire classes
    (`MqttWireMessage`), awkward to drive as a passive parser.
  - Moquette (Apache-2.0) is a broker on Netty; same weight as Netty.
  Recommendation: our own parser, with Netty `codec-mqtt` as a test oracle only if wanted (test scope).

## 5. Emulator test setup

- AVD `heads_up_api34`: the A spike found it is a **default (non Google Play) image** and `adb root` works. In
  general `adb root` works on AOSP "default" and "Google APIs" system images and not on "Google Play" images
  (production builds: "adbd cannot run as root in production builds"). Root is not needed for B; only for the
  system-CA path.
- Broker on the Mac: `brew install mosquitto`, then run `mosquitto -v` in the foreground. Mosquitto 2.x with no
  listener configured binds only to localhost and allows anonymous clients
  (https://mosquitto.org/documentation/migrating-to-2-0/), which is exactly what we need **because the desktop
  makes the upstream connection** and maps `10.0.2.2` to `127.0.0.1`. Watch it with
  `mosquitto_sub -h 127.0.0.1 -t 'spike/#' -v`. Alternative: `test.mosquitto.org` ports 1883 (plain) and 8883 (TLS),
  public (https://test.mosquitto.org/); do not publish anything private there.
- Client app: write a tiny throwaway test APK (Kotlin, no library) that on a button: (1) resolves the broker
  hostname, (2) opens a raw `Socket` to `10.0.2.2:1883` (or `test.mosquitto.org:1883`) and writes a hand-built MQTT
  3.1.1 CONNECT, SUBSCRIBE `spike/#`, PUBLISH QoS 0 `spike/hello` "hi", PINGREQ, and reads CONNACK/SUBACK/PUBLISH
  echo/PINGRESP; (3) repeats with an MQTT 5.0 CONNECT; (4) sends one UDP datagram to the Mac
  (`nc -ul 9999` on the Mac, desktop maps `10.0.2.2`) and waits for a reply; (5) does an HTTPS GET. Deterministic and
  logs every step. Real-app check, optional: Presence Publisher from F-Droid (MIT,
  https://f-droid.org/packages/org.ostrya.presencepublisher/) publishes to a configurable broker.
- VPN on the emulator: no differences expected; the A spike established the VPN with the appop grant on SDK 34 with
  no dialog. Gotchas: emulator DNS is `10.0.2.3` (handled by the VPN's own DNS anyway); the emulator's `dumpsys
  connectivity` shows no package in `extra:` (use `OwnerUid`); `adb reverse` works on emulators; if the desktop is
  not running the relay, the watched app has **no network at all** under a full tunnel (unlike A), so the heartbeat
  teardown is mandatory.

## 6. Spike plan (throwaway, scratch dir outside the repo, about 1.5-2 h)

Scratch layout: `~/scratch/fulltunnel-spike/` with `phone/` (one Android Gradle project, two apps: `vpn` and
`probe`) and `desk/` (one Kotlin JVM `main`, run with `kotlin` script or a tiny Gradle app; built serially, never in
parallel with another Gradle build).

Steps:

1. **Build hev (20 min).** Clone hev-socks5-tunnel 2.20.0 `--recursive` into `phone/vpn/src/main/jni`, set
   `PKGNAME/CLSNAME` to the spike's class, apply the username patch in `hev-socks5-session-tcp.c` and
   `hev-socks5-session-udp.c`, `ndk-build` through `externalNativeBuild`. ABIs: x86_64, arm64-v8a. Log the `.so`
   sizes.
2. **VPN service (20 min).** `Builder.setSession("FullTunnelSpike").addAllowedApplication(probe)
   .addAddress("198.18.0.1", 32).addAddress("fd00:5c::1", 128).addRoute("0.0.0.0", 0).addRoute("::", 0)
   .addDnsServer("198.18.0.2").setMtu(1500).establish()`; write the hev YAML (tunnel mtu 1500, ipv4/ipv6 as above,
   `socks5: {address: 127.0.0.1, port: 1080, udp: 'tcp', username: x, password: x}`, mapdns on for run 1, off for
   run 2) and call `TProxyStartService(path, fd)`. Start it through an exported activity (A spike finding 1). Grant
   with `adb shell appops set <vpn> ACTIVATE_VPN allow`.
3. **Companion SOCKS server (20 min).** `ServerSocket(1080, 50, InetAddress.getByName("127.0.0.1"))`; RFC 1928
   greeting, RFC 1929 user/pass (parse the tuple), request with CMD 1 (CONNECT) or 5 (UDP-in-TCP); reply success
   immediately; `getConnectionOwnerUid` (TCP: full tuple; UDP: full, then wildcard remote) with one retry; connect to
   `127.0.0.1:8898` (`adb reverse tcp:8898 tcp:8898`), write the v2 header, then pipe both ways.
4. **Desktop (25 min).** Accept on 8898, read the v2 header, map `10.0.2.2 -> 127.0.0.1`, sniff (TLS / HTTP / MQTT /
   raw), connect upstream, pipe. MQTT: parse both directions with a ~150-line parser (fixed header, varint, CONNECT,
   PUBLISH, SUBSCRIBE, PINGREQ). UDP-in-TCP: parse frames, `DatagramChannel` per destination, reply framing; decode
   port-53 answers into an `ip -> name` map.
5. **Probe app (15 min).** As in section 5; the button runs the whole script and logs to logcat tag `Probe`.
6. **Runs (20 min).** Run 1 mapdns on, run 2 mapdns off. In each: start mosquitto and `nc -ul 9999`, start the
   desktop, start the VPN, press Probe, load a page in a non-allowed app (WebView shell) to confirm it bypasses the tun, then
   stop.

What to log:

- Phone (`FullTunnel` tag): every SOCKS session: proto, src, dst (name or IP), username tuple, uid (first try,
  retry, wildcard), ms from accept to uid; hev `TProxyGetStats()` every 5 s (tx/rx packets and bytes).
- Desktop: per flow: connId, uid, proto, dst, sniff result, bytes each way, close reason; MQTT packets decoded
  (type, topic, QoS, payload as UTF-8); DNS answers; the name attached to each flow and its source (SOCKS name, SNI,
  Host, DNS map).
- `adb shell dumpsys connectivity` with the VPN up (routes, `Uids:`), `cmd package list packages -U <probe>`.

Pass/fail:

- **(i) All TCP+UDP of the allowed app enters the tun and is reassembled.** Pass: every probe step (DNS, HTTPS,
  MQTT 3.1.1, MQTT 5.0, UDP datagram) appears as a flow on the desktop; hev stats rise only while the probe runs; an
  IPv6 literal connect (for example to `[2606:4700::6810:84e5]:443`) shows up as an IPv6 flow or fails visibly, not
  silently. Fail: any probe step works without a matching flow (leak) or hangs.
- **(ii) Per-flow uid.** Pass: 100% of TCP flows and the connected UDP flow carry the probe's uid; DNS-port flows may
  be `-1` (documented, section 2); record the hit rate for the unconnected UDP case. Fail: any TCP flow with a wrong
  uid, or more than 1 in 50 TCP misses.
- **(iii) Round trip, app still works.** Pass: CONNACK, SUBACK, PUBLISH echo, PINGRESP, UDP reply and HTTP 200
  all reach the probe; `mosquitto_sub` on the Mac shows `spike/hello hi`. Fail: any timeout.
- **(iv) MQTT PUBLISH decoded.** Pass: the desktop logs `PUBLISH topic=spike/hello qos=0 payload="hi"` for both
  3.1.1 and 5.0, in both directions (client publish and broker echo). Bonus: TLS on 8883 to `test.mosquitto.org`
  decrypted after MITM if the probe trusts the CA (debug `network_security_config`), otherwise recorded as
  encrypted with the right host.
- **(v) DNS names attached.** Pass: run 1 (mapdns): MQTT and HTTPS flows carry the hostname from SOCKS. Run 2
  (forward): DNS queries are recorded and the flows to resolved IPs carry the name from the map. Note which run
  labels the IP-literal MQTT flow (neither will; that is expected).
- **(vi) Teardown restores network.** Pass: after `TProxyStopService()` + closing the tun fd + `stopSelf()`, `dumpsys
  connectivity` has no `VPN CONNECTED` network, and the probe's HTTPS GET works directly within 2 s. Also kill the
  desktop process mid-run: the phone must notice (relay connect fails) and the probe's network must return after
  teardown. Fail: the app stays offline after stop.

Cleanup: uninstall both spike apps, `adb reverse --remove-all`, stop mosquitto, `adb emu kill`. Write the results
next to this file as `2026-11-30-full-tunnel-spike-results.md` (or the date it runs).

## 7. Risks to watch

1. **The hev patch and native build.** We own a fork of a C project and an NDK build in CI; upstream updates need a
   rebase. Mitigation: keep the patch tiny, ask upstream whether they would take a "pass source tuple as SOCKS auth"
   option (then the prebuilt AAR becomes usable).
2. **Attribution edges.** Short-lived sockets, unconnected UDP (needs `CONFIG_INET_UDP_DIAG`), and DNS owned by the
   resolver uid. Expect "unknown app" entries; design the UI for them.
3. **Total dependency on the desktop.** In B the watched apps' whole network goes through `adb`. A stall on the
   desktop (GC, a slow upstream) stalls the app; a cable pull blackholes it until the heartbeat teardown (5 s).
   Per-flow back-pressure and timeouts on the desktop matter more than in A.
4. **QUIC and Private DNS** reduce what can be decoded; offer "block QUIC" and explain strict Private DNS.
5. **IPv6.** With mapdns, IPv6 resolution is suppressed; with forwarding, IPv6 flows must work end to end, including
   the desktop's own IPv6 reachability (fallback: answer AAAA with nothing).

## Sources

- hev-socks5-tunnel: https://github.com/heiher/hev-socks5-tunnel (README, `src/hev-socks5-session-tcp.c`,
  `src/hev-socks5-session.c`, `src/misc/hev-utils.c`, `src/hev-mapped-dns.c`, release 2.20.0 assets)
- hev-socks5-core (UDP-in-TCP spec, client auth API): https://github.com/heiher/hev-socks5-core
- SocksTun: https://github.com/heiher/sockstun
- xjasonlyu/tun2socks: https://github.com/xjasonlyu/tun2socks ; gVisor: https://github.com/google/gvisor
- Rethink DNS: https://github.com/celzero/rethink-app ; firestack: https://github.com/celzero/firestack
- badvpn: https://github.com/ambrop72/badvpn ; go-tun2socks: https://github.com/eycorsican/go-tun2socks
- HTTP Toolkit Android (AGPL-3.0, vpn README): https://github.com/httptoolkit/httptoolkit-android/tree/main/app/src/main/java/tech/httptoolkit/android/vpn
- ToyShark: https://github.com/LipiLee/ToyShark ; LocalVPN: https://github.com/hexene/LocalVPN
- NetGuard: https://github.com/M66B/NetGuard ; PCAPdroid: https://github.com/emanuele-f/PCAPdroid (docs/how_it_works.md,
  CHANGELOG.md) ; Shadowsocks Android: https://github.com/shadowsocks/shadowsocks-android
- lwIP: https://savannah.nongnu.org/projects/lwip/
- getConnectionOwnerUid: https://developer.android.com/reference/android/net/ConnectivityManager ; AOSP commit
  https://android.googlesource.com/platform/frameworks/base/+/0ac2c0945b00d7716319bc5aa86ce0b249f14cea
- Private DNS: https://android-developers.googleblog.com/2018/04/dns-over-tls-support-in-android-p.html
- Emulator networking: https://developer.android.com/studio/run/emulator-networking
- MQTT 3.1.1: https://docs.oasis-open.org/mqtt/mqtt/v3.1.1/mqtt-v3.1.1.html ; MQTT 5.0:
  https://docs.oasis-open.org/mqtt/mqtt/v5.0/mqtt-v5.0.html
- Netty codec-mqtt: https://github.com/netty/netty ; HiveMQ client: https://github.com/hivemq/hivemq-mqtt-client ;
  Paho Java: https://github.com/eclipse-paho/paho.mqtt.java
- Mosquitto 2.0 migration (localhost-only default): https://mosquitto.org/documentation/migrating-to-2-0/ ;
  test.mosquitto.org: https://test.mosquitto.org/
- Presence Publisher (F-Droid): https://f-droid.org/packages/org.ostrya.presencepublisher/
