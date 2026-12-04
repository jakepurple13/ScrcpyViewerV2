package com.programmersbox.scrcpyviewer.ui.devices.info

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import kotlin.math.roundToInt

/** Options ↔ Info (motion A): the old tab slides [TAB_SLIDE] and fades out, then the new one slides in from the other side. */
internal const val TAB_OUT_MILLIS = 160

internal const val TAB_IN_MILLIS = 320

internal val TAB_SLIDE = 36.dp

/**
 * One shared-axis switch along [axis]: the outgoing content moves to [exitOffset] and fades out over [exitMillis];
 * the incoming content waits [enterDelayMillis], then moves in from [enterOffset] and fades in over [enterMillis].
 * Offsets are signed (positive is right or down); zero offsets make it a plain fade.
 */
internal data class AxisSwitch(
    val axis: Axis,
    val exitOffset: Dp,
    val exitMillis: Int,
    val enterOffset: Dp,
    val enterMillis: Int,
    val enterDelayMillis: Int,
) {
    enum class Axis { Horizontal, Vertical }
}

/** The [AnimatedContent] transform for this switch. Only offset and alpha animate; the size does not. */
internal fun AxisSwitch.transform(density: Density, reduced: Boolean = false): ContentTransform {
    val enterPx = with(density) { enterOffset.toPx() }.roundToInt()
    val exitPx = with(density) { exitOffset.toPx() }.roundToInt()
    val enterSlide = tween<IntOffset>(enterMillis, enterDelayMillis, EmphasizedDecelerate)
    val exitSlide = tween<IntOffset>(exitMillis, easing = EmphasizedAccelerate)
    var enter: EnterTransition = fadeIn(tween(enterMillis, enterDelayMillis, EmphasizedDecelerate))
    var exit: ExitTransition = fadeOut(tween(exitMillis, easing = EmphasizedAccelerate))
    if (enterPx != 0) {
        enter += when (axis) {
            AxisSwitch.Axis.Horizontal -> slideInHorizontally(enterSlide) { enterPx }
            AxisSwitch.Axis.Vertical -> slideInVertically(enterSlide) { enterPx }
        }
    }
    if (exitPx != 0) {
        exit += when (axis) {
            AxisSwitch.Axis.Horizontal -> slideOutHorizontally(exitSlide) { exitPx }
            AxisSwitch.Axis.Vertical -> slideOutVertically(exitSlide) { exitPx }
        }
    }
    // Both sides fill the pane, so the size seldom changes (it rides the layout spring when it does); clipping keeps
    // the 36 dp slide inside the pane.
    return ContentTransform(enter, exit, sizeTransform = SizeTransform(clip = true) { _, _ -> if (reduced) snap() else layoutSpring() })
}
