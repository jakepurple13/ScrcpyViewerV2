package com.programmersbox.scrcpyviewer.ui.traces.record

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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.nio.file.Path

/**
 * The Record trace dialog over [form]. Record starts the trace on [jobs] (saving the choices first) and calls
 * [onStarted] with the phone's serial; a refusal shows its message above the buttons. A trace this dialog started that
 * ends saved calls [onDone] with its file. [listApps] reads a phone's apps for the app picker.
 */
@Composable
fun RecordTraceDialog(
    form: RecordFormState,
    jobs: TraceRecordJobs,
    onClose: () -> Unit,
    onDone: (Path) -> Unit,
    onStarted: (serial: String) -> Unit = {},
    listApps: suspend (serial: String) -> List<DeviceApp> = { emptyList() },
) {
    var started by remember { mutableStateOf<String?>(null) }
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(started) {
        val serial = started ?: return@LaunchedEffect
        jobs.finished.collect { job ->
            val state = job.state
            if (job.serial == serial && state is RecordState.Done) done(state.file)
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        RecordTraceCard(
            form, jobs, onClose,
            onStarted = {
                started = it
                onStarted(it)
            },
            listApps = listApps,
        )
    }
}

/**
 * The dialog's card: a title with Close, the form (scrolling), and a footer that always stays in view with where the
 * trace is saved, Cancel and Record. 860 dp wide in a roomy window, the window less a margin otherwise.
 */
@Composable
internal fun RecordTraceCard(
    form: RecordFormState,
    jobs: TraceRecordJobs,
    onClose: () -> Unit,
    onStarted: (serial: String) -> Unit,
    modifier: Modifier = Modifier,
    listApps: suspend (serial: String) -> List<DeviceApp> = { emptyList() },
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
}
