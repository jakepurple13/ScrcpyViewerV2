package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.files.formatSize
import com.programmersbox.scrcpyviewer.ui.common.CLOSE_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.OvershootEasing
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

/** The dialog's body text. A Samsung A15 took about 10 minutes, so it promises no time. */
internal const val TAKE_REPORT_BODY = "This can take several minutes. You can keep using the phone."

/** Test tag of the take-report dialog's card. */
internal const val TakeReportCardTag = "take-report-card"

/**
 * The take-report dialog's card for [job]: the device, a bar, the three steps (Collecting on the phone with its
 * percent, Copying to this computer with the size copied, Opening) and Cancel / Keep working.
 */
@Composable
fun TakeReportDialog(job: BugReportJob, onCancel: () -> Unit, onKeepWorking: () -> Unit, modifier: Modifier = Modifier) {
    val state = job.state
    val step = when (state) {
        is JobState.Collecting, is JobState.Failed -> 0
        is JobState.Copying -> 1
        JobState.Opening -> 2
        is JobState.Done -> 3
    }
    Surface(
        modifier = modifier.dialogWidth(400.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
            Text("Taking a bug report on ${job.deviceName}", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(TAKE_REPORT_BODY, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            ReportBar(jobProgress(state))
            Spacer(Modifier.height(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val collecting = state as? JobState.Collecting
                StepRow(
                    "Collecting on the phone",
                    done = step > 0,
                    current = step == 0,
                    trailing = collecting?.fraction?.let { "${percent(it)}%" },
                )
                val copied = (state as? JobState.Copying)?.bytes
                StepRow(
                    if (copied != null) "Copying to this computer · ${formatSize(copied)}" else "Copying to this computer",
                    done = step > 1,
                    current = step == 1,
                )
                StepRow("Opening", done = step > 2, current = step == 2)
            }
            // The ticker runs only while the dialog is composed for a running job.
            val now by rememberTickingNow(state !is JobState.Failed && state !is JobState.Done, job.startedAtMillis)
            Spacer(Modifier.height(12.dp))
            Text(
                "Elapsed ${formatElapsed(now - job.startedAtMillis)}",
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onCancel) { Text("Cancel", maxLines = 1) }
                FilledTonalButton(onClick = onKeepWorking) { Text("Keep working", maxLines = 1) }
            }
        }
    }
}

/** The dialog's bar: determinate and gliding at [progress] (at once under reduce motion), indeterminate when null. */
@Composable
private fun ReportBar(progress: Float?) {
    val modifier = Modifier.fillMaxWidth()
    if (progress == null) {
        LinearProgressIndicator(modifier)
    } else {
        val reduceMotion = LocalReduceMotion.current
        val shown by animateFloatAsState(progress, if (reduceMotion) snap() else tween(PROGRESS_MILLIS, easing = LinearEasing))
        LinearProgressIndicator(progress = { shown }, modifier = modifier)
    }
}

/** One step: its mark (outlined while waiting, accent ring while [current], filled with a check once [done]) and label. */
@Composable
private fun StepRow(label: String, done: Boolean, current: Boolean, trailing: String? = null) {
    val scheme = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    val colorSpec = tween<Color>(if (reduceMotion) 120 else OPEN_MILLIS)
    val ring by animateColorAsState(if (done || current) scheme.primary else scheme.outline, colorSpec)
    val fill by animateColorAsState(if (done) scheme.primary else Color.Transparent, colorSpec)
    val text by animateColorAsState(if (done || current) scheme.onSurface else scheme.onSurfaceVariant, colorSpec)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(18.dp).background(fill, CircleShape).border(1.5.dp, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.animation.AnimatedVisibility(
                done,
                enter = if (reduceMotion) fadeIn(tween(120)) else scaleIn(tween(OPEN_MILLIS, easing = OvershootEasing)) + fadeIn(),
                exit = if (reduceMotion) fadeOut(tween(120)) else scaleOut(tween(CLOSE_MILLIS)) + fadeOut(),
            ) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(12.dp))
            }
        }
        Text(label, style = MaterialTheme.typography.bodyMedium, color = text, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.bodyMedium, color = text)
    }
}

/**
 * Which job's take-report dialog the main window shows, and where the Reports rail item is, so "Keep working" can
 * shrink the dialog into it. [show] it for a job started from the main window.
 */
@Stable
class TakeReportDialogState {
    /** The job the dialog is for, until it has fully left. */
    var serial by mutableStateOf<String?>(null)
        private set

    /** "Keep working" was pressed: the dialog is shrinking into the rail item. */
    internal var toRail by mutableStateOf(false)
        private set

    /** The Reports rail item's icon in window coordinates. Not snapshot state: read while drawing. */
    var railBounds: Rect? = null

