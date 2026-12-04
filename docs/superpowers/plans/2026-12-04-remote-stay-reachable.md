# Stay Reachable After Restart Implementation Plan

> **Deferred (2026-12-04):** the user chose to do this after the other sub-PRs (7 and 8). Re-check the file paths
> and the branch line before executing.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A companion with "Stay reachable after restart" on turns legacy network adb (port 5555) back on by itself
after the device restarts, so linked computers can reach it again without a cable.

**Architecture:** On boot (and whenever Wi-Fi connects while adbd is not on 5555) the companion turns Wireless
debugging on (`adb_wifi_enabled=1`, needs `WRITE_SECURE_SETTINGS`), finds its own `_adb-tls-connect._tcp` port with
NSD, connects to it with Kadb using its own paired adb key, sends `tcpip:5555`, and checks that 5555 listens. The
key is paired once through a notification with a reply field, as Shizuku does. The retry and pairing logic is pure
Kotlin in `companion-core` behind two small interfaces, so JVM unit tests cover it; the Android glue (settings, NSD,
Kadb, notification, boot receiver) stays thin.

**Tech Stack:** Kotlin, Android (minSdk 29, restore needs API 30+), Kadb `com.flyfishxu:kadb-android:2.1.5`
(JitPack for `com.github.Flyfish233` only), kotlinx.coroutines, Compose (phone), Android views (watch).

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md` section 5.6, with the S3 findings in
`docs/superpowers/specs/2026-12-03-remote-access-spike-report.md` ("S3" and "What changes in the spec" item 1).
Spike code: commit `9ce0205a` on `spike/remote-access` (`Restore.kt`, `BootReceiver.kt`).

**Branch:** `remote/stay-reachable` into `feat/remote-access` (cut from `feat/remote-access` once #138 and #141 are
merged; until then from `remote/code-link`).

## Decisions already made

- adb client: Kadb, with JitPack limited to `com.github.Flyfish233` (user, 2026-12-04).
- The switch lives on the phone's and the watch's minimal screens; first use pairs through a notification reply
  field (user, 2026-12-04). Sub-PR 7 restyles both screens.
- My calls (flagged in the PR body):
  - Remote access itself (the iroh service) starts on boot whenever it was on, with or without the switch. A linked
    computer then sees the device and why adb is off, instead of "Not reachable".
  - After a successful restore the companion turns Wireless debugging back off, if it turned it on. Legacy mode stays
    (spec 5.6 step 1).
  - A device linked by code never got `WRITE_SECURE_SETTINGS` (5.3 step 1). Its switch is disabled with a line that
    says how to get it. The desktop does not grant it silently (anti-goal: nothing turned on without a button press).
  - `usb:` on Turn off (spec 5.5) waits for sub-PR 7, which adds Turn off on the device.

## Global Constraints

- Android 11+ only (API 30). On Android 10 the switch shows "Needs Android 11 or newer." and is disabled.
- Restore works only on a Wi-Fi network where the owner ticked "Always allow on this network" (spike S3). The
  walk-through and the On line say so.
- JitPack: `maven("https://jitpack.io") { content { includeGroup("com.github.Flyfish233") } }`, nothing else from it.
- Never trust `tcpip:`'s reply: adbd restarts before answering. Success = 5555 listens (`adbListening()`).
- Set `adb_wifi_enabled=1` again on every attempt: at boot the system turns it straight back off.
- Accept only an `_adb-tls-connect._tcp` service on one of this device's own addresses: other phones on the Wi-Fi
  advertise it too.
- Everything touching settings, NSD, sockets or Kadb runs off the main thread.
- Every `runBlocking` test declares `: Unit`.
- Gradle one run at a time, with `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`
  written inline (zsh doesn't split `$VAR`).
- companion-core tests run with `:companion-core:testDebugUnitTest` (plain `test` rejects `--tests`).
- Desktop UI: repo `CLAUDE.md` rules (narrow tests at 360/520/700/1000, pass `motion` explicitly, wide screenshots
  unchanged).
- Don't tap security prompts on the user's phone; device checks run on an emulator unless the user does the taps.
- Commits end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. Untrusted Wi-Fi or mobile data after boot: no TLS service ever appears. Expected: the run gives up after its
   attempts, says "waiting for a trusted Wi-Fi network", and tries again on the next Wi-Fi network. It must not loop
   forever. Test: Task 3 `givesUpWhenWirelessDebuggingNeverAppears`, Task 5 `nextWifiNetworkRetriesAfterGivingUp`.
2. The owner turns the switch off while a restore or a pairing is running. Expected: the run stops and no setting is
   written after that. Test: Task 4 `turningOffMidRestoreStopsIt`.
3. The pairing code is typed after the Settings pairing dialog closed (its port is gone), or typed wrong. Expected:
   a clear line and the reply field again, not a dead notification. Test: Task 4 `wrongCodeAsksAgain`.
4. The key was unpaired (the owner tapped "Forget" in Wireless debugging, or revoked authorizations). Expected: the
   status falls back to "needs pairing" and the switch walks through pairing again. Test: Task 3
   `unpairedKeyIsReported`, Task 4 `lostPairingAsksToPairAgain`.
5. Two triggers at once (boot and a Wi-Fi callback, or two Wi-Fi callbacks). Expected: one run at a time. Test:
   Task 5 `wifiDuringARunDoesNotStartASecond`.

---

### Task 1: Kadb, JitPack and manifest entries

**Files:**
- Modify: `settings.gradle.kts` (dependencyResolutionManagement repositories)
- Modify: `gradle/libs.versions.toml` (add `kadb = "2.1.5"`, `kadb-android = { module = "com.flyfishxu:kadb-android", version.ref = "kadb" }`)
- Modify: `companion-core/build.gradle.kts` (`implementation(libs.kadb.android)`)
- Modify: `companion/build.gradle.kts`, `companion-wear/build.gradle.kts` (packaging excludes)
- Modify: `companion-core/src/main/AndroidManifest.xml`
- Test: `companion/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/ManifestTest.kt`

**Interfaces:**
- Produces: Kadb on companion-core's classpath; permissions `RECEIVE_BOOT_COMPLETED` and `WRITE_SECURE_SETTINGS`
  (with `tools:ignore="ProtectedPermissions"`); receiver `com.programmersbox.scrcpyviewer.capture.remote.BootReceiver`
  (exported, `BOOT_COMPLETED` only; not `LOCKED_BOOT_COMPLETED`, files are not readable before unlock) and receiver
  `com.programmersbox.scrcpyviewer.capture.remote.PairCodeReceiver` (not exported). Task 5 and Task 6 write the
  classes; add empty stubs here so the manifest resolves.

- [ ] **Step 1: Write the failing test.** Extend `ManifestTest` the way it checks `REQUEST_DELETE_PACKAGES`:
  `restoreNeedsBootAndSecureSettings` asserts both permissions and that `BootReceiver` has the `BOOT_COMPLETED`
  action, and `pairCodeReceiverIsPrivate` asserts `PairCodeReceiver` has `android:exported="false"`.
- [ ] **Step 2: Run it, expect FAIL** (`./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :companion:testDebugUnitTest --tests '*ManifestTest*'`).
- [ ] **Step 3: Add the repository, dependency, excludes and manifest entries.** Packaging excludes, as the spike
  needed: `META-INF/LICENSE.md`, `META-INF/NOTICE.md`, `META-INF/versions/9/OSGI-INF/MANIFEST.MF`. Keep a comment on
  the JitPack line saying why it exists and that it is limited to one group.
- [ ] **Step 4: Run the test, expect PASS; then `:companion:assembleDebug :companion-wear:assembleDebug`, expect
  BUILD SUCCESSFUL** (catches duplicate-resource and dex problems from Kadb).
- [ ] **Step 5: Commit** `build(companion): add Kadb for restoring network adb`.

### Task 2: Prefs for the switch and the pairing

**Files:**
- Modify: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteStores.kt` (`RemotePrefs`)
- Test: `companion-core/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/remote/RemoteStoresTest.kt`

