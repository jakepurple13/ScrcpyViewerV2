# Network capture spike results (Task 2 gate)

Date: 2026-11-30. Design: `docs/superpowers/specs/2026-11-30-network-capture-design.md`, sections 5.1 and 9.

**Verdict: the gate passes.** Risk 1 (per-app attribution) and risk 2 (proxy reaches the allowed app with only a dummy
route) both pass on a Samsung phone on Android 16 (SDK 36) and an Android 14 (SDK 34) emulator. Tasks 3+ may proceed.

## Setup

The spike lived in the `:companion` debug source set and was deleted in the commit that added this file. It had:

- `SpikeVpnService`: `Builder().setSession("CaptureSpike").addAllowedApplication(pkg).addAddress("10.111.222.1", 32)
  .addRoute("10.111.222.0", 30).setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", 8899)).establish()`, after
  `VpnService.prepare(this)`.
- A listener `ServerSocket(8899, 50, 127.0.0.1)`. Per accepted socket it logged `getConnectionOwnerUid` in both
  argument orders, logged the first request line, and replied `HTTP/1.1 502 Bad Gateway` and closed.
- `SpikeStartActivity`: an exported activity that forwards its extras to the service.

Consent: `adb shell appops set com.programmersbox.scrcpyviewer.capture ACTIVATE_VPN allow`. With it, `prepare()` returned
null and `establish()` succeeded with no dialog on both devices.

Findings that affect later tasks:

1. **`adb shell am start-foreground-service` cannot start the VPN service.** It fails with
   `Error: Requires permission android.permission.BIND_VPN_SERVICE`, because the service must be protected by that
   permission. The desktop must start the companion through an activity (or a broadcast receiver) that then starts the
   service. The spike used an exported activity.
2. **`InetAddress.getLoopbackAddress()` is `::1` on Android.** The first run bound `[::1]:8899` and received nothing,
   because the proxy is `127.0.0.1`. Bind `127.0.0.1` explicitly (`InetAddress.getByName("127.0.0.1")`).
3. **The foreground service needs a type.** The spike used `specialUse` (`FOREGROUND_SERVICE_SPECIAL_USE` plus the
   `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` property). `systemExempted` is the documented alternative for VPN apps.

## Risk 1: per-app attribution through the relay: PASS

**Argument order that works:** `getConnectionOwnerUid(OsConstants.IPPROTO_TCP, local = socket.remoteSocketAddress
(the app's end), remote = socket.localSocketAddress (127.0.0.1:8899))`. The reverse order always returned -1
(`INVALID_UID`).

Samsung SM-A156U1 (`R5CX12GDWPZ`), SDK 36, allowed app `com.android.chrome`.
`cmd package list packages -U com.android.chrome` printed `package:com.android.chrome uid:10243`.

```
I CaptureSpike: prepare() returned null (consented)
I CaptureSpike: listening on /127.0.0.1:8899
I CaptureSpike: establish() for com.android.chrome returned {ParcelFileDescriptor: java.io.FileDescriptor@3dd77ae}
I CaptureSpike: accepted socket.port=55536 app=/127.0.0.1:55536 ours=/127.0.0.1:8899 uid(local=app,remote=ours)=10243 uid(local=ours,remote=app)=-1
I CaptureSpike: accepted socket.port=55560 app=/127.0.0.1:55560 ours=/127.0.0.1:8899 uid(local=app,remote=ours)=10243 uid(local=ours,remote=app)=-1
```

Hit rate over three Chrome runs (example.com, example.org, then wikipedia.org, kotlinlang.org, news.ycombinator.com,
bbc.com, example.net): **75 of 76 connections returned 10243; 1 returned -1 in both orders.** The miss:

```
I CaptureSpike: accepted socket.port=55824 app=/127.0.0.1:55824 ours=/127.0.0.1:8899 uid(local=app,remote=ours)=-1 uid(local=ours,remote=app)=-1
I CaptureSpike: first line from socket.port=55824: CONNECT example.org:443 HTTP/1.1
```

It still sent a valid CONNECT. The likely cause is that Chrome had already closed its end (a cancelled preconnect)
before the lookup ran, so the socket was no longer in a state the lookup matches. This is not confirmed. Plan for it:
the relay should look up the uid immediately on accept, retry once, and then tag the connection as "unknown app"
rather than drop it.

Android 14 emulator (`heads_up_api34`, default image, SDK 34), allowed app `org.chromium.webview_shell` (uid 10097;
the image has no Chrome):

```
I CaptureSpike: establish() for org.chromium.webview_shell returned {ParcelFileDescriptor: java.io.FileDescriptor@645364a}
I CaptureSpike: accepted socket.port=44086 app=/127.0.0.1:44086 ours=/127.0.0.1:8899 uid(local=app,remote=ours)=10097 uid(local=ours,remote=app)=-1
I CaptureSpike: first line from socket.port=44086: CONNECT example.com:443 HTTP/1.1
```

### Fallback: `/proc/net/tcp*` from `adb shell`: readable, but weaker

- As the shell uid (Samsung SDK 36, emulator SDK 34 after `adb unroot`), `cat /proc/net/tcp` and `/proc/net/tcp6`
  both work. Each line has a uid column.
- Chrome's proxy connections are IPv4 (`127.0.0.1`), so they appear in `/proc/net/tcp`, not `tcp6`. The listener
  appears in `tcp6` as `::ffff:127.0.0.1:8899` (port `22C3`).
