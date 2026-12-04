# Merged USB + Wi-Fi devices Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Show a phone connected by USB and Wi-Fi as one Devices row with B1 link badges, a USB-first split Mirror
button, a both-links right-click menu, and the IP in the details pane.

**Architecture:** A pure `LinkedDevice` grouping (USB entry + Wi-Fi entry sharing `optionsKey()`) sits between adb's
`List<Device>` and the Devices UI. `DeviceSelection` resolves any selected serial to its phone's primary (USB-first)
serial and follows the phone when a link leaves. Rows, menus, the split button and the details facts read
`LinkedDevice`; mirroring still goes through `openDevice(serial)` / `MirrorRequests` by serial.

**Tech Stack:** Kotlin, Compose Multiplatform Desktop (Material 3), kotlinx.coroutines, JUnit + `ImageComposeScene`.

**Spec:** `docs/superpowers/specs/2026-12-03-merged-usb-wifi-devices-design.md`

## Global Constraints

- Follow `CLAUDE.md`: check every changed UI at 360, 520, 700 and full width; only narrow layouts may change.
- Size/position changes use `layoutSpring()`; fades and color changes use short tweens; clamp animated sizes with `coerceAtLeast(0)`.
- Read reduce motion from `LocalReduceMotion.current` (or the existing `motion: Boolean` parameters); under it, snap or fade.
- Window drags never animate: only link changes do.
- `PriorityBar` items hold no menus, effects or focus requesters; menus go outside the bar (like the preset menu).
- Tests pass `motion` / `LocalReduceMotion` explicitly; assert "strictly between, then settled" for animations.
- Copy, verbatim: "Mirror over USB", "Mirror over Wi-Fi", "Disconnect Wi-Fi", "Connected · USB + Wi-Fi", "USB cable", "Wi-Fi", "Mirror <name> over", "double-click", "Unplug the cable and this device stays connected over Wi-Fi."
- Gradle (shared Kotlin daemon runs out of heap): `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process ...`. Copy `local.properties` from the main checkout into the worktree first if missing.
- Hand-test runs pass `-PdevLabel="Merged USB + Wi-Fi rows"`.

## Review Focus

- Wi-Fi entry whose `DeviceInfo` has not loaded yet: two rows, then one merge (fold-up exit) when info arrives; no flicker back. Test in Task 3.
- USB entry `Unauthorized` while Wi-Fi is ready: primary is Wi-Fi; double-click and main Mirror use Wi-Fi; split button still shows (both present). Test in Task 1 and Task 5.
- Selected phone loses its cable while its row is selected in the narrow (single-pane) layout: detail stays on the same phone, no "Back to list" bounce (`BackToListWhenGone`). Test in Task 2.
- mDNS Wi-Fi serial (`adb-…._adb-tls-connect._tcp`): badge and fact show "Wi-Fi" with no address, menu item shows the serial under "Mirror over Wi-Fi". Test in Task 4.
- Two Wi-Fi entries for one phone (ip:port and mDNS): only the first merges, the other keeps its own row. Test in Task 1.

---

### Task 1: LinkedDevice grouping

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceLinks.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceLinksTest.kt`

**Interfaces:**
- Produces:
  - `internal data class LinkedDevice(val usb: Device?, val wifi: Device?)` with
    `val both: Boolean` (both non-null), `val primary: Device` (USB if ready, else Wi-Fi if ready, else USB, else Wi-Fi),
    `val key: String` (`usb?.optionsKey() ?: wifi!!.optionsKey()`), `val serials: List<String>`,
    `fun has(serial: String): Boolean`. `init` requires at least one non-null.
  - `internal fun linkDevices(devices: List<Device>): List<LinkedDevice>` — one entry per phone, in the order of each
    phone's first adb entry. Pairs a `!isTcp` non-emulator with the first `isTcp` entry of equal `optionsKey()`.
    Every other device becomes a single-link entry (`isTcp` → `wifi`, else `usb`; emulators are `usb`).
  - `internal fun linkOf(serial: String?, devices: List<Device>): LinkedDevice?` — the entry of `linkDevices(devices)` that `has(serial)`.
  - `internal fun wifiLabel(device: Device): String` — `wifiHost(device.serial) ?: "Wi-Fi"`.

- [ ] **Step 1: Write the failing tests** in `DeviceLinksTest` (USB `R5CX12GDWPZ`; Wi-Fi `192.168.1.42:5555` with `DeviceInfo("SM-A156U1","15",35, serialNo = "R5CX12GDWPZ")`):
  - `usb and wifi with the same key make one phone` — `linkDevices(listOf(usb, wifi))` has size 1, `both`, `primary == usb`, `key == "R5CX12GDWPZ"`.
  - `wifi without info stays its own row` — Wi-Fi with `info = null` → size 2.
  - `emulators never merge` — `emulator-5554` + a tcp entry with serialNo `emulator-5554` → size 2.
  - `order follows the first entry of each phone` — `[wifi, other, usb]` → `[phone(usb+wifi), other]`.
  - `primary is wifi when usb is unauthorized` — usb `Unauthorized`, wifi `Device` → `primary == wifi`.
  - `only the first of two wifi entries merges` — ip:port and mDNS both with serialNo → size 2, mDNS alone.
  - `wifiLabel shows the IP or Wi-Fi` — `"192.168.1.42"` and `"Wi-Fi"` for `adb-R5CX-abc._adb-tls-connect._tcp`.

- [ ] **Step 2: Run and see them fail**
  Run: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :composeApp:jvmTest --tests '*DeviceLinksTest*'`
  Expected: compile failure, `LinkedDevice` unresolved.

