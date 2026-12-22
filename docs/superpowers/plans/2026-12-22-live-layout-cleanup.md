# Live layout cleanup: review minors and two flaky tests — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.
> Execution chosen: native inline (superpowers:executing-plans), then one Opus whole-branch review.

**Goal:** Fix the deferred PR1/PR2 review minors of live layout (desktop connection handling, companion status card)
and the two CI-flaky tests (MacrosTabTest, UdpRelayTest), in one PR into `feat/live-layout`.

**Architecture:** Desktop fixes stay inside `LiveLayout` / `followDevices` / `PreferLiveDumper` in `:core:device`
(`inspect/live/`), plus moving the shutdown hook from Koin to `Main.kt`. Companion fixes stay in
`companion/.../capture/layout/` and `CaptureScreen.kt`'s `LayoutRow`. Test fixes change only test code, unless the
UdpRelayTest investigation finds a product bug.

**Tech Stack:** Kotlin/JVM, coroutines, kotlinx.serialization, Compose (Desktop and Android), Koin, Gradle.

**Spec:** `docs/superpowers/specs/2026-12-22-live-layout-design.md` (calls 1 and 3; "Left to the builder": reconnect
with backoff, "a read never waits more than 3 s on live before falling back"). Earlier plans:
`docs/superpowers/plans/2026-12-22-live-layout-pr1.md`, `-pr2.md`, `-pr3.md`.

**Branch:** `feat/live-layout-cleanup` off `feat/live-layout-pr3` (stacked). PR base `feat/live-layout-pr3` until PR3
merges, then retarget to `feat/live-layout`. Merge on green (sub-PR rule); the feat→main hand check comes later.

## Global Constraints

- Every live failure still ends in the uiautomator fallback; a read never waits more than 3 s on live
  (`LIVE_READ_TIMEOUT_MS = 3_000`), and a reconnect never makes a read wait at all.
