# Remote access: spike report

Date: 2026-12-03. Plan: `docs/superpowers/plans/2026-12-03-remote-access-spikes.md`. Spec:
`docs/superpowers/specs/2026-12-03-remote-access-design.md`. Spike code and raw notes live on the branch
`spike/remote-access` (`spikes/remote-access/`), which does not merge.

**Bottom line: every gate passed. The spec stands with five changes (end of this report).** iroh gives a direct
path even over LTE, about 5x lower latency than the first Cloudflare WebSocket spike, and a steady 30 fps mirror at
1-2 Mbps.

Devices: NUU S6003L (Android 12, arm64) on home Wi-Fi and on LTE; API 34 phone emulator; new Wear OS 5 (API 34,
arm64) emulator; Mac on home Wi-Fi.

## Task 1: bindings

- n0 publishes `computer.iroh:iroh:1.2.0` (JVM, JNA, 25.3 MB jar with darwin-aarch64, linux-x86-64, linux-aarch64,
  win32-x86-64) and `computer.iroh:iroh-android:1.2.0` (AAR, every ABI; arm64-v8a `.so` is 12.8 MB). No self-build,
  so CI does not need Rust.
- Missing: macOS x86_64. The release matrix builds macOS on arm64 only, so no gap.
- Android must call `IrohAndroid.installAndroidContext(context)` before the first `Endpoint`.
- Size: the companion grows by about 13 MB per ABI. The desktop jar can drop the three natives a given OS does not
  use at packaging time.

## S1: adb over iroh (pass)

Phone runs a foreground service with an iroh endpoint (ALPN `scrcpyvwr/remote/0`, key kept in app storage); each
bidirectional stream is piped to `127.0.0.1:5555`. Desktop listens on `127.0.0.1:15556` and opens one stream per
TCP connection. `adb connect 127.0.0.1:15556` then works with every adb feature.

- `Endpoint.bind` on Android: 0.9 s (the reported hang did not happen; no Gobley fallback needed). On the watch
  emulator: 0.13 s.
- Desktop dial by NodeId alone (n0 discovery): 0.3-0.4 s.
- Same Wi-Fi: direct LAN path, rtt 8-22 ms; push 7.3 MB/s, pull 7.1 MB/s, bytes identical; scrcpy fps equal to USB.

Review Focus:

| | Result |
|---|---|
| 1. Network switch | Wi-Fi turned off with the link open: one adb call stalled 15 s, then everything worked. The adb device stayed connected; no `adb connect` again. The carrier also changed the NAT port mid-session with no break. |
| 2. Background 10 min | Screen off 10 min, still answered. Forced deep doze could not be tested (the S6003L refused `force-idle`). |
| 3. Stable NodeId | Same NodeId after force-stop and restart. |
| 4. adbd closed | Stream is reset; `adb connect` fails cleanly ("failed to connect") and recovers after `tcpip 5555`. |
| 5. Relay throttling | Not measured: this carrier always gave a direct path. The relay was used only for a second or two while a link was set up. |