**Interfaces:**
- Produces: `RemotePrefs.stayReachable: Boolean` and `RemotePrefs.adbPaired: Boolean` (both default false, stored in
  the same `remote.json` as `enabled`). Setting one keeps the others.

- [ ] **Step 1: Write the failing tests:** `stayReachableKeepsEnabled` (set `enabled = true`, then
  `stayReachable = true`; a new `RemotePrefs(dir)` reads both true), `oldRemoteJsonReadsSwitchesOff` (file
  `{"enabled":true}` reads `enabled` true, `stayReachable` and `adbPaired` false).
- [ ] **Step 2: Run, expect FAIL** (`:companion-core:testDebugUnitTest --tests '*RemoteStoresTest*'`).
- [ ] **Step 3: Add both fields to the private `Prefs` class; each setter reads, copies and writes under the lock.**
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(companion): store the stay-reachable switch`.

### Task 3: AdbRestorer, the retry logic

**Files:**
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/restore/AdbRestorer.kt`
- Test: `companion-core/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/remote/restore/AdbRestorerTest.kt`

**Interfaces:**
- Produces:

```kotlin
/** The device's Wireless debugging, as the companion can drive it. */
interface WirelessDebugging {
    /** Whether the companion holds WRITE_SECURE_SETTINGS. */
    fun canWrite(): Boolean
    fun isOn(): Boolean
    fun setOn(on: Boolean)
    /** This device's own `_adb-tls-connect._tcp` port, or null within [timeout]. */
    suspend fun findConnectPort(timeout: Duration): Int?
    /** This device's own `_adb-tls-pairing._tcp` port (only while Settings shows Pair with code), or null. */
    suspend fun findPairingPort(timeout: Duration): Int?
}

/** The companion as an adb client of its own device, with its own key. */
interface SelfAdb {
    /** @throws AdbPairFailed on a wrong code or a closed pairing port. */
    suspend fun pair(port: Int, code: String)
    /** Sends `tcpip:5555` on the TLS port. @throws AdbNotPaired when adbd rejects the key; IOException otherwise. */
    suspend fun tcpip(connectPort: Int)
}
class AdbPairFailed(message: String) : Exception(message)
class AdbNotPaired : Exception("This device no longer trusts the companion's adb key")

sealed interface RestoreResult {
    data object AlreadyOn : RestoreResult
    data class Restored(val millis: Long) : RestoreResult
    data object NoPermission : RestoreResult
    data object NotPaired : RestoreResult
    /** No TLS service appeared: no Wi-Fi, or a network without "Always allow". */
    data object NoTrustedWifi : RestoreResult
    data class Failed(val message: String) : RestoreResult
}

class AdbRestorer(
    private val wireless: WirelessDebugging,
    private val adb: SelfAdb,
    private val listening: () -> Boolean = { adbListening() },
    private val attempts: Int = 20,
    private val findTimeout: Duration = 5.seconds,
    private val gap: Duration = 2.seconds,
    private val settle: Duration = 1.5.seconds,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun restore(): RestoreResult
    /** Pairs with the code Settings shows; false with a reason when it fails. */
    suspend fun pair(code: String): PairResult
}
sealed interface PairResult { data object Paired : PairResult; data class Failed(val message: String) : PairResult }
```