- Probes stay rate-limited: at most one per phone per `LIVE_PROBE_GAP_MS = 10_000` outside the PR3 waiting poll.
- Only trust the socket when `enabled_accessibility_services` lists our service (user's call 2026-12-22; no nonce).
- `internal` where only `:core:device` uses it; public only for cross-module callers (`Main.kt`).
- No companion version bump: live layout is unreleased, and the protocol doesn't change.
- Companion tests are not in CI: run `./gradlew :capture-protocol:test :companion:testDebugUnitTest` yourself.
- Gradle: one run at a time on this machine; if `compileKotlinJvm` OOMs, add
  `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`. New worktree: copy `local.properties`.
- Flaky rules (CLAUDE.md): fix the cause; remove a `@Flaky` in the same change that fixes it; a mark that stays
  names what races and the CI run.
- Commits end with the session's `Co-Authored-By` / `Claude-Session` lines; PR body ends with the Claude Code line.

## Review Focus

1. A phone unplugged and replugged faster than the device tracker polls: live comes back On by itself (Task 3).
2. A companion newer than the desktop sends a message type this desktop doesn't know: live stays On, reads work (Task 1).
3. The connection drops while Inspect is open (companion force-stopped, a read times out): the next reads fall back at
   once, and live returns within about 10 s without a click, unless the user turned it off (Task 4).
4. The user turns live off (or unplugs) while a probe is still waiting for Hello: the state stays Off and no forward
   is left behind (Task 2).
5. The companion is reinstalled while on: the old instance going away doesn't flip the phone's card to Off (Task 6).

---

### Task 1: Buffered reads; unknown messages are skipped (items 1, 5)

**Files:**
- Modify: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayout.kt` (`readLoop`, 248–267)
- Modify: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/live/FakeLayoutPhone.kt`
- Test: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayoutTest.kt`
- Test: `capture-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/protocol/LayoutTest.kt`

**Interfaces:**
- Produces (test only): `FakeLayoutPhone.sendRaw(line: String)` writes `line + "\n"` to the newest socket, like
  `sendChanged`.

- [ ] **Step 1: Write the failing tests**

`LiveLayoutTest`:
```kotlin
@Test
fun readsAreBuffered(): Unit = runBlocking {
    // A Socket whose input counts single-byte read() calls; readLayout reads byte by byte.
    val socket = AtomicReference<CountingSocket>()
    val l = LiveLayout(phone, scope, { "Mac" }, { true }, "1.35.0", connect = { CountingSocket(it).also(socket::set) })
    assertTrue(l.probe("S"))
    assertEquals(FakeLayoutPhone.XML, l.dump("S"))
    assertEquals(0, socket.get().singleByteReads.get(), "the reader wraps the socket in a BufferedInputStream")
}

@Test
fun anUnknownMessageIsSkipped(): Unit = runBlocking {
    val l = live()
    assertTrue(l.probe("S"))
    val change = async { withTimeout(2_000) { l.changes("S").first() } }
    phone.sendRaw("""{"type":"FromTheFuture","x":1}""")
    phone.sendRaw("not json")
    phone.sendChanged(42)
    assertEquals(42L, change.await())
    assertIs<LiveState.On>(l.state("S"))
    assertEquals(FakeLayoutPhone.XML, l.dump("S"))
}
```
`CountingSocket(port: Int) : Socket(InetAddress.getLoopbackAddress(), port)` lives in the test file; its
`getInputStream()` returns a `FilterInputStream` over `super.getInputStream()` whose `read(): Int` increments
`singleByteReads` (leave `read(ByteArray, Int, Int)` alone). Start the `changes` collector before `sendRaw`
(as `changesAreRouted` does).

`LayoutTest` (pins the contract the desktop relies on; passes already):
```kotlin
@Test
fun anUnknownTypeThrowsSerializationAndTheNextLineStillReads() {
    val input = """{"type":"FromTheFuture"}""" + "\n" + layoutLine(LayoutMessage.Changed(5)) + "\n"
    val s = input.byteInputStream()
    assertFailsWith<SerializationException> { readLayout(s) }
    assertEquals(LayoutMessage.Changed(5), readLayout(s))
}
```

- [ ] **Step 2: Run, expect the two LiveLayoutTest tests to FAIL**

Run: `./gradlew :core:device:jvmTest --tests '*LiveLayoutTest*' :capture-protocol:test --tests '*LayoutTest*'`
Expected: `readsAreBuffered` fails (thousands of single reads); `anUnknownMessageIsSkipped` fails (state Off, the
connection ended); `LayoutTest` passes.

- [ ] **Step 3: Implement in `LiveLayout.readLoop`**

Read from `BufferedInputStream(conn.socket.getInputStream())` (the loop is the stream's only reader). Per line:
`catch (e: SerializationException) { continue }` around `readLayout(input) ?: break`; IO errors and the
oversized-line `IOException` still end the connection. Update the comment at line 263 to say so.

- [ ] **Step 4: Run, expect PASS** (same command; then the whole `:core:device:jvmTest --tests '*inspect.live*'`)

- [ ] **Step 5: Commit** — `Live layout: buffer the desktop's reads; skip messages it doesn't know`

---

### Task 2: A probe never outlives close(), and never leaks a forward (items 3b, 4)

**Files:**
- Modify: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayout.kt` (`probe`, `close`)
- Modify: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/live/FakeLayoutPhone.kt`
- Test: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayoutTest.kt`

**Interfaces:**
- Produces (private): `generations: ConcurrentHashMap<String, Long>`; `close(serial)` bumps it. A `gate` lock object
  shared by `close` and the step in `probe` that installs the connection.
- Produces (test only): `FakeLayoutPhone.helloDelayMs: Long = 0` (the fake waits this long before answering Hello).

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test
fun closeDuringAProbeKeepsItOff(): Unit = runBlocking {
    phone.helloDelayMs = 500
    val l = live()
    val probing = async { l.probe("S") }
    withTimeout(2_000) { while (phone.hellos.isEmpty()) delay(10) }
    l.close("S")
    assertFalse(probing.await(), "a probe that started before close() must not turn it On")
    assertEquals(LiveState.Off, l.state("S"))
    withTimeout(2_000) { while (phone.removed.isEmpty()) delay(10) }
}

@Test
fun aProbeCancelledWhileConnectingRemovesItsForward(): Unit = runBlocking {
    val entered = CompletableDeferred<Unit>()
    val release = CountDownLatch(1)
    val opened = AtomicReference<Socket>()
    val l = LiveLayout(phone, scope, { "Mac" }, { true }, "1.35.0", connect = { port ->
        entered.complete(Unit); release.await()
        Socket(InetAddress.getLoopbackAddress(), port).also(opened::set)
    })
    val job = launch(Dispatchers.IO) { l.probe("S") }
    entered.await()
    job.cancel()
    release.countDown()
    job.join()
    assertEquals(1, phone.removed.size, "the forward made for the probe is removed")
    assertTrue(opened.get().isClosed, "the socket that opened after the cancel is closed")
    assertEquals(LiveState.Off, l.state("S"))
}
```

- [ ] **Step 2: Run, expect both to FAIL** — `./gradlew :core:device:jvmTest --tests '*LiveLayoutTest*'`
(first: state On after close; second: `removed` empty, socket open).

- [ ] **Step 3: Implement**

- `probe`: read `val gen = generations[serial] ?: 0` first thing (before the lock). After the Hello succeeds, install
  under `synchronized(gate)`: only if `generations[serial] ?: 0 == gen` put `conns[serial]` and set On; otherwise
  `drop(conn)` and return false.
- `close`: under `synchronized(gate)` bump `generations` and remove from `conns`; then `drop` and set Off outside it.
- From `adb.forward` until a `Conn` exists: `try/finally`. The socket opened inside `withContext(Dispatchers.IO)` goes
  into an `AtomicReference<Socket?>` set inside the block, because a cancelled `withContext` throws away its result.
  In `finally`, when no `Conn` was made: close that socket, and `withContext(NonCancellable) { adb.removeForward(serial, port) }`.
  Keep the existing `CancellationException` → `drop(conn)` for a cancel during Hello.

- [ ] **Step 4: Run, expect PASS**, plus all of `'*inspect.live*'` (turn-on, waiting poll and devices tests use probe).

- [ ] **Step 5: Commit** — `Live layout: a probe started before close() stays off; cancelled probes remove their forward`

---

### Task 3: Re-probe a phone whose transport changed (item 3a)

**Files:**
- Modify: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayoutDevices.kt`
- Test: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayoutDevicesTest.kt`

**Interfaces:**
- Consumes: `Device.transportId: Long?`, `LiveLayout.close`, `LiveLayout.probe` (Task 2's generation check).

- [ ] **Step 1: Write the failing test** (give the test's `device()` helper a `transportId: Long? = 1` parameter)

```kotlin
@Test
fun aReplugTheTrackerMissedIsCaughtByItsNewTransport(): Unit = runBlocking {
    scope.followDevices(live, devices)
    devices.value = listOf(device("S", transportId = 1))
    until("probed") { live.state("S") is LiveState.On }
    // Unplug and replug inside one poll: the StateFlow only shows the new transport id.
    devices.value = listOf(device("S", transportId = 2))
    until("old connection closed") { phone.removed.isNotEmpty() }
    until("probed again") { phone.hellos.size == 2 && live.state("S") is LiveState.On }
}
```

- [ ] **Step 2: Run, expect FAIL** (`--tests '*LiveLayoutDevicesTest*'`; times out on "old connection closed").

- [ ] **Step 3: Implement** — keep `Map<String, Long?>` (serial → transportId) of online devices instead of a set.
A serial that left: close. A serial that is new, or whose transportId differs from before: close (if it was there)
then probe. Update the KDoc: it no longer says "nothing retries"; point at Task 4's reconnect.

- [ ] **Step 4: Run, expect PASS** (whole `LiveLayoutDevicesTest`).

- [ ] **Step 5: Commit** — `Live layout: a phone with a new adb transport is closed and probed again`

---

### Task 4: Reconnect after a lost connection, driven by reads (item 2)

Design: `LiveLayout` remembers phones whose live connection was lost (dropped while current: write error, reader
ended, read timeout), not ones closed on purpose (`close`: unplug, turn off). `PreferLiveDumper`, on a read that
can't use live, calls `reconnectSoon(serial)`, which launches `probeSoon` in the app scope and returns at once. Why
this one: reads already happen whenever someone cares (Inspect's re-reads, macros, agents), so an idle phone costs
nothing, the read itself never waits (spec: ≤ 3 s on live), and `probeSoon`'s 10 s gap is the backoff without new
timers. It stops by itself: a probe that finds the service no longer listed forgets the phone, and `close` forgets it.

**Files:**
- Modify: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayout.kt`
- Modify: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/PreferLiveDumper.kt`
- Test: `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/inspect/live/PreferLiveDumperTest.kt`

**Interfaces:**
- Produces: `fun LiveLayout.reconnectSoon(serial: String)` (non-suspending; no-op unless the phone is in `lost` and
  not On). Private `lost: MutableSet<String>` (`ConcurrentHashMap.newKeySet()`): added in `drop` exactly when
  `conns.remove(conn.serial, conn)` succeeds; removed by `close(serial)` and by `probe` when the settings read
  succeeded (`listed != null`) but doesn't list our service. A failed `adb shell` (null) forgets nothing.
- Consumes: `probeSoon` (PR3), Task 2's `close`.

- [ ] **Step 1: Write the failing tests** (`PreferLiveDumperTest`; build `live` with an injectable `now` clock)

```kotlin
@Test
fun aDroppedConnectionComesBackOnTheNextRead() = runBlocking {
    assertTrue(live.probe("S"))
    phone.drop()
    until("dropped") { live.state("S") == LiveState.Off }
    assertEquals("uiautomator says hi", dumper.dump("S"))
    until("reconnected") { live.state("S") is LiveState.On }
    assertEquals(2, phone.hellos.size)
    assertEquals(FakeLayoutPhone.XML, dumper.dump("S"))
}

@Test
fun theReadDoesNotWaitOnTheReconnect() = runBlocking {
    assertTrue(live.probe("S"))
    phone.sayHello = false; phone.silent = true     // the reconnect hangs until the Hello timeout
    phone.drop()
    until("dropped") { live.state("S") == LiveState.Off }
    val ms = measureTimeMillis { assertEquals("uiautomator says hi", dumper.dump("S")) }
    assertTrue(ms < 500, "fell back at once: $ms ms")
}

@Test
fun reconnectsWaitTheProbeGap() = runBlocking {
    assertTrue(live.probe("S")); phone.drop()
    until("dropped") { live.state("S") == LiveState.Off }
    phone.sayHello = false
    dumper.dump("S"); until("one reconnect") { phone.forwards.size == 2 }
    now = 5_000; dumper.dump("S"); delay(300); assertEquals(2, phone.forwards.size)
    now = LIVE_PROBE_GAP_MS; dumper.dump("S"); until("next reconnect") { phone.forwards.size == 3 }
}

@Test
fun noReconnectAfterACloseOrWithTheServiceOff() = runBlocking {
    assertTrue(live.probe("S")); live.close("S")
    dumper.dump("S"); delay(300)
    assertEquals(1, phone.forwards.size, "closed on purpose: no reconnect")
    assertTrue(live.probe("S")); phone.drop()
    until("dropped") { live.state("S") == LiveState.Off }
    phone.shellAnswer = { "" }                          // turned off on the phone
    dumper.dump("S"); until("probe saw it off") { phone.shells.size == 3 }
    now = 60_000; dumper.dump("S"); delay(300)
    assertEquals(3, phone.shells.size, "the phone was forgotten")
}
```
(`until` as in `LiveLayoutDevicesTest`, 3 s.)

- [ ] **Step 2: Run, expect FAIL** (`--tests '*PreferLiveDumperTest*'`; `reconnectSoon` doesn't exist: compile
failure; after adding an empty stub, the first and third tests time out).

- [ ] **Step 3: Implement** `lost`, `reconnectSoon` (`scope.launch { runCatching { probeSoon(serial) } }`), and in
`PreferLiveDumper.dump` call `live.reconnectSoon(serial)` before falling back. KDoc on `LiveLayout` and
`PreferLiveDumper`: the reconnect rule in two lines.

- [ ] **Step 4: Run, expect PASS**, then all `'*inspect.live*'` and `:feature:inspect:jvmTest` (PR3's state holder
reads `states`).

- [ ] **Step 5: Commit** — `Live layout: reconnect a lost connection on the next read, at most every 10 s`

---

### Task 5: One shutdown hook, installed by Main (item 6)

**Files:**
- Modify: `core/device/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/inspect/live/LiveLayout.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/di/AppModule.kt:349-364` (drop the hook)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/Main.kt:~192` (beside `BugReportJobs`)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/di/FullGraphTest.kt`, `LiveLayoutTest.kt`

**Interfaces:**
- Produces: `fun LiveLayout.installShutdownHook(): Boolean` — adds `Thread(::shutdownBlocking, "live-layout-shutdown")`
  once per instance (`AtomicBoolean`), true when it added it. Same pattern as `FfmpegRuns.installShutdownHook`.

- [ ] **Step 1: Write the failing tests**

```kotlin
// LiveLayoutTest
@Test
fun theShutdownHookIsAddedOnce() {
    val l = live()
    assertTrue(l.installShutdownHook())
    assertFalse(l.installShutdownHook())
}

// FullGraphTest: starting the graph (as every composeApp test does) adds no hook; Main does.
@Test
fun startingTheGraphLeavesTheLiveLayoutHookToMain() {
    assertTrue(koin.get<LiveLayout>().installShutdownHook(), "AppModule already installed it")
}
```

- [ ] **Step 2: Run, expect FAIL** (compile: no `installShutdownHook`).
- [ ] **Step 3: Implement**; AppModule keeps `followDevices`, loses the `addShutdownHook` line; Main.kt:
  `koin.get<LiveLayout>().installShutdownHook()` with the comment "Quitting leaves no forward on the phones."
- [ ] **Step 4: Run, expect PASS**: `./gradlew :core:device:jvmTest --tests '*LiveLayoutTest*' :composeApp:jvmTest --tests '*FullGraphTest*'`.
  Mutation check: put a call to `installShutdownHook()` back in the AppModule provider; `FullGraphTest`'s new test fails.
- [ ] **Step 5: Commit** — `Live layout: Main installs the shutdown hook once, not every Koin start`

---

### Task 6: Companion: status owner, socket failure, executor, card motion (items 7–10)

**Files:**
- Modify: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/layout/LayoutStatus.kt`
- Modify: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/layout/LayoutService.kt`
- Modify: `companion/src/main/kotlin/com/programmersbox/scrcpyviewer/capture/ui/CaptureScreen.kt` (imports 3–4, `LayoutRow` ~321)
- Test: `companion/src/test/kotlin/com/programmersbox/scrcpyviewer/capture/layout/LayoutStatusTest.kt`

**Interfaces:**
- Produces: `LayoutStatus.NoSocket : LayoutStatus` (service on, its socket didn't open).
  `layoutCardText(NoSocket) == "Error" to "Turned on, but it couldn't open its connection. Turn it off and on again in Accessibility settings."`
- Produces: `LayoutStatusHolder.set(owner: Any, s: LayoutStatus)` and `LayoutStatusHolder.clear(owner: Any)` (Off only
  when `owner` made the last `set`). Remove the owner-less `set(s)`.
- Produces: `fun statusAfterOpen(opened: Boolean, offOnDisconnect: Boolean): LayoutStatus` (On with blank computer, or NoSocket).

- [ ] **Step 1: Write the failing tests** (`LayoutStatusTest`; reset the holder in `@BeforeTest` with `clear` of the last owner)

```kotlin
@Test
fun aStaleInstanceCannotTurnTheCardOff() {
    val old = Any(); val new = Any()
    LayoutStatusHolder.set(old, LayoutStatus.On("", false))
    LayoutStatusHolder.set(new, LayoutStatus.On("Studio Mac", true))
    LayoutStatusHolder.clear(old)
    assertEquals(LayoutStatus.On("Studio Mac", true), LayoutStatusHolder.status.value)
    LayoutStatusHolder.clear(new)
    assertEquals(LayoutStatus.Off, LayoutStatusHolder.status.value)
}

@Test
fun theCardSaysOnOnlyWhenTheSocketOpened() {
    assertEquals(LayoutStatus.On("", true), statusAfterOpen(opened = true, offOnDisconnect = true))
    assertEquals(LayoutStatus.NoSocket, statusAfterOpen(opened = false, offOnDisconnect = true))
}

@Test
fun noSocket() = assertEquals(
    "Error" to "Turned on, but it couldn't open its connection. Turn it off and on again in Accessibility settings.",
    layoutCardText(LayoutStatus.NoSocket),
)
```

- [ ] **Step 2: Run, expect FAIL** — `./gradlew :capture-protocol:test :companion:testDebugUnitTest` (compile).

- [ ] **Step 3: Implement**
- `LayoutService.onServiceConnected`: open the link first, then `LayoutStatusHolder.set(this, statusAfterOpen(opened != null, store.offOnDisconnect))`.
  `onMessage(Hello)`: `set(this, On(...))`. `shutdown()`: `LayoutStatusHolder.clear(this)`, and `reader.shutdownNow()`
  (safe twice: `onUnbind` then `onDestroy`). A `Dump` arriving after shutdown hits `RejectedExecutionException`,
  which `LayoutLink.readLoop` already logs.
- `LayoutRow`: `contentKey = { layoutCardText(it) }` so an On → On change (the computer's name arriving with Hello,
  the disconnect tick changing) slides and fades like a state change instead of swapping the line in place (the
  missing motion). NoSocket shows the grey tag and "Open accessibility settings", like Off.
- `CaptureScreen.kt`: move the two `capture.layout` imports into sorted order (after `com.programmersbox.scrcpyviewer.capture.CaptureState`).

- [ ] **Step 4: Run, expect PASS** (same command). No JVM test reaches the service or the composable, so check by
hand on the emulator (`no-cdm-use-emulator`): install the debug companion; turn the service on with
`adb shell settings put secure enabled_accessibility_services com.programmersbox.scrcpyviewer.capture/.LayoutService`;
connect from the desktop and watch the card's line slide from "your computer" to the computer's name; reinstall the
companion with the service on (`adb install -r`) and check the card ends On; toggle the service off/on three times
and check `adb shell ps -T -p $(adb shell pidof com.programmersbox.scrcpyviewer.capture) | grep -c layout-dump` ≤ 1.

- [ ] **Step 5: Commit** — `Companion live layout: card owned by the live instance, says when the socket failed, animates its line; dump thread stops`

---

### Task 7: MacrosTabTest.recordingAtEveryWidth waits on the scene, not the state

**Cause (found):** CI run 51113194265 (main, macOS, 2026-12-22) failed at `MacrosTabTest.kt:143`,
`assertNotNull(d.node("Waiting for your first tap…"))`, right after `until(d, "recording") { s.screen.value is
MacrosScreen.Recording }`. `screen` is a `stateIn` on the test's `Dispatchers.Default` scope; the tab reads it with
`collectAsState`, whose update reaches the composition later, from another thread. The test waited on the state's
value, then gave the scene a fixed 3 frames; on a slow runner the tab hadn't recomposed yet. Second wrong signal in
the same test: `delay(300)` before emitting touches assumes the new `MacroRecording` subscribed to `sent` by then.
The same `until(... s.screen.value is Recording)` then UI-read pattern is in `withoutMotionTheWaitFieldOpensAtOnce`
(clicks "Add a wait" right after) and `recordingListFollowsTheNewestStep`.

**Files:**
- Modify: `feature/macros/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/macros/ui/MacrosTabTest.kt`

- [ ] **Step 1: Change the waits**
- `recordingAtEveryWidth`: replace the state wait and the `assertNotNull` with
  `until(d, "$w: recording shown") { d.node("Waiting for your first tap…") != null }`; replace `delay(300)` with
  `until(what = "$w: recorder listening") { sent.subscriptionCount.value == 1 }`; after `s.stopRecording()`,
  `until(what = "$w: recorder gone") { sent.subscriptionCount.value == 0 }` so the next width's count is its own.
- `withoutMotionTheWaitFieldOpensAtOnce`, `recordingListFollowsTheNewestStep`: after the state wait, also
  `until(d, "recording shown") { d.node("Stop and review") != null }` before touching the UI.
- Leave `playingListFollowsTheCurrentStep`'s `@Flaky` alone (a different race: Compose measuring while the Default
  thread changes steps); out of scope here.

- [ ] **Step 2: Prove it.** No deterministic JVM reproduction without a hook in `MacrosState`; prove by repetition:
```bash
for i in $(seq 30); do ./gradlew -q :feature:macros:jvmTest --rerun --tests '*MacrosTabTest*' || echo "FAIL $i"; done
```
Expected: no `FAIL` line, and no "Flaky test passed on retry" for MacrosTabTest in the output. Sanity check that
the new waits are the signal: with `until`'s trailing `d?.frames(3)` removed, the old code can fail at the empty-text
check while the new code still passes (it polls the scene itself). Restore `until` afterwards. The lag is thread
timing, so this is evidence, not a deterministic failing test: say so in the commit body.

- [ ] **Step 3: Commit** — `Flaky tests: MacrosTabTest waits for the recording screen it checks, and for the recorder to listen`
  (body names run 51113194265).

---

### Task 8: UdpRelayTest.repliesTooBigForHevAreDropped — investigate, keep the mark until pinned

**What's known:** One failure: run 51073563342 attempt 1, macOS jvmTest, PR #215 (2026-12-22),
`AssertionError at UdpRelayTest.kt:280`, then the old `assertFailsWith<SocketTimeoutException> { app.receive() }`.
Commit 2efd9123 changed the assertion to print what came back and marked the test `@Flaky(retries = 1)`. No failure
or retry warning for it since (checked the failed runs since 2026-12-20 and the annotations of the 30 runs since
2026-12-22 14:00). The cause is not pinned. Code reading leaves three candidates:
(a) `receive()` returned null: the relay ended the stream (`UdpRelay.relay` loop exits on `proxy.closed` or a
parse null, or `FlowRouter.route` threw and the session socket closed); (b) a frame came back: only if the reply was
cut to fit (`fitsApp`: 1800 > `HevFrameBuffer` 1756 − 7), unlikely; (c) another exception such as
`SocketException: Connection reset` from the session side closing hard.

**Files:**
- Maybe modify: `feature/network/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/capture/UdpRelayTest.kt` (mark reason only)

- [ ] **Step 1: Look for the new message.**
```bash
gh run list -R jakepurple13/ScrcpyViewerV2 -L 60 --created '>=2026-12-22T14:30:00Z' --json databaseId -q '.[].databaseId' |
  while read id; do gh run view $id -R jakepurple13/ScrcpyViewerV2 --log 2>/dev/null | grep -m3 'expected no reply until the timeout' && echo "run $id"; done
```
If it shows `Result.success(null)` → candidate (a); a `UdpFrame` → (b); `Failure(...)` → (c) with its class.
- [ ] **Step 2: Stress locally.** Temporarily copy the test body into a test that runs it 300 times (fresh
`router()` and `udpServer` each time, each in try/finally closing the app socket), run
`./gradlew :feature:network:jvmTest --tests '*UdpRelayTest*'`, record which outcome appears. Delete the temporary test.
- [ ] **Step 3a (pinned):** write a test that forces that outcome deterministically and fails, fix the cause (test or
`UdpRelay`), remove the `@Flaky` in the same commit, run the 30× loop from Task 7 on `'*UdpRelayTest*'`.
- [ ] **Step 3b (not pinned):** keep `@Flaky(retries = 1)`; extend `reason` with "no repeat in N CI runs to
2026-12-2x and 300 local runs" so the next person knows what was tried. Commit only if the reason changed:
`Flaky tests: UdpRelayTest mark says what was tried`.

---

### Task 9: Whole-branch check and PR

- [ ] `./gradlew :core:device:jvmTest :feature:inspect:jvmTest :feature:macros:jvmTest :feature:network:jvmTest :composeApp:jvmTest`
  → BUILD SUCCESSFUL, no "passed on retry" lines except UdpRelayTest's if it stays marked.
- [ ] `./gradlew :capture-protocol:test :companion:testDebugUnitTest` → BUILD SUCCESSFUL.
- [ ] `/verify` before the last commit (repo rule).
- [ ] Push `feat/live-layout-cleanup`; open the PR against `feat/live-layout-pr3` (retarget to `feat/live-layout`
  once PR3 merges); body: one line per item 1–10 and per flaky test, the hand checks from Task 6, and the Claude Code
  footer. Set the body with `gh api -X PATCH` if it needs editing later (`gh pr edit` is broken here).
- [ ] One Opus whole-branch review (`git diff feat/live-layout-pr3...HEAD`); fix, re-check only the fix diff.
- [ ] Merge on green.

### Task 10: PR3 review minors

Deferred from the PR3 whole-branch review (`.superpowers/sdd/2026-12-22-live-layout-pr3/progress.md`, `Final: minor` lines). Each gets a failing test first.
- The waiting poll stops when the phone leaves adb (`LiveLayoutState` learns the serial left through `LiveControl.state` going Off with no connection, or a `present: StateFlow<Boolean>`); test `waitingStopsWhenThePhoneLeaves`.
- `LiveSheetCard` keys `AnimatedContent` on the whole `LiveSheet` value, or wraps the install-failed note in `AnimatedVisibility(expandVertically(layoutSpring()))`, so NeedsCompanion changes animate; scene test that the card's height moves strictly between old and new.
- The chip label's `AnimatedContent` uses `SizeTransform { _, _ -> if (motion) layoutSpring() else snap() }`.
- The busy chip shows a small spinner (`CircularProgressIndicator`, 10 dp, stroke 1.5 dp; static dot under reduce motion), as planned.
- Another window's `LiveState.TurningOn` shows as the busy chip `Turning on…` and hides "Make it live".
- `liveLayoutHintDismissed` is keyed by `Device.serialNo` (`ro.serialno`) when known, else the adb serial, so a Wi-Fi phone's hint stays dismissed; existing entries keep working.
- `sheetOpensWithMotion` also asserts `early > 0`.