- The spike closes each connection right after the 502, so polling only caught TIME_WAIT (`06`) entries. Those
  show uid `0`, for example `0100007F:D908 0100007F:22C3 06 ... 0`. A real relay keeps connections open, so the app's
  ESTABLISHED entry should carry its uid, but the spike did not observe that. Treat the fallback as untested for
  uid matching. It is not needed, because the primary path passes.

## Risk 2: proxy reaches an allowed app with only a dummy route: PASS

Chrome on Samsung sent all its traffic to the listener as `CONNECT host:443`:

```
I CaptureSpike: first line from socket.port=55536: CONNECT accounts.google.com:443 HTTP/1.1
I CaptureSpike: first line from socket.port=55546: CONNECT www.google.com:443 HTTP/1.1
I CaptureSpike: first line from socket.port=55560: CONNECT example.com:443 HTTP/1.1
I CaptureSpike: first line from socket.port=55574: CONNECT safesearch.googleapis.com:443 HTTP/1.1
I CaptureSpike: first line from socket.port=35714: CONNECT optimizationguide-pa.googleapis.com:443 HTTP/1.1
```

WebView (`org.chromium.webview_shell`) on the API 34 emulator did the same (log above). All 77 first lines in the
logs (76 Samsung, 1 emulator) were `CONNECT`. The 502 reply made Chrome fail fast rather than hang.

### A non-allowed app is not routed: PASS

- Samsung: with the VPN allowing only Chrome, the Play Store (`com.android.vending`, uid 10238) loaded a details page.
  The listener received no connections. `/proc/net/tcp` showed the Play Store connected directly from the Wi-Fi
  address to port 443: `2F18000A:D4A2 AEDAFB8E:01BB 01 ... 10238` (10.0.24.47 to 142.251.218.174:443).
- Emulator: with the VPN allowing only `com.android.settings`, the WebView shell loaded example.org. The listener
  received nothing. `/proc/net/tcp`: `1002000A:A6F2 ED9D42AC:01BB 01 ... 10097` (10.0.2.16 to 172.66.157.237:443).

## `dumpsys connectivity` with our VPN up

Samsung, SDK 36 (line shortened):

```
NetworkAgentInfo{network{152} ... ni{VPN CONNECTED extra: VPN:com.programmersbox.scrcpyviewer.capture} ...
  lp{{InterfaceName: tun0 LinkAddresses: [ 10.111.222.1/32 ] ... Routes: [ 10.111.222.0/30 -> 0.0.0.0 tun0 mtu 0,::/0 unreachable mtu 0,10.111.222.1/32 -> 0.0.0.0 tun0 mtu 0 ] HttpProxy: [127.0.0.1] 8899}}
  nc{[ Transports: WIFI|VPN Capabilities: INTERNET&NOT_RESTRICTED&TRUSTED&VALIDATED&... TransportInfo: <VpnTransportInfo{type=1, sessionId=CaptureSpike, bypassable=false longLivedTcpConnectionsExpensive=false}> Uids: <{10243-10243, 20243-20243}> OwnerUid: 10338 AdminUids: [10338] UnderlyingNetworks: [150]]}
```

Emulator, SDK 34: the same shape, but **`ni{VPN CONNECTED extra: }` has no package name**. The owner shows only as
`OwnerUid: 10142 AdminUids: [10142]`.

`dumpsys vpn_management` names the package on both:

```
VPNs:
  0: com.programmersbox.scrcpyviewer.capture
    Active package name: com.programmersbox.scrcpyviewer.capture
    Active vpn type: 1
    NetworkCapabilities: [ Transports: VPN ... TransportInfo: <VpnTransportInfo{type=1, sessionId=CaptureSpike, ...}> Uids: <{10243-10243, 20243-20243}> OwnerUid: 10338 ...]
```

After stop and uninstall, `vpn_management` still lists the package with `Active vpn type: -1`, and `dumpsys
connectivity` has no `VPN CONNECTED` network.

Notes for Task 10 (detecting another VPN):

- Match `VPN CONNECTED` networks in `dumpsys connectivity` and compare `OwnerUid` with the companion's uid
  (`cmd package list packages -U <pkg>`). Do not rely on `extra: VPN:<pkg>`, which is empty on SDK 34.
- Or read `Active package name` together with `Active vpn type` (not `-1`) from `dumpsys vpn_management`.
- `Uids:` also lists `20243` (user 2 on the Samsung, likely Secure Folder or a work profile). Per-user uids need care
  when matching.
- `::/0 unreachable` appears in the VPN's routes. IPv6 for the allowed app is blocked. Proxy traffic is unaffected
  because it goes to `127.0.0.1`.

**Gap:** no second VPN app was installed on either device, so the text another VPN would print was not seen.

## Android 14 emulator and root

- AVD `heads_up_api34` is a default (non Google Play) image. `adb root` worked (`uid=0(root) ... context=u:r:su:s0`).
- `/apex/com.android.conscrypt/cacerts` exists and holds 134 certificates.
- Root certificate injection itself (risk 3) and Magisk were not part of this spike.

## Gaps

- Android 10 (SDK 29, the companion's minSdk) was not tested. No API 29 AVD or device was available. The spec asks
  for Android 10 and 14.
- No second VPN app, so the other-VPN detection text was not captured (see above).
- Samsung Knox VPN handling (risk 4) was only checked for the plain case. A per-app VPN worked with no dialog after
  the appop grant.
- The `/proc/net/tcp` fallback was only checked for readability, not for uid matching on a live connection.

## Cleanup

Samsung: VPN stopped (`dumpsys connectivity` has no `VPN CONNECTED`), Chrome and the Play Store force-stopped, and
`com.programmersbox.scrcpyviewer.capture` uninstalled. Emulator: shut down with `adb emu kill`.