Found: when the phone's process dies, the desktop keeps a dead link until QUIC's idle timeout (about 30 s or
more). The product needs its own heartbeat (the spec's `Ping`) and must redial when opening a stream fails. Redial
took 76 ms.

## S2: network capture on Wear OS (pass, no code change)

The current companion, started the way `CaptureSession` starts it, brought up its VPN on Wear OS 5 (`tun0` up,
Status `Watching`), and the watched app's connections reached the desktop with the relay header and the run's
token. Details: `spikes/remote-access/notes/wear-vpn.md` on the spike branch.

Not covered: real watch hardware, and a watch with no Wi-Fi or LTE of its own (Bluetooth through a phone).

The old `heads_up_watch_api33` AVD was broken (32-bit arm image the emulator no longer runs); use
`wear_spike_api34` (`system-images;android-34;android-wear;arm64-v8a`).

## S3: restore network adb after a restart (pass, with a limit)

In-app adb client: Kadb (`com.flyfishxu:kadb-android:2.1.5`). It needs JitPack for one dependency
(`com.github.Flyfish233:spake2-java`), so the repo would need JitPack limited to that group.

Steps that worked on the API 34 emulator:

1. Once, over USB: grant `WRITE_SECURE_SETTINGS`.
2. Once: pair the app's own adb key with Wireless debugging's pairing code over `127.0.0.1` (works while Settings
   stays in front).
3. After every restart, in `BOOT_COMPLETED`: set `adb_wifi_enabled=1`, find `_adb-tls-connect._tcp` on the phone's
   own address with `NsdManager`, connect with the paired key, send `tcpip:5555`.

Result: 8.2 s after boot, port 5555 was back with no cable, and adb through iroh worked. Pairing and settings
survived the reboot.

Limits found:

- **Trusted Wi-Fi only.** Turning on Wireless debugging shows "Allow wireless debugging on this network?" unless the
  user once ticked "Always allow on this network". So restore works only on a remembered Wi-Fi network: not on
  mobile data, not on a new network. After a restart on mobile data the device stays unreachable until it joins a
  trusted Wi-Fi (or is plugged in).
- At boot the system turns the setting straight back off (Wi-Fi not up yet). Setting it again on each attempt fixed
  it.
- adbd restarts as soon as it takes `tcpip:`, sometimes before its reply arrives: check that 5555 is listening
  instead of trusting the reply.
- Not run on real hardware: tapping "Always allow" on the user's phone is the user's call. Samsung One UI is
  unverified.

## S4: find a device by its 6-digit code (pass)

The device derives a 32-byte key from the code with Argon2id (64 MiB, 3 passes, salt `scrcpyvwr-pair-v0`), binds a
temporary endpoint with it (ALPN `scrcpyvwr/pair/0`), and answers the first desktop with its real NodeId. The
desktop derives the same key, computes the public NodeId, and dials it through n0 discovery. No lookup service.

| | Time |
|---|---|
| KDF on the phone | 2.8 s |
| KDF on the Mac | 0.5-0.8 s |
| KDF on the watch emulator | 0.4 s (host CPU; real watches will be slower than the phone) |
| Right code, phone on Wi-Fi | real NodeId 1.06 s after typing |
| Right code, phone on LTE | 1.5 s |
| Wrong code | fails in about 4 s ("No addressing information available") |

Security: there are only 10^6 codes. At about 0.5 s per code per core, someone could precompute every code's NodeId
in about 6 core-days and watch for live ones. Finding the code endpoint must not be enough on its own; the spec's
PAKE, the Allow prompt on the device and Android's "Allow debugging?" prompt all stay. The code endpoint lives only
while the code is on screen and serves one desktop.

## S5: latency on mobile data (pass)

Phone on LTE, Mac on home Wi-Fi. Details: `spikes/remote-access/notes/latency.md` on the spike branch.

| | Cloudflare WebSocket spike | iroh, LTE |
|---|---|---|
| Path | Mac relay + tunnel | direct through carrier NAT, rtt 52-111 ms |
| `adb shell true` | ~0.55 s | median 0.114 s, p90 0.125 s |
| `adb push` 10 MB | 4.5 MB/s | 2.1 MB/s (LTE downlink; not like for like) |
| scrcpy 2 Mbps, scrolling | stutters and lags | 26-32 fps, steady |
| scrcpy 1 Mbps, scrolling | | 26-32 fps, steady |

Open: a relay-only path (carriers with symmetric NAT) and how the n0 public relays throttle a mirror. How the
mirror feels to a person is the user's call.

## What changes in the spec

1. **Stay reachable after restart:** keep it, but say plainly that it works only on a Wi-Fi network where the user
   ticked "Always allow on this network". Setup should ask for that tick. The device row explains why a restarted
   device on mobile data is unreachable.
2. **Keep-alive:** `Ping` every few seconds over the control stream. Mark the remote row "Reconnecting" after two
   missed pings, and redial at once when opening a stream fails. Do not wait for QUIC's idle timeout.
3. **Network switches:** expect a stall of about 15 s, not a drop. The mirror shows "Reconnecting" during the stall
   and keeps the session; no new adb connect.
4. **Code linking:** show progress while the device prepares the code (about 3 s on a phone, more on a watch). Keep
   PAKE and both prompts; the code alone is guessable by a determined attacker.
5. **Dependencies:** Kadb plus JitPack limited to `com.github.Flyfish233` for restore, Bouncy Castle for Argon2id,
   iroh 1.2.0 (about 13 MB per ABI in the companion).

Still to check before or during the sub-PRs: a relay-only path and its throughput, a real watch, a Samsung for
restore, and forced deep doze.
