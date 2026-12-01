package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.RunningData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineLane
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReportSearchTest {
    private val dir: Path = createTempDirectory("report-search")

    private val main = """
        == dumpstate: 2026-11-30 11:50:00
        ------ SYSTEM PROPERTIES (getprop) ------
        [ro.product.model]: [SM-A156U1]
        [ro.build.version.sdk]: [34]
        ------ 0.010s was the duration of 'SYSTEM PROPERTIES' ------
        ------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------
        --------- beginning of main
        11-30 11:00:00.000 10231 100 100 I Foo: opening CartFragment
        --------- beginning of crash
        11-30 11:38:02.114 10231 18244 18244 E AndroidRuntime: FATAL EXCEPTION: main
        11-30 11:38:02.114 10231 18244 18244 E AndroidRuntime: Process: com.example.shop, PID: 18244
        11-30 11:38:02.114 10231 18244 18244 E AndroidRuntime: java.lang.IllegalStateException: Fragment CartFragment not attached to a context.
        11-30 11:38:02.114 10231 18244 18244 E AndroidRuntime: 	at com.example.shop.CartFragment.onResume(CartFragment.kt:141)
        ------ 0.050s was the duration of 'SYSTEM LOG' ------
        ------ DUMPSYS (dumpsys -t 60) ------
        -------------------------------------------------------------------------------
        DUMP OF SERVICE window:
          mCurrentFocus=Window{abc u0 zebrawindowonly}
        -------------------------------------------------------------------------------
        DUMP OF SERVICE batterystats:
          Wake lock 1000 *job*/com.example.shop/SyncWorkerOnly: 1m 2s realtime
        -------------------------------------------------------------------------------
        DUMP OF SERVICE alarm:
          RTC_WAKEUP #0: Alarm{1 type 0 com.example.shop}
        -------------------------------------------------------------------------------
        DUMP OF SERVICE meminfo:
          Total RAM: 3,712,000K (status normal)
          cartfragment cache
        ------ 1.000s was the duration of 'DUMPSYS' ------
    """.trimIndent() + "\n"

    private fun zip(vararg extra: Pair<String, String>): Path = writeFixtureZip(
        dir.resolve("r.zip"),
        "main_entry.txt" to "m.txt",
        "m.txt" to main,
        "FS/data/anr/anr_2026-11-30-11-40-15-412" to "Cmd line: com.example.shop\nSubject: Input dispatching timed out\n",
        "FS/data/misc/cartfragment-notes.txt" to "x",
        *extra,
    )

    private suspend fun counts(
        query: String,
        withLog: Boolean = true,
        vararg extra: Pair<String, String>,
    ): Map<ReportSection, Int> =
        BugReportFile.open(zip(*extra), dir.resolve("cache")).use { f ->
            val log = if (withLog) ReportLog.build(f) else null
            try {
                searchCounts(f, log, query).toList().toMap()
            } finally {
                log?.close()
            }
        }

    @Test
    fun countsMatchesInCrashesAndLogcatButNotProperties() = runTest {
        val c = counts("cartfragment")
        assertEquals(1, c[ReportSection.Crashes], "the crash card")
        assertEquals(2, c[ReportSection.Logcat], "the info line and the folded crash entry")
        assertEquals(0, c[ReportSection.Properties] ?: 0)
        assertEquals(1, c[ReportSection.Memory], "meminfo is behind Memory")
        assertEquals(1, c[ReportSection.Files], "the zip entry name")
    }

    @Test
    fun healthCountsTheSlowestStepRow() = runTest {
        val log = "dumpstate_log.txt" to "Duration of 'Wait for DUMP TRACES': 7.48s\n"
        assertEquals(1, counts("dump traces", false, log)[ReportSection.Health], "the step's name")
        assertEquals(1, counts("slowest step", false, log)[ReportSection.Health], "the row's label")
        assertEquals(1, counts("7.48 s", false, log)[ReportSection.Health], "its seconds")
    }

    @Test
    fun logcatCountsWithoutABuiltLog() = runTest {
        val c = counts("CartFragment", withLog = false)
        assertTrue((c[ReportSection.Logcat] ?: 0) > 0, "log sections scanned as text")
    }

    @Test
    fun textInAnUnindexedDumpsysSectionCountsNowhere() = runTest {
        val c = counts("zebrawindowonly")
        assertTrue(c.values.all { it == 0 }, "no section counts: $c")
    }

    @Test
    fun aWakeLockOnlyInBatterystatsCountsUnderBatteryAndKeptAwake() = runTest {
        val c = counts("syncworkeronly")
        assertEquals(1, c[ReportSection.Battery])
        assertEquals(1, c[ReportSection.KeptAwake])
        assertEquals(1, counts("RTC_WAKEUP")[ReportSection.KeptAwake], "alarm is behind Kept awake too")
    }

    @Test
    fun aSectionThatFailsCountsZeroAndTheRestGoOn() = runTest {
        BugReportFile.open(zip(), dir.resolve("cache")).use { f ->
            // A closed log can't read its text: Logcat fails, the sections after it still count.
            val log = ReportLog.build(f).also { it.close() }
            val c = searchCounts(f, log, "cartfragment").toList().toMap()
            assertEquals(ReportSection.entries.toSet(), c.keys)
            assertEquals(0, c[ReportSection.Logcat])
            assertEquals(1, c[ReportSection.Memory])
            assertEquals(1, c[ReportSection.Files])
        }
    }

    @Test
    fun timelineCountsEventsByTitleOrDetail() = runTest {
        // Never built here: without a timeline it counts 0, however much the report holds.
        assertEquals(0, counts("not attached to a context")[ReportSection.Timeline], "no timeline given")
        BugReportFile.open(zip(), dir.resolve("cache")).use { f ->
            val given = TimelineData(
                listOf(
                    TimelineEvent(0, TimelineLane.Screen, "Screen on", ""),
                    TimelineEvent(1, TimelineLane.AppsEnded, "com.example.notes", "Killed (screen off)"),
                    TimelineEvent(2, TimelineLane.Battery, "Battery 80%", "On battery"),
                ),
                0, 2, emptyList(),
            )
            val c = searchCounts(f, null, "SCREEN", timeline = given).toList().toMap()
            assertEquals(2, c[ReportSection.Timeline], "the given timeline's titles and details, ignoring case")
            assertEquals(2, timelineMatches(given, "screen"))
        }
    }

    @Test
    fun propertiesCountKeysAndValues() = runTest {
        assertEquals(1, counts("sdk")[ReportSection.Properties])
        assertEquals(1, counts("A156")[ReportSection.Properties])
    }

    @Test
    fun runningCountsFactsAndWindowNames() = runTest {
        assertEquals(0, counts("launcher")[ReportSection.Running], "no running data given")
        val running = RunningData(
            "com.gabb.launcherphone", "app.lawnchair.LawnchairLauncher", 9, true, 3,
            listOf(
                WindowDump("d7780d0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher", null, "Empty window dump"),
                WindowDump("c96de9d com.android.systemui.ImageWallpaper", null, "Empty window dump"),
            ),
        )
        BugReportFile.open(zip(), dir.resolve("cache")).use { f ->
            val c = searchCounts(f, null, "LAUNCHER", running = running).toList().toMap()
            assertEquals(3, c[ReportSection.Running], "the package, the activity and one window name, ignoring case")
            assertEquals(1, runningMatches(running, "wallpaper"))
        }
    }

    @Test
    fun emptyQueryEmitsNothing() = runTest {
        assertEquals(emptyMap(), counts(""))
    }
}
