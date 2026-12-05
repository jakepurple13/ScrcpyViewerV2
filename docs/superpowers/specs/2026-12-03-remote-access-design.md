# Remote access: design

Date: 2026-12-03. Status: approved by the user 2026-12-03.

Mockup the user approved (desktop Simple view, phone, watch and tablet companion, and the interactive full flow
with desktop, phone and watch together): https://claude.ai/artifact/2moGPk9hEMXPmhkaHSXNHi (full flow:
`#artboard-Flow`)

Spike that proved the idea (branch `worktree-global-connection`, folder `spike-remote-adb/`): a phone app piped a
WebSocket to its own adbd (legacy `adb tcpip 5555`, loopback) through a Python relay behind a Cloudflare quick
tunnel. With the phone unplugged and on mobile data, the desktop mirrored it as `127.0.0.1:15555`. It worked, but
stuttered and lagged. The spike code is throwaway.

## 1. Intent

Set up a phone, tablet or watch once while it is plugged in (or link it with a 6-digit code), then mirror and use it
from anywhere in the world, over Wi-Fi or mobile data, with no VPN, port forwarding or IP addresses. Everything Scrcpy
Vwr already does with a device (mirror, files, logcat, data, shell, network capture) works the same on a remote one.

This is the same idea as the WiDE-R Android Studio plugin (companion app, PIN, no VPN). The users are the app's whole
audience: people mirroring their own devices away from their desk, creators, developers and QA reaching test devices
in another place.

## 2. Goals, non-goals, anti-goals

**Goals**
- A device set up over USB stays reachable after it is unplugged, over Wi-Fi or mobile data, until remote access is
  turned off.
- A device never plugged into this computer can be linked with a 6-digit code from its companion app.
- One companion app with two editions: phone & tablet, and Wear OS. Both show remote access and network capture.
- Remote devices appear in the device list like any other, with a **Remote** chip, and every existing feature works.
- Mirroring a remote device uses a built-in low-data preset by default.
- The relay is behind an interface so it can be swapped (self-hosted relay, paid relay, or another transport).

**Non-goals (this version)**
- Running or paying for our own relay. We start on n0's free public iroh relays.
- iOS devices.
- Reaching a device that restarted with no Wi-Fi and no cable (Android does not allow it; section 5.6).
- Sharing one remote device with several computers at the same time.
- Root-only tricks.

**Anti-goals (failure even if it works)**
- Anyone but a computer the device owner linked can reach the device's adb.
- The relay (n0 or anyone else) can read or change the traffic. It must be end-to-end encrypted.
- A remote session the device owner can't see or stop: the device shows a notification while connected, and has an
  **End session now** and a **Turn off** that work without the computer.
- Installing or turning on anything on the device without a button press.
- A narrow window where a new screen is unreadable or doesn't animate (repo `CLAUDE.md`), or a companion screen that
  doesn't fit a round watch.

## 3. Decisions the user made

- **Relay approach B:** peer-to-peer first, falling back to a relay. Start on n0's **public iroh relays**. The
  transport sits behind an interface, and a custom relay URL can be set later. **Development builds always use the
  public relays.**
- **Companion editions:** phone & tablet, and Wear OS. Separate APKs with shared code are fine. Tablets get two panes
  from 840 dp wide (mockup "Tablet"); watches get a round-screen app (mockup "Watch").
- Because remote access lives in the existing companion, **network capture must work on watches too** (risk in
  section 9).
- **Simple view gets an "Install companion app" split button.** The main part installs the edition the desktop
  detects. The menu offers the other edition, because a watch may report itself as a phone, or lack Wear OS.
- **Some watches can be plugged in over USB.** Setup over USB is the same for watches as for phones.
- **6-digit code:** used only when a device was never plugged into this computer. Plugged in, the cable proves
  ownership, so there is no code. The device shows the code (valid 2 minutes); the computer types it.
- **The code is entered in the existing Wi-Fi pairing dialog, as a new tab** (`PairingTab` in
  `ui/devices/WifiPairingViewModel.kt`, today Qr, Code, Ip). The mockup's separate "Connect with a code" button opens
  this dialog on that tab.
- **A device reachable two ways is listed once per connection, as today** (a phone on USB and Wi-Fi already shows
  two rows). The remote row carries a **Remote** tag. The remote connection keeps **its own mirror options**,
  defaulting to the Remote (low data) preset; USB and Wi-Fi keep sharing options by hardware serial as they do today.
