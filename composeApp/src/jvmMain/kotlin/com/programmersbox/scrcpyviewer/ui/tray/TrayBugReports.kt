package com.programmersbox.scrcpyviewer.ui.tray

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.bugreport.ReportOrigin
import com.programmersbox.scrcpyviewer.bugreport.StartResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Bug reports started from the tray popup, which can run with the main window closed (its snackbar would never say
 * why one failed). The popup row of a device shows [failures]: why its last tray-started report failed or was
 * refused, until the next one starts there. [start] is `BugReportJobs.start` (called with [ReportOrigin.Tray]),
 * [finished] its `finished`: only jobs started here count, so a cancelled one (never emitted) leaves nothing behind
 * and a later job started elsewhere never reports into the row. The report window opens on its own when one is done.
 */
class TrayBugReports(
    private val start: (Device, ReportOrigin) -> StartResult,
    finished: Flow<BugReportJob>,
    scope: CoroutineScope,
) {
    private val _failures = MutableStateFlow<Map<String, String>>(emptyMap())
    val failures: StateFlow<Map<String, String>> = _failures.asStateFlow()

    init {
        // Undispatched: subscribed before this returns, so a quick failure is not missed.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            finished.collect { job ->
                if (job.origin != ReportOrigin.Tray) return@collect
                val failed = job.state as? JobState.Failed ?: return@collect
                _failures.update { it + (job.serial to failed.message) }
            }
        }
    }

    fun start(device: Device) {
        val serial = device.serial
        when (val result = start.invoke(device, ReportOrigin.Tray)) {
            StartResult.Started -> _failures.update { it - serial }
            is StartResult.Refused -> _failures.update { it + (serial to result.message) }
        }
    }
}
