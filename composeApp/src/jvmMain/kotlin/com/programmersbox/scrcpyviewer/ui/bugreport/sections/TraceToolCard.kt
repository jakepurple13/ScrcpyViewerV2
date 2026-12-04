package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.wrapGlide
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** What the built-in trace card shows. */
sealed interface ToolCardView {
    /** The tool's first look at the disk hasn't finished: never "Download" for a tool that is installed. */
    data object Checking : ToolCardView

    data class Ask(val bytes: Long, val platform: String) : ToolCardView

    /** An older version is installed; [pinned] downloads only when asked. */
    data class Update(val installed: String, val pinned: String, val bytes: Long) : ToolCardView

    /** [joined]: another window started it. */
    data class Downloading(val bytes: Long, val total: Long, val bytesPerSecond: Long, val joined: Boolean) : ToolCardView

    data class Verifying(val version: String) : ToolCardView

    /** [traceBytes] 0 or less when the trace's size isn't known: the bar then runs without an end, with the bytes read. */
    data class Reading(val loadedBytes: Long?, val traceBytes: Long) : ToolCardView

    /** [timeline] draws the trace; without one (screenshots of the card alone) the summary box stands in. */
    data class Ready(
        val version: String,
        val summary: TraceSummary,
        val downloadedHere: Boolean,
        val timeline: TraceTimelineModel? = null,
    ) : ToolCardView

    /** [bytes] is the download's size (for "free up" on a full disk). */
    data class DownloadFailed(val reason: ToolFailure, val bytes: Long) : ToolCardView

    /** [retry] and [back] show Try again and Back; a host that can do neither leaves them out. */
    data class ReadFailed(val message: String, val retry: Boolean = true, val back: Boolean = true) : ToolCardView
}

/** What the processor found in the trace, shown until the timeline draws. */
data class TraceSummary(val durationNs: Long, val cpus: Int, val threads: Int, val processes: Int)

/** The card's buttons. */
class ToolCardActions(
    val onDownload: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onOpenInPerfetto: () -> Unit = {},
    val onKeepInstalled: () -> Unit = {},
    val onRetryRead: () -> Unit = {},
)

const val AskTitle = "Open this trace in the app"
const val AskBody = "The trace viewer needs Perfetto's trace processor. It's a one-time download, then every trace opens right away."
const val FromPerfettoFact = "from Google's Perfetto releases"
const val StaysHereFact = "stays on this computer"
const val DownloadTitle = "Downloading trace processor"
const val JoinedTitle = "Downloading trace processor · started in another window"
const val DownloadBody = "You can keep using the other sections. This window shows the trace when it's ready."
const val CheckTitle = "Checking the download"
const val ReadTitle = "Reading the trace"
const val ReadBody = "Trace processor is reading the trace on this computer. Nothing is uploaded."
const val ReadyTitle = "Trace ready"
const val TimelineSlotText = "Timeline loads here"
const val OfflineTitle = "Couldn't download the trace processor"
const val OfflineBody = "This computer looks offline. Connect to the internet and try again. Nothing was saved."
const val OtherBody = "The download stopped before it finished. Try again. Nothing was saved."
const val DiskFullTitle = "Couldn't save the trace processor"
const val MismatchTitle = "The download didn't match"
const val MismatchBody = "The file's SHA-256 isn't the one the app expects, so it was deleted and not run. " +
    "This can happen on a network that changes downloads. Try again on another network."
const val UnsupportedTitle = "This computer can't run the trace processor"
const val UnsupportedBody = "Perfetto doesn't make one for this computer's system. Open the trace in Perfetto UI instead."
const val UpdateTitle = "Update trace processor"
const val ReadFailedTitle = "Couldn't read the trace"
const val ReadFailedBody = "Trace processor couldn't open this trace. Perfetto UI may still read it."
const val CheckingText = "Checking for the trace processor…"

/** "12.0 MB read", for a trace whose size isn't known. */
fun readBytes(bytes: Long) = "${megabytes(bytes)} read"
fun checkBody(version: String) = "Comparing it with the SHA-256 the app expects for $version."
fun readyBody(version: String, downloadedHere: Boolean) =
    if (downloadedHere) "Trace processor $version is saved. Next time traces open right away." else "Opened with trace processor $version."
fun diskFullBody(bytes: Long) = "This computer is out of disk space. Free up ${megabytes(bytes)} and try again. Nothing was saved."
fun updateBody(installed: String, pinned: String, bytes: Long) =
    "Trace processor $pinned replaces the installed $installed. It's a ${megabytes(bytes)} download."

/** The card's test tag (its height animates between states). */
const val TraceToolCardTag = "traceToolCard"

/** A state's shape: the card's height glides when it changes, not on every progress tick. */
private val ToolCardView.kind: Any get() = when (this) {
    is ToolCardView.DownloadFailed -> reason
    else -> this::class
}

