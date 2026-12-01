# Bug Report Additions PR 3 (CPU, Graphics, Power & Doze, Radios, Device setup) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add five Device sections that each answer one question from the report: CPU (busy or stalled?), Graphics (which apps dropped frames?), Power & Doze (charging, dozing, held awake?), Radios (how good was the connection?), Device setup (how is the phone set up and managed?).

**Architecture:** Same pattern as earlier sections: a parser per section in `bugreport/sections/` that reads its `dumpsys` blocks (via `dumpsysAll` where Android 11+ splits priorities) and `------ … ------` sections, run on first open through `ReportViewModel.parse`; a screen per section in `ui/bugreport/sections/` built from the existing parts (`Bars.kt` bar rows, `SectionParts.kt` facts/cards). Search counts come from each section's parsed data, like Timeline/Running.

**Tech Stack:** Kotlin, Compose Desktop (Material 3), kotlin.test scene tests.

**Spec:** `docs/superpowers/specs/2026-12-01-bugreport-additions-design.md` (sections CPU, Graphics, Power & Doze, Radios, Device setup, Sidebar, Adaptive and motion). Mockup: https://claude.ai/artifact/Q3L6dzELYzhHGMRuwt2dzE (pages CPU, Graphics, Power & Doze, Radios, Device setup).

## Global Constraints

- Branch `pr/additions-3-device` from `feat/bugreport-additions` after PR #113 merges; PR targets `feat/bugreport-additions`.
- `ReportSection` group order (test-enforced). Device group becomes: Running, **Cpu("CPU")**, Memory, **Graphics("Graphics")**, Battery, **Power("Power & Doze")**, KeptAwake, Heat, Network, **Radios("Radios")**, Storage, **Setup("Device setup")**, Apps.
- Repo `CLAUDE.md`: narrow scene tests at 360, 520, 700, 1000 dp, each new screen added to `ui/NarrowWidthsTest.kt`; `layoutSpring()`; `LocalReduceMotion` explicit in tests; window-sized content follows drags in the same frame.
- Private details hidden by default in parsed sections (spec anti-goal): MAC, BSSID, IP address, IMEI/serial, phone number, account names. Radios has a per-window "Show addresses" toggle (not persisted); account names are never shown, only account types. Raw text (All services) stays as written.
- Use main's report color helpers (`warnColor`, `goodColor`, `isDarkScheme` in `ui/theme/Color.kt`); bars from `ui/bugreport/sections/Bars.kt`.
- A section whose sources are all missing shows the existing "Not in this report" state; partial data shows what exists.
- Sample reports for probes: `~/Downloads/Scrcpy Vwr/Bug reports/bugreport-X6P_S-SP1A.210812.016-2026-12-01-04-06-31.zip` (NUU, Android 12) and `~/Downloads/Scrcpy Vwr/Bug reports/dumpstate-2026-11-30-17-28-24.zip` (Galaxy A15, Android 16). Never commit them or text cut from them beyond the short lines quoted in this plan.
- Gradle: `ANDROID_HOME=$HOME/Library/Android/sdk`; probes without `-D` flags. One subagent at a time. Commit trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. Sentinel values (`2147483647`, `-2147483648`, `0` max charging current on Samsung) never show as numbers; they read "Not reported".
2. A service dumped at two priorities (gfxinfo, power, cpuinfo) is read from the block that has the data (use `dumpsysAll`), not just the largest.
3. Account lines: only the account list counts; `Account Session {… Account {name=…}}` history lines must not add accounts or leak names.
4. Kernel wake sources missing (A15 has none): Power & Doze still shows charger, Doze, wake locks and jobs; the wake-source card is simply absent.
5. "Show addresses" off by default in every new window, and the hidden values never appear in search counts or semantics text.

---

### Task 1: CPU

**Files:** Create `bugreport/sections/Cpu.kt`, `ui/bugreport/sections/CpuScreen.kt`; modify `BugReportWindows.kt` (entry), `ReportSidebar.kt` (icon `Icons.Outlined.Memory` is taken by Memory — use `Icons.Outlined.DeveloperBoard` or nearest), `ReportViewModel.kt`, `ReportSearch.kt`, `ReportWindow.kt`; tests `bugreport/sections/CpuTest.kt`, `ui/bugreport/CpuSceneTest.kt`, `ui/NarrowWidthsTest.kt`.

