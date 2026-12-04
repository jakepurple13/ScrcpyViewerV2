# Remote access: link with a code (sub-PR 5) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Link a device that was never plugged into this computer. The device shows a 6-digit code, the computer types
it in a new **Remote** tab of the Wi-Fi pairing dialog, both screens show a 4-digit match code, and the owner taps
Allow on the device.

**Architecture:**
- The code handshake already exists in `remote-protocol` (`CodeLinking.kt`, sub-PR 1): `offerCode` on the device,
  `linkByCode` on the computer, code-derived keys from `PairingCode`, and the match code the user chose then. This
  plan wires it in on both ends.
- **Device:** a `CodeLinker` in `companion-core` runs codes one after another and asks the owner. The phone app gets a
  minimal Remote access section, and the watch app gets the same on its plain status screen. The user decided
  "minimal now": sub-PR 7 restyles both to the mockup.
- **Computer:**
  - A `RemoteCodeLink` service links over the bridge's own endpoint and stores the device.
  - A placeholder hardware serial is replaced once adb reports the real one.
  - The Remote tab drives it.
  - The device's `Hello` now says whether adbd listens on 5555, so a device linked by code can say
    "Remote debugging is off on this device".

**Tech Stack:** Kotlin, Compose Desktop, Android (Compose in `companion`, plain views in `companion-wear`), iroh
via `RemoteTransport`, kotlinx.serialization, coroutines.

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md` (sections 3, 5.4, 6, 8). Spike results:
`docs/superpowers/specs/2026-12-03-remote-access-spike-report.md`.

**Branch:** `remote/code-link` from `remote/simple-view` (stacked on #138). The PR goes into `feat/remote-access`
once #138 merges; until then its base is `remote/simple-view`.

## Global Constraints

- Code: 6 digits, valid 2 minutes, then replaced. One attempt per code. Allow prompt on the device (spec 3, 6).
- Codes are only for devices that were never plugged in. A plugged-in device keeps the cable setup with no code (spec 3).
- The handshake is sub-PR 1's proof plus match code, not SPAKE2. The user chose the 4-digit match code, shown on both
  screens, in sub-PR 1. Don't change `CodeLinking.kt`'s messages.
- Code entry is a new tab, **Remote**, in the existing Wi-Fi pairing dialog (`PairingTab`). A "Connect with a code"
  button opens the dialog on that tab (spec 3, mockup).
- The first `adb connect` raises Android's "Allow debugging?" prompt. Both the companion and the desktop tell the
  owner to expect it (spec 5.4 step 4).
- Without adb network mode, the companion says so and links anyway. The desktop shows "Remote debugging is off on this
  device" until it is on (spec 5.4).
- Desktop UI: works from 360 dp up. Size changes use `layoutSpring()` and read `LocalReduceMotion`. Add narrow
  tests at 360/520/700/1000 dp that pass `motion` explicitly. Every state change animates (CLAUDE.md).
- Tests: every `runBlocking` test declares `: Unit`. Run Gradle one build at a time with
  `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`.
- Never install, update or uninstall the companion through the MCP agent. Don't tap security prompts on the user's
  phone; ask the user.
- Release apps don't show any of this until `feat/remote-access` merges to `main`.

## Review Focus

1. **Owner never answers the Allow prompt:** the desktop gives up after `linkByCode`'s 2-minute `approvalTimeout`
   with "No answer from the device", and the companion's dialog closes and shows a new code. No stored computer.
   (Task 2 `unansweredAllowShowsNewCode`, Task 5 `noAnswerFailsWithReason`.)
2. **Same device linked again** (already linked over USB, now by code; or linked by code twice): one record, not
   two. The placeholder serial gives way to the real one, and an older record with that serial is merged into the
   new one. (Task 4 `learnedSerialMergesOlderRecord`.)
3. **Code typed with spaces or pasted as "123 456":** it's accepted. Letters are ignored, and a seventh digit doesn't
   start a second link. (Task 6 `pastedCodeWithSpaceLinks`.)
4. **Dialog closed mid-link:** the link is cancelled, nothing is stored on the desktop, and the device's code ends
   (`offerCode` closes after its one attempt). (Task 6 `closingCancelsTheLink`.)
5. **adbd not in network mode:** the link succeeds, the row says "Remote debugging is off on this device", and it
   isn't greyed as "not reachable". (Task 1 `adbOffShowsOnTheRow`.)

---

## File Structure

| File | Change |
|---|---|
| `remote-protocol/.../RemoteControl.kt` | `Hello.adbReady: Boolean = true` |
| `companion-core/.../remote/DeviceInfo.kt` | `adbListening()` probe; `deviceHello` fills `adbReady` |
| `companion-core/.../remote/CodeLinker.kt` (new) | code loop, owner prompt, store and turn on |
| `companion/.../ui/RemoteSection.kt` (new), `MainActivity.kt`, `ui/CaptureScreen.kt` | minimal phone UI |
| `companion-wear/.../wear/StatusActivity.kt`, `res/layout` | minimal watch UI |
| `composeApp/.../remote/RemoteBridge.kt` | `endpoint()`, `BridgeStatus.Up.adbReady` |
| `composeApp/.../remote/RemoteDirectory.kt`, `adb/Device.kt` | `RemoteInfo.adbReady`, row text |
| `composeApp/.../remote/RemoteCodeLink.kt` (new) | desktop linking and storing |
| `composeApp/.../remote/RemoteDeviceStore.kt` | `learnSerial(id, serial)` |
| `composeApp/.../ui/devices/WifiPairingViewModel.kt`, `WifiPairingDialog.kt`, `RemoteTab.kt` (new), `CodeBoxes.kt` (new), `DevicesScreen.kt` | Remote tab and the Connect with a code button |
| `di/AppModule.kt` | wiring |

---

### Task 1: The device tells whether adbd listens

**Files:**
- Modify:
  - `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteControl.kt` (`Hello`).
  - `companion-core/.../remote/DeviceInfo.kt`.
  - `composeApp/.../remote/RemoteBridge.kt`, `RemoteDirectory.kt`, `adb/Device.kt` (`RemoteInfo`).
  - The row's status text where `NOT_REACHABLE` is shown.
- Test: `RemoteControlTest`, `companion-core/src/test/.../DeviceInfoTest.kt` (new), `RemoteBridgeTest`,
  `RemoteDirectoryTest`, `ui/devices/RemoteRowTest`.

**Interfaces:**
- Produces:
  - `RemoteControl.Hello(..., serial: String? = null, adbReady: Boolean = true)`.
  - `fun adbListening(connect: () -> Socket = { Socket("127.0.0.1", 5555) }): Boolean`.
  - `BridgeStatus.Up(path, since, adbReady: Boolean = true)`.
  - `RemoteInfo.adbReady: Boolean` (true unless the link is up and the device said false).
  - `internal const val ADB_OFF = "Remote debugging is off on this device"`.

- [ ] **Step 1: Write the failing tests.**
  - `helloWithoutAdbReadyDecodesTrue`: an old `Hello` JSON line with no `adbReady` decodes with `adbReady == true`.
  - `adbListeningIsFalseWhenRefused`: a `connect` that throws `ConnectException` gives false. One that returns an
    open socket gives true, and that socket is closed afterwards.
  - `bridgeKeepsAdbReadyFromHello`: the fake device sends `Hello(adbReady = false)`, and the status becomes
    `Up(adbReady = false)`.
  - `adbOffShowsOnTheRow`: a record that is `Up(adbReady = false)` gives `RemoteInfo(reachable = true, adbReady = false)`.
    The row's status text is `"Remote debugging is off on this device"`, not "not reachable", and the row isn't greyed.
- [ ] **Step 2: Run.** `./gradlew :remote-protocol:test :companion-core:testDebugUnitTest :composeApp:jvmTest --tests '*Remote*'`
  plus the Gradle flags. Expected: FAIL (the new parameters don't exist yet).
- [ ] **Step 3: Implement.**
  - `deviceHello(context, edition)` sets `adbReady = adbListening()`. Run it off the main thread; the core already
    calls `hello()` in a coroutine.
  - The bridge copies the `Hello` it waits for into `Up`.
  - `RemoteDirectory` maps it into `RemoteInfo`.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): device says whether remote debugging is on`.

