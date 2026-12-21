package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PerfParsersTest {
    private fun res(name: String) = checkNotNull(javaClass.getResource("/perf/$name")) { name }.readText()

    private val header = "Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,InputEventId,HandleInputStart,AnimationStart," +
        "PerformTraversalsStart,DrawStart,FrameDeadline,FrameInterval,FrameStartTime,SyncQueued,SyncStart," +
        "IssueDrawCommandsStart,SwapBuffers,FrameCompleted,"

    /** A framestats row: [flags], vsync, input start and completed (ns); as on API 31, [interval] sits under FrameStartTime. */
    private fun row(flags: Int, vsync: Long, start: Long, done: Long, interval: Long = 16_666_666) =
        "$flags,1,$vsync,$vsync,0,$start,0,0,0,0,8072517101932,$interval,0,0,0,0,$done,"

    private fun stats(vararg rows: String, total: Int = rows.size) =
        "Total frames rendered: $total\n---PROFILEDATA---\n$header\n${rows.joinToString("\n")}\n---PROFILEDATA---\n"

    @Test
    fun framestatsReadsTheApi31Fixture() {
        val b = parseFramestats(res("gfxinfo-api31.txt"), afterVsyncNs = 0)
        assertEquals(119, b.frames.size)
        assertEquals(16.666666, b.intervalMs, 1e-6)
        val median = b.frames.map { it.ms }.sorted()[b.frames.size / 2]
        assertTrue(median in 9.0..9.5, "median $median")
        assertEquals(130, b.totalRendered)
        assertEquals(b.frames.sortedBy { it.vsyncNs }, b.frames)
    }

    @Test
    fun framestatsSkipsFramesAlreadySeen() {
        val all = parseFramestats(res("gfxinfo-api31.txt"), 0).frames
        assertEquals(19, parseFramestats(res("gfxinfo-api31.txt"), all[99].vsyncNs).frames.size)
    }

    @Test
    fun framestatsSkipsFlaggedFrames() {
        val b = parseFramestats(stats(row(0, 100, 1_000_000, 6_000_000), row(1, 200, 1_000_000, 6_000_000)), 0)
        assertEquals(listOf(100L), b.frames.map { it.vsyncNs })
    }

    @Test
    fun jankIsOverTheInterval() {
        val b = parseFramestats(
            stats(row(0, 100, 0, 7_000_000, interval = 8_333_333), row(0, 200, 0, 12_000_000, interval = 8_333_333)),
            0,
        )
        assertEquals(8.333333, b.intervalMs, 1e-6)
        assertEquals(listOf(false, true), b.frames.map { it.janky })
    }

    @Test
    fun noProfileDataIsEmpty() {
        val b = parseFramestats("Total frames rendered: 0\n", 0)
        assertEquals(emptyList(), b.frames)
        assertEquals(0, b.totalRendered)
    }

    @Test
    fun resumedPackageIsSettings() {
        assertEquals("com.android.settings", parseResumedPackage(res("activities-api31.txt")))
        assertNull(parseResumedPackage("nothing here"))
    }

    @Test
    fun pidsIncludeSubProcesses() {
        val ps = "  PID NAME\n 5512 com.android.settings\n 5600 com.android.settings:remote\n 7000 com.android.settingsx\n"
        assertEquals(listOf(5512, 5600), parsePids(ps, "com.android.settings"))
        assertEquals(listOf(5512), parsePids(res("ps-api31.txt"), "com.android.settings"))
    }

    @Test
    fun totalJiffiesSum() {
        assertEquals(3225910L, parseTotalJiffies("cpu  6003 788 10917 3203859 200 3697 446 0 0 0"))
    }

    @Test
    fun pidJiffies() {
        assertEquals(164L, parsePidJiffies(res("pidstat-api31.txt")))
        assertEquals(12L, parsePidJiffies("1 (a b) c) S 0 0 0 0 0 0 0 0 0 0 5 7 0 0"))
        assertNull(parsePidJiffies("garbage"))
    }

    @Test
    fun pssSumsProcesses() {
        assertEquals(44010L, parsePssKb(res("meminfo-api31.txt")))
        assertEquals(150L, parsePssKb("** MEMINFO in pid 1 [a] **\n TOTAL PSS:      100 TOTAL RSS: 9\n** MEMINFO in pid 2 [a:b] **\n TOTAL PSS:       50 TOTAL RSS: 9\n"))
        assertNull(parsePssKb("No process found for: x"))
    }
}