**Interfaces:**
```kotlin
data class CpuProcess(val name: String, val pid: Int, val percent: Double, val user: Double, val kernel: Double)
data class Pressure(val avg10: Double, val avg60: Double, val avg300: Double)
data class CpuData(val load: Triple<Double, Double, Double>?, val cores: Int?, val window: String?, val top: List<CpuProcess>, val cpu: Pressure?, val memory: Pressure?, val io: Pressure?)
fun readCpu(file: BugReportFile, props: Map<String, String>): CpuData?
```
Sources: `CPU INFO` section or `dumpsys cpuinfo` (`Load: 24.45 / 24.7 / 25.2`, `CPU usage from … (2026-11-30 17:25:44.989 to 2026-11-30 17:27:26.397):`, rows `  5.3% 1886/system_server: 2.7% user + 2.5% kernel / faults: …`); PSI sections `------ PSI cpu|memory|io` (`some avg10=1.86 avg60=0.68 avg300=0.66 total=…`; use `some`); cores from `nproc`/`ro.boot.…`/`maxcpus=` on the kernel command line in the header, else count `processor\t:` lines in `FS/proc/cpuinfo` if present, else null. Top: the 10 highest rows.
Screen (mockup CPU page): sub "Load average L1 / L5 / L15 (1, 5, 15 min) on N cores.", card "Busiest processes" (bars, name mono, `%`), card "Time stalled waiting (last 10 s)" (CPU/Memory/Disk I/O bars from avg10; ≥ 5 % in warn color).
- [ ] Tests (parser): NUU `Load: 11.32 / 12.14 / 12.82` and row `  4.8% 9273/com.gabb.child: 3.3% user + 1.5% kernel / faults: 7899 minor` → load, top[0]; A15 lines above; PSI parse; a row with `/ faults` missing still parses; no CPU INFO and no PSI → null.
- [ ] Tests (scene): facts + both cards at 360/520/700/1000, no squeeze; PSI ≥ 5 % uses warn color; missing PSI hides that card.
- [ ] Implement, run focused + package tests, commit `feat(bugreport): CPU section`.

### Task 2: Graphics

**Files:** `bugreport/sections/Graphics.kt`, `ui/bugreport/sections/GraphicsScreen.kt`, wiring as Task 1; tests `GraphicsTest.kt`, `GraphicsSceneTest.kt`, NarrowWidthsTest.

**Interfaces:**
```kotlin
data class AppJank(val pkg: String, val pid: Int, val frames: Long, val janky: Long, val percent: Double)
data class DisplayInfo(val name: String, val width: Int, val height: Int, val refreshRates: List<Double>)
data class GraphicsData(val apps: List<AppJank>, val displays: List<DisplayInfo>)
fun readGraphics(file: BugReportFile): GraphicsData?
```
Sources: `dumpsys gfxinfo` (all priority blocks via `dumpsysAll`): per `** Graphics info for pid 3331 [com.sec.android.app.launcher] **`, the first `Total frames rendered: N` and `Janky frames: J (P%)` after it (a block may repeat the stats per window — take the first pair per pid). `dumpsys display`: `DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", 720 x 1560, modeId 1, defaultModeId 1, supportedModes [{id=1, width=720, height=1560, fps=60.0, …}]…` → name, size, distinct fps list.
Screen: card "Janky frames" bars sorted by percent (label `J · P%`; ≥ 25 % error color, ≥ 10 % warn); apps with < 30 frames rendered go under a "Few frames" note line instead of bars; facts "Display", "Refresh rate" ("60 Hz only" or "60, 90, 120 Hz").
- [ ] Tests: NUU `com.gabb.services` 78 of 216 → 36.11 %; A15 launcher 15 of 122 → 12.30 %; repeated stats per pid take the first; display line parse; scene at 4 widths; color thresholds; few-frames apps listed in the note.
- [ ] Implement, test, commit `feat(bugreport): Graphics section`.

### Task 3: Power & Doze