- **Everything lands on a feature branch** (`feat/remote-access`); parts merge into it as sub-PRs, and nothing is
  visible in the released app until the feature branch merges to `main`. No runtime flag.
- Everything else as in the approved mockup.

## 4. Approaches considered

**Where the traffic goes** (the user picked B):
- **A. Our own relay.** Most reliable, we control latency. Costs money monthly and needs upkeep.
- **B. Peer-to-peer with a relay fallback (iroh).** Both sides try a direct QUIC connection first; when that fails
  (common on mobile data behind carrier NAT), traffic goes through an iroh relay, still end-to-end encrypted. Free on
  n0's public relays, which n0 says are for development and testing and are rate-limited across all users. The relay
  server is open source, so a self-hosted or n0-managed relay ($19/month) can replace them without app changes.
- **C. Bring your own network** (Tailscale, a user-hosted relay). No infrastructure for us; non-technical users won't
  set it up.

**How the desktop presents a remote device** (one sensible way): a local TCP port per remote device and
`adb connect 127.0.0.1:<port>`, as in the spike. The adb server then treats it as a normal TCP device, so scrcpy and
every feature, including network capture's `adb forward`/`adb reverse`, work unchanged. Writing our own adb client
over the tunnel would take months and break scrcpy's assumptions.

**What the companion pipes to:** the device's own adbd on loopback. Android turns Wireless Debugging (API 30+) off
whenever Wi-Fi drops, so it can't carry a mobile-data session. Legacy `adb tcpip` mode keeps adbd listening on every
interface, Wi-Fi or not, until the device restarts. That is what the spike used, and what this design uses.

## 5. How it works

### 5.1 Pieces

