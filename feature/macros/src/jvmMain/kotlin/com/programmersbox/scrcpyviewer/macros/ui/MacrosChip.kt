package com.programmersbox.scrcpyviewer.macros.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.actions.macros.PlayResult
import com.programmersbox.scrcpyviewer.macros.MacrosScreen
import com.programmersbox.scrcpyviewer.macros.MacrosState
import kotlinx.coroutines.delay

/** "Recording 0:07 · 3 steps" ("1 step"). */
fun recordingChipText(elapsedMs: Long, steps: Int): String {
    val s = elapsedMs / 1000
    return "Recording ${s / 60}:${(s % 60).toString().padStart(2, '0')} · $steps ${if (steps == 1) "step" else "steps"}"
}

/** "Failed · step 3": a play that stopped at step 3, for 1.2 s. */
fun failedChipText(step: Int): String = "Failed · step $step"

/** "Playing 2/6". */
fun playingChipText(step: Int, total: Int): String = "Playing $step/$total"

/** The chip's width in the title bar: its text, or only its dot when [compact]. */
fun macrosChipWidth(compact: Boolean): Dp = if (compact) 28.dp else 200.dp

/** Whether [state] has a chip to show now: recording, playing, or a play that just finished or failed. */
@Composable
fun rememberMacrosChipShown(state: MacrosState?): Boolean {
    state ?: return false
    val screen by state.screen.collectAsState()
    val result by state.lastResult.collectAsState()
    var doneShown by remember { mutableStateOf(false) }
    LaunchedEffect(result) {
        if (result != null) {
            doneShown = true
            delay(DONE_MS)
            doneShown = false
        }
    }
    return screen is MacrosScreen.Recording || screen is MacrosScreen.Playing || doneShown
}

/**
 * The title bar's macro chip: red "Recording 0:07 · 3 steps" with a pulsing dot, "Playing 2/6", then "Done" (or red
 * "Failed · step 3", which a click opens the Macros tab on) for 1.2 s. Only the dot when [compact]. The dot holds still under [reduceMotion]. Show it while
 * [rememberMacrosChipShown] is true.
 */
@Composable
fun MacrosChip(state: MacrosState, reduceMotion: Boolean, compact: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val screen by state.screen.collectAsState()
    val elapsed by state.elapsedMs.collectAsState()
    val result by state.lastResult.collectAsState()
    val colors = MaterialTheme.colorScheme
    val recording = screen as? MacrosScreen.Recording
    val failed = (result as? PlayResult.Failed)?.takeIf { screen !is MacrosScreen.Playing && recording == null }
    val red = recording != null || failed != null
    val steps = recording?.recording?.steps?.collectAsState()?.value?.size ?: 0
    val text = when (val s = screen) {
        is MacrosScreen.Recording -> recordingChipText(elapsed, steps)
        is MacrosScreen.Playing -> playingChipText(s.step, s.total)
        else -> failed?.let { failedChipText(it.step) } ?: "Done"
    }
    val bg by animateColorAsState(if (red) colors.errorContainer else colors.primaryContainer, tween(200), label = "macroChipFill")
    val fg by animateColorAsState(if (red) colors.onErrorContainer else colors.onPrimaryContainer, tween(200), label = "macroChipText")
    val dot = if (red) colors.error else colors.primary
    val pulse = if (reduceMotion || recording == null) {
        1f
    } else {
        rememberInfiniteTransition(label = "macroDot")
            .animateFloat(1f, 0.3f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "macroDotAlpha").value
    }
    Row(
        modifier
            .height(28.dp)
            .widthIn(max = macrosChipWidth(false))
            .background(bg, CircleShape)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = text }
            .padding(horizontal = if (compact) 9.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(10.dp).alpha(pulse).background(dot, CircleShape))
        if (!compact) {
            Text(text, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

private const val DONE_MS = 1_200L
