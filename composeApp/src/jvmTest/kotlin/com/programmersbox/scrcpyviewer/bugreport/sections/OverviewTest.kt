package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.bugReportFixture
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OverviewTest {
    private val dir: Path = createTempDirectory("overview-test")
    private val cache: Path = dir.resolve("cache")

    private fun zipOf(main: String, name: String = "r.zip"): Path = writeFixtureZip(
        dir.resolve(name),
        "main_entry.txt" to "m.txt",
        "m.txt" to main,
    )

    @Test
    fun parsesPropertiesAndMultiLineValues() {
        val lines = sequenceOf(
            "[ro.build.version.sdk]: [34]",
            "[persist.note]: [first",
            "second]",
            "garbage line",
            "",
            "[ro.empty]: []",
            "[ro.product.model]: [SM-A156U1]",
        )
        val props = parseProperties(lines)
        assertEquals("34", props["ro.build.version.sdk"])
        assertEquals("first\nsecond", props["persist.note"])
        assertEquals("", props["ro.empty"])
        assertEquals("SM-A156U1", props["ro.product.model"])
        assertEquals(4, props.size)
    }

    @Test
    fun skipsGarbageLines() {
        assertEquals(mapOf("a" to "b"), parseProperties(sequenceOf("junk", "[a]: [b]", "more junk")))
    }

    @Test
    fun overviewFromFixture() = runTest {
        BugReportFile.open(zipOf(bugReportFixture("main-small.txt")), cache).use { f ->
            val props = readProperties(f)
            val o = readOverview(f, props)
            assertEquals("SM-A156U1", o.deviceName)
            assertEquals("SM-A156U1", o.model)
            assertEquals("Android 14 · One UI 6.1", o.software)
            assertEquals(62, o.batteryLevel)
            assertEquals(31.0, o.batteryTempC)
            assertEquals(36, o.sdk)
            assertEquals("BP1A.250505.005", o.build)
            assertEquals("up 0 weeks, 1 day, 2 hours, 3 minutes", o.uptime)
        }
    }

    @Test
    fun noBatterySectionGivesNulls() = runTest {
        val main = "== dumpstate: 2026-11-30 11:42:07\n"
        BugReportFile.open(zipOf(main, "nb.zip"), cache).use { f ->
            val o = readOverview(f, mapOf("ro.product.marketname" to "Galaxy A15", "ro.build.version.release" to "15"))
            assertNull(o.batteryLevel)
            assertNull(o.batteryTempC)
            assertEquals("Galaxy A15", o.deviceName)
            assertEquals("Android 15", o.software)
        }
    }

    @Test
    fun hugeBatteryNumbersGiveNull() = runTest {
        val main = "------ DUMPSYS (/system/bin/dumpsys) ------\n" +
            "DUMP OF SERVICE battery:\n  level: 99999999999\n  temperature: 99999999999\n" +
            "------ 0s was the duration of 'DUMPSYS' ------\n"
        BugReportFile.open(zipOf(main, "huge.zip"), cache).use { f ->
            val o = readOverview(f, emptyMap())
            assertNull(o.batteryLevel)
            assertNull(o.batteryTempC)
        }
    }

    @Test
    fun nonNumericOneUiLeavesPlainAndroid() = runTest {
        BugReportFile.open(zipOf("x\n", "ui.zip"), cache).use { f ->
            val o = readOverview(f, mapOf("ro.build.version.release" to "14", "ro.build.version.oneui" to "abc"))
            assertEquals("Android 14", o.software)
        }
    }

    @Test
    fun deviceNameFallback() = runTest {
        BugReportFile.open(zipOf("x\n", "fb.zip"), cache).use { f ->
            assertEquals("Android device", readOverview(f, emptyMap()).deviceName)
        }
    }
}