private val ToolCardView.isError get() = this is ToolCardView.DownloadFailed || this is ToolCardView.ReadFailed

/**
 * The built-in trace card (approved mockup): an icon tile, title and body, then the state's facts, steps, progress and
 * buttons, 24 dp apart inside 26 dp of padding. Its Open in Perfetto UI buttons are off unless [perfetto] (a server busy). Its height glides between states on the layout spring and the new
 * state fades in; under reduce motion it snaps and fades. Buttons stack full width when [stacked].
 */
@Composable
fun TraceToolCard(
    view: ToolCardView,
    actions: ToolCardActions,
    stacked: Boolean,
    modifier: Modifier = Modifier,
    perfetto: Boolean = true,
) {
    val reduce = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val background by animateColorAsState(
        if (view.isError) androidx.compose.ui.graphics.lerp(scheme.surfaceContainerLow, scheme.errorContainer, 0.45f) else scheme.surfaceContainerLow,
        tween(300), label = "toolCardBackground",
    )
    // The state on screen at the first composition is at its target at once (screenshots); later ones fade in.
    var settled by remember { mutableStateOf(false) }
    SideEffect { settled = true }
    Surface(modifier.fillMaxWidth().testTag(TraceToolCardTag), shape = styledCorner(20.dp), color = background) {
        Box(Modifier.wrapGlide(view.kind, !reduce)) {
            key(view.kind) {
                val alpha = remember { Animatable(if (settled) 0f else 1f) }
                LaunchedEffect(Unit) { alpha.animateTo(1f, tween(if (reduce) 120 else 200)) }
                Column(
                    Modifier.padding(26.dp).graphicsLayer { this.alpha = alpha.value },
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    CardContent(view, actions, stacked, perfetto)
                }
            }
        }
    }
}

