package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReportLogcatStateTest {
    /** 300,000 lines, so a text filter runs long enough to be caught mid-run. */
    private fun bigReport(): String {
        val sb = StringBuilder("== dumpstate: 2026-11-30 11:42:07\n\n")
        sb.append("------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------\n")
        sb.append("--------- beginning of main\n")
        for (i in 0 until 300_000) {
            sb.append("11-30 11:").append("%02d:%02d".format(i / 60_000, (i / 1000) % 60)).append(".000  1000 ")
                .append(1000 + i % 500).append(' ').append(1000 + i % 500).append(" I Tag").append(i % 50)
                .append(": synthetic message number ").append(i).append('\n')
        }
        sb.append("------ 0.050s was the duration of 'SYSTEM LOG' ------\n")
        return sb.toString()
    }

    @Test
    fun closeEndsARunningFilterBeforeTheLogCloses(): Unit = runBlocking {
        val dir = createTempDirectory("report-logcat-state")
        val scope = CoroutineScope(SupervisorJob())
        val file = BugReportFile.open(writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to bigReport()), dir.resolve("cache"))
        val log = ReportLog.build(file)
        try {
            val state = ReportLogcatState(log, scope, null, null)
            state.query = "message:timeout"
            var waited = 0
            while (state.settled.value && waited++ < 2_000) Thread.sleep(1)
            assertFalse(state.settled.value, "a text filter is running")
            state.close()
            assertTrue(state.job.isCompleted, "close() returns only once the filter has ended")
            assertFalse(state.settled.value, "it was stopped, not finished")
        } finally {
            // Nothing reads the log any more when it closes.
            log.close()
            file.close()
            scope.cancel()
        }
    }
}
