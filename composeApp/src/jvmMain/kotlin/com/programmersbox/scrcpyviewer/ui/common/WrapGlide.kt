package com.programmersbox.scrcpyviewer.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt

/**
 * A row's height: when [wrap] flips with [glide] it glides on the layout spring from the height it had to its new
 * one (the new content clipped to it); otherwise, and once settled, it is the content's height in the same frame, so a
 * window drag re-wraps rows at once.
 */
@Composable
internal fun Modifier.wrapGlide(wrap: Boolean, glide: Boolean): Modifier {
    val shown = remember { intArrayOf(-1) }
    // Keyed on wrap: the glide starts in the composition that flips it, so no frame lands at the new height first.
    val from = remember(wrap) { shown[0] }
    val progress = remember(wrap) { Animatable(if (glide && from >= 0) 0f else 1f) }
    LaunchedEffect(progress) { if (progress.value < 1f) progress.animateTo(1f, layoutSpring()) }
    return clipToBounds().layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        val t = progress.value
        val h = if (from < 0 || t == 1f) p.height else (from + (p.height - from) * t).roundToInt().coerceAtLeast(0)
        shown[0] = h
        layout(p.width, h) { p.placeRelative(0, 0) }
    }
}
