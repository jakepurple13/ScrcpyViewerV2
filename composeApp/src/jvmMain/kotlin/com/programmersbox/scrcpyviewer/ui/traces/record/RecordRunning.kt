package com.programmersbox.scrcpyviewer.ui.traces.record

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.traces.recordedSize
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceLength
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.ui.bugreport.JobRing
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.devices.info.AxisSwitch
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_IN_MILLIS
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_OUT_MILLIS
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_SLIDE
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import java.util.Locale

const val StopNowText = "Stop now"
const val DiscardText = "Discard"
const val TryAgainText = "Try again"
const val CopyingTitle = "Copying from phone"
const val OpeningTitle = "Opening"
const val RecordFailedTitle = "The trace didn't finish"
const val RecordingHintText = "Use the phone, or its mirror window, to do what you want to look at."
const val OpeningHintText = "Loading the trace"

/** The running view's test tag. */
const val RecordRunningTag = "record-running"

/** The steps under the ring, in order. */
internal val RecordSteps = listOf("Recording", CopyingTitle, OpeningTitle)

fun recordingOnText(device: String) = "Recording on $device"

/** [ms] as `m:ss` ("0:07", "1:30"). */
internal fun formatElapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

/** "1.2 MB of 3.4 MB", "1.2 MB" with no total, null before the file appears. */
internal fun copiedText(state: RecordState.Copying): String? {
    val bytes = state.bytes ?: return null
    return state.total?.let { "${recordedSize(bytes)} of ${recordedSize(it)}" } ?: recordedSize(bytes)
}

/**
 * One line for the job's step, as the Traces list row shows it: "Recording 0:07 / 0:10" ("Recording 0:07" for "Until
 * I stop"), "Copying 1.2 MB of 3.4 MB", "Opening", or the failure.
 */
fun recordStepText(state: RecordState, options: TraceRecordOptions): String = when (state) {
    is RecordState.Recording ->
        if (options.length == TraceLength.UntilStop) "Recording ${formatElapsed(state.elapsedMs)}"
        else "Recording ${formatElapsed(state.elapsedMs)} / ${formatElapsed(state.totalMs)}"
    is RecordState.Copying -> copiedText(state)?.let { "Copying $it" } ?: CopyingTitle
    RecordState.Opening -> OpeningTitle
    is RecordState.Failed -> state.message
    is RecordState.Done -> OpeningTitle
}

/**
 * The ring's fill: elapsed of total while recording (none for "Until I stop": it spins), bytes of total while copying,
 * none (spinning) while opening.
 */
fun recordProgress(state: RecordState, options: TraceRecordOptions): Float? = when (state) {
    is RecordState.Recording ->
        if (options.length == TraceLength.UntilStop || state.totalMs <= 0) null
        else (state.elapsedMs.toFloat() / state.totalMs).coerceIn(0f, 1f)
    is RecordState.Copying -> {
        val b = state.bytes
        val t = state.total
        if (b == null || t == null || t <= 0) null else (b.toFloat() / t).coerceIn(0f, 1f)
    }
    else -> null
}

/** Form to running view (and back): the sideways shared axis, a plain fade under reduce motion. */
internal fun recordSwitch(toRunning: Boolean, reduce: Boolean): AxisSwitch {
    if (reduce) return AxisSwitch(AxisSwitch.Axis.Horizontal, 0.dp, 120, 0.dp, 120, enterDelayMillis = 0)
    val d = if (toRunning) 1 else -1
    return AxisSwitch(
        AxisSwitch.Axis.Horizontal,
        exitOffset = TAB_SLIDE * -d, exitMillis = TAB_OUT_MILLIS,
        enterOffset = TAB_SLIDE * d, enterMillis = TAB_IN_MILLIS, enterDelayMillis = TAB_OUT_MILLIS,
    )
}

/** Which of the running view's looks [state] has; the title and footer change (with a fade) only when this does. */
private enum class Step { Recording, Copying, Opening, Failed }

private fun RecordState.step(): Step = when (this) {
    is RecordState.Recording -> Step.Recording
    is RecordState.Copying -> Step.Copying
    is RecordState.Failed -> Step.Failed
    RecordState.Opening, is RecordState.Done -> Step.Opening
}