Order in `restore()`: listening → `AlreadyOn`; `!canWrite()` → `NoPermission`; remember `wasOn = isOn()`; up to
`attempts` times: `setOn(true)`, `findConnectPort(findTimeout)`, else `delay(gap)`; none → `NoTrustedWifi` (and
`setOn(wasOn)`). Then `tcpip(port)`; `AdbNotPaired` → `NotPaired`; any other exception or a normal return: `delay(settle)`
then `listening()` decides `Restored` or `Failed("Remote debugging didn't come back on")`. On `Restored`, `setOn(false)`
unless `wasOn`. `pair(code)`: `setOn(true)`, `findPairingPort(findTimeout)`; null →
`Failed("Open Wireless debugging › Pair device with pairing code, then type the code again.")`; `AdbPairFailed` →
`Failed("That code didn't work. Check it in Wireless debugging and type it again.")`. Code must be 6 digits, else the
same wrong-code message without calling `pair`.

- [ ] **Step 1: Write the failing tests** with a `FakeWireless` (records every `setOn`, ports scripted per call) and a
  `FakeAdb`, under `runTest` (virtual time):
  - `alreadyListeningDoesNothing`: `AlreadyOn`, no `setOn` calls.
  - `noPermissionStops`: `canWrite` false → `NoPermission`.
  - `setsTheSettingOnEveryAttempt`: port null twice then 40123 → `setOn(true)` recorded 3 times before `tcpip(40123)`.
  - `trustsTheListeningPortNotTheReply`: `tcpip` throws `IOException("closed")`, listening false then true → `Restored`.
  - `replyWithoutPortIsFailed`: `tcpip` returns, listening stays false → `Failed`.
  - `givesUpWhenWirelessDebuggingNeverAppears`: port always null, `attempts = 3` → `NoTrustedWifi`; last `setOn` is
    `false` (it was off before).
  - `unpairedKeyIsReported`: `tcpip` throws `AdbNotPaired` → `NotPaired`.
  - `restoredTurnsWirelessDebuggingBackOff` and `restoreLeavesWirelessDebuggingOnIfItWasOn`.
  - `pairWithoutPairingDialogSaysWhere`, `wrongPairingCodeSaysSo`, `pairingCodeMustBeSixDigits` (`"12a456"`: no
    `pair` call).