@Composable
private fun CardContent(view: ToolCardView, actions: ToolCardActions, stacked: Boolean, perfetto: Boolean) {
    when (view) {
        ToolCardView.Checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(CheckingText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is ToolCardView.Ask -> {
            Head(Icons.Outlined.Timeline, AskTitle, AskBody)
            FactChips(listOf(megabytes(view.bytes), view.platform, FromPerfettoFact, StaysHereFact))
            CardButtons(stacked) { m ->
                Button(onClick = actions.onDownload, modifier = m) { IconLabel(Icons.Filled.Download, "Download and open") }
                OutlinedButton(onClick = actions.onOpenInPerfetto, modifier = m, enabled = perfetto) { IconLabel(Icons.AutoMirrored.Outlined.OpenInNew, "Open in Perfetto UI instead") }
            }
        }
        is ToolCardView.Update -> {
            Head(Icons.Outlined.SystemUpdateAlt, UpdateTitle, updateBody(view.installed, view.pinned, view.bytes))
            CardButtons(stacked) { m ->
                Button(onClick = actions.onDownload, modifier = m) { IconLabel(Icons.Filled.Download, "Update and open") }
                OutlinedButton(onClick = actions.onKeepInstalled, modifier = m) { Text("Open with ${view.installed}") }
                TextButton(onClick = actions.onOpenInPerfetto, modifier = m, enabled = perfetto) { Text("Open in Perfetto UI instead") }
            }
        }
        is ToolCardView.Downloading -> {
            Head(Icons.Filled.Download, if (view.joined) JoinedTitle else DownloadTitle, DownloadBody)
            StepList(listOf(StepMark.Current, StepMark.Waiting, StepMark.Waiting))
            ProgressBlock(
                if (view.total > 0) view.bytes.toFloat() / view.total else null,
                megabytesOf(view.bytes, view.total), speedAndTimeLeft(view.bytes, view.total, view.bytesPerSecond),
            )
            // Only the window that started it cancels it; a joined one follows along.
            if (!view.joined) CardButtons(stacked) { m -> OutlinedButton(onClick = actions.onCancel, modifier = m) { Text("Cancel") } }
        }
        is ToolCardView.Verifying -> {
            Head(Icons.Outlined.Shield, CheckTitle, checkBody(view.version))
            StepList(listOf(StepMark.Done, StepMark.Current, StepMark.Waiting))
            ProgressBlock(null, "", "")
        }
        is ToolCardView.Reading -> {
            Head(Icons.Outlined.Timeline, ReadTitle, ReadBody)
            StepList(listOf(StepMark.Done, StepMark.Done, StepMark.Current))
            val loaded = view.loadedBytes
            if (loaded == null) {
                ProgressBlock(null, "", "")
            } else if (view.traceBytes <= 0) {
                ProgressBlock(null, readBytes(loaded), "")
            } else {
                val shown = loaded.coerceAtMost(view.traceBytes)
                ProgressBlock(shown.toFloat() / view.traceBytes, megabytesOf(shown, view.traceBytes), "")
            }
            CardButtons(stacked) { m ->
                TextButton(onClick = actions.onOpenInPerfetto, modifier = m, enabled = perfetto) { Text("Open in Perfetto UI instead") }
            }
        }
        is ToolCardView.Ready -> {
            Head(Icons.Filled.Check, ReadyTitle, readyBody(view.version, view.downloadedHere))
            val timeline = view.timeline
            if (timeline != null) return TraceTimelineView(timeline, actions.onOpenInPerfetto, perfetto)
            val s = view.summary
            TimelineSlot(
                listOf(
                    recordedFor(s.durationNs), counted(s.cpus, "CPU", "CPUs"),
                    counted(s.processes, "process", "processes"), counted(s.threads, "thread", "threads"),
                ),
            )
            CardButtons(stacked) { m ->
                OutlinedButton(onClick = actions.onOpenInPerfetto, modifier = m, enabled = perfetto) { IconLabel(Icons.AutoMirrored.Outlined.OpenInNew, "Open in Perfetto UI") }
            }
        }
        is ToolCardView.DownloadFailed -> DownloadFailedContent(view, actions, stacked, perfetto)
        is ToolCardView.ReadFailed -> {
            Head(Icons.Outlined.ErrorOutline, ReadFailedTitle, ReadFailedBody, error = true)
            Text(
                view.message, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6, overflow = TextOverflow.Ellipsis,
            )
            StepList(listOf(StepMark.Done, StepMark.Done, StepMark.Failed))
            CardButtons(stacked) { m ->
                if (view.retry) Button(onClick = actions.onRetryRead, modifier = m) { Text("Try again") }
                OutlinedButton(onClick = actions.onOpenInPerfetto, modifier = m, enabled = perfetto) { IconLabel(Icons.AutoMirrored.Outlined.OpenInNew, "Open in Perfetto UI") }
                if (view.back) TextButton(onClick = actions.onBack, modifier = m) { Text("Back") }
            }
        }
    }
}

@Composable
private fun DownloadFailedContent(view: ToolCardView.DownloadFailed, actions: ToolCardActions, stacked: Boolean, perfetto: Boolean) {
    when (view.reason) {
        ToolFailure.Unsupported -> {
            Head(Icons.Outlined.ErrorOutline, UnsupportedTitle, UnsupportedBody, error = true)
            CardButtons(stacked) { m ->
                Button(onClick = actions.onOpenInPerfetto, modifier = m, enabled = perfetto) { IconLabel(Icons.AutoMirrored.Outlined.OpenInNew, "Open in Perfetto UI") }
            }
        }
        ToolFailure.ChecksumMismatch -> {
            Head(Icons.Outlined.WarningAmber, MismatchTitle, MismatchBody, error = true)
            StepList(listOf(StepMark.Done, StepMark.Failed, StepMark.Waiting))
            CardButtons(stacked) { m ->
                Button(onClick = actions.onDownload, modifier = m) { Text("Try again") }
                OutlinedButton(onClick = actions.onOpenInPerfetto, modifier = m, enabled = perfetto) { IconLabel(Icons.AutoMirrored.Outlined.OpenInNew, "Open in Perfetto UI") }
            }
        }
        else -> {
            val (title, body) = downloadFailureText(view.reason, view.bytes)
            val icon = if (view.reason == ToolFailure.Offline) Icons.Outlined.CloudOff else Icons.Outlined.ErrorOutline
            Head(icon, title, body, error = true)
            StepList(listOf(StepMark.Failed, StepMark.Waiting, StepMark.Waiting))
            CardButtons(stacked) { m ->
                Button(onClick = actions.onDownload, modifier = m) { Text("Try again") }
                OutlinedButton(onClick = actions.onOpenInPerfetto, modifier = m, enabled = perfetto) { IconLabel(Icons.AutoMirrored.Outlined.OpenInNew, "Open in Perfetto UI") }
                TextButton(onClick = actions.onBack, modifier = m) { Text("Back") }
            }
        }
    }
}

/** The 44 dp icon tile beside the title and body (6 dp under the title). */
@Composable
private fun Head(icon: ImageVector, title: String, body: String, error: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val tile by animateColorAsState(if (error) scheme.errorContainer else scheme.secondaryContainer, tween(300), label = "toolTile")
    val glyph by animateColorAsState(if (error) scheme.onErrorContainer else scheme.onSecondaryContainer, tween(300), label = "toolGlyph")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(44.dp).background(tile, styledCorner(14.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = glyph, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun IconLabel(icon: ImageVector, label: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Text(label, Modifier.padding(start = 8.dp))
}

/** The card's buttons: wrapping in a row, or stacked full width when [stacked]; the flip glides the height. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun CardButtons(stacked: Boolean, content: @Composable (Modifier) -> Unit) {
    val glide = !LocalReduceMotion.current
    Box(Modifier.wrapGlide(stacked, glide)) {
        if (stacked) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { content(Modifier.fillMaxWidth()) }
        } else {
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { content(Modifier) }
        }
    }
}
