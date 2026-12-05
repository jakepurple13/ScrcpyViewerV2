package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.bugreport.BUG_REPORT_SDK_REASON
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.bugreport.ReportOrigin
import com.programmersbox.scrcpyviewer.bugreport.StartResult
import com.programmersbox.scrcpyviewer.bugreport.bugReportSdkTooOld
import com.programmersbox.scrcpyviewer.ui.bugreport.jobProgress
import com.programmersbox.scrcpyviewer.ui.bugreport.shortJobStep
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** How long the Bug report tile says "Opened" after its report opened. */
const val TILE_OPENED_MILLIS = 1_500L

/** The Actions tab's built-in Bug report tile. */
data class BugReportTileState(
    val stateLine: String = "Take one",
    /** How far the fill covers the tile, 0 to 1; null shows no fill. */
    val progress: Float? = null,
    /** A report is being taken on this device: taps do nothing. */
    val running: Boolean = false,
    /** False on a phone older than Android 7 ([tooltip] says why). */
    val enabled: Boolean = true,
    /** The reason the tile is off, or the last failure behind "Failed". */
    val tooltip: String? = null,
)

/**
 * The tile for this device's running [job] (null when none runs), on a phone of [sdk]: its step and fill while one
 * runs; "Opened" (full) while [opened]; "Failed" with the [failure] as the tooltip; else "Take one". A phone older
 * than Android 7 gets the tile off with the reason.
 */
fun bugReportTile(job: BugReportJob?, sdk: Int?, failure: String?, opened: Boolean): BugReportTileState = when {
    job != null -> BugReportTileState(shortJobStep(job.state, "Collecting"), jobProgress(job.state) ?: 0f, running = true)
    opened -> BugReportTileState("Opened", progress = 1f)
    bugReportSdkTooOld(sdk) -> BugReportTileState(enabled = false, tooltip = BUG_REPORT_SDK_REASON)
    failure != null -> BugReportTileState("Failed", tooltip = failure)
    else -> BugReportTileState()
}

/**
 * The mirror window's Bug report tile for [serial]: [take] starts a job on [device] ([start] is
 * `BugReportJobs.start`, called with [ReportOrigin.MirrorTile]; a refusal goes to [notify]); [watch] follows
 * [finished] for this device. A report that opened shows "Opened" for [TILE_OPENED_MILLIS]; a failure shows on the
 * tile until the next job, and a mirror tile's job also says it through [notify] (the window's toast). A cancelled
 * job is never emitted, so it leaves nothing behind. Snapshot state, written on the UI thread.
 */
@Stable
class BugReportTileController(
    private val serial: String,
    private val start: (Device, ReportOrigin) -> StartResult,
    private val finished: Flow<BugReportJob>,
    private val device: () -> Device?,
    private val notify: (String) -> Unit,
) {
    var failure by mutableStateOf<String?>(null)
        private set

    var opened by mutableStateOf(false)
        private set

    fun take() {
        val d = device() ?: return
        when (val result = start(d, ReportOrigin.MirrorTile)) {
            StartResult.Started -> {
                failure = null
                opened = false
            }
            is StartResult.Refused -> notify(result.message)
        }
    }

    suspend fun watch() = coroutineScope {
        var openedTimer: Job? = null
        finished.collect { job ->
            if (job.serial != serial) return@collect
            when (val state = job.state) {
                is JobState.Done -> {
                    failure = null
                    opened = true
                    openedTimer?.cancel()
                    openedTimer = launch {
                        delay(TILE_OPENED_MILLIS)
                        opened = false
                    }
                }
                is JobState.Failed -> {
                    failure = state.message
                    // A job from this tile (one mirror window per device) is toasted here; the main window skips it.
                    if (job.origin == ReportOrigin.MirrorTile) notify(state.message)
                }
                else -> Unit
            }
        }
    }
}