- [ ] **Step 3: Implement `DeviceLinks.kt`** per the Interfaces block. `wifiHost` stays in `DeviceMotion.kt`. Replace the body of `isOnWifi` in `DevicesViewModel.kt` with `linkOf(device.serial, devices)?.both == true && !device.isTcp` so both use one rule.

- [ ] **Step 4: Run the tests** (same command). Expected: PASS, and `DevicesViewModelTest` still passes.

- [ ] **Step 5: Commit** — `feat: group a phone's USB and Wi-Fi adb entries`

---

### Task 2: Selection follows the phone

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceSelection.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceLinksTest.kt` (selection section), `DevicesScreenTest.kt` (narrow detail)

**Interfaces:**
- Consumes: `linkOf`, `LinkedDevice.primary`, `LinkedDevice.key`.
- Produces: `DeviceSelectionState.serial` is always a phone's primary serial. No signature changes.

- [ ] **Step 1: Write the failing tests** (build `DeviceSelection(devices, MutableStateFlow(true), backgroundScope)` as `DevicesScreenTest` does, `runTest`):
  - `selecting the wifi serial selects the usb primary` — devices `[usb, wifi]`, `select(wifi.serial)` → `state.value.serial == usb.serial`.
  - `pulling the cable keeps the phone selected` — select usb among `[other, usb, wifi]`, then devices = `[other, wifi]` → `serial == wifi.serial` (not `other`).
  - `plugging back in returns to usb` — continue: devices = `[other, usb, wifi]` → `serial == usb.serial`.
  - `a narrow detail stays open when the cable is pulled` — in `DevicesScreenTest` style: pushed detail pane, selected usb, remove usb → detail still shows the phone's name (no back to list).

- [ ] **Step 2: Run and see them fail** — `--tests '*DeviceLinksTest*' --tests '*DevicesScreenTest*'`. Expected: FAIL on serial values.

- [ ] **Step 3: Implement** in the `combine` of `DeviceSelection.state`: remember the key of the last resolved user choice in a private `var chosenKey: String?` (written only inside the combine, like `lastDefault`). Find the chosen device by serial, else by `optionsKey() == chosenKey` among `shown`; then map the found (or default) device to `linkOf(it.serial, shown)!!.primary`. Hidden emulators stay excluded.

- [ ] **Step 4: Run the tests.** Expected: PASS, plus all of `DevicesScreenTest` and `DevicesViewModelTest`.

- [ ] **Step 5: Commit** — `feat: keep a phone selected across its USB and Wi-Fi links`

---

### Task 3: One list entry per phone, with a fold-up merge

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceMotion.kt:90-200`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DevicesScreen.kt` (`DeviceColumn`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DevicesViewModel.kt` (`deviceSummary`)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceMotionTest.kt`

**Interfaces:**
- Consumes: `linkDevices`, `LinkedDevice.key`.
- Produces:
  - `internal data class DeviceEntry(val link: LinkedDevice, val present: Boolean, val arrived: Boolean, val merged: Boolean = false)` with `val key: String get() = link.key` and `val device: Device get() = link.primary` (keeps the existing callers compiling).
  - `nextDeviceEntries(previous: List<DeviceEntry>?, links: List<LinkedDevice>, animateArrivals: Boolean): List<DeviceEntry>` — matches rows by `key`; a departed entry whose every serial is in a current link gets `merged = true`.
  - `dropDeparted(entries, key: String)`, `DeviceEntriesState.update(links, live, now)`, `exited(key)`, `rememberDeviceEntries(links: List<LinkedDevice>, live)`.
  - `AnimatedDeviceItem` keys on `entry.key`; a `merged` exit is `fadeOut(tween(DEVICE_LEAVE_MILLIS))` + `shrinkVertically(layoutSpring(), shrinkTowards = Alignment.Top)` with no horizontal slide.
  - `fun deviceSummary(devices: List<Device>)` counts `linkDevices(devices)` primaries.

- [ ] **Step 1: Write the failing tests** in `DeviceMotionTest`:
  - `pulling the cable keeps the same entry` — previous from `[usb+wifi]`, next from `[wifi]` → one entry, same `key`, `present`, not `arrived`.
  - `wifi info arriving merges with a fold-up exit` — previous `[usb]`, `[wifiNoInfo]` → next with info → entries: phone (present) and the old Wi-Fi entry with `present = false, merged = true`.
  - `a phone on both links counts once` — `deviceSummary(listOf(usb, wifi)) == "1 ready"`.

- [ ] **Step 2: Run and see them fail** — `--tests '*DeviceMotionTest*'`. Expected: compile failure on the new signatures.

- [ ] **Step 3: Implement** the Interfaces block. In `DeviceColumn`, build `links = remember(state.devices, hidden) { linkDevices(connectedRows(state.devices, hidden)) }`, pass them to `rememberDeviceEntries`, and give the summary `state.devices` filtered as today. Row callbacks keep using `entry.device` (the primary) for now.

- [ ] **Step 4: Run** `--tests '*DeviceMotionTest*' --tests '*DeviceRowTest*' --tests '*DevicesScreenTest*'`. Expected: PASS.

- [ ] **Step 5: Commit** — `feat: one device row per phone`

---

### Task 4: Row link chip (B1), selection and double-click

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceMotion.kt` (chip)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DevicesScreen.kt` (`DeviceRow`, row loop)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceRowTest.kt`

