package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.unit.IntSize
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where a window goes for a rotation: its [bounds] (window units) and its [stage]'s sizes (px) before and after. */
data class ReshapeTarget(val bounds: Rectangle, val stage: StageReshape)

/**
 * Where [window], whose [stage] (px) showed an [oldFrame], goes to show the turned [newFrame]: the stage keeps its
 * longer side as far as [workArea] has room, and the window its middle. Null when the window keeps its size: it isn't
 * [floating], its bounds are someone else's ([held]), [fit] or the [aspectLock] is off, or it has the shape already.
 */
fun reshapeTarget(
    window: Rectangle,
    stage: IntSize,
    oldFrame: IntSize,
    newFrame: IntSize,
    workArea: Rectangle,
    density: Float,
    floating: Boolean,
    held: Boolean,
    fit: Boolean,
    aspectLock: Boolean,
): ReshapeTarget? {
    if (!floating || held || !fit || !aspectLock || stage.width <= 0 || stage.height <= 0) return null
    // Title bar, toolbar, an open sheet: they keep their size.
    val chromeWidth = window.width * density - stage.width
    val chromeHeight = window.height * density - stage.height
    val maxWidth = (workArea.width * density - chromeWidth).coerceAtLeast(1f)
    val maxHeight = (workArea.height * density - chromeHeight).coerceAtLeast(1f)
    // Never taller than fits, nor (by the frame's aspect) than what is as wide as fits.
    val tallest = minOf(maxHeight, maxWidth * newFrame.height / newFrame.width).toInt()
    val target = aspectLockedStage(stage, stage, oldFrame, newFrame, tallest)
    if (abs(target.width - stage.width) <= 2 && abs(target.height - stage.height) <= 2) return null
    val bounds = turnedBounds(
        window,
        ((target.width + chromeWidth) / density).roundToInt(),
        ((target.height + chromeHeight) / density).roundToInt(),
        workArea,
    )
    return ReshapeTarget(bounds, StageReshape(stage, target))
}
