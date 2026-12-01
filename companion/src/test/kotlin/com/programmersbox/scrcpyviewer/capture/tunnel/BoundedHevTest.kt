package com.programmersbox.scrcpyviewer.capture.tunnel

import com.programmersbox.scrcpyviewer.capture.protocol.HEARTBEAT_TIMEOUT_MS
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoundedHevTest {
    /** A fake native boundary: start and stop block on [release] while [hangStart] / [hangStop] say so. */
    private class HangingHev(var hangStart: Boolean = false, var hangStop: Boolean = false) : HevControl {
        val release = CountDownLatch(1)
        val starts = AtomicInteger()
        val stops = AtomicInteger()
        var failStart = false
        @Volatile override var running = false
        override fun start(tunFd: Int, socksPort: Int, mtu: Int, password: String) {
            starts.incrementAndGet()
            if (hangStart) release.await()
            check(!failStart) { "already running" }
            running = true
        }
        override fun stop() {
            stops.incrementAndGet()
            if (hangStop) release.await()
            running = false
        }
    }

    private fun elapsed(block: () -> Unit): Long {
        val t0 = System.nanoTime()
        block()
        return (System.nanoTime() - t0) / 1_000_000
    }

    @Test
    fun `calls that return in time pass through`() {
        val fake = HangingHev()
        val hev = BoundedHev(fake, boundMs = 500)
        hev.start(5, 1080, 1500, "pw")
        assertTrue(hev.running)
        hev.stop()
        assertFalse(hev.running)
        assertFalse(hev.wedged)
        assertFalse(hev.stuck)
    }

    @Test
    fun `a failed start keeps its exception`() {
        val fake = HangingHev().apply { failStart = true }
        assertFailsWith<IllegalStateException> { BoundedHev(fake, boundMs = 500).start(5, 1080, 1500, "pw") }
    }

    @Test
    fun `a stop that hangs is given up after the bound`() {
        val fake = HangingHev(hangStop = true)
        val hev = BoundedHev(fake, boundMs = 200)
        hev.start(5, 1080, 1500, "pw")
        lateinit var e: HevHungException
        val ms = elapsed { e = assertFailsWith<HevHungException> { hev.stop() } }
        assertEquals("stop", e.op)
        assertTrue(ms in 200..1_000, "gave up after $ms ms")
        assertTrue(hev.wedged)
        assertTrue(hev.stuck)
        fake.release.countDown()
        assertTrue(hev.awaitUnstuck(1_000), "the stuck call returned")
        assertFalse(hev.stuck)
    }

    @Test
    fun `a start that hangs is given up after the bound`() {
        val fake = HangingHev(hangStart = true)
        val hev = BoundedHev(fake, boundMs = 200)
        lateinit var e: HevHungException
        val ms = elapsed { e = assertFailsWith<HevHungException> { hev.start(5, 1080, 1500, "pw") } }
        assertEquals("start", e.op)
        assertTrue(ms in 200..1_000, "gave up after $ms ms")
        assertTrue(hev.stuck)
        assertFalse(hev.awaitUnstuck(100))
        fake.release.countDown()
    }

    @Test
    fun `once wedged every call fails at once without reaching hev`() {
        val fake = HangingHev(hangStop = true)
        val hev = BoundedHev(fake, boundMs = 100)
        assertFailsWith<HevHungException> { hev.stop() }
        val ms = elapsed {
            assertFailsWith<HevHungException> { hev.stop() }
            assertFailsWith<HevHungException> { hev.start(5, 1080, 1500, "pw") }
        }
        assertTrue(ms < 100, "took $ms ms")
        assertEquals(1, fake.stops.get())
        assertEquals(0, fake.starts.get())
        fake.release.countDown()
    }

    @Test
    fun `after a hang the VPN closes, the desktop is told, and a still stuck process ends`() {
        val steps = mutableListOf<String>()
        val exited = afterHevHung(
            closeVpn = { steps += "close" },
            report = { steps += "report" },
            awaitUnstuck = { steps += "wait $it"; false },
            hevAlive = { false },
            graceMs = 300,
            exit = { steps += "exit" },
        )
        assertTrue(exited)
        assertEquals(listOf("close", "report", "wait 300", "exit"), steps)
    }

    @Test
    fun `a call that comes back within the grace keeps the process`() {
        val steps = mutableListOf<String>()
        val exited = afterHevHung(
            closeVpn = { steps += "close" },
            report = { steps += "report" },
            awaitUnstuck = { true },
            hevAlive = { false },
            graceMs = 1_000,
            exit = { steps += "exit" },
        )
        assertFalse(exited)
        assertEquals(listOf("close", "report"), steps)
    }

    @Test
    fun `a late start that returned within the grace still ends the process while hev runs`() {
        // hev would run on the tun fd the teardown closed (maybe reused), and a wedged hev cannot be stopped.
        val steps = mutableListOf<String>()
        val exited = afterHevHung(
            closeVpn = { steps += "close" },
            report = { steps += "report" },
            awaitUnstuck = { true },
            hevAlive = { true },
            graceMs = 1_000,
            exit = { steps += "exit" },
        )
        assertTrue(exited)
        assertEquals(listOf("close", "report", "exit"), steps)
    }

    @Test
    fun `a failing step does not keep a stuck process alive`() {
        val steps = mutableListOf<String>()
        afterHevHung(
            closeVpn = { error("close failed") },
            report = { error("socket gone") },
            awaitUnstuck = { false },
            hevAlive = { false },
            graceMs = 10,
            exit = { steps += "exit" },
        )
        assertEquals(listOf("exit"), steps)
    }

    @Test
    fun `the phone gets its network back within the watchdog`() {
        // The anti-goal: a stuck tunnel never leaves the phone without network longer than the 5 s watchdog.
        assertEquals(3_000L, HEV_CALL_BOUND_MS)
        assertTrue(HEV_CALL_BOUND_MS + HEV_HUNG_GRACE_MS < HEARTBEAT_TIMEOUT_MS)
    }
}
