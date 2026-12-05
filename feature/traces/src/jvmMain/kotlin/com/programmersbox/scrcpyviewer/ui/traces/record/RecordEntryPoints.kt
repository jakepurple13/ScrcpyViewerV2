package com.programmersbox.scrcpyviewer.ui.traces.record

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.traces.record.toggle
import com.programmersbox.scrcpyviewer.ui.bugreport.JobRing
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.LocalBarProbe
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import java.nio.file.Path

// Where a trace recording starts from: the Traces screen's Record trace, the device detail (beside Take bug report),
// the main title bar's ⋮ menu ("Record trace on" each device) and a mirror window's Record trace tile.

/** The entry points' label for recording a trace. */
const val RECORD_TRACE_LABEL = "Record trace"

/** Why a phone older than Android 9 can't record: the dialog's phone menu, the ⋮ menu, the device detail and tile. */
const val TRACE_NEEDS_ANDROID_9 = "Needs Android 9 or newer"

/** [device] can record a trace: adb lists it ready and it isn't older than Android 9 (unknown counts as new). */
fun canRecordTrace(device: Device): Boolean = device.state == DeviceState.Device && phoneUnavailableReason(device) == null

/** A running job's step in the few words a button or a tile has room for: "Recording 0:07", "Copying…", "Opening…". */
fun shortRecordStep(state: RecordState): String = when (state) {
    is RecordState.Recording -> "Recording ${formatElapsed(state.elapsedMs)}"
    is RecordState.Copying -> "Copying…"
    RecordState.Opening -> "Opening…"
    is RecordState.Failed -> "Failed"
    is RecordState.Done -> "Opened"
}

/**
 * The device detail's Record trace button: the trace icon, or while [job] runs on [device] its ring and step
 * ("Recording 0:07"; a click then shows the running dialog again). Off for a device that isn't ready, and for one older
 * than Android 9 with the reason as its tooltip (none without [tooltip]: a bar's measuring copy). With [fill] the
 * button fills the size [modifier] gives it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecordTraceButton(
    device: Device,
    job: TraceRecordJob?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    tooltip: Boolean = true,
) {
    val reason = phoneUnavailableReason(device)
    val button = @Composable { buttonModifier: Modifier ->
        OutlinedButton(onClick = onClick, enabled = job != null || canRecordTrace(device), modifier = buttonModifier) {
            // A bar's measuring copy (LocalBarProbe) runs no effects: the plain icon, the ring's size, stands in.
            if (job != null && !LocalBarProbe.current) {
                JobRing(recordProgress(job.state, job.options), size = 18.dp, stroke = 2.dp, color = LocalContentColor.current)
            } else {
                Icon(Icons.Outlined.Timeline, contentDescription = null, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(job?.let { shortRecordStep(it.state) } ?: RECORD_TRACE_LABEL, maxLines = 1)
        }
    }
    if (tooltip && reason != null && job == null) {
        TooltipArea(tooltip = { LabelTooltip(reason) }, modifier = modifier) {
            button(if (fill) Modifier.fillMaxSize() else Modifier)
        }
    } else {
        button(modifier)
    }
}

/**
 * One window's record dialog: [form] is the open dialog's state, null while it is closed. [open] starts a new form
 * for [serial] (null: the first phone that can record), with [options] when given (Try again after a failure) or the
 * remembered choices. Snapshot state, used on the UI thread.
 */
@Stable
class RecordDialogHost(private val settings: AppSettings, private val devices: StateFlow<List<Device>>) {
    var form by mutableStateOf<RecordFormState?>(null)
        private set

    fun open(serial: String?, options: TraceRecordOptions? = null) {
        form = RecordFormState(settings, devices, serial).also { f -> options?.let(f::setOptions) }
    }

    /**
     * A viewer tab's "Record again with [source]": the first phone that can record, with the remembered choices and
     * [source] ticked (by hand, so the preset becomes Custom; one already ticked changes nothing).
     */
    fun recordAgain(source: TraceSource) {
        val last = settings.settings.value.lastTraceRecord ?: TraceRecordOptions()
        open(null, if (source in last.sources) last else last.toggle(source))
    }

    fun close() {
        form = null
    }
}

/**
 * The dialog of [host] while it is open, over [jobs]: [onDone] gets a trace that ended saved (the dialog closes
 * itself), [onShowing] the serial of the running or failed view shown. The app picker lists the phone's apps through
 * [TraceRecordJobs.listApps].
 */
@Composable
fun RecordTraceDialogHost(
    host: RecordDialogHost,
    jobs: TraceRecordJobs,
    onDone: (Path) -> Unit,
    onShowing: (serial: String?) -> Unit = {},
    onStarted: (serial: String) -> Unit = {},
) {
    val form = host.form ?: return
    RecordTraceDialog(
        form, jobs,
        onClose = host::close,
        onDone = onDone,
        onStarted = onStarted,
        listApps = jobs::listApps,
        onShowing = onShowing,
    )
}

/**
 * Says each recording that failed with no dialog showing it in [snackbar]: its message, with Try again, which calls
 * [onTryAgain] with the job (the caller reopens the dialog for its phone with its options). Runs until cancelled.
 */
suspend fun showRecordFailures(failures: Flow<TraceRecordJob>, snackbar: SnackbarHostState, onTryAgain: (TraceRecordJob) -> Unit) {
    failures.collect { job ->
        val message = (job.state as? RecordState.Failed)?.message ?: return@collect
        val result = snackbar.showSnackbar(message, actionLabel = TryAgainText, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) onTryAgain(job)
    }
}

/** The failures the main window reports: those no other window reports ([MainWindowRequests.recordingReportedElsewhere]). */
fun mainWindowFailures(failures: Flow<TraceRecordJob>, requests: MainWindowRequests): Flow<TraceRecordJob> =
    failures.filter { !requests.recordingReportedElsewhere(it.serial) }

/** The snackbar message of a recording that ended saved while its window's dialog was closed. */
const val TraceSavedText = "Trace saved"

/** The same, for a trace `perfetto` hadn't finished writing when it was copied ([RecordState.Done.incomplete]). */
const val TraceSavedIncompleteText = "Trace saved, but it may be incomplete"

/** Its action: shows the trace in the main window's Traces. */
const val OpenSavedTraceText = "Open"

/**
 * A window other than the main one (a mirror window) reports in its [snackbar] the recordings it started whose end its
 * own dialog doesn't show ([reportsHere]): a failure with Try again ([onTryAgain] gets the job), a saved trace with
 * Open ([onOpen] gets the file). Runs until cancelled.
 */
suspend fun showRecordEndsInWindow(
    finished: Flow<TraceRecordJob>,
    snackbar: SnackbarHostState,
    reportsHere: (TraceRecordJob) -> Boolean,
    onTryAgain: (TraceRecordJob) -> Unit,
    onOpen: (Path) -> Unit,
) {
    finished.collect { job ->
        if (!reportsHere(job)) return@collect
        when (val state = job.state) {
            is RecordState.Failed -> {
                val result = snackbar.showSnackbar(state.message, actionLabel = TryAgainText, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onTryAgain(job)
            }
            is RecordState.Done -> {
                val message = if (state.incomplete) TraceSavedIncompleteText else TraceSavedText
                val result = snackbar.showSnackbar(message, actionLabel = OpenSavedTraceText, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onOpen(state.file)
            }
            else -> Unit
        }
    }
}
