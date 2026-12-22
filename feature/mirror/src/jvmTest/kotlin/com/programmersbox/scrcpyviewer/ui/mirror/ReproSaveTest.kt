package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.repro.ReproReads
import com.programmersbox.scrcpyviewer.repro.ReproSaver
import com.programmersbox.scrcpyviewer.repro.ReproSnapshot
import com.programmersbox.scrcpyviewer.repro.ui.ReproSaveState
import com.programmersbox.scrcpyviewer.repro.ui.SavePhase
import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The sheet's wait for a ticked bug report: a fast failure, a report stopped from Reports, and one that never ends. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReproSaveTest {
    private val dir = Files.createTempDirectory("repro-save-test")
    private val saver = ReproSaver(ReproReads({ _, _ -> "" }, { 0 }), dir, video = { _, _, _, _, _ -> false }, appVersion = "1.0")
    private val finished = MutableSharedFlow<BugReportJob>(extraBufferCapacity = 16)
    private val jobs = MutableStateFlow<Map<String, BugReportJob>>(emptyMap())

    private fun job(state: JobState) = BugReportJob("S", "Pixel", state)

    private fun sheet(): ReproSaveState {
        val state = ReproSaveState(ReproSnapshot("S", null, null, null, null, emptyList(), 1_000), ReproSettings(bugReport = true), networkCapturing = false)
        state.rows.forEach { if (it.part != com.programmersbox.scrcpyviewer.repro.ReproPart.BugReport && it.ticked) state.toggle(it.part) }
        if (state.rows.single { it.part == com.programmersbox.scrcpyviewer.repro.ReproPart.BugReport }.ticked.not()) state.toggle(com.programmersbox.scrcpyviewer.repro.ReproPart.BugReport)
        return state
    }

    private suspend fun run(sheet: ReproSaveState, waitMs: Long = 60_000, start: () -> Boolean) =
        saveRepro(sheet, saver, "S", "Pixel", null, { null }, finished, jobs, waitMs, start)

    @Test
    fun aReportThatFailsAtOnceIsNotMissed() = runTest {
        val s = sheet()
        // The failure is emitted inside start(): before the old code began to collect.
        run(s) { finished.tryEmit(job(JobState.Failed("no space"))); true }
        assertTrue(s.phase is SavePhase.Saved, s.phase.toString())
        assertEquals("The bug report failed: no space", s.bugReportLine)
    }

    @Test
    fun aReportStoppedFromReportsEndsTheWait() = runTest {
        val s = sheet()
        // Stopped from Reports: the job leaves the map and nothing is emitted.
        launch { jobs.first { it.isNotEmpty() }; delay(100); jobs.value = emptyMap() }
        run(s) { jobs.value = mapOf("S" to job(JobState.Collecting(null))); true }
        assertEquals("The bug report was stopped", s.bugReportLine)
    }

    @Test
    fun aReportThatNeverEndsTimesOut() = runTest {
        val s = sheet()
        run(s, waitMs = 5_000) { true }
        assertEquals("The bug report didn't finish, so it isn't in the repro", s.bugReportLine)
    }

    @Test
    fun aReportThatCouldNotStartSaysSo() = runTest {
        val s = sheet()
        run(s) { false }
        assertEquals("The bug report couldn't start", s.bugReportLine)
        assertTrue(s.phase is SavePhase.Saved)
    }
}