- [ ] **Step 2: Run, expect FAIL** (`--tests '*AdbRestorerTest*'`, "Unresolved reference: AdbRestorer").
- [ ] **Step 3: Implement `AdbRestorer`** as ordered above.
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(companion): retry logic for restoring network adb`.

### Task 4: StayReachable, the switch's state machine

**Files:**
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/restore/StayReachable.kt`
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/restore/StayReachableText.kt`
- Test: `.../restore/StayReachableTest.kt`, `.../restore/StayReachableTextTest.kt`

**Interfaces:**
- Consumes: Task 2 `RemotePrefs.stayReachable`, `adbPaired`; Task 3 `AdbRestorer`, `RestoreResult`, `PairResult`.
- Produces:

```kotlin
sealed interface StayStatus {
    data object Unsupported : StayStatus          // API < 30
    data object NeedsGrant : StayStatus           // no WRITE_SECURE_SETTINGS
    data object Off : StayStatus
    /** Walk-through: Settings › Wireless debugging › Pair with code is expected; [problem] from the last code. */
    data class Pairing(val problem: String? = null) : StayStatus
    data object Restoring : StayStatus
    data object On : StayStatus
    /** On, and the last restore found no trusted Wi-Fi. */
    data object WaitingForWifi : StayStatus
    data class Problem(val message: String) : StayStatus
}

class StayReachable(
    private val prefs: RemotePrefs,
    private val restorer: AdbRestorer,
    private val sdk: Int,
    private val canWrite: () -> Boolean,
    private val scope: CoroutineScope,
    /** Shows (true) or clears (false) the pairing notification with its reply field. */
    private val pairPrompt: (show: Boolean, problem: String?) -> Unit,
) {
    val status: StateFlow<StayStatus>
    fun setOn(on: Boolean)
    /** The code typed in the notification's reply field. */
    fun pairCode(code: String)
    /** Boot or a new Wi-Fi network: restore if on and adb isn't on 5555. One run at a time. */
    fun restoreNow()
}