/**
 * The record dialog's running view for a job on [deviceName]: a ring (elapsed of total while recording, bytes of total
 * while copying, spinning while opening or for "Until I stop"), the step's title and line, and the steps. The footer
 * has Discard and Stop now while recording, Close while copying or opening, and Close and Try again after a failure.
 * The phone's buffer use is not read, so no buffer row shows.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecordRunning(
    deviceName: String,
    state: RecordState,
    options: TraceRecordOptions,
    onStop: () -> Unit,
    onDiscard: () -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = LocalReduceMotion.current
    val colors = MaterialTheme.colorScheme
    val step = state.step()
    Column(modifier.testTag(RecordRunningTag)) {
        Box(Modifier.weight(1f, fill = false)) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RunningRing(state, options)
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        (fadeIn(tween(if (reduce) 120 else 220, delayMillis = if (reduce) 0 else 90)) togetherWith fadeOut(tween(if (reduce) 120 else 90)))
                            .using(SizeTransform(clip = false) { _, _ -> if (reduce) snap() else layoutSpring() })
                    },
                    contentAlignment = Alignment.TopCenter,
                    label = "recordStep",
                ) { shown ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            when (shown) {
                                Step.Recording -> recordingOnText(deviceName)
                                Step.Copying -> CopyingTitle
                                Step.Opening -> OpeningTitle
                                Step.Failed -> RecordFailedTitle
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                        // The live line reads the current state, so bytes update without a fade.
                        val line = when (shown) {
                            Step.Recording -> RecordingHintText
                            Step.Copying -> (state as? RecordState.Copying)?.let(::copiedText) ?: "Waiting for the file"
                            Step.Opening -> OpeningHintText
                            Step.Failed -> (state as? RecordState.Failed)?.message.orEmpty()
                        }
                        Text(
                            line,
                            modifier = Modifier.widthIn(max = 440.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (shown == Step.Failed) colors.error else colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                if (step != Step.Failed) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        RecordSteps.forEachIndexed { i, label ->
                            val at = step.ordinal
                            val color by animateColorAsState(
                                when {
                                    i == at -> colors.primary
                                    i < at -> colors.onSurface
                                    else -> colors.onSurfaceVariant.copy(alpha = 0.6f)
                                },
                                tween(200),
                                label = "recordStepColor",
                            )
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (i == at) FontWeight.SemiBold else FontWeight.Normal,
                                color = color,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                (fadeIn(tween(if (reduce) 120 else 200)) togetherWith fadeOut(tween(if (reduce) 120 else 90)))
                    .using(SizeTransform(clip = false) { _, _ -> if (reduce) snap() else layoutSpring() })
            },
            label = "recordFooter",
        ) { shown ->
            RunningFooter(shown, onStop, onDiscard, onTryAgain, onClose)
        }
    }
}

@Composable
private fun RunningRing(state: RecordState, options: TraceRecordOptions) {
    val colors = MaterialTheme.colorScheme
    if (state is RecordState.Failed) {
        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = colors.error, modifier = Modifier.size(56.dp))
        return
    }
    val color by animateColorAsState(if (state is RecordState.Recording) colors.error else colors.primary, tween(250), label = "ringColor")
    Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
        JobRing(recordProgress(state, options), size = 132.dp, stroke = 8.dp, color = color)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            when (state) {
                is RecordState.Recording -> {
                    Text(formatElapsed(state.elapsedMs), style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace, maxLines = 1)
                    Text(
                        if (options.length == TraceLength.UntilStop) "until you stop" else "of ${formatElapsed(state.totalMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                is RecordState.Copying -> recordProgress(state, options)?.let { f ->
                    Text("${(f * 100).toInt()}%", style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, maxLines = 1)
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun RunningFooter(step: Step, onStop: () -> Unit, onDiscard: () -> Unit, onTryAgain: () -> Unit, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val note = when (step) {
        Step.Recording -> "Closing this keeps it recording."
        Step.Copying, Step.Opening -> "Closing this keeps it going."
        Step.Failed -> "Nothing was kept."
    }
    AdaptiveRow(
        text = { Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) },
        control = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                when (step) {
                    Step.Recording -> {
                        TextButton(onClick = onDiscard) { Text(DiscardText, maxLines = 1) }
                        Button(
                            onClick = onStop,
                            colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                        ) { Text(StopNowText, maxLines = 1) }
                    }
                    Step.Copying, Step.Opening -> TextButton(onClick = onClose) { Text("Close", maxLines = 1) }
                    Step.Failed -> {
                        TextButton(onClick = onClose) { Text("Close", maxLines = 1) }
                        Button(onClick = onTryAgain) { Text(TryAgainText, maxLines = 1) }
                    }
                }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 16.dp),
        textMin = 160.dp,
        fillControlWhenStacked = true,
    )
}
