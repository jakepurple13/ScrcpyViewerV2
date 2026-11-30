# Full tunnel spike results (Task 1, gate)

Date: 2026-11-30. Plan: `docs/superpowers/plans/2026-11-30-full-tunnel.md` Task 1. Method: research
`docs/superpowers/specs/2026-11-30-full-tunnel-research.md` §6, followed as written. All code was throwaway, in a scratch
directory outside the repo. Nothing from it is committed.

**Verdict: PASS. The gate is open.** All six criteria pass on the emulator. Criteria (i) flow capture and (iii) round
trip pass in both DNS modes. Section "Findings the build must handle" lists 6 things the real build must do that the
research did not cover.

## Setup

| Item | Value |
|---|---|
| Device | `emulator-5554`, AVD `heads_up_api34`, product `sdk_phone64_arm64` (an **arm64** image), Android 14 / API 34, kernel `6.1.23-android14-4` |
| Tunnel stack | hev-socks5-tunnel tag `2.20.0` (commit `75dbc1e9`), cloned `--recursive`, built from source with `externalNativeBuild { ndkBuild }`, NDK 29.0.13113456, AGP 9.5.3, ABIs `arm64-v8a` and `x86_64`, `-DPKGNAME=com/ftspike/vpn -DCLSNAME=TProxyService` |
| hev patch | +46 lines in 4 files (`hev-socks5-session.{c,h}`, `hev-socks5-session-{tcp,udp}.c`). It adds `char tuple[256]` to `HevSocks5SessionData`, which is shared by the TCP and UDP sessions. The constructors fill it with `"proto\|srcIp\|srcPort\|dstIp\|dstPort"` from the lwIP pcb (`remote_*` is the app's end, `local_*` is the destination). `hev_socks5_session_run` passes it to `hev_socks5_client_set_auth` as the username. The string `%s\|%s\|%u\|%s\|%u` is present in the shipped `.so`. |
| Companion (spike) | `VpnService.Builder` exactly as in §6 step 2 (`addAllowedApplication(probe)`, `198.18.0.1/32`, `fd00:5c::1/128`, routes `0.0.0.0/0` and `::/0`, DNS `198.18.0.2`, MTU 1500). hev YAML has `udp: 'tcp'` and mapdns on for run 1, off for run 2. A Kotlin SOCKS5 server on `127.0.0.1:1080` (RFC 1928 + 1929, CMD 1 and CMD 5) looks up the uid and opens `127.0.0.1:8898`, the `adb reverse` relay, with the §4 v2 header. A control connection (`SVR1` version 9) to the desktop triggers teardown when it is lost. Started through an exported activity. Granted with `appops set ACTIVATE_VPN allow`. No dialog was shown. |
| Desktop (spike) | Single-file Java 21 relay on `127.0.0.1:8898`. It reads the v2 header and maps `10.0.2.2` to `127.0.0.1`, and DNS port 53 on `198.18.0.2`/`10.0.2.3` to `8.8.8.8`. It sniffs 16 bytes within 300 ms (TLS with SNI / HTTP / MQTT / raw) and pipes TCP. MQTT is parsed in both directions (CONNECT, CONNACK, PUBLISH, SUBSCRIBE, SUBACK, PING, DISCONNECT; 3.1.1 and 5.0 properties skipped). For UDP-in-TCP it parses frames, opens one `DatagramChannel` per destination and frames replies with the original destination. Port 53 is decoded into an `ip -> name` map. A UDP echo listens on `127.0.0.1:9999`. |
| Broker | mosquitto 2.x (installed with brew for the spike) on `127.0.0.1:1883`, anonymous. `mosquitto_sub -t 'spike/#' -v` watched it. |
| Probe | A Kotlin app with no libraries. Steps: `getAllByName` for 2 names, HTTPS GET `https://example.com/`, MQTT 3.1.1 and 5.0 to `10.0.2.2:1883` (CONNECT, SUBSCRIBE `spike/#`, PUBLISH QoS 0 `spike/hello` "hi", read the echo, PINGREQ, DISCONNECT), MQTT 3.1.1 to `test.mosquitto.org:1883` (a random topic), connected and unconnected UDP to `10.0.2.2:9999`, a raw DNS query to `8.8.8.8:53` from the app's own socket, and an IPv6 literal connect to `[2606:4700::6810:84e5]:443`. A loop mode sends an HTTPS GET to `https://1.1.1.1/` every 250 ms, with redirects off, to time teardown. |
| uids | `com.ftspike.vpn` 10148, `com.ftspike.probe` **10149**. dumpsys showed `Uids: <{10149-10149, 20149-20149}>`, which includes the second user (as in the A spike). |

## Results per criterion

### (i) All TCP+UDP of the allowed app enters the tun and is reassembled: PASS

Every probe step produced a flow on the desktop in both runs: DNS, HTTPS, MQTT 3.1.1, MQTT 5.0, MQTT by hostname,
connected UDP, unconnected UDP, the raw DNS query and the IPv6 literal. No step hung. No step worked without a
matching flow.

Run 1 (mapdns) desktop log:

```
OPEN flow#2 uid=10149 TCP srcPort=43996 dst=example.com:443 (orig 100.64.0.0)
OPEN flow#3 uid=10149 TCP srcPort=53890 dst=10.0.2.2:1883
OPEN flow#6 uid=10149 UDP srcPort=42705 dst=0.0.0.0:0
UDP flow#6 uid=10149 UDP srcPort=42705 datagram to 10.0.2.2:9999 "ping-c"
OPEN flow#9 uid=10149 TCP srcPort=42092 dst=[2606:4700:0:0:0:0:6810:84e5]:443
CLOSE flow#9 ... upstream connect failed java.net.NoRouteToHostException: No route to host
```

- **IPv6** shows up as an IPv6 flow (`user="tcp|FD00:5C::1|42092|2606:4700::6810:84E5|443"`). The Mac had no IPv6
  route, so the desktop's upstream connect failed. The failure was visible on the desktop. The **app saw the connect
  succeed and then EOF** (`connected local=/[fd00:5c::1]:42092 firstRead=-1`). See finding 3.
- **hev stats** rose during the probe run (`txPkts=0 -> 47 -> 58`, `rxPkts=0 -> 35 -> 49`). At idle only single
  48-byte packets were added, which belong to netd's Private DNS probe (finding 1).
- **Bypass.** With the VPN up, apps outside the allowed list never reached the tunnel. `adb shell` (uid shell) sent an
  MQTT CONNECT with `nc` to `10.0.2.2:1883` and got CONNACK and PINGRESP straight from mosquitto
  (`New client connected from 127.0.0.1:54298 as nctx`). The desktop logged no flow for it. The WebView shell loading
  `https://1.1.1.1/` got the redirect to `one.one.one.one` (the next DNS lookup then failed: finding 6). The desktop
  logged no flow for it either.

### (ii) Per-flow uid: PASS

| | Run 1 (mapdns) | Run 2 (forward) |
|---|---|---|
| TCP flows of the probe | 5/5 uid 10149 | 5/5 uid 10149 |
| UDP flows of the probe (connected, unconnected, raw DNS) | 3/3 uid 10149 | 3/3 uid 10149 |
| UDP DNS from `getaddrinfo` (sent by netd) | n/a (hev answers locally) | **4/4 uid 10149** |
| Only `-1` | netd's DoT probe `tcp\|10.0.2.16\|35096\|198.18.0.2\|853`, 1 per VPN start | same |

- **Sample size.** The 100% rate covers **n = 10 TCP and 10 UDP flows** of the probe (both runs together), looked up
  one after another. Concurrent or burst lookups were not tested. The criterion allows at most 1 miss in 50 TCP
  flows, and 10 of 10 cannot show that rate. A load test with many parallel connections should confirm it.
- **netd's Private DNS probe is excluded from the rate.** Its uid is `-1`, but it is the system resolver's own TCP
  853 connection, not the probe app's traffic. It therefore does not count against "any TCP flow with a wrong uid".
  The product should record it as a system flow, or drop it after refusing it (finding 1).
- Every lookup hit on the **first try**. No retry was needed. Lookup time from SOCKS accept: 0.5-1.5 ms
  (`uidMs=0.63`, `0.75`, `1.42`). The DoT probe took ~28 ms because it retried and still missed.
- **`CONFIG_INET_UDP_DIAG=y`** (`zcat /proc/config.gz`: `CONFIG_INET_DIAG=y`, `CONFIG_INET_TCP_DIAG=y`,
  `CONFIG_INET_UDP_DIAG=y`, `CONFIG_INET_DIAG_DESTROY=y`).
- **UDP tuple shape.** For UDP the hev pcb's `local_ip/local_port` is `0.0.0.0:0`. A UDP session belongs to one app
  source endpoint and has no single destination, so the patched username is always `udp|198.18.0.1|<port>|0.0.0.0|0`.
  The "src + dst" UDP lookup is therefore really the wildcard lookup. It returned the app uid for **both** connected
  and unconnected sockets (100%). Per-datagram destinations come only from the UDP-in-TCP frames.
- **The research expected netd's DNS to show `-1`. It does not.** In forward mode, the A and AAAA queries that netd
  sends for the app's `getaddrinfo` came from `198.18.0.1` and resolved to the **app's uid**. The DNS resolver hands
  its query sockets to the requesting uid, so DNS can be attributed by uid, not only by answer. The only unattributed
  flow was netd's own Private DNS probe. It uses the underlying network's source address `10.0.2.16` even though it
  is routed into the tun.

Run 2 (forward), phone and desktop logs:

```
SOCKS id=2 proto=udp cmd=5 reqDst=0.0.0.0:0 user="udp|198.18.0.1|32841|0.0.0.0|0" uid first=10149 ... uidMs=0.80
DNS flow#2 uid=10149 UDP srcPort=32841 query to 198.18.0.2:53 q=example.com type=28
SOCKS id=1 proto=tcp cmd=1 reqDst=198.18.0.2:853 user="tcp|10.0.2.16|44432|198.18.0.2|853" uid first=-1 retry=-1 ...
```

### (iii) Round trip, app still works: PASS

Both runs got every answer back to the probe. `mosquitto_sub` on the Mac printed `spike/hello hi` twice per run (once
for 3.1.1 and once for 5.0).

Run 2 (forward) probe log. Run 1 had the same results; there its DNS lookups took 4-7 ms.

```
STEP HTTPS 292 ms: PASS HTTP 200 bytes=577
STEP MQTT 3.1.1 10.0.2.2 28 ms: PASS CONNACK rc=0, SUBACK, PUBLISH-echo topic=spike/hello payload=hi, PINGRESP
STEP MQTT 5.0 10.0.2.2 8 ms: PASS CONNACK rc=0, SUBACK, PUBLISH-echo topic=spike/hello payload=hi, PINGRESP
STEP MQTT 3.1.1 test.mosquitto.org 863 ms: PASS CONNACK rc=0, SUBACK, PUBLISH-echo topic=ftspike/95325/hello payload=hi, PINGRESP
STEP UDP connected 9 ms: PASS local=58178 reply="echo:ping-c" from=/10.0.2.2:9999
STEP UDP unconnected 4 ms: PASS local=57564 reply="echo:ping-u" from=/10.0.2.2:9999
STEP DNS raw udp 8.8.8.8 44 ms: PASS answers=2 bytes=61 local=54533
```

The unconnected UDP reply came back from `10.0.2.2:9999`, the address the app sent to, not `127.0.0.1`. The desktop
must frame replies with the destination as the app saw it.

### (iv) MQTT PUBLISH decoded: PASS (bonus not tried)

Both protocol versions decoded in both directions (run 1 desktop log; run 2 had the same lines):

```
MQTT flow#3 ... v3.1.1 c->s CONNECT proto=MQTT level=4 clientId=ftprobe-4-8311
MQTT flow#3 ... v3.1.1 c->s SUBSCRIBE pid=1 filters=spike/#(opts=0)
MQTT flow#3 ... v3.1.1 c->s PUBLISH topic=spike/hello qos=0 retain=0 payload="hi"
MQTT flow#3 ... v3.1.1 s->c PUBLISH topic=spike/hello qos=0 retain=0 payload="hi"
MQTT flow#4 ... v5.0 c->s CONNECT proto=MQTT level=5 clientId=ftprobe-5-4519
MQTT flow#4 ... v5.0 c->s PUBLISH topic=spike/hello qos=0 retain=0 payload="hi"
MQTT flow#4 ... v5.0 s->c PUBLISH topic=spike/hello qos=0 retain=0 payload="hi"
```

The MQTT sniff (`0x10` first byte) caught every MQTT flow: `first=101a00044d5154540402...`. The bonus check (TLS on
8883 with MITM) was not tried. TLS sniffing with SNI worked on 443.

### (v) DNS names attached: PASS

| | Run 1: fake IP (hev mapdns) | Run 2: forward and record |
|---|---|---|
| `getaddrinfo` result | `100.64.0.0`, `100.64.0.1` (fake) | real: `104.20.23.154, 172.66.147.243, 2606:4700:10::6814:179a, ...` |
| Lookup time | 4-7 ms (hev answers locally) | 75-90 ms (desktop to 8.8.8.8) |
| DNS recorded as entries | no (hev answers inside the tunnel) | yes, A + AAAA for each name, with uid |
| HTTPS `example.com` label | SOCKS name `example.com` (also SNI) | SNI `example.com` |
| MQTT `test.mosquitto.org:1883` (no SNI) | **SOCKS name** (`dst=test.mosquitto.org:1883 (orig 100.64.0.1)`) | **DNS map** (`dst=54.36.178.49:1883 ... name=test.mosquitto.org nameSource=DNS map`) |
| MQTT `10.0.2.2:1883` (IP literal) | unlabeled | unlabeled (expected) |
| IPv6 | AAAA suppressed | AAAA answered. HttpURLConnection still connected over IPv4 first. |
| What the app sees | fake IPs | true IPs |

Both modes label every flow that has a name. Forward mode records DNS as data and keeps real addresses, as the
research recommends. The cost is about 70 ms more per lookup over the emulator and `adb`.

Run 2 (forward) desktop log:

```
DNS flow#5 uid=10149 UDP srcPort=22841 answer from 198.18.0.2:53 q=test.mosquitto.org type=1 rcode=0 answers=[54.36.178.49 ]
SNIFF flow#9 uid=10149 TCP srcPort=51470 kind=MQTT name=test.mosquitto.org nameSource=DNS map
```

### (vi) Teardown restores network: PASS

The probe looped HTTPS GETs to `https://1.1.1.1/` every 250 ms. The URL is an IP literal because the emulator's own
DNS was broken (finding 6). All timings use the device clock.

| Event | Phone notices | Teardown | VPN network gone | First successful direct GET | Failed GETs |
|---|---|---|---|---|---|
| Stop command (`TProxyStopService` + close the tun fd + `stopSelf`) | - | 23 ms (`hevStop=0 ms`) | yes (`ni{VPN` count 0) | started 274 ms after stop, done at ~0.8 s | 1 (the request in flight: `Connection reset`) |
| Kill the desktop (`kill -9`) | 25 ms (control connection EOF) | 22 ms | yes | the next request, ~0.2 s after the kill | 0 |
| `am force-stop com.ftspike.vpn` | - (the process dies) | - | under 40 ms (first poll) | the next request, ~0.25 s after | 0 |

Desktop kill, phone log (forward mode):

```
1796081207.180 FullTunnel: teardown begin reason=control connection lost (desktop gone)
1796081207.203 FullTunnel: teardown done reason=control connection lost (desktop gone) hevStop=0 ms total=22 ms
```

All three paths are well inside the design's 5 s budget, and inside the research's 2 s budget.

## APK size delta

Release builds of the spike VPN APK (R8 on), with and without the hev native build:

| Build | APK size |
|---|---|
| Without hev | 43,030 B |
| With hev (`arm64-v8a` + `x86_64`) | 739,041 B |
| **Delta** | **+696,011 B (~680 KB)** |

The `.so` files are stored uncompressed and page aligned (minSdk 29, so libraries are not extracted). Sizes:
`arm64-v8a` 338,384 B and `x86_64` 343,208 B. Compressed with `gzip -9` they are 148.5 KB and 154 KB, an estimate of
the download size. The patched build is ~35% larger than the research's 252 KB figure for the release executables
(the shared library also has JNI, and 16 KB page alignment). Shipping only these 2 ABIs adds ~0.7 MB.

## Findings the build must handle

1. **Private DNS (DoT) probe.** In opportunistic mode, netd opens TCP 853 to the VPN's DNS address on every VPN start.
   The connection enters the tun with uid `-1` and a source of the underlying network (`10.0.2.16`). In the first
   attempt the desktop forwarded every port of `198.18.0.2` to `8.8.8.8`. Android then **validated DoT through the
   tunnel** (`UsePrivateDns: true ValidatedPrivateDnsAddresses: [198.18.0.2]`), so all later DNS would have been
   encrypted. The companion must refuse TCP 853 to its own DNS address. The spike does this by answering the SOCKS
   request with REP 5, and hev then resets the connection. After the change, Private DNS was not validated and DNS
   went to port 53. The desktop must also never forward the tun DNS address on any port except 53.
2. **`adb reverse` always accepts the device-side connect**, even when nothing listens on the computer. The stream
   then closes at once. Seen when the desktop failed to bind: `SOCKS id=8 closed up=28 down=0`. The app saw
   connect, then EOF. "Relay connect fails" therefore never happens. To detect a missing desktop, use the control
   connection (as the spike does: it noticed in 25 ms), or have the desktop acknowledge each relay header before
   SOCKS replies success.
3. **lwIP completes the app's TCP handshake before the upstream connect.** An unreachable upstream (here IPv6 with no
   route on the Mac) looks to the app like connect success followed by EOF, not like a refused or failed connect.
   Apps that fall back from IPv6 to IPv4 only on connect failure will not fall back. Mitigation: in forward mode,
   return no AAAA answers (or synthesize empty ones) when the computer has no IPv6 route. Record the failed flow with
   the upstream error.
