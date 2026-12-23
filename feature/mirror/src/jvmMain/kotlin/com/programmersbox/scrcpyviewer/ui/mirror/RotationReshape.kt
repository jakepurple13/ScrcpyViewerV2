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
 * first frame is in) the stage's sides swap, as long as it showed the whole [picture] (the old one's size, px); without
 * the room for that, the stage takes the picture's shape.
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
        val width = minOf(stage.height.toFloat(), maxWidth)
        val height = minOf(stage.width.toFloat(), maxHeight)
        // No room for the turned picture: it gets smaller (turnedZoom), and the stage its shape.
        val shrink = minOf(width / picture.height, height / picture.width)
        if (shrink < 1f) IntSize((picture.height * shrink).roundToInt(), (picture.width * shrink).roundToInt()) else IntSize(width.toInt(), height.toInt())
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

/** A mirror window at rest: its [bounds] (window units), its [stage] (px), its fixed [zoom] (null on Fit) and [frame]. */
data class WindowRest(val bounds: Rectangle, val stage: IntSize, val zoom: Float?, val frame: IntSize)

/**
 * What a mirror window had before its last rotation, so turning back gives it the same size and scale again: the screen
 * may have had no room for the turned one, and a rotation can come before the last has finished.
 */
class RotationMemory {
    private var from: WindowRest? = null
    private var to: WindowRest? = null

    /** The window turned, or is turning, from [from] to [to]. */
    fun turned(from: WindowRest, to: WindowRest) {
        this.from = from
        this.to = to
    }

    /** The window goes back to [back], from where it was turned to. */
    fun swap(back: WindowRest) {
        from = to
        to = back
    }

    fun forget() {
        from = null
        to = null
    }

    /**
     * Where the window goes back to for a [newFrame], or null when that isn't known: the phone didn't turn back, or the
     * user has resized the window or changed the scale since. Not asked [midTurn], where the size is the turn's own. A
     * window moved since keeps its middle, inside [workArea].
     */
    fun back(now: WindowRest, newFrame: IntSize, midTurn: Boolean, workArea: Rectangle): WindowRest? {
        val before = from ?: return null
        val after = to ?: return null
        val scale = before.frame.width.toFloat() / newFrame.width
        if (abs(newFrame.height * scale - before.frame.height) > before.frame.height * 0.01f) return null
        val bounds = if (midTurn) {
            before.bounds
        } else {
            if (abs(now.bounds.width - after.bounds.width) > 2 || abs(now.bounds.height - after.bounds.height) > 2) return null
            if ((now.zoom == null) != (after.zoom == null) || abs((now.zoom ?: 0f) - (after.zoom ?: 0f)) > 0.001f) return null
            val moved = abs(now.bounds.x - after.bounds.x) > 2 || abs(now.bounds.y - after.bounds.y) > 2
            if (moved) turnedBounds(now.bounds, before.bounds.width, before.bounds.height, workArea) else before.bounds
        }
        return WindowRest(bounds, before.stage, before.zoom?.let { it * scale }, newFrame)
    }
}