**Interfaces:**
- Consumes: `DeviceEntry.link`, `wifiLabel`.
- Produces:
  - `@Composable internal fun LinkChip(link: LinkedDevice, switching: Boolean, motion: Boolean, modifier: Modifier = Modifier)` — single link or switching: today's `StatusChip(chipStatus(link.primary, switching))`. Both: a `Row` of a USB badge (icon only, `surfaceContainerHigh` / `onSurfaceVariant`, content description "USB") and a Wi-Fi badge (Wi-Fi icon + `wifiLabel(link.wifi)` text, `primaryContainer` / `onPrimaryContainer`). The USB "USB" label and the Wi-Fi badge enter/exit with `expandHorizontally`/`shrinkHorizontally(layoutSpring())` + short fades; `motion = false` snaps.
  - `DeviceRow` takes `link: LinkedDevice` instead of `device: Device`; `selected = link.has(state.selectedSerial)`; click, right-click highlight and double-click use `link.primary.serial`.

- [ ] **Step 1: Write the failing tests** in `DeviceRowTest`:
  - `a phone on both links shows the IP badge` — row texts contain `"192.168.1.42"` and not `"Wi-Fi · 192.168.1.42"`; a node is described `"USB"`.
  - `a usb-only phone keeps its USB chip` — texts contain `"USB"`, no IP.
  - `an mDNS wifi link shows Wi-Fi with no address` — both links with an mDNS Wi-Fi → texts contain `"Wi-Fi"`.
  - `double-click mirrors the primary` — `onOpen` records `usb.serial` for a both-links row; `wifi.serial` when the USB entry is `Unauthorized`.
  - `the wifi badge grows in when wifi joins` — `motion = true`: badge width strictly between 0 and final mid-way, then settled; `motion = false`: final width in the first frame.

- [ ] **Step 2: Run and see them fail** — `--tests '*DeviceRowTest*'`.

- [ ] **Step 3: Implement** the Interfaces block. In the row loop pass `entry.link`, `status`/`switching` for `link.primary`, `avdName` by primary serial. `menuInitiallyOpen` matches `link.has(contextMenuSerial)`.

- [ ] **Step 4: Run** `--tests '*DeviceRowTest*' --tests '*DevicesScreenTest*'`. Expected: PASS.

- [ ] **Step 5: Commit** — `feat: B1 link badges on merged device rows`

---

### Task 5: Right-click menu lists both links

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DevicesScreen.kt` (`DeviceMenu`)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceRowTest.kt`

