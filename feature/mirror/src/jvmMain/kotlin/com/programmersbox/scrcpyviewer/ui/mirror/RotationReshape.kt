package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.unit.IntSize
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where a window goes for a rotation: its [bounds] (window units) and its [stage]'s sizes (px) before and after. */
data class ReshapeTarget(val bounds: Rectangle, val stage: StageReshape)

/**
 * Where [window], whose [stage] (px) showed an [oldFrame], goes to show the turned [newFrame]: the stage keeps its
 * longer side as far as [workArea] has room, and the window its middle. At a fixed scale (not [fit]; the default once the
 * first frame is in) the stage's sides swap, as long as it showed the whole [picture] (the old one's size, px).
 *
 * Null when the window keeps its size: it isn't [floating], its bounds are someone else's ([held]), the [aspectLock] is
 * off, the picture is zoomed in past the stage, or the window has the shape already.
 */
fun reshapeTarget(
    window: Rectangle,
    stage: IntSize,
    picture: IntSize,
    oldFrame: IntSize,
    newFrame: IntSize,
    workArea: Rectangle,
    density: Float,
    floating: Boolean,
    held: Boolean,
    fit: Boolean,
    aspectLock: Boolean,
): ReshapeTarget? {
    if (!floating || held || !aspectLock || stage.width <= 0 || stage.height <= 0) return null
    if (!fit && (picture.width > stage.width + 2 || picture.height > stage.height + 2)) return null
    // Title bar, toolbar, an open sheet: they keep their size.
    val chromeWidth = window.width * density - stage.width
    val chromeHeight = window.height * density - stage.height
    val maxWidth = (workArea.width * density - chromeWidth).coerceAtLeast(1f)
    val maxHeight = (workArea.height * density - chromeHeight).coerceAtLeast(1f)
    val target = if (fit) {
        // Never taller than fits, nor (by the frame's aspect) than what is as wide as fits.
        val tallest = minOf(maxHeight, maxWidth * newFrame.height / newFrame.width).toInt()
        aspectLockedStage(stage, stage, oldFrame, newFrame, tallest)
    } else {
        IntSize(minOf(stage.height, maxWidth.toInt()), minOf(stage.width, maxHeight.toInt()))
    }
    if (abs(target.width - stage.width) <= 2 && abs(target.height - stage.height) <= 2) return null
    val bounds = turnedBounds(
        window,
        ((target.width + chromeWidth) / density).roundToInt(),
        ((target.height + chromeHeight) / density).roundToInt(),
        workArea,
    )
    return ReshapeTarget(bounds, StageReshape(stage, target))
}

/** The fixed scale [zoom] for a turned [frame] in a [stage] of its new size: smaller only if the frame would not fit. */
fun turnedZoom(zoom: Float, stage: IntSize, frame: IntSize): Float =
    minOf(zoom, stage.width.toFloat() / frame.width, stage.height.toFloat() / frame.height)
