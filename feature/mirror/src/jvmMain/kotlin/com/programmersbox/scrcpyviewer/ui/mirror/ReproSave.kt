package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.graphics.ImageBitmap
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.repro.ReproPart
import com.programmersbox.scrcpyviewer.repro.ReproSaver
import com.programmersbox.scrcpyviewer.repro.ui.ReproSaveState
import com.programmersbox.scrcpyviewer.repro.ui.SavePhase
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

/** How long a bug report may take before the sheet stops waiting for it (a report takes 1 to 3 minutes). */
internal val REPRO_BUG_REPORT_WAIT_MS = 10.minutes.inWholeMilliseconds

/** How a ticked bug report ended, as far as the sheet can tell. */
private sealed interface ReportEnd {
    data class Ended(val job: BugReportJob) : ReportEnd
    data object Stopped : ReportEnd
    data object TimedOut : ReportEnd
}

/**
 * Saves [sheet]'s repro: the requests and the screenshot are taken now, the rest is read by [saver]. A ticked bug
 * report is started with [startBugReport] (false: it couldn't start), and the sheet then waits for it on [finished]
 * (and [jobs], to see one stopped from Reports, which never emits) for up to [bugReportWaitMs]. The wait starts
 * listening before the report starts, so a report that fails at once is not missed. The sheet moves to Saved or Failed.
 */
internal suspend fun saveRepro(
    sheet: ReproSaveState,
    saver: ReproSaver,
    serial: String,
    model: String,
    captures: CaptureRegistry?,
    screenshot: () -> ImageBitmap?,
    finished: Flow<BugReportJob>,
    jobs: Flow<Map<String, BugReportJob>>,
    bugReportWaitMs: Long = REPRO_BUG_REPORT_WAIT_MS,
    startBugReport: () -> Boolean,
) {
    try {
        val ticked = sheet.ticked()
        val exchanges = if (ReproPart.Network in ticked) captures?.controllers?.value?.get(serial)?.snapshot()?.map { it.exchange } else null
        val shot = if (ReproPart.Screenshot in ticked) screenshot() else null
        val file = saver.save(serial, model, sheet.snapshot, ticked, sheet.note, sheet.settings, exchanges, shot)
        if (ReproPart.BugReport !in ticked) {
            sheet.phase = SavePhase.Saved(file)
            return
        }
        coroutineScope {
            val end = async(start = CoroutineStart.UNDISPATCHED) { awaitReport(finished, jobs, serial, bugReportWaitMs) }
            val started = startBugReport()
            sheet.bugReportLine = if (started) "Adding the bug report… (1 to 3 min)" else "The bug report couldn't start"
            sheet.phase = SavePhase.Saved(file)
            if (!started) {
                end.cancel()
                return@coroutineScope
            }
            sheet.bugReportLine = when (val e = end.await()) {
                is ReportEnd.Ended -> when (val st = e.job.state) {
                    is JobState.Done -> runCatching { saver.addBugReport(file, st.zip) }.fold({ "Bug report added" }, { "The bug report couldn't be added" })
                    is JobState.Failed -> "The bug report failed: ${st.message}"
                    else -> null
                }
                ReportEnd.Stopped -> "The bug report was stopped"
                ReportEnd.TimedOut -> "The bug report didn't finish, so it isn't in the repro"
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        sheet.phase = SavePhase.Failed(e.message ?: "Couldn't save the repro")
    }
}

/** How long after a job leaves [jobs] a late `finished` may still arrive before the job counts as stopped. */
private const val STOPPED_GRACE_MS = 1_000L

private suspend fun awaitReport(finished: Flow<BugReportJob>, jobs: Flow<Map<String, BugReportJob>>, serial: String, waitMs: Long): ReportEnd {
    val result = withTimeoutOrNull(waitMs) {
        val done = CompletableDeferred<ReportEnd>()
        coroutineScope {
            val byFinished = launch(start = CoroutineStart.UNDISPATCHED) { done.complete(ReportEnd.Ended(finished.first { it.serial == serial })) }
            val byJobs = launch(start = CoroutineStart.UNDISPATCHED) {
                // A stopped job just leaves the map; Done and Failed leave it too, but emit first.
                var seen = false
                jobs.first { m -> if (m[serial] != null) seen = true; seen && m[serial] == null }
                delay(STOPPED_GRACE_MS)
                done.complete(ReportEnd.Stopped)
            }
            done.await().also {
                byFinished.cancel()
                byJobs.cancel()
            }
        }
    }
    return result ?: ReportEnd.TimedOut
}