4. **UDP sessions have no destination in the tuple** (`0.0.0.0:0`). The relay header's UDP `dst` carries no
   information. Per-datagram destinations exist only in the UDP-in-TCP frames. The uid lookup should go straight to
   the wildcard form, which hit 100%.
5. **Start and teardown race.** In the spike, a teardown that arrived during `start()` still let `establish()` and
   hev start. The spike now checks the running flag after `establish()`. The real service needs one owner thread or
   a state machine for start and stop.
6. **Emulator environment (not caused by the spike).** The emulator's built-in DNS `10.0.2.3` timed out for every
   uid, with or without the VPN (`NetworkMonitor/101: PROBE_DNS ... ETIMEDOUT`). During the session Wi-Fi lost
   `IS_VALIDATED` (it had last validated days earlier). This only affected the direct-path checks: teardown timing
   used an IP literal, and WebView pages could not resolve names. Inside the tunnel, DNS worked through hev (run 1)
   or the desktop (run 2). This is also an argument for the design's choice to map `10.0.2.3` to the computer's
   resolver.

## Not tested

- The `x86_64` `.so` built cleanly but did not run: the AVD is an arm64 image.
- MITM of TLS inside the tunnel (TLS on 443 was sniffed and piped blind) and MQTT over TLS on 8883. Phase 1 already
  proved the MITM path.
- Concurrent or burst uid lookups. Attribution was measured on n = 10 TCP and 10 UDP flows looked up one at a time,
  which cannot establish the criterion's "at most 1 miss in 50" rate.
- Name lookups after teardown: the emulator's own DNS was already broken (finding 6), so teardown recovery was
  measured with an IP literal only.
- Strict Private DNS mode, QUIC blocking, and throughput or load.
- A physical device.

## Cleanup

Both spike apps were uninstalled. `adb reverse --remove-all` was run (no reverses or forwards existed before).
mosquitto, `mosquitto_sub` and the desktop relay were stopped. The emulator was left running as it was found.
mosquitto is still installed through brew.