    /** The job the dialog shows, which the rail ring leaves out until "Keep working" hands it over. */
    val coveredSerial: String? get() = if (toRail) null else serial

    fun show(serial: String) {
        this.serial = serial
        toRail = false
    }

    fun keepWorking() {
        if (serial != null) toRail = true
    }

    internal fun closed() {
        serial = null
        toRail = false
    }
}

/**
 * The take-report dialog for [state]'s job in [jobs]. It scales in; "Keep working" (or Esc) shrinks it toward the
 * Reports rail item while fading, as the rail ring scales in; the job ending (opened, failed, cancelled) fades it
 * out. Under reduce motion it only fades. Cancel calls [onCancel] with the job's serial.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TakeReportDialogHost(state: TakeReportDialogState, jobs: Map<String, BugReportJob>, onCancel: (String) -> Unit) {
    val serial = state.serial
    val job = serial?.let { jobs[it] }
    // The job as last seen, so the card keeps its content while it leaves after the job ended. Plain holder: read
    // only in this composition.
    val last = remember(serial) { arrayOfNulls<BugReportJob>(1) }
    if (job != null) last[0] = job
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = job != null && !state.toRail
    if (last[0] != null && visibility.isIdle && !visibility.currentState && !visibility.targetState) {
        // Shown, then gone (kept working, or the job ended): let it go.
        SideEffect { if (state.serial == serial) state.closed() }
    } else if (serial != null && last[0] == null) {
        // Not in [jobs] yet: the jobs list can reach this composition a frame after the request. A job that ended
        // before it ever showed is let go after a few frames, so the rail ring doesn't leave it out.
        LaunchedEffect(serial) {
            repeat(UNSEEN_JOB_FRAMES) { withFrameNanos { } }
            if (state.serial == serial) state.closed()
        }
    }
    val shown = last[0]
    if (shown == null || (!visibility.currentState && !visibility.targetState)) return

    Dialog(
        onDismissRequest = state::keepWorking,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            usePlatformInsets = false,
            scrimColor = Color.Transparent,
            animateTransition = false,
        ),
    ) {
        val reduceMotion = LocalReduceMotion.current
        val scrimColor = remember { DialogProperties().scrimColor }
        val transition = rememberTransition(visibility, label = "take report dialog")
        // Position and size: the layout spring (nothing under reduce motion). Opacity: short tweens.
        val move by transition.animateFloat(
            transitionSpec = { if (reduceMotion) snap() else layoutSpring() },
            label = "move",
        ) { if (it) 1f else 0f }
        val fade by transition.animateFloat(
            transitionSpec = {
                if (targetState) tween(OPEN_MILLIS, easing = EmphasizedDecelerate)
                else tween(if (state.toRail) TO_RAIL_FADE_MILLIS else CLOSE_MILLIS, easing = EmphasizedAccelerate)
            },
            label = "fade",
        ) { if (it) 1f else 0f }
        val geometry = remember { CardGeometry() }
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(scrimColor, alpha = scrimColor.alpha * fade) },
            contentAlignment = Alignment.Center,
        ) {
            TakeReportDialog(
                shown,
                onCancel = { onCancel(shown.serial) },
                onKeepWorking = state::keepWorking,
                modifier = Modifier
                    .onGloballyPositioned { geometry.card = it.boundsInWindow() }
                    .graphicsLayer {
                        alpha = fade
                        if (reduceMotion) return@graphicsLayer
                        val card = geometry.card
                        val rail = state.railBounds
                        if (state.toRail && card != null && rail != null && card.width > 0f) {
                            // 0 at the dialog's place, 1 at the rail item; the spring's overshoot is clamped.
                            val p = (1f - move).coerceIn(0f, 1f)
                            val s = lerp(1f, maxOf(rail.width / card.width, rail.height / card.height), p).coerceAtLeast(0f)
                            scaleX = s
                            scaleY = s
                            transformOrigin = TransformOrigin.Center
                            val to: Offset = rail.center - card.center
                            translationX = to.x * p
                            translationY = to.y * p
                        } else {
                            val s = lerp(ENTER_SCALE, 1f, move).coerceAtLeast(0f)
                            scaleX = s
                            scaleY = s
                        }
                    }
                    .testTag(TakeReportCardTag),
            )
        }
    }
}

/** The card's laid-out place in window coordinates (the rail item's are too), read while drawing. */
private class CardGeometry {
    var card: Rect? = null
}

/** Frames a requested dialog waits for its job to appear in the jobs list before letting the request go. */
private const val UNSEEN_JOB_FRAMES = 30

/** The dialog grows in from this scale. */
private const val ENTER_SCALE = 0.9f

/** Shrinking into the rail fades over this long, a little slower than a plain close, so the move reads. */
private const val TO_RAIL_FADE_MILLIS = 380