**Interfaces:**
- Consumes: `RowActions(onOpen, onConnectWifi, onDisconnect, canMirror)` unchanged.
- Produces: `internal fun DeviceMenu(link: LinkedDevice, state: DevicesUiState, actions: RowActions, onDismiss: () -> Unit)`.
  Both links: "Mirror over USB" (USB icon, trailing "double-click", `onOpen(usb.serial)`, enabled by `canMirror(usb.serial)`);
  "Mirror over Wi-Fi" (Wi-Fi icon, supporting text `wifi.serial` in monospace, `onOpen(wifi.serial)`, enabled by `canMirror(wifi.serial)`);
  divider; "Disconnect Wi-Fi" (`LinkOff` icon, `onDisconnect(wifi.serial)`). The trailing "double-click" goes on whichever item is the primary.
  Single link: today's menu for `link.primary`, unchanged.

- [ ] **Step 1: Write the failing tests** — update `menuTexts` to take a `LinkedDevice`:
  - `a phone on both links offers both mirrors` — texts equal, in order, `["Mirror over USB", "double-click", "Mirror over Wi-Fi", "192.168.1.42:5555", "Disconnect Wi-Fi"]`.
  - `picking Mirror over Wi-Fi opens the wifi serial` — click it → `onOpen` got `wifi.serial`.
  - `with usb unauthorized double-click marks the wifi item` — "double-click" follows "Mirror over Wi-Fi".
  - Existing emulator and single-link tests still pass unchanged.

- [ ] **Step 2: Run and see them fail** — `--tests '*DeviceRowTest*'`.
- [ ] **Step 3: Implement** the Interfaces block; the row passes `entry.link`.
- [ ] **Step 4: Run** `--tests '*DeviceRowTest*'`. Expected: PASS.
- [ ] **Step 5: Commit** — `feat: right-click menu mirrors over either link`

---

### Task 6: Split Mirror button and Disconnect Wi-Fi

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/MirrorSplitButton.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/SimpleDevicePane.kt` (Mirror button, `wifiButtonState`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DevicesScreen.kt` (`DevicesContent`, `Footer`, `DevicesScreen` wiring)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/MirrorSplitButtonTest.kt`, `DeviceRowTest.kt`

**Interfaces:**
- Consumes: `linkOf(state.selectedSerial, state.devices)`, `wifiLabel`.
- Produces:
  - `@Composable internal fun MirrorSplitButton(link: LinkedDevice, enabled: Boolean, onMirror: () -> Unit, onArrow: () -> Unit, motion: Boolean, height: Dp, modifier: Modifier = Modifier)` — the main part (play icon + "Mirror") fills the width; when `link.both` the arrow segment (content description "Choose how to mirror") grows from 0 on `layoutSpring()` and the main part's end corners shrink to 6 dp. It holds no menu itself.
  - `@Composable internal fun MirrorLinkMenu(link: LinkedDevice, expanded: Boolean, onDismiss: () -> Unit, onMirrorOver: (String) -> Unit)` — heading "Mirror ${deviceTitle(link.primary)} over", item "USB cable" (supporting "Sharper picture, less lag.", check icon), item "Wi-Fi" (supporting `link.wifi.serial`). Only shown when `link.both`.
  - `DevicesContent(..., onMirrorOver: (String) -> Unit = {})` wired to `viewModel::openDevice`; `SimpleDevicePane(..., onMirrorOver: (String) -> Unit, onDisconnect: (String) -> Unit)`.
  - `wifiButtonState(device, state)` for a USB device whose link is `both`: `WifiButtonState("Disconnect Wi-Fi", enabled = true, hint = "Unplug the cable and this device stays connected over Wi-Fi.")`; the button then calls `onDisconnect(link.wifi.serial)` instead of `onConnectWifi`.
  - Footer: the `BarItem("mirror", priority = 0)` renders `MirrorSplitButton`; its `onArrow` sets a `mirrorMenuOpen` state held in `Footer`, and `MirrorLinkMenu` is placed outside the `PriorityBar` like the preset `DropdownMenu`. The probe copy (`LocalBarProbe.current`) renders the same button with no callbacks' side effects.

- [ ] **Step 1: Write the failing tests** in `MirrorSplitButtonTest` (scene per width, `LocalReduceMotion` provided):
  - `a phone on both links shows the arrow` — node described "Choose how to mirror" present; absent for a USB-only link.
  - `the arrow opens USB cable and Wi-Fi` — click arrow → texts contain "Mirror Pixel 8 over", "USB cable", "Wi-Fi", "192.168.1.42:5555".
  - `picking Wi-Fi mirrors over wifi once` — click "Wi-Fi" → `onMirrorOver` got `wifi.serial`; then click Mirror → `onMirror` called (VM routes to USB).
  - `the arrow grows when wifi joins` — motion on: arrow width strictly between 0 and final mid-way, then settled; motion off: final at once.
  - `the advanced footer keeps the split Mirror at 360 dp` — `DevicesContent` advanced, both links, window 360: "Mirror" and the arrow are inside the window; "Disconnect Wi-Fi" folds into ⋮.
  - In `DeviceRowTest`: `the detail pane's Wi-Fi button disconnects wifi on both links` — simple pane texts contain "Disconnect Wi-Fi" and the hint; clicking it calls `onDisconnect(wifi.serial)`.

