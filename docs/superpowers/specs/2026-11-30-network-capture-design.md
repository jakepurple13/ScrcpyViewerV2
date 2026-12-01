# Network capture: design

Date: 2026-11-30. Status: approved by the user 2026-11-30.

Mockups the user approved:
- Network tab: https://claude.ai/artifact/7Ff4Up1LWEkaJpGuna5uuT
- Companion app: https://claude.ai/artifact/73yvKiptWVsC6H9xXVt8Pj

## 1. Intent

A new **Network** tab in the mirror window's quick actions sheet shows one app's network traffic, live: HTTP and
HTTPS requests and websockets. For each request the user sees headers, payload, a preview of the body, the raw
response and timing, and can copy it as a cURL command. The tab can pop out into its own window, and each window
watches its own app, so several apps can be watched at once.

The main users are developers and QA on the user's team watching their own debug builds. Watching any installed
app must also work, with the limits HTTPS puts on that (section 5).

## 2. Goals, non-goals, anti-goals

**Goals**
- Pick one app per tab or window and see only that app's traffic.
- HTTP/1.1, HTTPS (decrypted where the app trusts our certificate), and websockets with every frame.
- Request detail: Headers, Payload, Preview (JSON tree, image, HTML/text), Response, Timing; websockets get
  Messages. Copy as cURL (bash and Windows cmd), copy URL, copy response, save all as HAR.
- Several windows, each its own app, all on one device's capture.
- A companion Android app, "Scrcpy Vwr Capture", that the desktop installs, updates and uninstalls only when the
  user presses the button.
- One button, **Start watching**, that does all phone-side setup with no taps on the phone.

**Non-goals (this version)**
- Apps that ignore the system proxy (Flutter, many games, some SDKs). The design must leave room for a full
  tunnel later (approach B), but it is not built now.
- Android 9 and older (the per-VPN proxy needs Android 10, API 29).
- Editing, replaying, breakpoints or mocking requests.
- HTTP/2 or HTTP/3 toward the app. The proxy offers HTTP/1.1 only (ALPN), which OkHttp and the platform stack accept.
- Bypassing certificate pinning.

**Anti-goals (failure even if it works)**
- Installing, updating or starting anything on the phone without a press of a button.
- Leaving a watched app without network: if the desktop goes away, the phone must recover within seconds.
- Captured traffic leaving the computer, or reaching telemetry in any form.
- Routing or recording traffic of apps the user didn't pick. (Two accepted exceptions the user approved: the root CA
  is trusted phone-wide while watching, and starting capture replaces another running VPN after confirmation.)
- A narrow window where the tab or the companion screen is unreadable or doesn't animate (repo `CLAUDE.md`).

## 3. Decisions the user made

- Approach **C**: build the proxy approach (A) now, structured so a full tunnel (B) can be added later.
- Tab order becomes **Actions, Apps, Files, Data, Network, Logcat, Links, Shell** (`SheetTab` in
  `ui/mirror/QuickActions.kt`; today it is Actions, Apps, Files, Database, Shell, Links, Logcat).
- The companion installs and uninstalls only from buttons in the tab (Uninstall also in the sheet's ⋮ menu, with
  a confirm step).
- **Start watching** grants the VPN permission and starts capture automatically.
- A switch "Start watching when I open this tab" exists and is **off by default**. When on, capture stops again when
  no tab or window is watching.
- The tab pops out into windows; the sheet's tab then lists the open windows with "Put back" and "Watch another app".
- The companion has a one-screen UI (mockup 2): status, watched apps with **request counts only** (no request list),
  which computer it sends to, Stop, HTTPS certificate status and help, About and Uninstall. No settings, no start
  button.
- The companion is named **Scrcpy Vwr Capture**.
- The bundled APK is release-minified (R8 plus resource shrinking) and its version follows the desktop version.
- Docs are updated: README (features, privacy, tab order) and the website.
- **Spike failure:** if the spike (section 9) fails risk 1 or risk 2, stop and bring the results back to the user.
  Do not start approach B without asking.
- **Capture lifetime:** after Start watching, capture runs until the user presses Stop, the mirror window closes, or
  the device disconnects. Switching sheet tabs or closing Network windows does not stop it. So capture is owned by a
  per-device controller that lives with the mirror window (like `DatabaseController`), not by the tab. The watched
  package set is the union of the apps picked in the sheet tab and every open window. With the auto-start switch on,
  capture also stops when no tab or window is watching.
- **Root certificate:** on rooted phones, adding our CA as trusted for every app (Android 14+ namespace mounts) is
  allowed. **Stop and Uninstall remove it** from every namespace, not only reboot.
- **Another VPN running:** Start watching checks for an active VPN (`dumpsys connectivity`). If one is running, it
  shows which and that it will be turned off for the whole phone, and starts only after the user confirms.

