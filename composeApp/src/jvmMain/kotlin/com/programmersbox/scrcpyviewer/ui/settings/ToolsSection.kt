package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.DiskFullTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.MismatchBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OfflineBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OfflineTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OtherBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ProgressBlock
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.diskFullBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.megabytes
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.megabytesOf
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.speedAndTimeLeft
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton

const val TRACE_PROCESSOR_ENTRY_ID = "trace-processor"
const val TRACE_PROCESSOR_TITLE = "Perfetto trace processor"
const val TRACE_PROCESSOR_DESCRIPTION = "Reads the trace in a bug report so its Trace section can draw a timeline here, with no browser."
const val TOOLS_CHECKING = "Checking…"
const val TOOLS_UNAVAILABLE = "Not available on this computer"
const val TOOLS_REMOVE_QUESTION = "Remove the trace processor?"

/** The line under the title once installed: "v59.1 · 14.4 MB · used for the Trace section". */
fun installedLine(version: String, bytes: Long): String = "$version · ${megabytes(bytes)} · used for the Trace section"

/** The line before a download: "Not downloaded · 14.4 MB when needed". */
fun notDownloadedLine(bytes: Long): String = "Not downloaded · ${megabytes(bytes)} when needed"

/** What the trace processor row shows now. Each kind is one animated state. */
internal enum class ToolsKind { Checking, Unavailable, NotDownloaded, Downloading, Verifying, Installed, ConfirmRemove, Failed }

internal fun toolsKind(tools: ToolsUiState, confirmingRemove: Boolean): ToolsKind {
    val state = tools.trace
    return when {
        !tools.scanned -> ToolsKind.Checking
        tools.build == null || (state as? ToolState.Failed)?.reason == ToolFailure.Unsupported -> ToolsKind.Unavailable
        state is ToolState.NotDownloaded -> ToolsKind.NotDownloaded
        state is ToolState.Downloading -> ToolsKind.Downloading
        state is ToolState.Verifying -> ToolsKind.Verifying
        state is ToolState.Failed -> ToolsKind.Failed
        confirmingRemove -> ToolsKind.ConfirmRemove
        else -> ToolsKind.Installed
    }
}

/** The text for a failed download, shared with the Trace card. */
internal fun toolsFailureText(reason: ToolFailure, bytes: Long): String = when (reason) {
    ToolFailure.Offline -> OfflineBody
    ToolFailure.ChecksumMismatch -> MismatchBody
    ToolFailure.DiskFull -> diskFullBody(bytes)
    else -> OtherBody
}

@Composable
internal fun TraceProcessorControl(b: SettingsBindings) {
    val tools = b.state.tools
    // The question closes when the state moves on (a removal, a new download).
    var confirming by remember(tools.trace::class) { mutableStateOf(false) }
    val kind = toolsKind(tools, confirming)
    val reduceMotion = LocalReduceMotion.current
    AnimatedContent(
        targetState = tools to kind,
        modifier = Modifier.fillMaxWidth(),
        contentKey = { it.second },
        transitionSpec = {
            val fade = if (reduceMotion) 120 else 200
            (fadeIn(tween(fade, delayMillis = if (reduceMotion) 0 else 60)) togetherWith fadeOut(tween(fade / 2)))
                .using(
                    SizeTransform(clip = false) { from, to ->
                        // A window drag changes the width: follow it in the same frame. Only a content switch glides.
                        if (reduceMotion || from.width != to.width) snap<IntSize>() else layoutSpring<IntSize>()
                    },
                )
        },
        label = "toolsState",
    ) { (shown, shownKind) ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (shownKind) {
                ToolsKind.Checking -> Muted(TOOLS_CHECKING)
                ToolsKind.Unavailable -> Muted(TOOLS_UNAVAILABLE)
                ToolsKind.NotDownloaded -> AdaptiveRow(
                    text = { Muted(notDownloadedLine(shown.build?.bytes ?: 0)) },
                    control = { Button(onClick = b.actions.onToolsDownload) { Text("Download", maxLines = 1) } },
                    textMin = 160.dp, gap = 12.dp,
                )
                ToolsKind.Downloading -> {
                    val d = shown.trace as? ToolState.Downloading
                    ProgressBlock(
                        fraction = d?.takeIf { it.total > 0 }?.let { it.bytes.toFloat() / it.total },
                        left = d?.let { megabytesOf(it.bytes, it.total) }.orEmpty(),
                        right = d?.let { speedAndTimeLeft(it.bytes, it.total, it.bytesPerSecond) }.orEmpty(),
                    )
                    OutlinedButton(onClick = b.actions.onToolsCancel) { Text("Cancel", maxLines = 1) }
                }
                ToolsKind.Verifying -> ProgressBlock(fraction = null, left = TOOLS_CHECKING, right = "")
                ToolsKind.Failed -> {
                    val reason = (shown.trace as? ToolState.Failed)?.reason ?: ToolFailure.Other
                    Text(
                        if (reason == ToolFailure.DiskFull) DiskFullTitle else OfflineTitle,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Muted(toolsFailureText(reason, shown.build?.bytes ?: 0))
                    Button(onClick = b.actions.onToolsDownload) { Text("Try again", maxLines = 1) }
                }
                ToolsKind.Installed, ToolsKind.ConfirmRemove -> Installed(b, shown, shownKind == ToolsKind.ConfirmRemove) { confirming = it }
            }
        }
    }
}

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Ready or an older version: its line with the buttons, then where it is on disk; or the remove question. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Installed(b: SettingsBindings, tools: ToolsUiState, confirming: Boolean, setConfirming: (Boolean) -> Unit) {
    val state = tools.trace
    val ready = (state as? ToolState.UpdateAvailable)?.installed ?: state as? ToolState.Ready ?: return
    val update = (state as? ToolState.UpdateAvailable)?.pinned
    if (confirming) {
        Text(TOOLS_REMOVE_QUESTION, style = MaterialTheme.typography.titleSmall)
        Muted("You can download it again later. Bug reports show no timeline until you do.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { setConfirming(false); b.actions.onToolsRemove() }) { Text("Remove", maxLines = 1) }
            OutlinedButton(onClick = { setConfirming(false) }) { Text("Keep", maxLines = 1) }
        }
        return
    }
    AdaptiveRow(
        text = { Muted(installedLine(ready.version, ready.bytes)) },
        control = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (update != null) Button(onClick = b.actions.onToolsDownload) { Text("Update to ${update.version}", maxLines = 1) }
                OutlinedButton(onClick = { setConfirming(true) }) { Text("Remove", maxLines = 1) }
            }
        },
        textMin = 160.dp, gap = 12.dp,
    )
    AdaptiveRow(
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Location", style = MaterialTheme.typography.labelMedium)
                Text(
                    ready.path.toString(), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 5, overflow = TextOverflow.Ellipsis,
                )
            }
        },
        control = { OutlinedButton(onClick = { b.actions.onToolsReveal(ready.path) }) { Text(revealLabel(OpenPlatform.current()), maxLines = 1) } },
        textMin = 160.dp, gap = 12.dp, fillControlWhenStacked = true,
    )
}
