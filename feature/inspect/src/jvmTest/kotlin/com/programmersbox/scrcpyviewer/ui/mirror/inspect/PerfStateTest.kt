package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PerfStateTest {
    private val phone = FakePerfPhone()
    private fun res(name: String) = perfRes(name)

    private fun TestScope.settle(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.on(): InspectState {
        val s = InspectState(
            "s", object : TreeSource {
                override suspend fun read(serial: String) = ScreenTree(emptyList())
            }, backgroundScope, {
                if (it.startsWith("dumpsys meminfo")) kotlinx.coroutines.delay(phone.memoryMs)
                phone.shell(it)
            }, clock = { testScheduler.currentTime },
        )
        s.setOn(InspectTool.Performance, true)
        runCurrent()
        return s
    }

    @Test
    fun readsAppFramesCpuAndMemory() = runTest {
        val s = on()
        settle(1_000)
        val r = assertNotNull(s.perf.reading.value)
        assertEquals("com.android.settings", r.app)
        assertEquals(42, r.memMb)
        assertEquals(16.666666, r.intervalMs, 1e-6)
        assertEquals(48, r.frames.size)
    }

    @Test
    fun cpuIsTheShareOfThePhone() = runTest {
        val s = on()
        assertNull(s.perf.reading.value?.cpuPct)
        phone.pids[5512] = 110
        phone.total = 1_100
        settle(500)
        assertEquals(10.0, s.perf.reading.value?.cpuPct!!, 1e-9)
    }

    @Test
    fun fpsCountsNewFramesOnly() = runTest {
        phone.gfx = { framestats(1L..30L) }
        val s = on()
        phone.gfx = { framestats(1L..60L) }
        settle(500)
        assertEquals(60, s.perf.reading.value?.fps)
    }

    @Test
    fun idleAppIsZeroNotNoData() = runTest {
        phone.gfx = { framestats(1L..30L, total = 130) }
        val s = on()
        settle(500)
        val r = assertNotNull(s.perf.reading.value)
        assertEquals(0, r.fps)
        assertEquals(false, r.noFrameData)
    }

    @Test
    fun noFramesEverIsNoFrameData() = runTest {
        phone.gfx = { "Total frames rendered: 0\n" }
        val s = on()
        phone.pids[5512] = 110
        phone.total = 1_100
        settle(500)
        val r = assertNotNull(s.perf.reading.value)
        assertTrue(r.noFrameData)
        assertNull(r.fps)
        assertNull(r.jankPct)
        assertNotNull(r.cpuPct)
    }

    @Test
    fun homeScreenIsNothingInFront() = runTest {
        phone.pkg = phone.home
        val s = on()
        assertNull(assertNotNull(s.perf.reading.value).app)
        assertTrue(phone.calls.none { it.startsWith("dumpsys gfxinfo") })
    }

    @Test
    fun appChangeResetsBaselines() = runTest {
        val s = on()
        phone.pids[5512] = 110
        phone.total = 1_100
        settle(500)
        assertNotNull(s.perf.reading.value?.cpuPct)
        phone.pkg = "com.example.other"
        phone.gfx = { if (it == "com.example.other") framestats(1L..5L) else res("gfxinfo-api31.txt") }
        settle(1_500) // tick 4 at 2 s re-reads the app in front
        val r = assertNotNull(s.perf.reading.value)
        assertEquals("com.example.other", r.app)
        assertEquals(5, r.frames.size)
        assertNull(r.cpuPct)
    }

    @Test
    fun deadPidGivesNoNegativeCpu() = runTest {
        phone.pids[6000] = 5_000
        val s = on()
        phone.deadStat += 6000
        phone.total = 1_100
        settle(500)
        val cpu = assertNotNull(s.perf.reading.value?.cpuPct)
        assertTrue(cpu >= 0.0, "cpu $cpu")
    }

    @Test
    fun shellErrorKeepsLastReading() = runTest {
        val s = on()
        val before = assertNotNull(s.perf.reading.value)
        phone.failGfx = true
        settle(500)
        val failed = assertNotNull(s.perf.reading.value)
        assertTrue(failed.stale)
        assertEquals(before.app, failed.app)
        assertEquals(before.memMb, failed.memMb)
        phone.failGfx = false
        settle(500)
        assertEquals(false, s.perf.reading.value?.stale)
    }

    @Test
    fun noKnownProcessDoesNotHang() = runTest {
        phone.pids.clear()
        val s = on()
        settle(1_000)
        val r = assertNotNull(s.perf.reading.value)
        assertEquals(false, r.stale)
        assertNotNull(r.fps)
        assertNull(r.cpuPct)
    }

    @Test
    fun deadProcessIsUnknownCpuNotZero() = runTest {
        val s = on()
        phone.deadStat += 5512
        phone.total = 1_100
        settle(500)
        assertNull(s.perf.reading.value?.cpuPct)
    }

    @Test
    fun jankIsOverRecentFramesOnly() = runTest {
        phone.gfx = { framestats(1L..10L) }
        val s = on()
        phone.gfx = { framestats(1L..40L, ms = 30) }
        settle(500)
        assertEquals(100.0, s.perf.reading.value?.jankPct!!, 1e-9)
        settle(2_000) // four ticks with no new frames: the janky ones leave the window
        val r = assertNotNull(s.perf.reading.value)
        assertEquals(0, r.fps)
        assertEquals(0.0, r.jankPct!!, 1e-9)
        assertEquals(40, r.frames.size) // the chart still shows them
    }

    @Test
    fun launchHistoryIsNotJank() = runTest {
        phone.gfx = { framestats(1L..40L, ms = 30) }
        val s = on()
        assertNull(s.perf.reading.value?.jankPct)
        settle(500)
        assertEquals(0.0, s.perf.reading.value?.jankPct!!, 1e-9)
    }

    @Test
    fun slowMemoryReadDoesNotDelayFrames() = runTest {
        phone.memoryMs = 3_000
        on()
        settle(2_000)
        assertTrue(phone.calls.count { it.startsWith("dumpsys gfxinfo") } >= 4, phone.calls.toString())
    }

    @Test
    fun firstReadFailingIsStaleNotBlank() = runTest {
        phone.failGfx = true
        val s = on()
        val r = assertNotNull(s.perf.reading.value)
        assertTrue(r.stale)
        assertEquals("com.android.settings", r.app)
    }

    @Test
    fun memoryEveryFiveSeconds() = runTest {
        on()
        settle(5_000)
        assertEquals(2, phone.calls.count { it.startsWith("dumpsys meminfo") })
    }

    @Test
    fun offStopsReadingAndResetsHud() = runTest {
        val s = on()
        s.perf.hud.value = HudMode.Graph
        s.perf.corner.value = HudCorner.TopLeft
        s.setOn(InspectTool.Performance, false)
        val n = phone.calls.size
        settle(2_000)
        assertEquals(n, phone.calls.size)
        assertNull(s.perf.reading.value)
        assertEquals(HudMode.Compact, s.perf.hud.value)
        assertEquals(HudCorner.TopRight, s.perf.corner.value)
    }
}