### Task 2: `CodeLinker` on the device

**Files:**
- Create: `companion-core/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/remote/CodeLinker.kt`.
- Test: `companion-core/src/test/kotlin/.../remote/CodeLinkerTest.kt`. Use `InMemoryTransport` from
  `remote-protocol` testFixtures, with `linkByCode` as the desktop.

**Interfaces:**
- Consumes: `offerCode`, `PairingCode`, `deriveKeys`, `LinkedComputers.add(id, name, LinkVia.Code)`,
  `RemotePrefs.enabled`, `adbListening()` (Task 1).
- Produces:

```kotlin
sealed interface CodeLinkState {
    data object Idle : CodeLinkState
    /** [note] explains why this is a new code (wrong code typed, owner said no, no answer); null for the first. */
    data class Showing(val code: PairingCode, val expiresAt: Long, val adbReady: Boolean, val note: String? = null) : CodeLinkState
    data class Asking(val computer: String, val matchCode: String) : CodeLinkState
    data class Linked(val computer: String) : CodeLinkState
    data class Unavailable(val message: String) : CodeLinkState
}

class CodeLinker(
    transport: RemoteTransport, relay: RelayConfig, deviceId: PeerId,
    linked: LinkedComputers, prefs: RemotePrefs, hello: () -> RemoteControl.Hello,
    onLinked: () -> Unit,                       // starts RemoteAccessService (Task 3)
    codes: () -> PairingCode = PairingCode::random,
    clock: () -> Long = System::currentTimeMillis,
    adbReady: () -> Boolean = ::adbListening,
    lifetime: Duration = 2.minutes,
) {
    val state: StateFlow<CodeLinkState>
    fun start(scope: CoroutineScope)            // no-op while running
    fun answer(allow: Boolean)                  // only while Asking
    fun stop()                                  // back to Idle; ends the current code
}
```

