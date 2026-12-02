package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GraphicsTest {
    private val dir: Path = createTempDirectory("graphics-test")

    // Each read gets its own zip: the cache is keyed by path and modified time, which two quick writes can share.
    private var reads = 0

    /** [services] in the plain DUMPSYS section; [critical], when given, in a DUMPSYS CRITICAL section after it. */
    private fun read(services: String, critical: String? = null): GraphicsData? {
        val text = "== dumpstate: 2026-12-01 04:06:31\n\n" +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" + services +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n" +
            (critical?.let {
                "------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------\n" + it +
                    "------ 0.1s was the duration of 'DUMPSYS CRITICAL' ------\n"
            } ?: "")
        val zip = writeFixtureZip(dir.resolve("r${reads++}.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        var data: GraphicsData? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { data = readGraphics(it) } }
        return data
    }

    // Lines from the NUU report: the app's stats, then the same stats again for its window.
    private val nuuGfx = "-------------------------------------------------------------------------------\n" +
        "DUMP OF SERVICE gfxinfo:\n" +
        "Applications Graphics Acceleration Info:\n" +
        "Uptime: 61759153 Realtime: 76922770\n\n" +
        "** Graphics info for pid 11960 [com.gabb.services] **\n\n" +
        "Stats since: 36034274071223ns\n" +
        "Total frames rendered: 216\n" +
        "Janky frames: 78 (36.11%)\n" +
        "Janky frames (legacy): 101 (46.76%)\n" +
        "50th percentile: 15ms\n\n" +
        "Profile data in ms:\n\n" +
        "\tcom.gabb.services/com.gabb.services.Main/android.view.ViewRootImpl@a6a1bce (visibility=0)\n" +
        "Window: com.gabb.services/com.gabb.services.Main\n" +
        "Stats since: 15247271444445ns\n" +
        "Total frames rendered: 900\n" +
        "Janky frames: 300 (33.33%)\n\n" +
        "** Graphics info for pid 15351 [com.gabb.packageupdater] **\n\n" +
        "** Graphics info for pid 11629 [com.programmersbox.animeworld] **\n\n" +
        "Total frames rendered: 8859\n" +
        "Janky frames: 124 (1.40%)\n" +
        "** Graphics info for pid 22120 [com.android.settings] **\n\n" +
        "Total frames rendered: 18\n" +
        "Janky frames: 8 (44.44%)\n"

    // Lines from the Galaxy A15 report.
    private val a15Gfx = "-------------------------------------------------------------------------------\n" +
        "DUMP OF SERVICE gfxinfo:\n" +
        "Service host process PID: 1886\n" +
        "Applications Graphics Acceleration Info:\n\n" +
        "** Graphics info for pid 3331 [com.sec.android.app.launcher] **\n\n" +
        "Stats since: 978371931308465ns\n" +
        "Total frames rendered: 122\n" +
        "Janky frames: 15 (12.30%)\n" +
        "Janky frames (legacy): 44 (36.07%)\n" +
        "Window: com.sec.android.app.launcher/com.sec.android.app.launcher.activities.LauncherActivity\n" +
        "Total frames rendered: 87923\n" +
        "Janky frames: 2026 (2.30%)\n"

    private val nuuDisplay = "-------------------------------------------------------------------------------\n" +
        "DUMP OF SERVICE display:\n" +
        "DISPLAY MANAGER (dumpsys display)\n" +
        "  DisplayDeviceInfo{\"Built-in Screen\": uniqueId=\"local:0\", 720 x 1560, modeId 1, defaultModeId 1, " +
        "supportedModes [{id=1, width=720, height=1560, fps=60.0, alternativeRefreshRates=[]}], colorMode 0, " +
        "supportedColorModes [0], density 320, state ON, FLAG_DEFAULT_DISPLAY}\n"

    private val a15Display = "-------------------------------------------------------------------------------\n" +
        "DUMP OF SERVICE CRITICAL display:\n" +
        "  DisplayDeviceInfo{\"Built-in Screen\": uniqueId=\"local:4627039422300187648\", 1080 x 2340, modeId 1, " +
        "renderFrameRate 90.0, supportedRefreshRates [90.0, 60.0], defaultModeId 1, userPreferredModeId -1, " +
        "supportedModes [{id=1, parentModeId=-1, flags=, width=1080, height=2340, fps=90.0, vsync=90.0, " +
        "alternativeRefreshRates=[60.0], supportedHdrTypes=[]}, {id=2, parentModeId=-1, flags=, width=1080, " +
        "height=2340, fps=60.0, vsync=60.0, alternativeRefreshRates=[90.0], supportedHdrTypes=[]}], colorMode 0, " +
        "state ON}\n"

    @Test
    fun nuuJankAndDisplay() {
        val d = assertNotNull(read(nuuGfx + nuuDisplay))
        val services = d.apps.single { it.pkg == "com.gabb.services" }
        assertEquals(AppJank("com.gabb.services", 11960, 216, 78, 36.11), services)
        assertEquals(listOf("com.gabb.services", "com.programmersbox.animeworld", "com.android.settings"), d.apps.map { it.pkg }, "pids without stats are left out")
        assertEquals(listOf(DisplayInfo("Built-in Screen", 720, 1560, listOf(60.0))), d.displays)
    }

    @Test
    fun a15LauncherAndModes() {
        val d = assertNotNull(read(a15Gfx + a15Display))
        assertEquals(listOf(AppJank("com.sec.android.app.launcher", 3331, 122, 15, 12.30)), d.apps)
        assertEquals(listOf(DisplayInfo("Built-in Screen", 1080, 2340, listOf(60.0, 90.0))), d.displays, "distinct fps, lowest first")
    }

    @Test
    fun repeatedStatsTakeTheFirstPair() {
        val d = assertNotNull(read(nuuGfx))
        val s = d.apps.single { it.pid == 11960 }
        assertEquals(216, s.frames)
        assertEquals(78, s.janky)
        assertEquals(emptyList(), d.displays)
    }

    @Test
    fun zeroFrameProcessStatsFallBackToTheBusiestWindow() {
        // The A15 report: com.gabb.child's own stats are empty, its window's are not.
        val gfx = "DUMP OF SERVICE gfxinfo:\n" +
            "** Graphics info for pid 24898 [com.gabb.child] **\n\n" +
            "Total frames rendered: 0\n" +
            "Janky frames: 0 (0.00%)\n" +
            "Window: com.gabb.child/com.gabb.child.Small\n" +
            "Total frames rendered: 12\n" +
            "Janky frames: 6 (50.00%)\n" +
            "Window: com.gabb.child/com.gabb.child.MainActivity\n" +
            "Total frames rendered: 149\n" +
            "Janky frames: 58 (38.93%)\n" +
            "** Graphics info for pid 2133 [com.android.inputmethod.latin] **\n" +
            "Total frames rendered: 0\n" +
            "Janky frames: 0 (0.00%)\n" +
            "Window: com.android.inputmethod.latin/InputMethod\n" +
            "Total frames rendered: 0\n" +
            "Janky frames: 0 (0.00%)\n"
        val d = assertNotNull(read(gfx))
        assertEquals(AppJank("com.gabb.child", 24898, 149, 58, 38.93), d.apps[0], "the window with the most frames")
        assertEquals(AppJank("com.android.inputmethod.latin", 2133, 0, 0, 0.0), d.apps[1], "no window rendered either: kept at 0")
    }

    @Test
    fun nonZeroProcessStatsWinOverWindows() {
        // The NUU launcher: its own 139 of 1100, not its window's 249 of 1851.
        val gfx = "DUMP OF SERVICE gfxinfo:\n" +
            "** Graphics info for pid 2272 [com.gabb.launcherphone] **\n" +
            "Total frames rendered: 1100\n" +
            "Janky frames: 139 (12.64%)\n" +
            "Window: com.gabb.launcherphone/app.lawnchair.LawnchairLauncher\n" +
            "Total frames rendered: 1851\n" +
            "Janky frames: 249 (13.45%)\n"
        val d = assertNotNull(read(gfx))
        assertEquals(listOf(AppJank("com.gabb.launcherphone", 2272, 1100, 139, 12.64)), d.apps)
    }

    @Test
    fun aPidInTwoPriorityBlocksTakesTheLaterBlock() {
        val critical = "DUMP OF SERVICE CRITICAL gfxinfo:\n" +
            "** Graphics info for pid 3331 [com.sec.android.app.launcher] **\n" +
            "Total frames rendered: 122\nJanky frames: 15 (12.30%)\n"
        val normal = "DUMP OF SERVICE gfxinfo:\n" +
            "** Graphics info for pid 3331 [com.sec.android.app.launcher] **\n" +
            "Total frames rendered: 500\nJanky frames: 50 (10.00%)\n" +
            "** Graphics info for pid 19262 [com.google.android.googlequicksearchbox:googleapp] **\n" +
            "Total frames rendered: 445\nJanky frames: 88 (19.78%)\n"
        val d = assertNotNull(read(normal, critical))
        assertEquals(
            listOf(3331 to 500L, 19262 to 445L), d.apps.map { it.pid to it.frames },
            "once per pid, in CRITICAL-first order, with the later (NORMAL) block's stats",
        )
    }

    @Test
    fun displayOnly() {
        val d = assertNotNull(read(nuuDisplay))
        assertEquals(emptyList(), d.apps)
        assertEquals(1, d.displays.size)
    }

    @Test
    fun neitherSourceIsNull() {
        assertNull(read("DUMP OF SERVICE battery:\n  level: 74\n"))
        assertNull(read("DUMP OF SERVICE gfxinfo:\n** Graphics info for pid 1 [a.b] **\n"), "no stats, no display")
    }
}