/** Title, body lines and whether the switch can be pressed, for both screens. */
data class StayLines(val title: String, val body: List<String>, val switchEnabled: Boolean, val checked: Boolean)
fun stayLines(status: StayStatus): StayLines
```

Behavior: `setOn(true)` on Unsupported/NeedsGrant does nothing. Otherwise it stores `stayReachable = true`; if
`!adbPaired` → `Pairing()` and `pairPrompt(true, null)`; else `restoreNow()`. `pairCode` → `restorer.pair`; Paired →
`adbPaired = true`, `pairPrompt(false, null)`, `restoreNow()`; Failed → `Pairing(message)` and
`pairPrompt(true, message)`. Restore results: `AlreadyOn`/`Restored` → On; `NoTrustedWifi` → WaitingForWifi;
`NotPaired` → `adbPaired = false`, `Pairing()`, prompt shown; `NoPermission` → NeedsGrant; `Failed` → Problem.
`setOn(false)` cancels the running job, clears the prompt, stores false → Off.

Copy (exact):
- Title always "Stay reachable after restart".
- Unsupported: "Needs Android 11 or newer."
- NeedsGrant: "Needs a one-time step from Scrcpy Vwr: plug this device in and choose Set up remote access."
- Off: "After a restart, turns remote debugging back on by itself when this device joins a trusted Wi-Fi network."
- Pairing: "Open Developer options › Wireless debugging › Pair device with pairing code, then type the 6-digit code
  in the Scrcpy Vwr notification. This is needed once." plus problem line when set.
- On / WaitingForWifi line 1: "On. Works on Wi-Fi networks where you ticked \"Always allow on this network\" in
  Wireless debugging." WaitingForWifi adds "Waiting for a trusted Wi-Fi network."
- Restoring: "Turning remote debugging back on…"

- [ ] **Step 1: Write the failing tests** (fake `WirelessDebugging`/`SelfAdb` from Task 3's test, moved to a shared
  test file `RestoreFakes.kt`; `runTest` with `backgroundScope`):
  - `turningOnWithoutPairingStartsTheWalkthrough`: status `Pairing(null)`, prompt shown, prefs `stayReachable` true.
  - `codeFromTheNotificationPairsThenRestores`: then `pairCode("123456")` → prefs `adbPaired` true, prompt cleared,
    status `On`.
  - `wrongCodeAsksAgain`: pair fails → `Pairing("That code didn't work…")`, prompt shown with that problem.
  - `lostPairingAsksToPairAgain`: paired, `tcpip` throws `AdbNotPaired` → `adbPaired` false, `Pairing(null)`.
  - `turningOffMidRestoreStopsIt`: ports never found, `setOn(false)` after the first attempt → no `setOn` call to
    the fake after that point, status `Off`.
  - `untrustedWifiWaits`: → `WaitingForWifi`.
  - `oldAndroidCantTurnOn` (`sdk = 29` → `Unsupported`, `setOn(true)` changes nothing) and `noGrantCantTurnOn`.
  - `StayReachableTextTest.everyStatusHasItsLine`: one assertion per status for the exact copy above and
    `switchEnabled` false only for Unsupported and NeedsGrant.
- [ ] **Step 2: Run, expect FAIL** (`--tests '*StayReachable*'`).
- [ ] **Step 3: Implement `StayReachable` and `stayLines`.** The starting status comes from sdk, `canWrite()`,
  `prefs.stayReachable` (On when stored on; Pairing when on but not paired).
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(companion): stay-reachable switch states and copy`.

### Task 5: Android glue: Kadb, NSD, the boot receiver and Wi-Fi retries