- [ ] **Step 2: Run and see them fail** — `--tests '*MirrorSplitButtonTest*' --tests '*DeviceRowTest*'`.
- [ ] **Step 3: Implement** the Interfaces block. Keep the simple pane's `sharedPart(motion, SharedPart.Mirror).mirrorOrigin(device.serial)` on the split button's outer modifier so the view-switch motion and mirror origin still work.
- [ ] **Step 4: Run** `--tests '*MirrorSplitButtonTest*' --tests '*DeviceRowTest*' --tests '*DevicesNarrowTest*' --tests '*NarrowWidthsTest*'`. Expected: PASS.
- [ ] **Step 5: Commit** — `feat: split Mirror button for a phone on USB and Wi-Fi`

---

### Task 7: Link facts in the details header

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/devices/SimpleDevicePane.kt` (`DeviceHeader`, `Fact`)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DeviceRowTest.kt`

**Interfaces:**
- Consumes: `linkOf`, `wifiLabel`.
- Produces: `DeviceHeader(link: LinkedDevice, avdName: String?, motion: Boolean)`. Connection fact: "Connected · USB + Wi-Fi" when `both`, else today's text from the primary. Then Android/SDK facts from the first link with `info`. Then a USB fact (USB icon + `usb.serial`, mono) when `usb != null`, and a Wi-Fi fact (Wi-Fi icon + `wifi.serial`, mono, primary-container colors) when `wifi != null`. Emulators keep today's single serial fact. Each link fact enters/exits with `expandHorizontally`/`shrinkHorizontally(layoutSpring())` + fade inside `GlidingFlowRow`; the connection fact's text crossfades (`Crossfade`, short tween); `motion = false` snaps.

- [ ] **Step 1: Write the failing tests:**
  - `the simple view says Connected · USB + Wi-Fi with both serials` — texts contain "Connected · USB + Wi-Fi", "R5CX12GDWPZ", "192.168.1.42:5555".
  - `a usb-only phone keeps Connected · USB and one serial` — no IP text (matches the existing test).
  - `the wifi fact leaves when wifi disconnects` — motion on: fact width strictly between, then gone; motion off: gone at once.
- [ ] **Step 2: Run and see them fail** — `--tests '*DeviceRowTest*'`.
- [ ] **Step 3: Implement** the Interfaces block.
- [ ] **Step 4: Run** `--tests '*DeviceRowTest*'`. Expected: PASS.
- [ ] **Step 5: Commit** — `feat: show USB serial and Wi-Fi address in device details`

---

### Task 8: Narrow widths, screenshots and hand check

**Files:**
- Modify: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/devices/DevicesNarrowTest.kt`
- Modify: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/DevicesScreenshotTest.kt`

- [ ] **Step 1: Add narrow tests** `a phone on both links fits at <width>` for 360, 520, 700 and 1000 dp (new scene per width): the row's IP badge, "Mirror" and (pushed detail) the arrow are fully inside the window; no text node narrower than 40 px.
- [ ] **Step 2: Add a screenshot case** "devices-both-links" (both links, simple view, wide). Animated parts start at their target.
- [ ] **Step 3: Run** `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :composeApp:jvmTest` then `... :composeApp:jvmTest -Pscreenshots`. Expected: all pass; the existing wide screenshots are unchanged.
- [ ] **Step 4: Hand check** with a phone plugged in: `./gradlew :composeApp:run -PdevLabel="Merged USB + Wi-Fi rows"`. Connect over Wi-Fi from the row; watch the merge; open the arrow menu and the right-click menu; double-click; pull the cable (row stays selected, open USB mirror closes); plug back in. Repeat at 360 dp and with reduce motion on.
- [ ] **Step 5: Commit** — `test: narrow and screenshot coverage for merged device rows`
