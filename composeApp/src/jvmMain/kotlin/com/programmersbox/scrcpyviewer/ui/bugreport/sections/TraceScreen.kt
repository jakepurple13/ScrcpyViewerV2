package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.NoTraceReason
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import java.nio.file.Path
import androidx.compose.foundation.shape.RoundedCornerShape

/** Where "Open in Perfetto UI" is: the trace's own Perfetto UI handoff, start to end. */
sealed interface PerfettoOpen {
    /** Nothing running; [note] says why the last try ended (it timed out) when it should be said. */
    data class Idle(val note: String? = null) : PerfettoOpen

    /** Copying the trace out of the report and opening the port. */
    data object Starting : PerfettoOpen

    /** The browser was sent to [url]; waiting for Perfetto UI to fetch the trace. */
    data class Waiting(val url: String) : PerfettoOpen

    /** Perfetto UI fetched the trace. */
    data object Opened : PerfettoOpen

    /** Port 9001 is taken; the trace is at [path] to drag into ui.perfetto.dev by hand. */
    data class PortBusy(val path: Path) : PerfettoOpen

    /** No browser could be opened; the server waits for [url] to be opened by hand. */
    data class NoBrowser(val url: String) : PerfettoOpen

    data class Failed(val message: String) : PerfettoOpen
}

/** Perfetto UI's own site, for dragging a trace in. */
const val PerfettoSite = "https://ui.perfetto.dev"

const val TraceTitle = "Trace"
const val TraceSub = "What threads were doing, frame by frame."
const val TimedOutNote = "Perfetto UI didn't ask for the trace in time. Try again."
const val StartingText = "Getting the trace ready…"
const val WaitingText = "Opened ui.perfetto.dev in your browser. It loads the trace from this computer; nothing is uploaded."
const val OpenedText = "Perfetto UI loaded the trace in your browser."
const val PortBusyText = "Port 9001 is in use, so Perfetto UI can't load the trace from here. " +
    "Drag the file into ui.perfetto.dev instead."
const val NoBrowserText = "Couldn't open a browser. Open this link in one to load the trace:"
const val OpenHereText = "Open here"
const val NextTimeHeading = "To include one next time"
val NextTimeSteps = listOf(
    "1. On the phone, open Developer options › System tracing.",
    "2. Turn on Attach recordings to bug reports (Android 14+: long traces also work).",
    "3. Start a trace, reproduce the bug, then take the bug report.",
)

/** The no-trace card's title for [reason]. */
fun noTraceTitle(reason: NoTraceReason): String = when (reason) {
    NoTraceReason.SaveFailed -> "The trace couldn't be saved"
    NoTraceReason.NothingRecorded -> "No trace was recording"
    NoTraceReason.NotCollected -> "This report has no trace"
}

/** The no-trace card's body for [reason]. */
fun noTraceBody(reason: NoTraceReason): String = when (reason) {
    NoTraceReason.SaveFailed ->
        "A trace was recording, but the phone failed to save it into this report. Report health has the error."
    NoTraceReason.NothingRecorded ->
        "The report looked for a trace, but none was recording on the phone, so there was nothing to save."
    NoTraceReason.NotCollected ->
        "This report didn't look for a trace. A report only carries one when a trace was recording as it was taken."
}

/** Why a report has no trace ([reason]; See Report health calls [onOpenHealth] for a failed save), and how to record one. */
@Composable
internal fun NoTraceCard(reason: NoTraceReason, onOpenHealth: () -> Unit, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(modifier.fillMaxWidth(), shape = TraceCardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(TraceCardPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(noTraceTitle(reason), style = MaterialTheme.typography.titleSmall)
                Text(noTraceBody(reason), style = MaterialTheme.typography.bodyMedium, color = muted)
            }
            if (reason == NoTraceReason.SaveFailed) {
                TextButton(onClick = onOpenHealth) { Text("See Report health") }
            }
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(NextTimeHeading, style = MaterialTheme.typography.labelLarge, color = muted)
                for (step in NextTimeSteps) Text(step, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** The trace and no-trace cards' shape and padding. */
internal val TraceCardShape = RoundedCornerShape(16.dp)

internal val TraceCardPadding = 26.dp