**Files:**
- Create: `.../remote/restore/AndroidWirelessDebugging.kt` (`Settings.Global` `adb_wifi_enabled`, `NsdManager`;
  port the spike's `discoverTlsPort`, generalized to a service type)
- Create: `.../remote/restore/KadbSelfAdb.kt` (key at `filesDir/remote/adbkey.pem` via `KadbCert.configure`;
  `Kadb.pair("127.0.0.1", port, code, "Scrcpy Vwr Companion")`; `Kadb.create("127.0.0.1", port, connectTimeout = 5_000, socketTimeout = 10_000)`
  then `open("tcpip:5555")`; map Kadb's auth failure to `AdbNotPaired`, its pairing failure to `AdbPairFailed`)
- Create: `.../remote/restore/RestoreRuns.kt` (one-run-at-a-time gate, pure)
- Create: `.../remote/BootReceiver.kt`
- Create: `.../remote/restore/StayReachableHost.kt` (process-wide `StayReachable`, like `CodeLinkHost.kt`)
- Modify: `.../remote/RemoteAccessService.kt` (boot action; Wi-Fi callback while on)
- Test: `.../restore/RestoreRunsTest.kt`, `.../remote/RemoteServiceLogicTest.kt`

**Interfaces:**
- Consumes: Task 4 `StayReachable.restoreNow()`.
- Produces: `const val ACTION_BOOT = "com.programmersbox.scrcpyviewer.capture.remote.BOOT"`;
  `restartDecision(ACTION_BOOT, enabled)` returns `enabled`; `fun stayReachable(context: Context): StayReachable`
  (process-wide, built off the main thread on first use); `class RestoreRuns(scope: CoroutineScope)` with
  `fun request(run: suspend () -> Unit): Boolean` (false while one runs) and `fun cancel()`.

`BootReceiver`: `goAsync()`, read `RemotePrefs` on IO; if `enabled`, `startForegroundService(ACTION_BOOT)`. The
service on `ACTION_BOOT` brings remote access up as for a null action, then calls `stayReachable(this).restoreNow()`
when `prefs.stayReachable`. While remote access runs with the switch on, a `ConnectivityManager` callback on
`TRANSPORT_WIFI` calls `restoreNow()` on `onAvailable` when `!adbListening()` (on IO). `StayReachable.restoreNow()`
goes through `RestoreRuns`.

- [ ] **Step 1: Write the failing tests:** `RestoreRunsTest.wifiDuringARunDoesNotStartASecond` (second `request`
  returns false while the first suspends), `nextWifiNetworkRetriesAfterGivingUp` (a request after the first run
  finished returns true and runs), `cancelStopsTheRun`; `RemoteServiceLogicTest.bootStartsOnlyWhenRemoteAccessWasOn`
  (`restartDecision(ACTION_BOOT, true)` true, `(ACTION_BOOT, false)` false).
- [ ] **Step 2: Run, expect FAIL** (`--tests '*RestoreRunsTest*' --tests '*RemoteServiceLogicTest*'`).
- [ ] **Step 3: Implement `RestoreRuns`, the decision change, then the Android classes.** Wire `StayReachable` to use
  `RestoreRuns` (Task 4's tests must stay green). Filter NSD results to this device's own addresses with a pure
  `fun ownPort(host: InetAddress, port: Int, mine: Set<InetAddress>): Int?` and one test `othersOnTheWifiAreIgnored`.
- [ ] **Step 4: Run all companion-core tests, expect PASS** (`:companion-core:testDebugUnitTest`).
- [ ] **Step 5: Commit** `feat(companion): restore network adb on boot and on Wi-Fi`.

### Task 6: The pairing notification

**Files:**
- Create: `.../remote/restore/PairNotification.kt` (channel "Remote access setup"; `RemoteInput` key
  `pair_code`, label "Pairing code"; `PendingIntent.FLAG_MUTABLE` to `PairCodeReceiver`)
- Create: `.../remote/PairCodeReceiver.kt` (reads `RemoteInput.getResultsFromIntent`, calls
  `stayReachable(context).pairCode(code)` via `goAsync()`)
- Modify: `StayReachableHost.kt` (`pairPrompt` posts or cancels the notification)
- Test: `.../restore/PairNotificationTest.kt`

**Interfaces:**
- Consumes: Task 4 `pairPrompt(show, problem)`, `pairCode(code)`.
- Produces: `fun pairNotificationText(problem: String?): Pair<String, String>` (title, text), pure.

Title "Pair Scrcpy Vwr Companion". Text: problem when set, else "In Wireless debugging, tap Pair device with pairing
code, then type the code here." The notification is ongoing until paired or the switch goes off. On Wear, the same
notification gives the reply keyboard.

- [ ] **Step 1: Write the failing test** `firstPromptSaysWhereToFindTheCode` and `problemReplacesTheHint`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement the text function, the notification and the receiver.**
- [ ] **Step 4: Run, expect PASS; `:companion:assembleDebug`, expect BUILD SUCCESSFUL.**
- [ ] **Step 5: Commit** `feat(companion): pair the companion's adb key from a notification`.

### Task 7: The switch on the phone and the watch

**Files:**
- Modify: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/ui/RemoteSection.kt` (a row under the
  code card: title, `Switch`, body lines from `stayLines`)
- Modify: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/MainActivity.kt` (collect
  `stayReachable(this).status`; ask for `POST_NOTIFICATIONS` before `setOn(true)` if not granted, as capture does)
- Modify: `companion-wear/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/wear/StatusActivity.kt` (a
  `Switch` view and a text view below the Link button; same lines)

**Interfaces:**
- Consumes: Task 4 `StayStatus`, `stayLines`, `StayReachable.setOn`; Task 5 `stayReachable(context)`.

Motion: on the phone, the body lines crossfade (`AnimatedContent`, 200/120 ms fades as the section above) and the
card's height animates (`animateContentSize`). On the watch, `TransitionManager.beginDelayedTransition` on the
column before changing the text. The switch keeps `checked` from `StayLines`, never local state, so a failed turn-on
springs back.

- [ ] **Step 1: The copy is already tested (Task 4). Build both apps:** `:companion:assembleDebug
  :companion-wear:assembleDebug`, expect BUILD SUCCESSFUL.
- [ ] **Step 2: Run on an emulator (API 34 phone; the Wear emulator if it boots), take a screenshot of each state you
  can reach: Off, Pairing, On.** Check the watch text fits the round screen (scroll if it doesn't).
- [ ] **Step 3: Commit** `feat(companion): stay-reachable switch on phone and watch`.

### Task 8: Tell the computer why adb is off after a restart

**Files:**
- Modify: `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteControl.kt` (`Hello`)
- Modify: `companion-core/.../remote/DeviceInfo.kt` (`deviceHello`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteBridge.kt`,
  `RemoteDirectory.kt`, `adb/Device.kt` (`RemoteInfo`), `ui/devices/DeviceMotion.kt` (`remoteChip`)
- Test: `remote-protocol/.../RemoteControlTest.kt`, `composeApp/.../ui/devices/RemoteRowTest.kt`

**Interfaces:**
- Produces: `Hello.restarted: Boolean = false` ("adbd isn't on 5555 because the device restarted since it was set
  up"); `BridgeStatus.Up.restarted`, `RemoteInfo.restarted` (default false); `internal const val ADB_OFF_RESTARTED =
  "Restarted: needs Wi-Fi or a cable"`.

The companion sets `restarted = !adbListening() && remote access came up from ACTION_BOOT` (the service keeps a
`bootedAt` flag until 5555 listens). The chip: `reachable && !adbReady && !adbListed && restarted` →
`ADB_OFF_RESTARTED` (tone Pending), before the existing `ADB_OFF` branch.

- [ ] **Step 1: Write the failing tests:** `RemoteControlTest.helloWithoutRestartedReadsFalse` (old JSON) and
  `restartedRoundTrips`; `RemoteRowTest.restartedDeviceSaysWhyAdbIsOff` (chip text `ADB_OFF_RESTARTED`) and
  `restartedClearsOnceAdbListsTheDevice` (adbListed → "Remote"); a narrow check of that row at 360 dp (no text under
  40 px), `motion` passed explicitly.
- [ ] **Step 2: Run, expect FAIL** (`:remote-protocol:test --tests '*RemoteControlTest*'`, then
  `:composeApp:jvmTest --tests '*RemoteRowTest*'`).
- [ ] **Step 3: Implement the field, carry it through, add the chip branch.**
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(remote): say when a restarted device waits for Wi-Fi`.

### Task 9: Spec note, device check, full suites

**Files:**
- Modify: `docs/superpowers/specs/2026-12-03-remote-access-design.md` section 5.6 (trusted-Wi-Fi limit, boot start,
  Wireless debugging turned back off, NeedsGrant for code-linked devices)
- Modify: `README.md` remote access paragraph, if present (one line on the switch and its Wi-Fi limit)

- [ ] **Step 1: Write the spec and README lines.**
- [ ] **Step 2: Device check on the API 34 emulator** (taps on the emulator are fine; on the user's phone, ask):
  set up remote access over USB from the desktop; turn the switch on; pair through the notification; restart
  (`adb reboot`); expect `127.0.0.1:5555` listening within about 15 s of boot (`adb -s <remote serial> shell echo ok`
  through the desktop's remote serial), the notification gone, the switch On. Then repeat with Wi-Fi off on the
  emulator: expect the desktop chip "Restarted: needs Wi-Fi or a cable", and recovery once Wi-Fi comes back.
- [ ] **Step 3: Full suites, one at a time:** `:remote-protocol:test`, `:companion-core:testDebugUnitTest`,
  `:companion:testDebugUnitTest`, `:composeApp:jvmTest`. Expect 0 failures (InAppTraceTest is a known flake: rerun it).
- [ ] **Step 4: Devices screenshots** (`-Pscreenshots`): wide renders unchanged.
- [ ] **Step 5: Commit** `docs(remote): stay reachable after restart` and open the PR into `feat/remote-access`.