## 4. Approaches considered

- **A. VPN that hands apps a proxy.** The companion opens a VPN limited to the chosen apps, with no real routes, and
  sets the VPN's HTTP proxy (`VpnService.Builder.setHttpProxy`, API 29). The desktop is the proxy. Small companion.
  Misses proxy-ignoring apps; Android 10+.
- **B. Full tunnel.** The companion carries every packet of the chosen apps to the desktop through a userspace TCP/UDP
  stack (HTTP Toolkit, PCAPdroid). Catches everything, Android 7+, but several times the code, and a bug there breaks
  the app's networking.
- **C. A now, room for B later.** Chosen. The desktop side (proxy, MITM, parsing, UI) is shared by both; only the
  phone transport differs. The user's own builds use OkHttp, which honors the proxy.

## 5. How it works

### 5.1 Pieces

```
phone                                                    computer
┌───────────────────────────────┐                        ┌──────────────────────────────────┐
│ watched app ──HTTP proxy──▶ 127.0.0.1:P (companion relay)│  adb reverse  │ capture proxy (MITM) ──▶ internet │
│   (VPN network's proxy)        │ tags each connection    │ ───────────▶ │  │ records exchanges            │
│ Scrcpy Vwr Capture (VpnService)│ with the app's uid      │              │  ▼                               │
│   status screen + notification │ ◀── control channel ──▶ │              │ Network tab / windows (per uid)  │
└───────────────────────────────┘                        └──────────────────────────────────┘
```

1. **Companion VPN.** `VpnService` with `addAllowedApplication` for each watched package, one tiny unused route
   (so no real traffic enters the tun), and `setHttpProxy(127.0.0.1:P)`. The watched apps' default network becomes the
   VPN network and picks up its proxy. Changing the watched set re-establishes the VPN (a short blip; acceptable).
2. **Relay with app attribution.** The proxy address on the phone is the companion's own loopback listener, not adb
   directly. For each accepted connection the companion finds the owning uid
   (`ConnectivityManager.getConnectionOwnerUid`, allowed for the active VPN app) and forwards the stream to the
   desktop over one `adb reverse` port, prefixed with a small header (uid, package). This is how several windows each
   see only their app. **This is the riskiest assumption; see section 9, spike first.**
3. **Control channel.** A second reverse port carries JSON messages both ways: desktop → phone (start with package
   set, update set, stop, heartbeat) and phone → desktop (status, stopped on the phone, request counts acknowledged).
   If heartbeats stop for 5 seconds the companion tears the VPN down and shows "Computer disconnected".
4. **Desktop capture proxy.** Accepts the relayed streams, handles plain HTTP and `CONNECT`. For `CONNECT` it
   terminates TLS with a leaf certificate for the SNI host, signed by our CA, offering only `http/1.1` in ALPN, then
   opens its own TLS connection upstream. It parses HTTP/1.1 (chunked, gzip/br/deflate decoding for display only;
   bytes are forwarded unchanged) and websocket upgrades and frames. If the client's TLS handshake fails (the app does
   not trust the CA, or pins), the proxy falls back to blind tunneling for that host and records an
   "encrypted, host only" entry with byte counts and timing, so the app keeps working.
5. **Capture store and UI.** Exchanges are kept in memory per device, tagged with uid. Each tab or window filters by
   its app. Bodies over a size cap (default 2 MB per body) are truncated for display with a note.

### 5.2 Phone setup, all from **Start watching**

Order, each step skipped when already true:
1. Companion installed and current (else the tab shows Install or Update, never runs them itself).
2. Grant VPN consent: `adb shell appops set <companion> ACTIVATE_VPN allow`. No phone dialog.
3. Rooted phones: install the CA as a system certificate (5.3). Not rooted: nothing; the companion screen offers help.
4. Set up the two `adb reverse` ports.
5. Start the companion's foreground service through the control channel's start command
   (`am start-foreground-service` with an explicit component, then the control socket).
6. Tell it the watched package set.

Before step 2, check for another active VPN and confirm with the user (section 3).

*Builder's call:* when a tab or window switches app, or a window closes, the watched set changes and the VPN is
re-established; the brief drop for the other watched apps is accepted. Changes are debounced (about 500 ms) so quick
picker changes cause one re-establish.

Stop reverses it: stop the VPN, remove the root certificate mounts, remove the reverse ports. Uninstall stops
capture (which removes the mounts), then `adb uninstall`.

### 5.3 HTTPS certificate

- The desktop generates one CA key pair per install, stored in the app data dir (`AppDataDir.kt`), never leaving the
  computer except as the public certificate pushed to the phone.