- [ ] **Step 1: Write the failing tests.** Fake clock, `lifetime = 1.seconds`.
  - `allowStoresComputerAndTurnsOn`: the desktop links with the shown code, and the state passes through `Asking`
    with the same match code the desktop saw. After `answer(true)`:
    - the state is `Linked("Studio")`;
    - `linked.all` holds the desktop with `LinkVia.Code`;
    - `prefs.enabled` is true;
    - `onLinked` was called once.
  - `wrongCodeShowsNewCode`: the desktop types another code. The state becomes `Showing` with a different code and
    the note `"That code was typed wrong on the computer. Here is a new one."`. Nothing is stored.
  - `denyShowsNewCode`: after `answer(false)`, the state is `Showing` with a new code and the note
    `"You denied Studio. Here is a new code."`. Nothing is stored.
  - `expiredCodeIsReplaced`: after `lifetime`, a new code is shown with no note.
  - `unansweredAllowShowsNewCode`: while `Asking`, the desktop gives up and closes. The state becomes `Showing` with
    the note `"Studio stopped waiting. Here is a new code."`.
  - `stopEndsTheCode`: after `stop()`, the state is `Idle`, and `linkByCode` with the old code returns
    `WrongCodeOrGone`.
  - `showingCarriesAdbReady`: with `adbReady = { false }`, `Showing.adbReady` is false.
