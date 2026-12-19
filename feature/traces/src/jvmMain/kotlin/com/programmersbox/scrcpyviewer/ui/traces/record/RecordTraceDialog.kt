package com.programmersbox.scrcpyviewer.ui.traces.record

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.devices.info.transform
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.nio.file.Path

/**
 * The Record trace dialog over [form]. Record starts the trace on [jobs] (saving the choices first) and calls
 * [onStarted] with the phone's serial; a refusal shows its message above the buttons. While the phone has a job the
 * dialog shows its running view instead of the form. Closing the dialog leaves the job running; opening it again for
 * that phone shows the running view. A trace that ends saved calls [onDone] with its file, then [onClose].
 * [listApps] reads a phone's apps for the app picker. [onShowing] gets the serial whose running or failed view the
 * dialog shows (null for the form, and when the dialog closes): pass [com.programmersbox.scrcpyviewer.ui.traces.TracesState.showingRecording]
 * so a failure shown here isn't reported again.
 */
@Composable
fun RecordTraceDialog(
    form: RecordFormState,
    jobs: TraceRecordJobs,
    onClose: () -> Unit,
    onDone: (Path) -> Unit,
    onStarted: (serial: String) -> Unit = {},
    listApps: suspend (serial: String) -> List<DeviceApp> = { emptyList() },
    onShowing: (serial: String?) -> Unit = {},
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        RecordTraceCard(
            form, jobs, onClose,
            onStarted = onStarted,
            listApps = listApps,
            onShowing = onShowing,
            onDone = { file ->
                onDone(file)
                onClose()
            },
        )
    }
}

/** A job that ended without a trace, kept so the dialog shows it after the job has left [TraceRecordJobs.jobs]. */
private data class Failure(val serial: String, val deviceName: String, val options: TraceRecordOptions, val message: String)

/** What the running view shows: one phone's job. */
private data class Running(val serial: String, val deviceName: String, val options: TraceRecordOptions, val state: RecordState)

/**
 * The dialog's card: a title with Close, then the form (scrolling) with a footer that always stays in view (where the
 * trace is saved, Cancel and Record), or, while the phone has a job, the running view ([RecordRunning]). The two swap
 * along the sideways shared axis (a fade under reduce motion). 860 dp wide in a roomy window, the window less a margin
 * otherwise. A job on the shown phone that ends saved calls [onDone] with its file.
 */
