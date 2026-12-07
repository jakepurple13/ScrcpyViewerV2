package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.bugReportFixture
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReportHealthTest {
    private val sample get() = bugReportFixture("dumpstate-log-sample.txt")

    @Test
    fun failedCommandsBecomePlainTitles() {
        val h = parseDumpstateLog(sample, hasBoardDump = false)
        val titles = h.items.map { it.title }
        assertEquals(HealthLevel.Failed, h.items.first { it.title == "Perfetto trace not saved" }.level)
        assertTrue("Previous boot's log missing" in titles)
        assertTrue("Disk activity (iotop) missing" in titles)
        assertEquals(HealthLevel.Partial, h.items.first { it.title == "Per-library memory (librank) cut off" }.level)
        assertEquals("2 services did not answer", h.items.single { it.title.endsWith("did not answer") }.title)
        assertTrue(h.items.single { it.title.endsWith("did not answer") }.detail.contains("UpdateEngineStableService"))
        assertEquals(HealthLevel.Partial, h.items.first { it.title == "No vendor board dump" }.level)
        assertEquals(HealthLevel.Info, h.items.first { it.title == "2 hardware services skipped" }.level)
    }

    @Test
    fun noiseLinesAreIgnored() {
        val items = parseDumpstateLog(sample, true).items
        for (noise in listOf("oom_score_adj", "Logcat read failure")) {
            assertTrue(items.none { noise in it.title || noise in it.detail }, noise)
        }
    }

    @Test
    fun serviceDetailUsesEachLinesStatus() {
        val h = parseDumpstateLog(
            """
            Error dumping service info status_t: FAILED_TRANSACTION android.os.A
            Error dumping service info status_t: DEAD_OBJECT android.os.B
            Error dumping service info status_t: FAILED_TRANSACTION android.os.C
            """.trimIndent(),
            true,
        )
        assertEquals(
            HealthItem(HealthLevel.Partial, "3 services did not answer", "A, C: FAILED_TRANSACTION. B: DEAD_OBJECT."),
            h.items.single(),
        )
    }

    @Test
    fun timeoutWithoutSecondsSaysTimedOut() {
        val h = parseDumpstateLog("*** command 'dumpsys foo' timed out after", true)
        assertEquals(HealthItem(HealthLevel.Partial, "dumpsys foo timed out", "Timed out."), h.items.single())
    }

    @Test
    fun execvpLineAloneIsAFailedCommand() {
        val h = parseDumpstateLog(
            "execvp on command 'iotop -n 1 -m 100' failed (error: No such file or directory)",
            true,
        )
        assertEquals(
            HealthItem(
                HealthLevel.Failed, "Disk activity (iotop) missing", "Could not start: No such file or directory.",
            ),
            h.items.single(),
        )
    }

    @Test
    fun problemCountSkipsInfo() =
        // perfetto, logcat -L, iotop, librank, services = 5; board present; HAL skips are Info
        assertEquals(5, parseDumpstateLog(sample, hasBoardDump = true).problems)

    @Test
    fun slowestStep() =
        assertEquals("Wait for DUMP TRACES" to 7.48, parseDumpstateLog(sample, true).slowest)

    @Test
    fun unknownCommandKeepsItsCommandLine() {
        val h = parseDumpstateLog("*** command 'dumpsys foo' timed out after 5.0s (killing pid 1)", true)
        assertEquals(HealthItem(HealthLevel.Partial, "dumpsys foo timed out", "Timed out after 5.0s."), h.items.single())
    }

    @Test
    fun reportWithoutLogUsesZipOnly() = runTest {
        val dir = createTempDirectory("report-health-test")
        val zip = writeFixtureZip(
            dir.resolve("r.zip"),
            "main_entry.txt" to "m.txt",
            "m.txt" to "== dumpstate: 2026-11-30 11:42:07\n",
        )
        val file = BugReportFile.open(zip, dir.resolve("cache"))
        try {
            val items = readReportHealth(file).items
            assertEquals(listOf("No vendor board dump", "No dumpstate log in this report"), items.map { it.title })
            assertEquals(HealthLevel.Info, items.last().level)
            assertEquals("Failed or timed-out steps can't be checked.", items.last().detail)
        } finally {
            file.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun reportWithLogHasNoMissingLogItem() = runTest {
        val dir = createTempDirectory("report-health-test")
        val zip = writeFixtureZip(
            dir.resolve("r.zip"),
            "main_entry.txt" to "m.txt",
            "m.txt" to "== dumpstate: 2026-11-30 11:42:07\n",
            "dumpstate_log.txt" to "Duration of 'SYSTEM LOG': 1.14s\n",
            "dumpstate_board.txt" to "board\n",
        )
        val file = BugReportFile.open(zip, dir.resolve("cache"))
        try {
            assertEquals(emptyList(), readReportHealth(file).items)
        } finally {
            file.close()
            dir.toFile().deleteRecursively()
        }
    }
}