**Shared, Kotlin (new module `remote-protocol`, or inside `capture-protocol`; builder's call)**
- `RemoteTransport` interface: `start(identity, relay)`, `connect(peerId): RemoteLink`, `accept(): Flow<RemoteLink>`,
  `RemoteLink.openStream()` / `acceptStream()` (bidirectional byte streams), `close()`. Peers are identified by a
  public key (iroh `NodeId`).
- `RelayConfig`: `Public` (n0's relays) or `Custom(urls)`. Debug builds force `Public`.
- `IrohTransport`: the implementation, using iroh's Kotlin bindings (`computer.iroh:iroh`), or generated bindings if
  those fail on Android (risk 1).
- A small control protocol on stream 0 of each link (JSON lines like `capture-protocol`'s `Control`): `Hello(version,
  kind, edition)`, `Ping`, `EndSession(reason)`, `SessionInfo(network, since)`, `Busy(computerName)`, `Disable`,
  `Forget`. Every other stream is one raw adb
  TCP connection.
- `PairingCode`: derives a temporary lookup key from a 6-digit code (section 5.4).

**Companion (Android)**
- New module `companion-core` (Android library): `CaptureVpnService`, the tunnel and capture code moved out of
  `companion`, plus the new remote-access service, pairing, and the identity store.
- `companion` (phone & tablet app) and new `companion-wear` (Wear OS app), each with its own UI over
  `companion-core`. **Same applicationId** (`com.programmersbox.scrcpyviewer.capture`) and the same versionCode
  formula, so the existing `CompanionInstaller` version check works for both. The display name changes from
  "Scrcpy Vwr Capture" to **"Scrcpy Vwr Companion"** (my call; the mockup uses it).
- `RemoteAccessService`: a foreground service (`specialUse` type, as `CaptureVpnService` uses) that keeps the iroh
  endpoint up while remote access is on. It accepts links only from linked computers' `NodeId`s. For each incoming
  stream it opens `Socket("127.0.0.1", 5555)` and pipes both ways. It shows the "remote session" notification with
  **End session now** while any link is open.
- `LinkedComputers` store: name, `NodeId`, when linked, how (USB or code).

**Desktop (`composeApp`)**
- `RemoteDeviceStore`: linked devices (device `NodeId`, display name, hardware serial, kind and edition, local port,
  last seen), persisted beside other settings. The local port is fixed per device, so its adb serial
  `127.0.0.1:<port>` stays stable.
- Options key: today `Device.optionsKey()` (`adb/Device.kt`) keys a TCP device by its hardware serial, so USB and
  Wi-Fi share options. A remote device instead gets `remote:<hardware serial>`, so its options are separate (section
  3). On first use its options start from the Remote (low data) preset, which beats the global `defaultPresetId`.
- The remote row's Wi-Fi button is hidden (it's already off the cable), and `isOnWifi()` must not treat a
  `127.0.0.1` twin as Wi-Fi.
- `RemoteBridge`: for each linked device, a `ServerSocket` on `127.0.0.1:<port>`. On accept, it opens a stream on
  that device's `RemoteLink` and pipes. It keeps one link per device, reconnecting with backoff while the app runs.
- `RemoteConnector`: runs `adb connect 127.0.0.1:<port>` when a device's link comes up, and `adb disconnect` when
  remote access is turned off for it. It reuses `WirelessAdb.connect/disconnect`.
- Device list: `DeviceTracker` already reports TCP devices (`Device.isTcp`). A `127.0.0.1:<port>` that matches
  `RemoteDeviceStore` becomes a remote device: **Remote** chip, its stored name, its kind's icon. A linked device whose
  link is down is listed as "Not reachable" with its last-seen time (builder: how it sorts, and whether it hides
  after a while).
- The desktop's own identity (iroh secret key) is generated once and stored like other app secrets.

### 5.2 Install companion (Simple view, mockup "Desktop")

- New **Scrcpy Vwr Companion** card in `SimpleDevicePane`, below the existing buttons. States: not installed →
  installing (progress) → installed (Remote access and Network capture rows) → setting up (three steps) → on.
- **Split button:** main part "Install companion app" (or "Install companion app (Wear OS)"). The chevron opens a menu
  showing what was detected ("Detected: watch (Wear OS)") and one item to install the other edition, with a one-line
  reason. The installed chip shows the edition that is installed.
- Detection: the device reports `android.hardware.type.watch` (`pm list features`) → Wear OS edition, else phone &
  tablet.
- Installing uses `CompanionInstaller` with the chosen APK. Both APKs are bundled (`BundledTools`), as today's one
  is.
- Outdated or newer companion: the card offers **Update** (same split button), matching the Network tab's behavior.
- The Network tab's existing install button keeps working and installs the detected edition. Builder: give it the
  same split button.

### 5.3 Set up remote access over USB (mockup "Desktop", button "Set up remote access")

Steps, shown one by one with a check mark (mockup):
1. **Turning on remote debugging:** `adb tcpip 5555` (keeps the USB connection). On API 30+ also
   `pm grant <pkg> android.permission.WRITE_SECURE_SETTINGS`, so the companion can restore itself after a restart
   (section 5.6).
2. **Linking to this computer (no code, the cable proves it's yours):** over a control socket (`adb forward` to a
   `localabstract` socket). Today's `ControlLink` lives inside `CaptureVpnService`, which needs the VPN prompt, so
   this socket moves to `RemoteAccessService` or a separate always-on socket (builder's call). The desktop sends its `NodeId` and name; the companion stores it in `LinkedComputers`,
   turns remote access on, and replies with its own `NodeId`, kind and edition. The desktop stores the device in
   `RemoteDeviceStore` with its hardware serial. The desktop's adb key is already authorized by the USB connection,
   so adbd will accept it over the tunnel too.
3. **Testing the connection:** the desktop opens an iroh link to the device (through the relay if needed), runs
   `adb -s 127.0.0.1:<port> shell echo ok`, and shows the result. Failure shows why (no internet on the device, relay
   unreachable) and a **Try again**.

Then: "Remote access is on. You can unplug it now." plus **Turn off remote access**.

**Over Wireless Debugging instead of USB** (my call: supported, for watches without USB data): the same three
steps, but `adb tcpip 5555` restarts adbd and drops the Wireless Debugging connection. The desktop then reconnects
to `<device-ip>:5555` on the local network (the adb key is already trusted) and continues with step 2 over that
connection.

**Desktop "Turn off remote access"** (my call): sends `Disable` on the control stream (or over adb when plugged in).
The companion stops `RemoteAccessService` but keeps this computer in `LinkedComputers`, and the desktop keeps the
device in `RemoteDeviceStore` (shown as "Remote access off"), so turning it back on needs no new link. Network mode
stays until restart unless the companion has its own adb connection (section 5.6), which then sends `usb:`.
**Settings › Remove** also sends `Forget`: the device drops this computer and the desktop drops the device.

### 5.4 Link with a code (no cable)

Device side (phone list, watch button, tablet: mockups):
1. **Link a computer** turns remote access on if needed and shows a 6-digit code, valid 2 minutes, then replaced.
2. The companion derives a temporary key pair from the code (`PairingCode`: a slow KDF over code + fixed app salt;
   builder picks the KDF and parameters) and publishes a short-lived record under that key's public key through
   iroh's discovery (pkarr/DNS). The record holds the device's real `NodeId`.

Computer side (Wi-Fi pairing dialog, new tab, my call to name it **Remote**):
1. The user types the 6 digits (six boxes, as in the mockup dialog).
2. The desktop derives the same key, looks up the record, connects to the device's `NodeId`, and both sides run a
   PAKE (SPAKE2) keyed by the code over the control stream, so a wrong code fails without leaking it.
3. The device asks its owner: "Allow *Studio MacBook* to connect?" with **Allow** / **Deny**. Only after Allow is the
   computer stored in `LinkedComputers`.
4. adbd's own check: the desktop's adb key is new to this device, so the first `adb connect` raises Android's
   "Allow debugging?" prompt on the device. The companion's screen tells the owner to expect it. (Writing
   `adb_keys` needs root, so there is no way around this prompt.)
5. The new device appears in the list with the **Remote** chip and is selected (mockup).

A device linked by code must already have adb in network mode (`adb tcpip`), done once by a computer, or restored
by the companion (section 5.6). If it isn't, the companion says so on the Link screen and links anyway; the desktop
shows "Remote debugging is off on this device" until it is.

### 5.5 Sessions and control on the device

- Phone and tablet: Remote access card (Off, Turning on, Online, *Computer* is connected), the toggle, **End session
  now**, the linked computers list (Remove each), **Link a computer**, "Stay reachable after restart" (section 5.6).
- Watch: one Remote page (status ring, one large button, **Link a computer**, code in large digits with a countdown
  ring) and one Capture page; swipe between them (mockup).
- **End session now** closes all open links; the computer may reconnect. **Turn off** stops the service, forgets
  nothing, and asks adbd to leave network mode (`usb:` service over the companion's own adb connection where one
  exists; otherwise network mode stays until restart and the screen says so).
- Until the companion has its own adb connection (sub-PR 6), **Turn off** on the device cannot end network adb.
  While port 5555 still listens after Turn off, the card says "Remote debugging stays on until this phone
  restarts."
- **Recent sessions** are stored on the device: the last 20 sessions, each with the computer and when it started
  and ended. The tablet shows them in their own pane; the phone shows them under the computers list, folded to
  the last 3.
- The watch app is built with Wear Compose Material 3. It has two pages, Remote and Capture, and it does not
  depend on Google Play services.
- A notification is always shown while a computer is connected.
- **One computer at a time** (my call): while computer A has a session, a link from linked computer B is refused
  with `Busy(computerName)`. B's desktop shows "In use by *A*". The owner can **End session now** to free it.

### 5.6 After the device restarts

Android 11+ only, and only with "Stay reachable after restart" on:
1. On boot, when Wi-Fi connects, the companion sets `adb_wifi_enabled=1` (needs `WRITE_SECURE_SETTINGS`, granted in
   5.3 step 1), finds the Wireless Debugging port on loopback (NSD `_adb-tls-connect._tcp`), connects to it as an adb
   client with its own key, and sends `tcpip:5555`. Wireless Debugging can then go off again; legacy mode stays.
2. The companion's own adb key must be paired once with Wireless Debugging. The toggle's first use walks the owner
   through it: open Developer options › Wireless debugging › Pair with code, and type that code into the companion
   (a notification reply field, as Shizuku does). This happens once per device.
3. No Wi-Fi after a restart, or Android 10: the device is unreachable until it gets Wi-Fi (11+) or is plugged in. The
   desktop lists it as "Not reachable: restarted, needs Wi-Fi or a cable".

Builder: pick the Android adb-client library (for example `libadb-android`), or a small TLS adb client.

### 5.7 Mirroring a remote device

- New built-in preset **Remote (low data)**: video bit rate 2 Mbps, max fps 30, max size 1024 (spike tuning:
  `-b 1M --max-fps 30 -m 1024`; builder tunes after measuring). It is selected by default for a remote device; the
  user can pick another. It is the first built-in preset; built-in presets can't be deleted.
- Presets today are user-made option sets (`presets/Preset.kt`), so this adds a "built-in" flag.

### 5.8 Network capture on remote devices and watches

- Capture's control socket and relay already ride on `adb forward` / `adb reverse`, so on a remote device they go
  through the tunnel with no change. Builder: confirm with a test on a remote device.
- The Wear OS edition includes `CaptureVpnService` if the spike (risk 2) passes. If Wear OS doesn't allow it, the
  watch's Capture page says "Network capture isn't available on this watch", and the Network tab says the same for
  that device.

### 5.9 Settings

Settings gets a **Remote access** section: linked devices (rename, remove; removing also tells the device to forget
this computer when reachable), and **Relay**: "Public (free, shared, may be slow)" or "Custom relay" with URL field.
Debug builds show Public, disabled, with a note.

**Decisions (2026-12-04, sub-PR 8)**
- Linked devices use list style A: one row per device with Connect or Disconnect and a ⋮ menu (Rename…, Remove…).
- The relay is pushed to devices. The computer sends `SetRelay` after every Hello, and USB setup carries
  `UsbLink.relayUrls`. An offline device catches up on its next connect. A device stuck on a dead custom relay with no
  direct path needs one USB setup. A phone linked to two computers follows the relay of the last one it connected to.
- A custom relay must be https. The app checks `<url>/ping` before saving. Leaving Settings mid-check saves nothing.
  Debug builds always use the public relay (`RelayConfig.effective`).
- The About line shows the relay in use (effective), so a debug build says "Relay: Public".
- Remove tells a reachable device to forget this computer. When the device can't be reached, the toast reads
  "<name> removed. It may still list this computer."
- The no-cable "Turn on remote debugging" moved here from 5.6: Android 11+, Wi-Fi for that step, pair once by typing
  the code into a notification, lasts until restart. Android 10 needs one plug-in.
- Agents (MCP) see every device, with remote ones marked (`connection` in `list_devices`). They have no
  remote-access controls: they can't link, remove, disconnect or rename a device, or set the relay.
- On hold until after `feat/remote-access` merges to main: the enterprise relay setup and automatic restore after a
  restart.

### 5.10 Build, version, signing, bundling

- Modules: `companion-core` (library), `companion` (phone & tablet), `companion-wear`. Both apps signed with the same
  key (CI secrets as today) and versioned from the desktop version.
- Both release APKs are bundled with the desktop app (`composeApp/build.gradle.kts`, as `scrcpy-vwr-capture.apk` is
  today; new names builder's call).
- iroh native libraries: arm64-v8a and x86_64 on Android (as hev-socks5-tunnel), and the desktop's three OSes. Builder
  checks the size cost.
- MCP agent access: agents can list remote devices like any device, and can't link, unlink or set up remote access.
- Distribution: the companion ships only inside the desktop app (as today), never on the Play Store, so
  `WRITE_SECURE_SETTINGS` and the `specialUse` service need no Play review.
- Release defaults to the Public relay like debug builds until we host one; the Settings field allows a custom one.

### 5.11 Chosen disconnects and the companion download (decided 2026-12-04)

Added after the sub-PR 7 hand check, where a phone that turned remote access off stayed in the desktop's device list.
Mockups: https://claude.ai/artifact/XuQwBGFsCTggLxX9jvhbD9 (disconnect) and
https://claude.ai/artifact/C9kfTC6yS2usmL2g347xt5 (download, option C).

**Rule.** A disconnect someone chose is final until someone asks to connect again. A link that drops by itself keeps
redialing, as in 5.1.

| What happened | Desktop does | Where the device shows | How it comes back |
|---|---|---|---|
| The phone owner turns remote access off (EndSession "remote access off") | `adb disconnect`, closes the device's mirror window, stops dialing | "Not connected": *Turned off on the phone* | Connect (dials once), or set up on its cable |
| The phone owner taps End session (EndSession with any other reason) | Same | "Not connected": *Session ended on the phone* | Connect |
| Disconnect on the desktop (new; remote access stays on on the phone) | Closes the link, then as above | "Not connected": *Disconnected* | Connect |
| Turn off remote access on the desktop (exists) | Tells the phone, then as above | "Not connected": *Remote access off* | Connect (turns it back on here and dials once) |
| The link drops by itself | Redials with backoff | Stays in the list: "Not reachable · seen …" | By itself |

- A parked device stays parked across app restarts (it is stored with the device record).
- Connect dials once. If that fails, the device stays in "Not connected" and says
  "Couldn't connect. Check that remote access is on on the phone, then Connect."
- "Not connected (n)" is a collapsed section under the device list. It shows only devices whose only connection is the
  parked remote link; a device also on USB or Wi-Fi keeps its row. Each entry has its reason and when, a Connect button
  and ✕ (forget: removes the link on this computer after a confirmation).
- A snackbar says what happened: "<name> turned remote access off. Disconnected.", "<name> ended the session.",
  "Disconnected from <name>. It won't reconnect until you press Connect."

**Download companion app.** Settings › Tools gets a "Companion app" entry with two cards: Phone & tablet (Android 10+)
and Wear OS watch (Wear OS 3+), each with the app version and a Download button. Download copies the bundled APK to
`~/Downloads/Scrcpy Vwr/Companion/` as `scrcpy-vwr-companion-<version>.apk` or
`scrcpy-vwr-companion-wear-<version>.apk`, then the card offers Show in Finder (Show in folder elsewhere) and Share….
A build without the bundled APK shows "Not included in this build" and no button.

## 6. Privacy and safety

- iroh links are QUIC with TLS keyed to each side's `NodeId`, so the relay sees only encrypted bytes.
- The companion accepts links only from `NodeId`s in `LinkedComputers`. adbd's own RSA check stays on top of that.
- **Legacy network adb mode is open to the local network.** Any device on the same Wi-Fi can try port 5555. adbd
  still requires an authorized key (the "Allow debugging?" prompt), so a stranger can't get in without the owner
  tapping Allow. The companion's screen states this, and Turn off ends network mode where it can. (Accepted risk;
  the alternative, Wireless Debugging, can't survive mobile data.)
- Codes: 6 digits, 2 minutes, one attempt per published record (PAKE), Allow prompt on the device.
- Nothing about remote sessions goes to analytics beyond counts already allowed (builder: check the PostHog events).

## 7. Docs

README (features, privacy section: what the relay sees), the website feature list, and the companion's About text.

## 8. Testing

- Unit: `PairingCode` derivation (same code → same key, different codes differ), `RemoteDeviceStore` persistence,
  `RemoteBridge` piping with a fake `RemoteTransport` (bytes both ways, close on either side, reconnect).
- Desktop UI: narrow scene tests at 360, 520, 700 and 1000 dp for the companion card (every state), the split
  button and its menu, the Remote pairing tab, and the Settings section; add them to `ui/NarrowWidthsTest.kt`. Pass
  `motion` explicitly (CI reports reduce motion on).
- Companion: Compose tests for the phone, tablet (two-pane at 840 dp) and Wear screens.
- Device test (attached phone, else an emulator): set up over USB, unplug or `adb disconnect` the USB serial, mirror
  over `127.0.0.1:<port>`; one run on mobile data by hand.

## 9. Risks and spikes first

Run these before building the rest, in order. Each failure comes back to the user before going on.
1. **iroh Kotlin bindings work on Android and desktop JVM:** bind, connect through the public relay, push 10 MB both
   ways, phone on mobile data. A third-party report says async calls hang on Android with the published artifact.
   Fallback: generate bindings ourselves; if iroh can't be used at all, stop and ask (the interface allows a
   WebSocket relay like the spike's, but that needs a host).
2. **VpnService on Wear OS:** start `CaptureVpnService` on a Wear OS watch or emulator.
3. **Self-restore after restart:** `WRITE_SECURE_SETTINGS` grant, enable Wireless Debugging, self-connect, send
   `tcpip:5555`, on a Samsung and a Pixel (or emulator).
4. **Code lookup:** publish and resolve a record under a code-derived key through iroh discovery within a few seconds.
5. **Latency:** mirror through the public relay on mobile data with the Remote preset; record fps and delay for the
   user.

## 10. Left to the builder

Module names and where `RemoteTransport` lives; KDF and its parameters; the adb-client library on Android; how
unreachable devices sort and expire in the list; exact notification wording; the backoff policy; APK file names;
how the Network tab's install button adopts the split button; whether the companion's tablet layout reuses the
desktop's `AdaptiveListDetail` ideas or its own.