- **Rooted:** mount a tmpfs copy of the system CA folder with our certificate added, over
  `/system/etc/security/cacerts`, and on Android 14+ also over `/apex/com.android.conscrypt/cacerts` in zygote's and
  each running app's mount namespace (the technique HTTP Toolkit documents). Not persistent across reboot; Start
  watching redoes it. Root access reuses the Data tab's root detection (`ui/mirror/database/RootChip.kt` and its
  controller logic).
- **Not rooted:** Android 11+ only installs user CAs by hand. The companion's help screen saves the certificate to
  Downloads and opens Settings at the install page. Debug builds decrypt if their `network_security_config` has
  `debug-overrides` trusting user certificates (snippet shown on the screen and in the README).
- The tab's HTTPS chip states which case applies to the chosen app: all apps (root), decrypted (app trusts user CAs:
  read from the app's manifest/`network_security_config` when debuggable, or observed from a successful handshake),
  or host only.

### 5.4 Desktop UI (mockup 1)

- `SheetTab.Network` after Database ("Data"). Under 840 dp-ish sheet widths the tab labels drop to icons as today.
- **Setup state** (companion missing, outdated, or capture off): three steps (companion, turn on capture, HTTPS
  certificate), the big Start watching button, the auto-start switch (off), a note that nothing installs until pressed.
- **Watching state:** app picker (recent/debug apps first, "Search all apps…" opens the full list), Watching/Pause,
  HTTPS chip with tooltip, Clear, Save as HAR; filter field; All/HTTP/WS/Errors chips with counts (a menu when narrow).
- **List:** method badge, path and host, status, size, time; new rows slide in with a fading accent; pending rows show a
  spinner; encrypted rows show a lock and "Encrypted · host only".
