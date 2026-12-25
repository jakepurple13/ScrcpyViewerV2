package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.PendingState
import java.util.Locale

// What a row shows of a download: a new emulator on its way to being a real one, or one that waits for its tools. The row
// itself is EmulatorRowItem.

internal fun pendingSubtitle(state: PendingState): Subtitle = when (state) {
    PendingState.Waiting -> Subtitle("Waiting")
    // The numbers change in place: only the words before them would be worth a fade.
    is PendingState.Downloading -> Subtitle("Downloading ${downloadedOf(state)}", group = "downloading")
    is PendingState.Unpacking -> if (state.tool) Subtitle("Installing Android Emulator…", lines = 2) else Subtitle("Unpacking…")
    // All of it, however narrow the row: it says what the user has to do.
    PendingState.WaitingForStop -> Subtitle("Stop all emulators to update Android Emulator.", lines = 4)
    PendingState.Creating -> Subtitle("Creating…")
    is PendingState.Failed -> Subtitle(state.reason, error = true, lines = 4)
}

/** "1.1 of 2.2 GB": both in the unit of the whole. */
private fun downloadedOf(state: PendingState.Downloading): String {
    val gb = 1024.0 * 1024 * 1024
    val (unit, name) = if (state.total >= gb) gb to "GB" else gb / 1024 to "MB"
    return String.format(Locale.ROOT, "%.1f of %.1f %s", state.bytes / unit, state.total / unit, name)
}

private val PendingState.Downloading.share: Float
    get() = if (total <= 0) 0f else (bytes.toDouble() / total).toFloat().coerceIn(0f, 1f)

/** Rounded down, so that 100 is only said once all of it is there. */
internal val PendingState.Downloading.percent: Int
    get() = if (total <= 0) 0 else (bytes * 100 / total).toInt().coerceIn(0, 100)

/** One pass of the sweep. */
private const val SWEEP_MILLIS = 1500

/** How much of the track the sweep covers. */
private const val SWEEP_SHARE = 0.4f

/** Where the sweep stands without motion: in the middle, so it doesn't look like a share of the download. */
private const val SWEEP_STILL = 0.5f

/**
 * The 3 dp bar under the subtitle, in the place of the boot track. It follows the bytes, sweeps while there are none to
 * follow, and is empty while another emulator's download goes first ([queued]). It leaves when the download failed or
 * there is none any more ([state] is null then).
 */
@Composable
internal fun PendingTrack(state: PendingState?, queued: Boolean, motion: Boolean) {
    val shown = state != null && state !is PendingState.Failed
    val share = (state as? PendingState.Downloading)?.share
    // A download seen for the first time shows where it is. A retry comes in from zero.
    val seen = remember { Held(false) }
    val fresh = remember(shown) { Animatable(if (seen.value) 0f else share ?: 0f).also { seen.value = true } }
    val fill = heldWhileLeaving(shown, fresh)
    LaunchedEffect(fill, share) {
        // Aims at bytes that are there, so it is never ahead of them.
        if (share != null && share > fill.value) fill.animateTo(share, trackFillSpec(motion))
    }
    val sweeping = heldWhileLeaving(shown, state !is PendingState.Downloading && !queued)
    val sweep = animateFloatAsState(if (sweeping) 1f else 0f, menuItemAlphaSpec(motion), label = "sweep")
    val visible = remember { MutableTransitionState(shown) }
    visible.targetState = shown
    val color = MaterialTheme.colorScheme.primary
    AnimatedVisibility(visible, enter = trackEnter(motion), exit = trackExit(motion)) {
        val swept by remember { derivedStateOf { sweep.value > 0f } }
        val place = if (motion && (sweeping || swept)) sweepPlace() else remember { mutableFloatStateOf(SWEEP_STILL) }
        Box(
            Modifier.fillMaxWidth().padding(top = 6.dp).height(3.dp)
                .semantics {
                    val progress = when {
                        // Whole percent, so a screen reader isn't told of every packet.
                        state is PendingState.Downloading -> ProgressBarRangeInfo(state.percent / 100f, 0f..1f)
                        sweeping -> ProgressBarRangeInfo.Indeterminate
                        else -> return@semantics
                    }
                    contentDescription = "Progress"
                    progressBarRangeInfo = progress
                }
                .drawBehind {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(color.copy(alpha = 0.2f), cornerRadius = r)
                    val bar = sweep.value
                    drawRoundRect(color.copy(alpha = 1f - bar), size = Size(size.width * fill.value, size.height), cornerRadius = r)
                    // It comes in from the left end and leaves at the right one.
                    val from = place.value * (1f + SWEEP_SHARE) - SWEEP_SHARE
                    val left = size.width * from.coerceAtLeast(0f)
                    val right = size.width * (from + SWEEP_SHARE).coerceAtMost(1f)
                    drawRoundRect(color.copy(alpha = bar), Offset(left, 0f), Size((right - left).coerceAtLeast(0f), size.height), r)
                },
        )
    }
}

/** From 0 to 1, over and over. */
@Composable
private fun sweepPlace(): State<Float> = rememberInfiniteTransition(label = "sweep").animateFloat(
    0f, 1f, infiniteRepeatable(tween(SWEEP_MILLIS, easing = FastOutSlowInEasing)), label = "sweep place",
)

/** The ⋮ menu of a failed one. Nothing was made yet, so Delete asks nothing. */
@Composable
internal fun PendingMenu(onDelete: () -> Unit, motion: Boolean) {
    DangerMenuItem("Delete", Icons.Filled.Delete, enabled = true, onClick = onDelete, motion)
}
