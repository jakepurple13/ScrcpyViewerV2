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
    fun noiseLinesAreIgnored() =
        assertTrue(parseDumpstateLog(sample, true).items.none { "oom_score_adj" in it.detail })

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
            assertEquals(listOf("No vendor board dump"), readReportHealth(file).items.map { it.title })
        } finally {
            file.close()
        }
    }
}
