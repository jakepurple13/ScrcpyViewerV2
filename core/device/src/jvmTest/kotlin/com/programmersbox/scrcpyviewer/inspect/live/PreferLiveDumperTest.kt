package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import com.programmersbox.scrcpyviewer.inspect.ScreenDumper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

class PreferLiveDumperTest {
    private val phone = FakeLayoutPhone()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var now = 0L
    private val live = LiveLayout(phone, scope, { "Mac" }, { true }, "1.35.0", clock = { now })
    private val old = ScreenDumper { "uiautomator says hi" }
    private val dumper = PreferLiveDumper(live, old)

    @AfterTest
    fun tearDown() {
        scope.cancel()
        phone.close()
    }

    @Test
    fun offUsesUiautomator() = runBlocking {
        assertEquals("uiautomator says hi", dumper.dump("S"))
        assertEquals(0, phone.dumps.size)
    }

    @Test
    fun onUsesLive() = runBlocking {
        live.probe("S")
        assertEquals(FakeLayoutPhone.XML, dumper.dump("S"))
    }

    @Test
    fun liveNullFallsBack() = runBlocking {
        phone.answer = { LayoutMessage.DumpFailed(it.id, "null root node") }
        live.probe("S")
        assertEquals("uiautomator says hi", dumper.dump("S"))
    }

    @Test
    fun untrustedAnswersFallBack() = runBlocking {
        live.probe("S")
        listOf("hello", "<html><body/></html>", "<?xml version='1.0'?><screen/>").forEach { bad ->
            phone.answer = { LayoutMessage.DumpResult(it.id, bad) }
            assertEquals("uiautomator says hi", dumper.dump("S"), "for $bad")
        }
    }

    private suspend fun until(what: String, check: () -> Boolean) {
        try {
            withTimeout(3_000) { while (!check()) delay(20) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("never: $what", e)
        }
    }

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
    fun noReconnectWhileTheSnapshotRuns() = runBlocking {
        // uiautomator suppresses accessibility services while it runs: a probe then would be undone by this very read.
        var overlapped = false
        var before = 0
        val slow = ScreenDumper {
            delay(400)
            if (phone.forwards.size != before) overlapped = true
            "uiautomator says hi"
        }
        val d = PreferLiveDumper(live, slow)
        assertTrue(live.probe("S"))
        phone.drop()
        until("dropped") { live.state("S") == LiveState.Off }
        before = phone.forwards.size
        assertEquals("uiautomator says hi", d.dump("S"))
        assertTrue(!overlapped, "a probe ran during the snapshot")
        until("reconnected after it") { live.state("S") is LiveState.On }
    }

    @Test
    fun theReadDoesNotWaitOnTheReconnect() = runBlocking {
        assertTrue(live.probe("S"))
        phone.sayHello = false
        phone.silent = true // the reconnect hangs until the Hello timeout
        phone.drop()
        until("dropped") { live.state("S") == LiveState.Off }
        val ms = measureTimeMillis { assertEquals("uiautomator says hi", dumper.dump("S")) }
        assertTrue(ms < 500, "fell back at once: $ms ms")
    }

    @Test
    fun reconnectsWaitTheProbeGap() = runBlocking {
        assertTrue(live.probe("S"))
        phone.drop()
        until("dropped") { live.state("S") == LiveState.Off }
        phone.sayHello = false
        dumper.dump("S")
        until("one reconnect") { phone.forwards.size == 2 }
        now = 5_000
        dumper.dump("S")
        delay(LIVE_RECONNECT_DELAY_MS + 500)
        assertEquals(2, phone.forwards.size)
        now = LIVE_PROBE_GAP_MS
        dumper.dump("S")
        until("next reconnect") { phone.forwards.size == 3 }
    }

    @Test
    fun noReconnectAfterACloseOrWithTheServiceOff() = runBlocking {
        assertTrue(live.probe("S"))
        live.close("S")
        dumper.dump("S")
        delay(LIVE_RECONNECT_DELAY_MS + 500)
        assertEquals(1, phone.forwards.size, "closed on purpose: no reconnect")
        assertTrue(live.probe("S"))
        phone.drop()
        until("dropped") { live.state("S") == LiveState.Off }
        phone.shellAnswer = { "" } // turned off on the phone
        dumper.dump("S")
        until("probe saw it off") { phone.shells.size == 3 }
        now = 60_000
        dumper.dump("S")
        delay(LIVE_RECONNECT_DELAY_MS + 500)
        assertEquals(3, phone.shells.size, "the phone was forgotten")
    }
}
