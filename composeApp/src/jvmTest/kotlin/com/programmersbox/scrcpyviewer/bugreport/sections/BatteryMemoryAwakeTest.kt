package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.bugreport.bugReportFixture
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AppFilter
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.matches
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BatteryMemoryAwakeTest {
    private val dir: Path = createTempDirectory("bma-test")
    private val cache: Path = dir.resolve("cache")

    private fun service(name: String, body: String) = "DUMP OF SERVICE $name:\n$body\n"

    private fun wrap(vararg services: String, log: String = ""): String =
        "== dumpstate: 2026-11-30 11:50:00\n\n" + log +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" + services.joinToString("") +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n"

    private fun zip(text: String): Path =
        writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)

    private val bs = service("batterystats", bugReportFixture("batterystats-sample.txt"))
    private val mem = service("meminfo", bugReportFixture("meminfo-sample.txt"))
    private val alarm = service("alarm", bugReportFixture("alarm-sample.txt"))
    private val other = service("battery", "  level: 50")

    private fun millis(h: Int, m: Int, s: Int = 0): Long =
        LocalDateTime.of(2026, 11, 30, h, m, s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun batteryHistoryShowsChargingThenUnplugged() = runTest {
        BugReportFile.open(zip(wrap(bs)), cache).use { f ->
            val b = assertNotNull(readBattery(f))
            val base = millis(8, 0)
            assertEquals(BatteryLevelPoint(base, 100, true), b.history.first())
            val p97 = b.history.first { it.level == 97 }
            assertEquals(base + (3600 + 23 * 60 + 45) * 1000L + 678, p97.atMillis)
            assertEquals(false, p97.charging)
            val last = b.history.last()
            assertEquals(81, last.level)
            assertEquals(false, last.charging)
            assertEquals(base + (2 * 3600 + 30 * 60) * 1000L, last.atMillis)
            assertEquals(base + 3600_000L, b.unpluggedAtMillis)
        }
    }

    private fun batteryHistory(vararg lines: String) = service(
        "batterystats",
        "Battery History (12% used, 3456 used of 4096KB, 100 strings using 5KB):\n" +
            "    0 (2) RESET:TIME: 2026-11-30-08-00-00\n" + lines.joinToString("\n") { "   $it" } + "\n",
    )

    @Test
    fun hottestTemperatureIsTheHighestTempInTenthsOfDegrees() = runTest {
        val text = batteryHistory(
            "+17m08s003ms (3) 100 a4001a18 temp=252 volt=4274",
            "+30m0s0ms (3) 099 a4001a18 temp=312 volt=4270",
            "+40m0s0ms (3) 098 a4001a18 temp=280 volt=4260",
        )
        BugReportFile.open(zip(wrap(text)), cache).use { f ->
            assertEquals(31.2, assertNotNull(readBattery(f)).maxTempC)
        }
    }

    @Test
    fun noTempInTheHistoryLeavesHottestAndScreenNull() = runTest {
        val text = batteryHistory("+10m0s0ms (3) 100 a4001a18 volt=4274", "+40m0s0ms (3) 099 a4001a18 volt=4270")
        BugReportFile.open(zip(wrap(text)), cache).use { f ->
            val b = assertNotNull(readBattery(f))
            assertNull(b.maxTempC)
            assertNull(b.screenOnMillis)
        }
    }

    @Test
    fun screenOnMillisAddsUpPlusAndMinusScreenStretches() = runTest {
        val text = batteryHistory(
            "+5m0s0ms (3) 100 a4001a18 temp=252",
            "+10m0s0ms (3) 100 a4001a18 +screen",
            "+40m0s0ms (3) 099 a4001a18 -screen",
        )
        BugReportFile.open(zip(wrap(text)), cache).use { f ->
            assertEquals(1_800_000L, assertNotNull(readBattery(f)).screenOnMillis)
        }
    }

    @Test
    fun aScreenStretchWithoutAnEndRunsToTheLastHistoryTime() = runTest {
        val text = batteryHistory(
            "+10m0s0ms (3) 100 a4001a18 +screen",
            "+25m0s0ms (3) 099 a4001a18 temp=250",
        )
        BugReportFile.open(zip(wrap(text)), cache).use { f ->
            assertEquals(15 * 60_000L, assertNotNull(readBattery(f)).screenOnMillis)
        }
    }

    @Test
    fun screenOnCountsOnlyTimeAfterUnplugging() = runTest {
        val text = batteryHistory(
            "+0m0s0ms (3) 100 status=charging plug=ac +screen",
            "+20m0s0ms (3) 100 status=discharging plug=none",
            "+50m0s0ms (3) 099 -screen",
        )
        BugReportFile.open(zip(wrap(text)), cache).use { f ->
            assertEquals(30 * 60_000L, assertNotNull(readBattery(f)).screenOnMillis)
        }
    }

    private val t0 = 1_764_489_600_000L

    @Test
    fun drainPerHourIsPercentLostOverTimeOnBattery() {
        val data = BatteryData(
            history = listOf(
                BatteryLevelPoint(t0 - 3_600_000L, 100, charging = true),
                BatteryLevelPoint(t0, 100, charging = false),
                BatteryLevelPoint(t0 + 2 * 3_600_000L, 90, charging = false),
            ),
            unpluggedAtMillis = t0, use = emptyList(),
        )
        val s = batterySummary(data, t0 + 2 * 3_600_000L)
        assertEquals(2 * 3_600_000L, s.onBatteryMillis)
        assertEquals(5.0, assertNotNull(s.drainPerHour), 0.001)
    }

    @Test
    fun drainIsNullUnderFifteenMinutesOnBattery() {
        val data = BatteryData(
            history = listOf(
                BatteryLevelPoint(t0, 100, charging = false),
                BatteryLevelPoint(t0 + 10 * 60_000L, 99, charging = false),
            ),
            unpluggedAtMillis = t0, use = emptyList(),
        )
        val s = batterySummary(data, t0 + 10 * 60_000L)
        assertEquals(10 * 60_000L, s.onBatteryMillis)
        assertNull(s.drainPerHour)
    }

    @Test
    fun replugEndsTheStretchWhenTakenWhileCharging() = runTest {
        // Unplugged at 08:20, replugged at 09:20, report taken at 11:50 on USB.
        val text = batteryHistory(
            "+0m0s0ms (3) 100 status=charging plug=usb",
            "+20m0s0ms (3) 100 status=discharging plug=none +screen",
            "+50m0s0ms (3) 095 -screen",
            "+1h10m0s0ms (3) 092 +screen",
            "+1h20m0s0ms (3) 090 status=charging plug=usb",
            "+2h0m0s0ms (3) 096 -screen",
        )
        BugReportFile.open(zip(wrap(text)), cache).use { f ->
            val b = assertNotNull(readBattery(f))
            assertEquals(millis(8, 20), b.unpluggedAtMillis)
            assertEquals(millis(9, 20), b.repluggedAtMillis)
            // 30 min, then 10 of the second stretch before the replug; the 40 min on the charger don't count.
            assertEquals(40 * 60_000L, b.screenOnMillis)
            val s = batterySummary(b, millis(11, 50))
            assertEquals(60 * 60_000L, s.onBatteryMillis)
            // The last reading on battery is 92 (the 90 comes with the replug): 8 % over the hour, not 4 % over 3.5 h.
            assertEquals(8.0, assertNotNull(s.drainPerHour), 0.001)
        }
    }

    @Test
    fun replugInDataEndsTheStretch() {
        val data = BatteryData(
            history = listOf(
                BatteryLevelPoint(t0, 100, charging = false),
                BatteryLevelPoint(t0 + 3_600_000L, 94, charging = false),
                BatteryLevelPoint(t0 + 2 * 3_600_000L, 90, charging = false),
                BatteryLevelPoint(t0 + 2 * 3_600_000L + 1, 90, charging = true),
                BatteryLevelPoint(t0 + 4 * 3_600_000L, 100, charging = true),
            ),
            unpluggedAtMillis = t0, use = emptyList(), repluggedAtMillis = t0 + 2 * 3_600_000L,
        )
        val s = batterySummary(data, t0 + 5 * 3_600_000L)
        assertEquals(2 * 3_600_000L, s.onBatteryMillis)
        assertEquals(5.0, assertNotNull(s.drainPerHour), 0.001)
    }

    @Test
    fun drainIsNullWhenTheLevelRose() {
        val data = BatteryData(
            history = listOf(
                BatteryLevelPoint(t0, 80, charging = false),
                BatteryLevelPoint(t0 + 3_600_000L, 83, charging = false),
            ),
            unpluggedAtMillis = t0, use = emptyList(),
        )
        val s = batterySummary(data, t0 + 3_600_000L)
        assertEquals(3_600_000L, s.onBatteryMillis)
        assertNull(s.drainPerHour)
    }

    @Test
    fun summaryIsNullWhereTheReportHasNoUnplugTime() {
        val s = batterySummary(BatteryData(emptyList(), null, emptyList(), maxTempC = 30.5), t0)
        assertNull(s.onBatteryMillis)
        assertNull(s.drainPerHour)
        assertEquals(30.5, s.maxTempC)
        assertNull(s.screenOnMillis)
    }

    @Test
    fun appFilterMatchesByTheKnownFlags() {
        fun app(system: Boolean?, debuggable: Boolean? = null) = AppInfo("a.b", null, null, null, null, debuggable, system)
        assertEquals(false, app(system = null).matches(AppFilter.User))
        assertEquals(false, app(system = null).matches(AppFilter.System))
        assertEquals(true, app(system = false).matches(AppFilter.User))
        assertEquals(true, app(system = true).matches(AppFilter.System))
        assertEquals(true, app(system = false, debuggable = true).matches(AppFilter.Debuggable))
        assertEquals(false, app(system = false, debuggable = null).matches(AppFilter.Debuggable))
        assertEquals(true, app(system = null).matches(AppFilter.All))
    }

    @Test
    fun batteryUseIsPercentOfTotalSortedDescending() = runTest {
        BugReportFile.open(zip(wrap(bs)), cache).use { f ->
            val use = assertNotNull(readBattery(f)).use
            assertEquals(listOf("u0a216", "u0a99", "Android system"), use.map { it.name })
            assertEquals(50.0, use[0].percent, 0.001)
            assertEquals(33.333, use[1].percent, 0.001)
            assertEquals(100.0, use.sumOf { it.percent }, 0.001)
        }
    }

    @Test
    fun memoryTopAndKills() = runTest {
        val logText = """
            ------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------
            --------- beginning of system
            11-30 11:20:00.000  1000   500   500 I lowmemorykiller: Kill 'com.google.android.youtube' (9031), uid 10188, oom_score_adj 900 to free 241MB
            11-30 11:21:00.000  1000   500   500 I lmkd: Kill 'com.example.old' (77), uid 10190, oom_score_adj 800 to free 2048kB rss, reason foo
            11-30 11:22:00.000  1000   500   500 I lmkd: Something else entirely
            11-30 11:23:00.000  1000   500   500 I Other: Kill 'nope' (1), uid 1, oom_score_adj 1 to free 5MB
            ------ 0.050s was the duration of 'SYSTEM LOG' ------

        """.trimIndent() + "\n"
        BugReportFile.open(zip(wrap(mem, log = logText)), cache).use { f ->
            ReportLog.build(f).use { log ->
                val m = assertNotNull(readMemory(f, log))
                assertEquals(3_800_000L, m.totalKb)
                assertEquals(1_200_000L, m.freeKb)
                assertEquals(ProcessMemory("system_server", 412_345L), m.top.first())
                assertEquals(m.top.sortedByDescending { it.pssKb }, m.top)
                assertEquals(4, m.top.size)
                assertEquals(
                    listOf(
                        MemoryKill(millis(11, 20), "com.google.android.youtube", 241 * 1024L),
                        MemoryKill(millis(11, 21), "com.example.old", 2048L),
                    ),
                    m.kills,
                )
            }
        }
    }

    @Test
    fun ramBreakdownParsesUsedCachedAndFree() = runTest {
        val body = """
            Total RAM: 3,800,000K (status normal)
             Free RAM: 1,444,928K (  994,708K cached pss +   398,164K cached kernel +    52,056K free)
             Used RAM: 1,522,294K (1,052,402K used pss +   469,892K kernel)
        """.trimIndent()
        BugReportFile.open(zip(wrap(service("meminfo", body))), cache).use { f ->
            ReportLog.build(f).use { log ->
                val m = assertNotNull(readMemory(f, log))
                assertEquals(1_522_294L, m.usedKb)
                assertEquals(1_392_872L, m.cachedKb)
                assertEquals(52_056L, m.freeOnlyKb)
            }
        }
    }

    @Test
    fun ramBreakdownNullWithoutBreakdown() = runTest {
        val body = "Total RAM: 3,800,000K (status normal)\n Free RAM: 1,444,928K\n"
        BugReportFile.open(zip(wrap(service("meminfo", body))), cache).use { f ->
            ReportLog.build(f).use { log ->
                val m = assertNotNull(readMemory(f, log))
                assertNull(m.usedKb)
                assertNull(m.cachedKb)
                assertNull(m.freeOnlyKb)
            }
        }
    }

    @Test
    fun keptAwakeKeepsFullWakeLockName() = runTest {
        BugReportFile.open(zip(wrap(bs, alarm)), cache).use { f ->
            val k = assertNotNull(readKeptAwake(f))
            assertEquals(2 * 3600_000L + 30 * 60_000L, k.sinceUnplugMillis)
            val long = k.wakeLocks.first { it.app == "u0a216" }
            assertTrue(long.name.length > 80)
            assertEquals(
                "com.example.shop.sync.SyncService.WakeLock.for.a.very.long.name.that.keeps.going.on.and.on.past.eighty.characters",
                long.name,
            )
            assertEquals(65_012L, long.heldMillis)
            assertEquals(3, k.wakeLocks.size)
            assertEquals(k.wakeLocks.sortedByDescending { it.heldMillis }, k.wakeLocks)
            assertEquals("Foo: Bar baz", k.wakeLocks.first().name)
            assertEquals(
                listOf(AlarmWakeups("com.example.shop", 12), AlarmWakeups("com.android.providers.calendar", 3)),
                k.alarms,
            )
        }
    }

    @Test
    fun missingSectionsGiveNull() = runTest {
        BugReportFile.open(zip(wrap(other)), cache).use { f ->
            assertNull(readBattery(f))
            assertNull(readKeptAwake(f))
            ReportLog.build(f).use { assertNull(readMemory(f, it)) }
        }
    }
}