- **Detail:** `AdaptiveListDetail` rules: side by side from 840 dp, otherwise the detail slides over the list with
  "Back to list", Esc and ⌘[. Tabs Headers / Payload / Preview / Response / Timing, or Messages / Headers / Timing for
  websockets, or Overview / Timing for encrypted entries. Copy as cURL button plus a menu.
- **Windows:** ↗ in the sheet header opens "Network · <app> · <device>", a `LogcatWindow`/`DatabaseWindow`-style own
  window (min size 360×360). Each window keeps its own app, filter, selection and pause. The sheet's tab shows the open
  windows with Put back, and "Watch another app" opens another window. The Network segment shows a live dot while
  capturing.
- Sheet ⋮ menu: Stop capture, Start when this tab opens (toggle), Uninstall companion app.
- "Stopped on the phone" banner when the user stops from the companion.

### 5.5 Companion app (mockup 2)

- New Gradle module `:companion`, Android application, package `com.programmersbox.scrcpyviewer.capture` (builder may
  adjust), minSdk 29, Kotlin + Compose Material 3 with the app's teal palette, light and dark.
- One screen: status card (Not watching / Watching N apps with counts and computer name / Computer disconnected), HTTPS
  certificate row (System / Set up ›), certificate help sub-screen, About card with Uninstall (opens Android's uninstall
  prompt), version footer.
- Foreground service notification "Watching N apps for Scrcpy Vwr" with Stop and Open.
- No INTERNET use beyond loopback and the relay; no analytics; no exported components except the VPN service (as
  Android requires) and the launcher activity. The start entry point checks the caller is shell (`adb`) or the
  control socket, so other apps can't start capture.
- Release build: R8 full mode, `isShrinkResources = true`, target APK under 1 MB.

### 5.6 Build, version, signing, bundling

- `versionName` = desktop `appVersion`; `versionCode` = major·1,000,000 + minor·1,000 + patch (1.29.0 → 1029000).
  Both come from the same `appVersion` in `composeApp/build.gradle.kts` (move it to a shared place, such as
  `gradle.properties`, so both modules read it).
- `composeApp` depends on the release APK task: the APK is copied into `composeApp/bundled/common/` (next to
  `scrcpy-server`) at build time, so `run`, tests and packages all have it.
- Signing: a dedicated release keystore, passed to CI as secrets (`COMPANION_KEYSTORE`, password, alias). The
  signature must never change, or `install -r` fails on users' phones. Local and fork builds without the secret sign with
  the debug key; the desktop handles a signature mismatch on update by offering "Reinstall" (uninstall, then install),
  which loses the certificate and permission, said in the confirm text.
- *Builder's call (settled in this doc):* a tagged release build **fails** if the companion signing secrets are
  missing; it never falls back to the debug key. The plan includes one hand step: generate the keystore with
  `keytool` (Claude may run it locally), keep a backup outside the repo, and the user adds the three GitHub secrets
  (or approves Claude running `gh secret set`). The keystore file is never committed.
- CI: the APK builds once on Linux (needs the Android SDK; `actions/setup-java` plus the Android SDK setup) and is
  handed to the macOS/Windows/Linux package jobs as an artifact, or each package job builds it; builder's choice
  weighed against CI time. Memory note: Gradle in parallel OOMs this machine, so local verification runs serially.
- Version check: the desktop reads `versionCode` with `adb shell dumpsys package <pkg>`; older → Update, newer (a
  downgrade of the desktop) → Reinstall.

### 5.7 Approach B later

Keep the phone transport behind an interface on both sides: on the phone, "how watched apps' connections reach the
relay"; on the desktop, the relay stream format (uid header + byte stream, with destination for non-proxy streams).
B would add a tun reader and a userspace TCP stack in the companion, feeding the same relay. The capture proxy already
handles raw TLS streams for encrypted entries. Nothing in this version should assume every stream starts with an HTTP
proxy request.

## 6. Privacy and safety

- Captured traffic, including tokens in headers, stays in memory on the computer until the user clears it or the
  mirror window closes. It survives a device disconnect on purpose: the mirror window stays open for Reconnect, and
  the capture is what the user wants to look at after a cable pull (decided in the final review, M17). HAR export
  writes only where the user saves it.
- The proxy never connects to the computer itself: origins resolving to loopback, any-local, link-local or one of the
  computer's own addresses are refused ("Blocked: points at this computer"). Relayed connections carry a per-run
  token sent in `Start` over the adb-only control socket, and both ends drop connections from apps not watched,
  including an unknown owner (uid -1: Android gives it only to apps outside the VPN). The desktop logs each refusal
  (the reason only) and the list's footer counts them ("N connections from other apps refused"). An old relay header
  version, or a companion whose Hello names another release, shows "Update the companion" with Reinstall.
- Telemetry gets only feature usage events (for example "network capture started", count ranges), never packages,
  hosts, URLs, headers or bodies. README Privacy section lists network captures under "never sent".
- The CA private key stays on the computer. Uninstall removes the companion and the root certificate mounts. The user
  CA on non-rooted phones must be removed by hand; the uninstall confirm says so.
- Copy as cURL includes auth headers as captured; the copy menu has no redaction in v1 (builder may add an option).

## 7. Docs

- README: Network under "Quick actions sheet", the companion app and its certificate steps, the `debug-overrides`
  snippet, the new tab order, privacy additions, Acknowledgements for any new libraries (for example BouncyCastle),
  project layout gains `companion/`, building from source mentions the Android SDK.
- `site/index.html`: a Network card and a Developers-panel line.
- About/licenses: new libraries flow through AboutLibraries as today.

## 8. Testing

- Unit: HTTP/1.1 parser (chunked, gzip, keep-alive), websocket frame parser (masking, fragmentation, close), cURL
  builder (quoting for bash and cmd), HAR writer, versionCode math, certificate generation and SNI leaf caching.
- Proxy integration on the JVM: a local HTTPS server with a test CA, a client through the proxy; pinned/untrusted client
  falls back to an encrypted entry and still completes.
- UI: narrow scene tests at 360/520/700/1000 dp, the tab added to `ui/NarrowWidthsTest.kt`, motion asserted per repo
  rules with `LocalReduceMotion` passed explicitly; window min size.
- Companion: unit tests for the control protocol; Compose screenshot of its states.
- Device tests (opt-in, `-PdeviceTests`, Samsung R5CX12GDWPZ): install, start, a debug test app's OkHttp request and a
  websocket appear in the right window; stop from the phone; pull the cable and the app regains network.

## 9. Risks and spike first

1. **Per-app attribution through the relay** (5.1 step 2). Verify on Android 10 and 14 that
   `getConnectionOwnerUid` returns the app's uid for a loopback connection to the companion's listener. Fallback: the
   desktop reads `/proc/net/tcp6` through `adb shell` (shell uid) and matches the app socket's local port, which the
   companion reports per connection. Android allows only one VPN and one VPN proxy, so per-app proxy ports are not an
   option. If neither works, stop and bring it back to the user: watching several apps at once would need approach B.
2. **Proxy reaching apps with no real routes in the VPN.** Verify an allowed app with a VPN that routes only a dummy
   subnet still sees the VPN's proxy (`ConnectivityManager.getDefaultProxy` in a test app). Fallback: route all and
   forward non-proxy packets, which is approach B.
3. **Android 14+ root certificate injection** across namespaces; verify on an emulator with root (adb root) and Magisk.
4. **Samsung specifics** (Knox VPN handling, detecting another active VPN) on the test device.

The plan's first task is a throwaway spike app covering risks 1 and 2 on the Samsung and an Android 14 emulator.

## 10. Left to the builder

- MITM library versus hand-written TLS on JSSE plus BouncyCastle for certificate generation (prefer few dependencies).
- Exact module and package names, the control protocol's wire format, ports.
- Whether CI builds the APK once and shares it or per job.
- Capture memory caps beyond the per-body cap (for example ring buffer of 5,000 exchanges per device).
- App picker ordering details.
