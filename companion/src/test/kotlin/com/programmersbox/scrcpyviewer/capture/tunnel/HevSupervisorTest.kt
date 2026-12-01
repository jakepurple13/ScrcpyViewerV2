package com.programmersbox.scrcpyviewer.capture.tunnel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HevSupervisorTest {
    /** A fake hev: start number n (from 1) stays up when [survives] says so, else it ends at once. */
    private class FakeHev(val survives: (Int) -> Boolean) : HevControl {
        var starts = 0
        val fds = mutableListOf<Int>()
        override var running = false
        override fun start(tunFd: Int, socksPort: Int, mtu: Int, password: String) {
            starts++
            fds += tunFd
            running = survives(starts)
        }
        override fun stop() {
            running = false
        }
    }

    private fun supervisor(hev: FakeHev) = HevSupervisor(hev, settleMs = 200, sleep = {}, log = {})

    @Test
    fun `start succeeds when hev stays up`() {
        val hev = FakeHev { true }
        assertTrue(supervisor(hev).start(5, 1080, "pw"))
        assertEquals(1, hev.starts)
    }

    @Test
    fun `start retries once after hev ends at once`() {
        val flaky = FakeHev { it == 2 }
        assertTrue(supervisor(flaky).start(5, 1080, "pw"))
        assertEquals(2, flaky.starts)
        val dead = FakeHev { false }
        assertFalse(supervisor(dead).start(5, 1080, "pw"))
        assertEquals(2, dead.starts)
    }

    @Test
    fun `a running hev needs nothing`() {
        val hev = FakeHev { true }
        val s = supervisor(hev)
        s.start(5, 1080, "pw")
        assertTrue(s.ensureRunning(5, 1080, "pw"))
        assertEquals(1, hev.starts)
    }

    @Test
    fun `a hev that died later is restarted once on the same fd`() {
        val hev = FakeHev { true }
        val s = supervisor(hev)
        s.start(5, 1080, "pw")
        hev.running = false // died after the settle
        assertTrue(s.ensureRunning(5, 1080, "pw"))
        assertEquals(listOf(5, 5), hev.fds)
    }

    @Test
    fun `a hung start is not retried and not stopped`() {
        // A wedged native layer: a retry or a reaping stop would block again. The owner thread must hear at once.
        val hung = object : HevControl {
            var calls = 0
            override val running = false
            override fun start(tunFd: Int, socksPort: Int, mtu: Int, password: String) {
                calls++
                throw HevHungException("start")
            }
            override fun stop() {
                calls++
            }
        }
        assertFailsWith<HevHungException> { HevSupervisor(hung, settleMs = 200, sleep = {}, log = {}).start(5, 1080, "pw") }
        assertEquals(1, hung.calls)
    }

    @Test
    fun `a hung reaping stop inside a start is reported as a start hang`() {
        val hev = object : HevControl {
            override val running = false
            override fun start(tunFd: Int, socksPort: Int, mtu: Int, password: String) = Unit // ends at once
            override fun stop() = throw HevHungException("stop")
        }
        val e = assertFailsWith<HevHungException> { HevSupervisor(hev, settleMs = 0, sleep = {}, log = {}).start(5, 1080, "pw") }
        assertEquals("start", e.op)
    }

    @Test
    fun `stop goes to hev`() {
        val hev = FakeHev { true }
        val s = supervisor(hev)
        s.start(5, 1080, "pw")
        s.stop()
        assertFalse(hev.running)
    }

    @Test
    fun `a hev that will not come back fails the check after one restart`() {
        val hev = FakeHev { it == 1 }
        val s = supervisor(hev)
        s.start(5, 1080, "pw")
        hev.running = false
        assertFalse(s.ensureRunning(5, 1080, "pw"))
        assertEquals(2, hev.starts)
    }
}