@Composable
fun RecordTraceCard(
    form: RecordFormState,
    jobs: TraceRecordJobs,
    onClose: () -> Unit,
    onStarted: (serial: String) -> Unit,
    modifier: Modifier = Modifier,
    listApps: suspend (serial: String) -> List<DeviceApp> = { emptyList() },
    onDone: (Path) -> Unit = {},
    onShowing: (serial: String?) -> Unit = {},
) {
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    val formSerial by form.serial.collectAsState()
    val running by jobs.jobs.collectAsState()

    // The phone whose job is shown: kept while the job runs and after it fails, even if the phone leaves the list.
    var pinned by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Failure?>(null) }
    // The job's last look. A job that ends saved leaves the jobs (from Copying or Opening, whichever the last frame saw)
    // before onDone closes the dialog: the running view holds until then, never sliding back to the form.
    var last by remember { mutableStateOf<Running?>(null) }
    val serial = pinned ?: formSerial
    val job = serial?.let { running[it] }
    val failed = failure?.takeIf { it.serial == serial }
    val held = last?.takeIf { it.serial == serial && (it.state is RecordState.Copying || it.state == RecordState.Opening) }
    val shown: Running? = when {
        failed != null -> Running(failed.serial, failed.deviceName, failed.options, RecordState.Failed(failed.message))
        job != null -> Running(job.serial, job.deviceName, job.options, job.state)
        else -> held
    }
    SideEffect {
        if (job != null) {
            pinned = job.serial
            last = Running(job.serial, job.deviceName, job.options, job.state)
            (job.state as? RecordState.Failed)?.let { failure = Failure(job.serial, job.deviceName, job.options, it.message) }
        } else if (shown == null && pinned != null) {
            // Cancelled while recording (by another caller): back to the form.
            pinned = null
            last = null
        }
    }
    // Tells the owner which phone's job (or failure) this dialog shows, so it doesn't report that failure again.
    val showing = shown?.serial
    val onShowingNow by rememberUpdatedState(onShowing)
    DisposableEffect(showing) {
        onShowingNow(showing)
        onDispose { onShowingNow(null) }
    }
    val currentSerial by rememberUpdatedState(serial)
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(jobs) {
        jobs.finished.collect { ended ->
            if (ended.serial != currentSerial) return@collect
            when (val state = ended.state) {
                is RecordState.Done -> done(state.file)
                is RecordState.Failed -> failure = Failure(ended.serial, ended.deviceName, ended.options, state.message)
                else -> Unit
            }
        }
    }

    Surface(
        modifier = modifier.dialogWidth(860.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, top = 16.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(RecordTitle, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
            }
            AnimatedContent(
                targetState = shown,
                contentKey = { it != null },
                transitionSpec = { recordSwitch(toRunning = targetState != null, reduce).transform(density, reduce) },
                modifier = Modifier.weight(1f, fill = false),
                label = "recordFormRunning",
            ) { view ->
                if (view == null) {
                    FormView(form, jobs, onClose, onStarted, listApps)
                } else {
                    RecordRunning(
                        deviceName = view.deviceName,
                        state = view.state,
                        options = view.options,
                        onStop = { jobs.stop(view.serial) },
                        onTryAgain = {
                            failure = null
                            pinned = null
                            last = null
                            form.pickPhone(view.serial)
                        },
                        onClose = onClose,
                    )
                }
            }
        }
    }
}

/** The form with its footer: where the trace is saved, Cancel and Record. */
@Composable
private fun FormView(
    form: RecordFormState,
    jobs: TraceRecordJobs,
    onClose: () -> Unit,
    onStarted: (serial: String) -> Unit,
    listApps: suspend (serial: String) -> List<DeviceApp>,
) {
    val options by form.options.collectAsState()
    val phones by form.phones.collectAsState()
    val serial by form.serial.collectAsState()
    val enableTraced by form.enableTraced.collectAsState()
    val phone = phones.firstOrNull { it.serial == serial }
    var refused by remember { mutableStateOf<String?>(null) }

    // The picked phone's apps, read when the picker opens; read again for another phone.
    var apps by remember(serial) { mutableStateOf<List<DeviceApp>?>(null) }
    var loading by remember(serial) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pickerApps = PickerApps(apps, loading) {
        val s = serial
        if (s != null && !loading) {
            loading = true
            scope.launch {
                try {
                    apps = listApps(s)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    apps = apps ?: emptyList()
                } finally {
                    loading = false
                }
            }
        }
    }

    val canRecord = phone != null && recordedSources(options, sdkOf(phone)).isNotEmpty()
    val record = {
        val device = form.phone()
        if (device != null) {
            form.remember()
            val result = jobs.start(device, form.options.value, enableTraced = device.info?.sdk == 28 && form.enableTraced.value)
            when (result) {
                TraceRecordJobs.StartResult.Started -> {
                    refused = null
                    onStarted(device.serial)
                }
                is TraceRecordJobs.StartResult.Refused -> refused = result.message
            }
        }
    }

    Column {
        Box(Modifier.weight(1f, fill = false)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
                RecordForm(form, options, phones, phone, enableTraced, pickerApps)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 16.dp)) {
            Expand(refused != null) {
                Text(
                    refused.orEmpty(), Modifier.padding(bottom = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                )
            }
            AdaptiveRow(
                text = { Text(SavedToText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                control = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onClose) { Text("Cancel", maxLines = 1) }
                        Button(onClick = record, enabled = canRecord) {
                            Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.error.takeIf { canRecord } ?: MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f), CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(RecordText, maxLines = 1)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                textMin = 160.dp,
                fillControlWhenStacked = true,
            )
        }
    }
}