**Files:** `bugreport/sections/Power.kt`, `ui/bugreport/sections/PowerScreen.kt`, wiring; tests `PowerTest.kt`, `PowerSceneTest.kt`, NarrowWidthsTest.

**Interfaces:**
```kotlin
enum class Charger { None, Ac, Usb, Wireless, Dock }
data class WakeSource(val name: String, val wakeups: Long, val activeMillis: Long?)
data class PowerData(val charger: Charger?, val maxCurrentMa: Int?, val maxVoltageMv: Int?, val voltageMv: Int?, val health: String?, val technology: String?, val tempC: Double?, val level: Int?, val awake: String?, val deepIdle: String?, val lightIdle: String?, val wakeLocksHeld: Int?, val jobs: Int?, val wakeSources: List<WakeSource>)
fun readPower(file: BugReportFile): PowerData?
```
Sources: `dumpsys battery` (`AC/USB/Wireless/Dock powered: true|false`, `Max charging current: 500000` µA → 500 mA, `0` → null; `Max charging voltage` µV → mV, `0` → null; `voltage: 4413` mV; `health: 2` → map 1 Unknown, 2 Good, 3 Overheat, 4 Dead, 5 Over voltage, 6 Failure, 7 Cold; `temperature: 327` → 32.7 °C; `technology`; `level`). `dumpsys power` (`mWakefulness=Awake`, `Wake Locks: size=0`). `dumpsys deviceidle` (`mState=ACTIVE mLightState=ACTIVE`). `dumpsys jobscheduler` (count `JOB #` lines at the registered-jobs level; on A15 they are indented two spaces). `KERNEL WAKE SOURCES` table (header row names columns; use `name` and `wakeup_count`, `total_time` if present; top 8 by wakeups).
Screen: facts (Charger "USB · 500 mA max · 5 V", Battery voltage "4.413 V", Health, Temperature, Screen/awake, Doze "Not dozing (deep and light active)" / "Deep idle" etc., Wake locks held now, Scheduled jobs); card "What woke the CPU most" (bars) only when wake sources exist.
- [ ] Tests: NUU battery block (in plan text of the spec mockup: USB, 500000, 5000000, 4413, health 2, 327, Li-ion, 74) → facts; A15 `Max charging current: 0` → null and the fact reads "USB"; Doze states; job count with both indent styles; wake-source table parse; missing table → empty list; scene at 4 widths; no wake card when empty.
- [ ] Implement, test, commit `feat(bugreport): Power & Doze section`.

### Task 4: Radios

**Files:** `bugreport/sections/Radios.kt`, `ui/bugreport/sections/RadiosScreen.kt`, wiring; tests `RadiosTest.kt`, `RadiosSceneTest.kt`, NarrowWidthsTest.

**Interfaces:**
```kotlin
data class WifiInfo(val ssid: String?, val bssid: String?, val mac: String?, val ip: String?, val rssi: Int?, val standard: String?, val linkMbps: Int?, val txMbps: Int?, val rxMbps: Int?, val state: String?)
data class CellInfo(val carrier: String?, val voiceState: String?, val dataState: String?, val type: String?, val rsrp: Int?, val rssi: Int?, val level: Int?)
data class BluetoothInfo(val on: Boolean?, val name: String?, val bonded: List<String>)
data class RadiosData(val wifi: WifiInfo?, val cell: CellInfo?, val bluetooth: BluetoothInfo?)
fun readRadios(file: BugReportFile, header: ReportHeader): RadiosData?
fun signalLabel(rssi: Int): String   // ≥ −55 "excellent", ≥ −67 "good", ≥ −80 "fair", else "poor"
```
Sources: `dumpsys wifi` `mWifiInfo SSID: "NETGEAR70", BSSID: …, MAC: …, IP: /192.168.86.134, Security type: 2, Supplicant state: COMPLETED, Wi-Fi standard: 11ac, RSSI: -50, Link speed: 390Mbps, Tx Link speed: …, Rx Link speed: …` (Android 12 writes `Wi-Fi standard: 5`; map 4/5/6/7 and 11n/11ac/11ax/11be to "Wi-Fi 4/5/6/7"). Telephony (`telephony.registry` / `phone`): `mServiceState`/service state `{mVoiceRegState=1(OUT_OF_SERVICE), mDataRegState=…, mOperatorAlphaLong=…}` and the first `CellSignalStrengthLte: rssi=-93 rsrp=-109 … level=1` (also Nr/Gsm/Wcdma forms; `2147483647` = not reported); carrier falls back to the header's `Network:` line (empty `,` → null). `dumpsys bluetooth_manager` (`enabled: true`, `name: Galaxy A15 5G`, bonded device lines — names only, no addresses).
Screen: three cards (Wi-Fi with Connected/Not connected pill, Cellular, Bluetooth On/Off pill). Signal "−50 dBm · excellent". BSSID, MAC and IP show "Hidden" until the window's "Show addresses" switch (in the section header) is on; the switch is off for each new window, lives in the section's remembered state, and is not saved. Cards wrap to one column under 700 dp.
- [ ] Tests: NUU (`RSSI: -47`, standard `5` → Wi-Fi 5, 390 Mbps) and A15 (`11ac`, `-50`, IP) wifi lines; A15 LTE line → rsrp −109, level 1; OUT_OF_SERVICE text; sentinel → null; BT on/off; `signalLabel` thresholds; scene: addresses hidden by default (no MAC/IP text anywhere in semantics), visible after toggle, hidden again in a new scene; 4 widths.
- [ ] Implement, test, commit `feat(bugreport): Radios section`.