- [ ] **Step 2: Run** `:companion-core:testDebugUnitTest --tests '*CodeLinkerTest'`. Expected: FAIL (`CodeLinker`
  isn't defined).
- [ ] **Step 3: Implement.**
  - One coroutine loops `offerCode` until `Linked` or `stop()`.
  - The `approve` callback sets `Asking` and awaits a `CompletableDeferred` that `answer` completes. If the link
    closes first, it answers false.
  - `Unavailable` is set by the caller (Task 3) when `AndroidIroh.available` is false, with
    `"Remote access isn't available on this device: it needs a 64-bit ARM or x86_64 CPU."`.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(companion): link a computer with a code`.

### Task 3: Minimal Link screens on the phone and the watch

**Files:**
- Create:
  - `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/ui/RemoteSection.kt`.
  - `companion-core/.../remote/CodeLinkText.kt`: shared copy, as pure functions.
- Modify:
  - `companion/.../MainActivity.kt` (holds the `CodeLinker`, starts the service).
  - `ui/CaptureScreen.kt` (places the section).
  - `companion-wear/.../wear/StatusActivity.kt` and its layout.
- Test: `companion-core/src/test/.../remote/CodeLinkTextTest.kt`.

**Interfaces:**
- Consumes: `CodeLinker`, `CodeLinkState` (Task 2).
- Produces:
  - `fun codeLinkLines(state: CodeLinkState, now: Long): CodeLinkLines`.
  - `data class CodeLinkLines(val title: String, val big: String?, val body: List<String>)`.

Copy (both apps):

| State | title | big | body |
|---|---|---|---|
| Idle | `Remote access` | – | `On` / `Off` (from `RemotePrefs`), then the button **Link a computer** |
| Showing | `Link a computer` | `123 456` | `Type this code in Scrcpy Vwr on your computer: Devices › Connect with a code. It changes in 1:42.`<br>`After you allow the computer, Android asks "Allow debugging?". Tap Allow there too.`<br>if not `adbReady`: `Remote debugging is off on this device. The computer can link now, but it can't connect until this device has been plugged into a computer and set up once.`<br>`note` first when set |
| Asking | dialog `Allow Studio to connect?` | – | `Check that Studio shows 4821.` Buttons **Allow** / **Deny** |
| Linked | `Linked to Studio` | – | `Studio can now reach this device from anywhere.` Button **Done** |

- [ ] **Step 1: Write the failing test** `CodeLinkTextTest`.
  - The countdown reads `It changes in 1:42.` at 102 s left, and `It changes in 0:05.` at 5 s.
  - The not-adbReady line appears only when `adbReady` is false.
  - The note comes first.
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.**
  - **Phone:** `RemoteSection` is a `Section("Remote access")` card in `CaptureHome`. It uses the app's existing
    `Card`, `PillButton` and an `AlertDialog` for Asking. It ticks once a second while Showing.
  - **Watch:** one more `Button` and `TextView`s, plus an `AlertDialog` for Asking.
  - **Lifetime:** both activities stop the linker in `onStop`. A code only lives while its screen shows.
  - **On link:** `onLinked` calls `startForegroundService(Intent(ACTION_START).setPackage(packageName))`. The
    service's `android:permission="DUMP"` doesn't block the app's own uid; check this in the hand test.
- [ ] **Step 4: Run** `:companion-core:testDebugUnitTest`, then `:companion:assembleDebug :companion-wear:assembleDebug`.
  Expected: PASS, and both build.
- [ ] **Step 5: Commit** `feat(companion): minimal Link a computer screens`.

### Task 4: Desktop links and stores a code-linked device

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteCodeLink.kt`.
- Modify:
  - `RemoteBridge.kt`: `suspend fun endpoint(): RemoteEndpoint`.
  - `RemoteDeviceStore.kt`: `learnSerial`.
  - `di/AppModule.kt`.
  - The app's device follower, wherever `RemoteConnector` is started.
- Test: `remote/RemoteCodeLinkTest.kt`, `RemoteDeviceStoreTest`.

**Interfaces:**
- Consumes: `linkByCode`, `LinkResult`, `RemoteDeviceStore.add(id, hello, hardwareSerial)`.
- Produces:

```kotlin
fun codeSerial(id: PeerId): String = "code:" + id.hex.take(16)   // placeholder until adb reports ro.serialno

sealed interface CodeLinkOutcome {
    data class Linked(val record: RemoteDeviceRecord) : CodeLinkOutcome
    data class Failed(val message: String) : CodeLinkOutcome
}

class RemoteCodeLink(transport: RemoteTransport, bridge: RemoteBridge, store: RemoteDeviceStore, computerName: () -> String) {
    suspend fun link(code: PairingCode, onMatchCode: (String) -> Unit): CodeLinkOutcome
}

// RemoteDeviceStore: replaces a placeholder (or stale) serial; a different record holding [serial] is removed and
// its port and options key move to [id]'s record.
fun learnSerial(id: PeerId, serial: String)
```

Messages:
- `WrongCodeOrGone`: `No device is showing that code. Check the digits, or get a new code on the device.`
- `Declined`: `The device didn't allow this computer.`
- `Failed(reason)`: `Couldn't link: <reason>`. `linkByCode`'s "no answer from the device" becomes
  `No answer from the device. Try again with a new code.`

- [ ] **Step 1: Write the failing tests.** Use `InMemoryTransport`, with the device side driven by `offerCode`.
  - `linkStoresWithPlaceholderSerial`: after Allow, the outcome is `Linked`, and the store has the device with
    `hardwareSerial == codeSerial(deviceId)`, `enabled = true` and a free port.
  - `wrongCodeSaysSo`: the outcome is `Failed` with the WrongCodeOrGone message. Nothing is stored.
  - `declinedSaysSo`.
  - `noAnswerFailsWithReason`: `approvalTimeout` is reached.
  - `matchCodeReachesCaller`: `onMatchCode` gets the same 4 digits the device's `approve` saw.
  - `learnedSerialReplacesPlaceholder`.
  - `learnedSerialMergesOlderRecord`: a USB-linked record with serial `3A28HW` plus a code-linked record. After
    `learnSerial(codeId, "3A28HW")` one record is left: the code-linked id, keeping the older record's port.
  - `remoteEntryInfoTeachesSerial`: a `127.0.0.1:<port>` device whose `info.serialNo` is `3A28HW` calls
    `learnSerial`. Do it in the same follower that feeds `RemoteDirectory`.
- [ ] **Step 2: Run** `--tests '*RemoteCodeLinkTest' --tests '*RemoteDeviceStoreTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - `link` derives keys off the main thread (the KDF is slow), then calls `linkByCode(transport, bridge.endpoint(),
    code, Hello(..., DeviceKind.Computer, Edition.Desktop, computerName()))`.
  - On `Linked` it calls `store.add`. The bridge then dials the device and the connector runs `adb connect`.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): link a device with a code on the desktop`.

### Task 5: The Remote tab and Connect with a code

**Files:**
- Create: `ui/devices/RemoteTab.kt`, `ui/devices/CodeBoxes.kt`.
- Modify:
  - `WifiPairingViewModel.kt`: `PairingTab.Remote`, plus remote state and actions.
  - `WifiPairingDialog.kt`: the tab row.
  - `DevicesScreen.kt`: the button, and selecting the device.
- Test: `ui/devices/RemoteTabTest.kt`, `WifiPairingViewModelTest`, `DevicesNarrowTest`, the pairing dialog narrow
  tests, and `ui/NarrowWidthsTest.kt`.

**Interfaces:**
- Consumes: `RemoteCodeLink.link` (Task 4), `RemoteInfo.adbReady` (Task 1), `DevicesViewModel.select(serial)`.
- Produces:

```kotlin
enum class PairingTab { Qr, Code, Ip, Remote }

sealed interface RemoteLinkUi {
    data class Entering(val digits: String = "") : RemoteLinkUi
    data object Looking : RemoteLinkUi
    data class Match(val code: String) : RemoteLinkUi
    /** Linked; waiting for adb to list the device ready ([adbOff] when the device said remote debugging is off). */
    data class Authorizing(val name: String, val adbOff: Boolean) : RemoteLinkUi
    data class Failed(val message: String) : RemoteLinkUi
}
// WifiPairingViewModel: remote: StateFlow<RemoteLinkUi>, typeCode(text), linkCode(), retryCode(),
// and a callback onRemoteReady(serial) the screen uses to select the device and close the dialog.
```

Copy:
- Intro: `On the device, open Scrcpy Vwr Companion and tap Link a computer. Type the 6-digit code it shows.`
- Looking: `Looking for the device…`
- Match: `Check that the device shows 4821, then tap Allow on it.`
- Authorizing: `Linked to Pixel 8. Tap Allow on its "Allow debugging?" prompt.`
- Authorizing with `adbOff`: `Linked to Pixel 8. Remote debugging is off on it: plug it into a computer once and set up remote access.`
- Failed: the message from Task 4, then the button **Try again**.
- Button under **Pair over Wi-Fi**: **Connect with a code** (`Icons.Filled.Public`). It opens the dialog on the
  Remote tab, growing from this button.

- [ ] **Step 1: Write the failing tests.**
  - `sixDigitsLinkOnce`: typing 6 digits starts one `link`, and a seventh keystroke is ignored.
  - `pastedCodeWithSpaceLinks`: `"123 456"` links with `123456`, and letters are dropped.
  - `matchCodeShows`: the Match copy contains `4821`.
  - `failedShowsTryAgain`: Try again returns to `Entering("")`.
  - `closingCancelsTheLink`: dismissing during `Looking` cancels the `link` coroutine, and nothing is stored.
  - `readyDeviceIsSelectedAndDialogCloses`: when a remote device with the linked record's peer is listed as
    `DeviceState.Device`, the screen selects it and closes the dialog.
  - `connectWithCodeOpensRemoteTab`.
  - `remoteTabAnimates`: Entering→Looking changes height strictly between, then settles; with `motion = false` it
    lands at once.
  - Narrow: `remoteTabFitsAt360/520/700/1000`. The six boxes and the button sit inside the window, and no text is
    under 40 px. Add the tab to `NarrowWidthsTest`.
- [ ] **Step 2: Run** `--tests '*RemoteTab*' --tests '*WifiPairing*' --tests '*NarrowWidthsTest' --tests '*DevicesNarrowTest'`.
  Expected: FAIL.
- [ ] **Step 3: Implement.**
  - `CodeBoxes`: six boxes over one hidden `BasicTextField`. It accepts digits only and keeps focus on open. The
    caret box is outlined in `primary`.
  - State switches use `AnimatedContent` with a fade plus `SizeTransform(layoutSpring)`, snapping under reduce motion.
  - The new button changes the Devices list's wide screenshot by one row. That change is expected; nothing else may
    change.
- [ ] **Step 4: Run** the tests, then the Devices screenshot comparison against Task 4's commit. Expected: PASS. The
  only diffs are list renders that gain the button.
- [ ] **Step 5: Commit** `feat(remote): Remote tab links a device with a code`.

### Task 6: Hand test and PR

- [ ] Run the app with `-PdevLabel="Code link"`. Install both companions from this branch's APKs: the user presses
  Install or Update.
  - **Galaxy, with no cable to this Mac:**
    - Run Companion › Link a computer, then Devices › Connect with a code and type the code. Both screens show the
      same 4 digits.
    - The user taps Allow, then "Allow debugging?". The device appears with the Remote chip and is selected.
    - Mirror it.
  - **Wrong code:** the phone shows a new code with the wrong-code note, and the desktop says no device shows it.
  - **Deny:** the desktop says the device didn't allow it.
  - **Device with adb not in network mode** (restart it first): the companion says remote debugging is off, the
    link works, and the row says "Remote debugging is off on this device".
  - **Wear emulator** (`wear_spike_api34`): the watch status screen shows the code and links.
  - Ask the user to hand test.
- [ ] Push `remote/code-link` and open the PR. Deferred: the restyled Link screens (sub-PR 7) and staying reachable
  after restart (sub-PR 6).
