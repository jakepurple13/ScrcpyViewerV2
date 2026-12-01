package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.CpuData
import com.programmersbox.scrcpyviewer.bugreport.sections.CpuProcess
import com.programmersbox.scrcpyviewer.bugreport.sections.AppJank
import com.programmersbox.scrcpyviewer.bugreport.sections.GraphicsData
import com.programmersbox.scrcpyviewer.bugreport.sections.PowerData
import com.programmersbox.scrcpyviewer.bugreport.sections.WakeSource
import com.programmersbox.scrcpyviewer.bugreport.sections.BluetoothInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.CellInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.RadiosData
import com.programmersbox.scrcpyviewer.bugreport.sections.SetupData
import com.programmersbox.scrcpyviewer.bugreport.sections.UserEntry
import com.programmersbox.scrcpyviewer.bugreport.sections.WifiInfo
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
            // Timeline, What was running, CPU, Graphics, Power & Doze, Radios and Device setup are counted by the caller.
            assertEquals(
                ReportSection.entries.toSet() - ReportSection.Timeline - ReportSection.Running - ReportSection.Cpu -
                    ReportSection.Graphics - ReportSection.Power - ReportSection.Radios - ReportSection.Setup,
                c.keys,
            )
            assertEquals(0, c[ReportSection.Logcat])
            assertEquals(1, c[ReportSection.Memory])
            assertEquals(1, c[ReportSection.Files])
        }
    }

    @Test
    fun timelineCountsEventsByTitleOrDetail() = runTest {
        // Never counted by searchCounts: the caller counts the timeline it built once.
        assertEquals(null, counts("not attached to a context")[ReportSection.Timeline], "not emitted")
        val given = TimelineData(
            listOf(
                TimelineEvent(0, TimelineLane.Screen, "Screen on", ""),
                TimelineEvent(1, TimelineLane.AppsEnded, "com.example.notes", "Killed (screen off)"),
                TimelineEvent(2, TimelineLane.Battery, "Battery 80%", "On battery"),
            ),
            0, 2, emptyList(),
        )
        assertEquals(2, timelineMatches(given, "SCREEN"), "titles and details, ignoring case")
        assertEquals(1, timelineMatches(given, "battery 80"))
        assertEquals(0, timelineMatches(given, "crash"))
    }

    @Test
    fun propertiesCountKeysAndValues() = runTest {
        assertEquals(1, counts("sdk")[ReportSection.Properties])
        assertEquals(1, counts("A156")[ReportSection.Properties])
    }

    @Test
    fun runningCountsFactsAndWindowNames() = runTest {
        assertEquals(null, counts("launcher")[ReportSection.Running], "not emitted: the caller counts it")
        val running = RunningData(
            "com.gabb.launcherphone", "app.lawnchair.LawnchairLauncher", 9, true, 3,
            listOf(
                WindowDump("d7780d0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher", null, "Empty window dump"),
                WindowDump("c96de9d com.android.systemui.ImageWallpaper", null, "Empty window dump"),
            ),
        )
        assertEquals(3, runningMatches(running, "LAUNCHER"), "the package, the activity and one window name, ignoring case")
        assertEquals(1, runningMatches(running, "wallpaper"))
        assertEquals(0, runningMatches(running, "settings"))
    }

    @Test
    fun cpuCountsProcessNames() = runTest {
        assertEquals(null, counts("system_server")[ReportSection.Cpu], "not emitted: the caller counts it")
        val cpu = CpuData(
            Triple(1.0, 1.0, 1.0), 8, null,
            listOf(
                CpuProcess("system_server", 1202, 2.0, 0.9, 1.0),
                CpuProcess("com.android.systemui", 1399, 0.6, 0.5, 0.1),
                CpuProcess("com.android.phone", 1601, 0.3, 0.2, 0.0),
            ),
            null, null, null,
        )
        assertEquals(2, cpuMatches(cpu, "COM.ANDROID"), "process names, ignoring case")
        assertEquals(1, cpuMatches(cpu, "server"))
        assertEquals(0, cpuMatches(cpu, "launcher"))
    }

    @Test
    fun graphicsCountsAppPackages() = runTest {
        assertEquals(null, counts("launcher")[ReportSection.Graphics], "not emitted: the caller counts it")
        val graphics = GraphicsData(
            listOf(
                AppJank("com.sec.android.app.launcher", 3331, 122, 15, 12.30),
                AppJank("com.gabb.services", 11960, 216, 78, 36.11),
                AppJank("com.gabb.child", 24898, 0, 0, 0.0),
            ),
            emptyList(),
        )
        assertEquals(2, graphicsMatches(graphics, "COM.GABB"), "package names, ignoring case")
        assertEquals(1, graphicsMatches(graphics, "launcher"))
        assertEquals(0, graphicsMatches(graphics, "Built-in"), "display names are not counted")
    }

    @Test
    fun powerCountsWakeSources() = runTest {
        assertEquals(null, counts("wlan")[ReportSection.Power], "not emitted: the caller counts it")
        val power = PowerData(
            null, null, null, null, null, "Li-ion", null, null, "Awake", "ACTIVE", "ACTIVE", 0, 128,
            listOf(WakeSource("WLAN timeout", 44348, 15457972), WakeSource("WLAN main_thread", 34072, 128569), WakeSource("NETLINK", 7415, null)),
        )
        assertEquals(2, powerMatches(power, "wlan"), "wake source names, ignoring case")
        assertEquals(1, powerMatches(power, "netlink"))
        assertEquals(0, powerMatches(power, "Li-ion"), "facts are not counted")
    }

    @Test
    fun radiosCountsNamesNeverAddresses() = runTest {
        assertEquals(null, counts("netgear")[ReportSection.Radios], "not emitted: the caller counts it")
        val radios = RadiosData(
            WifiInfo("NETGEAR70", "24:e5:0f:2a:6d:f4", "42:96:96:99:65:ca", "192.168.86.134", -50, "Wi-Fi 5", 390, 390, 433, "COMPLETED"),
            CellInfo("Verizon Wireless", "IN_SERVICE", "IN_SERVICE", "LTE", -109, -93, 1),
            BluetoothInfo(true, "Galaxy A15 5G", listOf("Pixel Buds", "Galaxy Buds")),
        )
        assertEquals(1, radiosMatches(radios, "netgear"), "the Wi-Fi network, ignoring case")
        assertEquals(1, radiosMatches(radios, "verizon"))
        assertEquals(2, radiosMatches(radios, "galaxy"), "Bluetooth name and a paired device")
        for (address in listOf("24:e5", "42:96:96", "192.168", "86.134")) {
            assertEquals(0, radiosMatches(radios, address), "$address is never counted")
        }
    }

    @Test
    fun setupCountsPackagesTypesAndKeys() = runTest {
        assertEquals(null, counts("knox")[ReportSection.Setup], "not emitted: the caller counts it")
        val setup = SetupData(
            listOf(UserEntry(0, "Owner", "ADMIN|PRIMARY", true)), mapOf("com.google.work" to 1),
            "com.sds.emm.cloud.knox.samsung", emptyList(),
            listOf("com.sds.emm.cloud.knox.samsung", "com.samsung.android.knox.kpu"),
            listOf("com.sec.android.app.launcher"), listOf("com.samsung.android.honeyboard"),
            listOf("global/adb_enabled" to 5),
        )
        assertEquals(3, setupMatches(setup, "KNOX"), "device owner and admins, ignoring case")
        assertEquals(1, setupMatches(setup, "google.work"), "account types")
        assertEquals(1, setupMatches(setup, "adb_enabled"), "changed setting keys")
        assertEquals(1, setupMatches(setup, "honeyboard"))
        assertEquals(0, setupMatches(setup, "Owner"), "user roles are not counted")
    }

    @Test
    fun emptyQueryEmitsNothing() = runTest {
        assertEquals(emptyMap(), counts(""))
    }
}
