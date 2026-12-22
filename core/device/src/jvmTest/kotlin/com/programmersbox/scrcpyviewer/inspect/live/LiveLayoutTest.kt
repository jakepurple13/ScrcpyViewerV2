package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveLayoutTest {
    private val phone = FakeLayoutPhone()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun live(readTimeoutMs: Long = LIVE_READ_TIMEOUT_MS) = LiveLayout(
        adb = phone, scope = scope, computer = { "Studio Mac" }, offOnDisconnect = { true }, appVersion = "1.35.0",
        readTimeoutMs = readTimeoutMs,
    )

    @AfterTest
    fun tearDown() {
        scope.cancel()
        phone.close()
    }

    private suspend fun measureMs(block: suspend () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    private fun timed(block: suspend () -> Unit): Long {
        val start = System.nanoTime()
        runBlocking { block() }
        return (System.nanoTime() - start) / 1_000_000
    }

    @Test
    fun resendingHelloCarriesTheNewDisconnectChoice(): Unit = runBlocking {
        var off = true
        val l = LiveLayout(phone, scope, { "Mac" }, { off }, "1.35.0")
        assertTrue(l.probe("S"))
        off = false
        assertTrue(l.sendOffOnDisconnect("S"))
        withTimeout(2_000) { while (phone.hellos.size < 2) kotlinx.coroutines.delay(10) }
        assertEquals(false, phone.hellos.last().offOnDisconnect)
        assertEquals(2, phone.hellos.size)
        assertIs<LiveState.On>(l.state("S"))
    }

    @Test
    fun resendingHelloWhenNotConnectedIsFalse(): Unit = runBlocking {
        assertFalse(live().sendOffOnDisconnect("S"))
        assertTrue(phone.hellos.isEmpty())
    }

    @Test
    fun probeSoonWaitsTenSecondsBetweenProbes(): Unit = runBlocking {
        phone.sayHello = false
        var now = 0L
        val l = LiveLayout(phone, scope, { "Mac" }, { true }, "1.35.0", clock = { now })
        assertFalse(l.probeSoon("S"))
        assertEquals(1, phone.forwards.size)
        now = 9_999
        assertFalse(l.probeSoon("S"))
        assertEquals(1, phone.forwards.size, "no probe inside the gap")
        now = LIVE_PROBE_GAP_MS
        assertFalse(l.probeSoon("S"))
        assertEquals(2, phone.forwards.size)
    }

    @Test
    fun probeSoonIsTrueAtOnceWhenOn(): Unit = runBlocking {
        val l = live()
        assertTrue(l.probe("S"))
        assertTrue(l.probeSoon("S"))
        assertEquals(1, phone.forwards.size)
    }

    /** A socket whose input counts single-byte read() calls. */
    private class CountingSocket(port: Int) : java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port) {
        val singleByteReads = java.util.concurrent.atomic.AtomicInteger()
        private val counted by lazy {
            object : java.io.FilterInputStream(super.getInputStream()) {
                override fun read(): Int = super.read().also { singleByteReads.incrementAndGet() }
            }
        }

        override fun getInputStream(): java.io.InputStream = counted
    }

    @Test
    fun closeDuringAProbeKeepsItOff(): Unit = runBlocking {
        phone.helloDelayMs = 500
        val l = live()
        val probing = async { l.probe("S") }
        withTimeout(2_000) { while (phone.hellos.isEmpty()) kotlinx.coroutines.delay(10) }
        l.close("S")
        assertFalse(probing.await(), "a probe that started before close() must not turn it On")
        assertEquals(LiveState.Off, l.state("S"))
        withTimeout(2_000) { while (phone.removed.isEmpty()) kotlinx.coroutines.delay(10) }
    }

    @Test
    fun aProbeCancelledWhileConnectingRemovesItsForward(): Unit = runBlocking {
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        val opened = java.util.concurrent.atomic.AtomicReference<java.net.Socket>()
        val l = LiveLayout(phone, scope, { "Mac" }, { true }, "1.35.0", connect = { port ->
            entered.complete(Unit)
            release.await()
            java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port).also(opened::set)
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

    @Test
    fun theShutdownHookIsAddedOnce() {
        val l = live()
        assertTrue(l.installShutdownHook())
        assertFalse(l.installShutdownHook())
    }

    @Test
    fun readsAreBuffered(): Unit = runBlocking {
        val socket = java.util.concurrent.atomic.AtomicReference<CountingSocket>()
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
        kotlinx.coroutines.delay(100)
        phone.sendRaw("""{"type":"FromTheFuture","x":1}""")
        phone.sendRaw("not json")
        phone.sendChanged(42)
        assertEquals(42L, change.await())
        assertIs<LiveState.On>(l.state("S"))
        assertEquals(FakeLayoutPhone.XML, l.dump("S"))
    }

    @Test
    fun aCancelledTurnOnLeavesALiveConnectionOn(): Unit = runBlocking {
        // Another window connected while this one's turn on was still waiting: cancelling it must not mark the phone Off.
        phone.sayHello = false
        val l = live()
        val turning = launch(Dispatchers.IO) { l.turnOn("S") }
        withTimeout(2_000) { while (l.state("S") != LiveState.TurningOn) kotlinx.coroutines.delay(10) }
        phone.sayHello = true
        assertTrue(l.probe("S"))
        turning.cancel()
        turning.join()
        assertIs<LiveState.On>(l.state("S"))
        assertEquals(FakeLayoutPhone.XML, l.dump("S"))
    }

    @Test
    fun probeOfAConnectedPhoneRestoresAStaleOffState(): Unit = runBlocking {
        val l = live()
        assertTrue(l.probe("S"))
        l.setState("S", LiveState.Off)
        assertTrue(l.probe("S"))
        assertIs<LiveState.On>(l.state("S"))
    }

    @Test
    fun shutdownRemovesEveryForwardBeforeItReturns(): Unit = runBlocking {
        val l = live()
        assertTrue(l.probe("A"))
        assertTrue(l.probe("B"))
        // The app scope is already cancelled at exit: nothing launched there would run.
        scope.cancel()
        l.shutdownBlocking()
        assertEquals(2, phone.removed.size, phone.removed.toString())
        assertEquals(LiveState.Off, l.state("A"))
    }

    @Test
    fun aReadThatTimesOutDropsTheConnection(): Unit = runBlocking {
        phone.answer = { null }
        val l = live(readTimeoutMs = 300)
        assertTrue(l.probe("S"))
        assertNull(l.dump("S"))
        assertEquals(LiveState.Off, l.state("S"), "a hung reader would add its timeout to every later read")
        val start = System.nanoTime()
        assertNull(l.dump("S"))
        assertTrue((System.nanoTime() - start) / 1_000_000 < 100, "the next read goes straight to the fallback")
        assertEquals(1, phone.dumps.size)
    }

    @Test
    fun aCloseDuringTurnOnEndsOffNotBlocked(): Unit = runBlocking {
        // The phone leaves (or live is turned off) while turn on waits for the service: Off, not "didn't allow it".
        phone.shellAnswer = { "" }
        val l = live()
        val result = async { l.turnOn("S") }
        withTimeout(2_000) { while (phone.shells.none { it.startsWith("settings put") }) kotlinx.coroutines.delay(10) }
        l.close("S")
        val ms = measureMs { assertEquals(LiveState.Off, result.await()) }
        assertTrue(ms < 1_000, "stops at once: $ms ms")
        assertEquals(LiveState.Off, l.state("S"))
    }

    @Test
    fun aCloseBetweenTheReadAndTheDropForgetsThePhone() {
        // drop() from the read loop and close() race: a phone closed on purpose must never stay marked lost.
        val l = live()
        runBlocking { assertTrue(l.probe("S")) }
        l.closeRaceHook = { l.close("S") }
        phone.drop()
        runBlocking { withTimeout(2_000) { while (l.state("S") != LiveState.Off) kotlinx.coroutines.delay(10) } }
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.delay(100) }
        assertFalse(l.isLost("S"), "closed on purpose: no reconnect")
    }

    @Test
    fun aHelloFromAnAppThatIsNotOurServiceIsIgnored(): Unit = runBlocking {
        // Another app holds the socket name while our service is off: it says Hello, but the setting doesn't list us.
        phone.shellAnswer = { if (it.startsWith("settings get")) "com.google.android.marvin.talkback/.TalkBackService" else "" }
        val l = live()
        assertFalse(l.probe("S"))
        assertEquals(LiveState.Off, l.state("S"))
        assertTrue(phone.hellos.isEmpty(), "never connected to it")
    }

    @Test
    fun theComputerNameIsReadOffTheCallersThread(): Unit = runBlocking {
        val caller = Thread.currentThread()
        var readOn: Thread? = null
        val l = LiveLayout(phone, scope, { readOn = Thread.currentThread(); "Mac" }, { true }, "1.35.0")
        assertTrue(l.probe("S"))
        assertTrue(readOn != null && readOn !== caller, "a slow host name lookup must not block the caller (the UI thread at start)")
    }

    @Test
    fun probeTurnsOnWhenThePhoneSaysHello(): Unit = runBlocking {
        val l = live()
        assertTrue(l.probe("S"))
        assertIs<LiveState.On>(l.state("S"))
    }

    @Test
    fun probeOfASilentSocketStaysOffWithin3s() {
        phone.sayHello = false
        phone.silent = true
        val l = live()
        val ms = timed { assertFalse(l.probe("S")) }
        assertTrue(ms < 4_000, "took $ms ms")
        assertEquals(LiveState.Off, l.state("S"))
        runBlocking { withTimeout(2_000) { while (phone.removed.isEmpty()) kotlinx.coroutines.delay(20) } }
    }

    @Test
    fun probeWithTheServiceOffAnswersAtOnce() {
        // adb accepts the forward, then closes it: no 3 s wait.
        phone.sayHello = false
        val l = live()
        val ms = timed { assertFalse(l.probe("S")) }
        assertTrue(ms < 1_000, "took $ms ms")
    }

    @Test
    fun helloCarriesComputerAndFlag(): Unit = runBlocking {
        live().probe("S")
        assertEquals(LayoutMessage.Hello("1.35.0", "Studio Mac", offOnDisconnect = true), phone.hellos.single())
    }

    @Test
    fun dumpReturnsTheXml(): Unit = runBlocking {
        val l = live()
        l.probe("S")
        assertEquals(FakeLayoutPhone.XML, l.dump("S"))
        val on = assertIs<LiveState.On>(l.state("S"))
        assertEquals(1, on.reads)
        assertTrue(on.lastReadMs != null)
    }

    @Test
    fun dumpFailedGivesNull(): Unit = runBlocking {
        phone.answer = { LayoutMessage.DumpFailed(it.id, "null root node") }
        val l = live()
        l.probe("S")
        assertNull(l.dump("S"))
        assertIs<LiveState.On>(l.state("S"))
    }

    @Test
    fun concurrentReadsGetTheirOwnAnswers(): Unit = runBlocking {
        phone.holdDumps = 2
        phone.answer = { LayoutMessage.DumpResult(it.id, "xml ${it.id}") }
        val l = live()
        l.probe("S")
        val a = async { l.dump("S") }
        val b = async { l.dump("S") }
        val got = listOf(a.await(), b.await())
        val ids = phone.dumps.map { it.id }
        assertEquals(ids.map { "xml $it" }.toSet(), got.toSet())
        assertTrue(got[0] != got[1])
    }

    @Test
    fun aConnectionThatDiesMidReadFallsBackWithin3s() {
        phone.answer = { phone.drop(); null }
        val l = live()
        runBlocking { l.probe("S") }
        val ms = timed { assertNull(l.dump("S")) }
        assertTrue(ms < 4_000, "took $ms ms")
        runBlocking { withTimeout(2_000) { l.states.first { it["S"] == null || it["S"] == LiveState.Off } } }
        runBlocking { withTimeout(2_000) { while (phone.removed.isEmpty()) kotlinx.coroutines.delay(20) } }
    }

    @Test
    fun aPhoneThatNeverAnswersAReadTimesOut() {
        phone.answer = { null }
        val l = live(readTimeoutMs = 300)
        runBlocking { l.probe("S") }
        val ms = timed { assertNull(l.dump("S")) }
        assertTrue(ms in 250..2_000, "took $ms ms")
    }

    @Test
    fun changesAreRouted(): Unit = runBlocking {
        val l = live()
        l.probe("S")
        val next = async { withTimeout(2_000) { l.changes("S").first() } }
        kotlinx.coroutines.delay(100)
        phone.sendChanged(1234)
        assertEquals(1234, next.await())
    }

    @Test
    fun dumpWhenOffSendsNothing(): Unit = runBlocking {
        assertNull(live().dump("S"))
        assertTrue(phone.dumps.isEmpty())
    }
}
