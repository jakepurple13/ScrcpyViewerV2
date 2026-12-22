package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MeasurePerformanceTest {
    private val phone = FakePerfPhone()

    /** framestats for frames 1..[last], every 4th one 30 ms (janky), the rest 8 ms. */
    private fun drawn(last: Long) = buildString {
        append("Total frames rendered: $last\n---PROFILEDATA---\n")
        append("Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,InputEventId,HandleInputStart,AnimationStart,PerformTraversalsStart,DrawStart,FrameDeadline,FrameInterval,FrameStartTime,SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,\n")
        for (v in maxOf(1, last - 119)..last) {
            val start = v * 16_666_666
            val ms = if (v % 4 == 0L) 30 else 8
            append("0,1,$v,$v,0,$start,0,0,0,0,8072517101932,16666666,0,0,0,0,${start + ms * 1_000_000},\n")
        }
        append("---PROFILEDATA---\n")
    }

    private suspend fun TestScope.measure(seconds: Int) =
        measurePerformance(PerfProbe { phone.shell(it) }, seconds, clock = { testScheduler.currentTime })

    @Test
    fun measuresFramesCpuAndMemory() = runTest {
        // 60 frames a second, counted from the virtual clock.
        phone.gfx = { drawn(100 + testScheduler.currentTime * 60 / 1000) }
        phone.total = 1_000
        val w = measure(5)
        assertEquals("com.android.settings", w.app)
        assertEquals(60.0, assertNotNull(w.fps), 1.0)
        assertEquals(25.0, assertNotNull(w.jankPct), 1.0)
        assertEquals(30.0, assertNotNull(w.worstFrameMs), 1e-9)
        assertEquals(42, w.pssMb)
        assertEquals(16.666666, w.intervalMs, 1e-6)
        assertEquals(false, w.noFrameData)
    }

    @Test
    fun cpuIsTheShareOverTheWindow() = runTest {
        phone.gfx = { framestats(1L..10L) }
        phone.total = 1_000
        val probe = PerfProbe {
            // Each tick: 10 jiffies of 100 go to the app.
            if (it.startsWith("dumpsys gfxinfo")) {
                phone.total += 100
                phone.pids[5512] = phone.pids.getValue(5512) + 10
            }
            phone.shell(it)
        }
        val w = measurePerformance(probe, 2, clock = { testScheduler.currentTime })
        assertEquals(10.0, assertNotNull(w.cpuPct), 1e-9)
    }

    @Test
    fun nothingInFrontIsAnError() = runTest {
        phone.pkg = phone.home
        val e = assertFailsWith<PerfException> { measure(3) }
        assertEquals("Nothing to measure: no app is in front (the home screen or a locked phone)", e.message)
    }

    @Test
    fun appChangeDuringWindowIsAnError() = runTest {
        phone.gfx = { framestats(1L..10L) }
        val probe = PerfProbe {
            if (testScheduler.currentTime >= 1_500) phone.pkg = "com.example.other"
            phone.shell(it)
        }
        val e = assertFailsWith<PerfException> { measurePerformance(probe, 5, clock = { testScheduler.currentTime }) }
        assertTrue("changed" in e.message.orEmpty(), e.message)
        assertTrue("com.example.other" in e.message.orEmpty(), e.message)
    }

    @Test
    fun appChangeInTheLastTickIsAnError() = runTest {
        phone.gfx = { framestats(1L..10L) }
        // A 1 s window has only two ticks, so the periodic check never runs inside it.
        val probe = PerfProbe {
            if (testScheduler.currentTime >= 900) phone.pkg = "com.example.other"
            phone.shell(it)
        }
        val e = assertFailsWith<PerfException> { measurePerformance(probe, 1, clock = { testScheduler.currentTime }) }
        assertTrue("com.example.other" in e.message.orEmpty(), e.message)
    }

    @Test
    fun idleAppIsZeroFps() = runTest {
        phone.gfx = { framestats(1L..30L) }
        val w = measure(2)
        assertEquals(0.0, w.fps)
        assertEquals(0.0, w.jankPct)
        assertNull(w.worstFrameMs)
        assertEquals(false, w.noFrameData)
    }

    @Test
    fun neverDrewIsNoFrameData() = runTest {
        phone.gfx = { "Total frames rendered: 0\n" }
        val w = measure(2)
        assertTrue(w.noFrameData)
        assertNull(w.fps)
        assertNull(w.jankPct)
    }

    @Test
    fun secondsTiming() = runTest {
        phone.gfx = { framestats(1L..10L) }
        val start = testScheduler.currentTime
        measure(3)
        assertEquals(3_000.0, (testScheduler.currentTime - start).toDouble(), 500.0)
    }

    @Test
    fun aProcessRestartingKeepsMeasuring() = runTest {
        phone.gfx = { framestats(1L..10L) }
        val probe = PerfProbe {
            // The app restarts at 1 s with a new pid; the next front check (2 s) picks it up.
            if (testScheduler.currentTime >= 1_000 && 5512 in phone.pids) {
                phone.pids.remove(5512)
                phone.pids[6000] = 0
            }
            phone.shell(it)
        }
        val w = measurePerformance(probe, 3, clock = { testScheduler.currentTime })
        assertEquals("com.android.settings", w.app)
        assertNull(w.cpuPct) // no process was in both the first and last samples
    }

    // Android 10 and 11: framestats has no interval, so a 90 Hz phone is judged against its own refresh rate.
    @Test
    fun anOldAndroidsIntervalComesFromTheDisplay() = runTest {
        phone.displayDump = "DisplayDeviceInfo{1080 x 2400, modeId 2, defaultModeId 1, supportedModes [{id=1, width=1080, height=2400, fps=60.0}, {id=2, width=1080, height=2400, fps=90.0}]"
        phone.gfx = {
            val header = "Flags,IntendedVsync,Vsync,OldestInputEvent,NewestInputEvent,HandleInputStart,AnimationStart,PerformTraversalsStart,DrawStart,SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,"
            // 13 ms frames: fine at 60 Hz (16.7 ms), janky at 90 Hz (11.1 ms).
            val last = 100 + testScheduler.currentTime * 90 / 1000
            "Total frames rendered: $last\n---PROFILEDATA---\n$header\n" +
                (maxOf(1, last - 119)..last).joinToString("\n") { v -> "0,$v,$v,0,0,${v * 11_111_111},0,0,0,0,0,0,0,${v * 11_111_111 + 13_000_000}," } +
                "\n---PROFILEDATA---\n"
        }
        val w = measure(3)
        assertEquals(11.11, w.intervalMs, 0.01)
        assertEquals(100.0, assertNotNull(w.jankPct), 0.5)
        assertEquals(1, phone.calls.count { it.startsWith("dumpsys display") }, "read once")
    }

    @Test
    fun aFailedLauncherLookupIsRetriedAndGarbageIsNotTrusted() = runTest {
        val probe = PerfProbe { phone.shell(it) }
        phone.pkg = phone.home
        phone.homeAnswer = { error("device busy") }
        // The lookup failed: the launcher can't be told apart this time.
        assertEquals(phone.home, probe.front()?.pkg)
        // Not a component: an error line is no launcher, so it is asked again.
        phone.homeAnswer = { "No activity found\n" }
        assertEquals(phone.home, probe.front()?.pkg)
        phone.homeAnswer = { "priority=0 preferredOrder=0\n${phone.home}/.NexusLauncherActivity\n" }
        assertNull(probe.front(), "the launcher is the home screen, not an app")
        assertEquals(3, phone.calls.count { it.startsWith("cmd package") })
    }
}