### Task 5: Device setup

**Files:** `bugreport/sections/Setup.kt`, `ui/bugreport/sections/SetupScreen.kt`, wiring; tests `SetupTest.kt`, `SetupSceneTest.kt`, NarrowWidthsTest.

**Interfaces:**
```kotlin
data class UserEntry(val id: Int, val name: String?, val flags: String?, val running: Boolean?)
data class SetupData(val users: List<UserEntry>, val accountTypes: Map<String, Int>, val deviceOwner: String?, val profileOwners: List<String>, val admins: List<String>, val launchers: List<String>, val keyboards: List<String>, val changedSettings: List<Pair<String, Int>>)
fun readSetup(file: BugReportFile): SetupData?
```
Sources: `dumpsys user` (Android 12 `UserInfo{0:null:c13} serialNo=0 isPrimary=true`; Android 13+ `UserInfo{0:Owner:…}` lines or `User #0` blocks — handle both, name shown only as "Owner"/"Guest"/"Work profile" when it's a known role, else "User N"); `dumpsys account` (only lines inside the `Accounts: N` list: `    Account {name=…, type=com.google.work}` → count per type; ignore `Account Session {…}` and history lines); `dumpsys device_policy` (`Device Owner:` followed by `admin=ComponentInfo{pkg/cls}` → package; `Profile Owner`; `Enabled Device Admins` list; `launcher packages`, `input method packages` lists from `PersonalAppsSuspensionHelper` when present); `dumpsys settings` change history `settings/global/<key>: pid=…` → count per key.
Screen: facts (Users "1 · owner", Accounts "1 · com.google.work", Device owner package with a "Managed" pill (A15: `com.sds.emm.cloud.knox.samsung`) or "None", Allowed launchers, Keyboards count + list on expand); card "Changed settings" (bars by change count, key mono).
- [ ] Tests: NUU (no owner, 1 account `com.gabb.account.type`, 6 keyboards, launchers `com.gabb.launcherphone`, `com.android.settings`); A15 device owner Knox; account session lines don't count or leak; user parse both styles; scene 4 widths; no account name text anywhere in semantics.
- [ ] Implement, test, commit `feat(bugreport): Device setup section`.

### Task 6: Full check, hand check, PR

- [ ] `--tests 'com.programmersbox.scrcpyviewer.bugreport.*' --tests 'com.programmersbox.scrcpyviewer.ui.bugreport.*' --tests '*NarrowWidthsTest*'` pass; extend RealReportProbeTest so each new reader returns non-null on both samples and Radios/Setup facts never contain a MAC-shaped or e-mail-shaped string unless revealed; probe both reports (check skipped="0").
- [ ] Hand check list for the user: NUU and A15 through all five sections, "Show addresses" toggle, narrow window.
- [ ] After OK: PR into `feat/bugreport-additions`, merge on green CI.
