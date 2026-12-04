package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.expandFadeIn
import com.programmersbox.scrcpyviewer.ui.common.shrinkFadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

/**
 * A job's progress ring: determinate at [progress], gliding to each new value (at once under reduce motion), or
 * spinning when [progress] is null. The value is read only while drawing.
 */
@Composable
internal fun JobRing(progress: Float?, size: Dp, stroke: Dp, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    if (progress == null) {
        CircularProgressIndicator(modifier.size(size), color = color, strokeWidth = stroke)
    } else {
        val reduceMotion = LocalReduceMotion.current
        val shown by animateFloatAsState(progress, if (reduceMotion) snap() else tween(PROGRESS_MILLIS, easing = LinearEasing))
        CircularProgressIndicator(
            progress = { shown },
            modifier = modifier.size(size),
            color = color,
            strokeWidth = stroke,
            trackColor = color.copy(alpha = 0.2f),
        )
    }
}

/**
 * [items] in a column, each row expanding in when it arrives and collapsing out when it leaves (fading under reduce
 * motion). A leaving row keeps its last value until its collapse ends. Rows there on the first frame don't animate.
 */
@Composable
internal fun <T> ExpandingRows(
    items: List<T>,
    key: (T) -> Any,
    tag: ((Any) -> String)? = null,
    row: @Composable (T) -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    var shown by remember { mutableStateOf(items.map { key(it) to it }) }
    val live = items.mapTo(HashSet(), key)
    val rows = mergeRows(shown, items, key)
    SideEffect { if (shown != rows) shown = rows }
    val composed = remember { BooleanArray(1) }
    SideEffect { composed[0] = true }
    Column {
        rows.forEach { (k, item) ->
            key(k) {
                val visible = remember { MutableTransitionState(!composed[0]) }
                visible.targetState = k in live
                AnimatedVisibility(
                    visible,
                    modifier = if (tag != null) Modifier.testTag(tag(k)) else Modifier,
                    enter = if (reduceMotion) fadeIn(tween(120)) else expandFadeIn(),
                    exit = if (reduceMotion) fadeOut(tween(120)) else shrinkFadeOut(),
                ) {
                    row(item)
                }
                if (visible.isIdle && !visible.currentState && k !in live) {
                    SideEffect { shown = shown.filterNot { it.first == k } }
                }
            }
        }
    }
}

/** The outline flashed on a window asked to open again, at [alpha]. */
@Composable
internal fun FlashOutline(alpha: Float) {
    val color = MaterialTheme.colorScheme.primary
    Box(
        Modifier.fillMaxSize().drawBehind {
            if (alpha > 0f) {
                val w = 4.dp.toPx()
                drawRect(color.copy(alpha = alpha.coerceIn(0f, 1f)), topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w), style = Stroke(w))
            }
        },
    )
}

/** Progress values glide this long to each new reading. */
internal const val PROGRESS_MILLIS = 300

/**
 * The rows to show: [shown] in its order with live values from [items], rows that left kept (they are collapsing),
 * and new items inserted after the item before them in [items].
 */
internal fun <T> mergeRows(shown: List<Pair<Any, T>>, items: List<T>, key: (T) -> Any): List<Pair<Any, T>> {
    val live = items.associateBy(key)
    val out = shown.map { (k, v) -> k to (live[k] ?: v) }.toMutableList()
    var previous = -1
    for (item in items) {
        val k = key(item)
        val at = out.indexOfFirst { it.first == k }
        if (at >= 0) {
            previous = at
            continue
        }
        out.add(previous + 1, k to item)
        previous += 1
    }
    return out
}
