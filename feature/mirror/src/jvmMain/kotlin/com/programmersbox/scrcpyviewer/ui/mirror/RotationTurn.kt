package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import java.awt.Rectangle
import kotlin.math.abs

/** A device rotation: the picture turns and the window reshapes together over this long. */
const val ROTATION_MILLIS = 450

/**
 * Android plays its own rotation in the video for about 300 ms after the frame changed shape. A copy of the old frame
 * covers that, then fades to the live video over [OLD_FRAME_FADE_MILLIS].
 */
const val OLD_FRAME_HOLD_MILLIS = 300
const val OLD_FRAME_FADE_MILLIS = 150

/** The stage's size (px) before and after the window reshapes for a rotation. */
data class StageReshape(val from: IntSize, val to: IntSize)

/**
 * How a turning picture is drawn: [size] is its size before it is turned by [degrees] (clockwise) about the stage's
 * middle.
 */
data class TurnedPicture(val size: Size, val degrees: Float)

/**
 * [window] resized to [width] x [height] around its middle, then moved only as far as [workArea] needs. One too large
 * for the area starts at the area's top-left corner, so its title bar stays in reach.
 */
fun turnedBounds(window: Rectangle, width: Int, height: Int, workArea: Rectangle): Rectangle {
    fun place(middle: Int, size: Int, start: Int, room: Int): Int =
        (middle - size / 2).coerceAtMost(start + room - size).coerceAtLeast(start)
    return Rectangle(
        place(window.x + window.width / 2, width, workArea.x, workArea.width),
        place(window.y + window.height / 2, height, workArea.y, workArea.height),
        width, height,
    )
}

/**
 * How far along a turn is (0..1). While the window reshapes this comes from the [stage]'s real size, so the picture
 * follows the window whatever moves it (AppKit has its own clock); else it is the eased [clock]. Always 1 once
 * [clock] is, so a window stopped short by its minimum size still leaves the picture upright.
 */
fun turnProgress(stage: Size, reshape: StageReshape?, clock: Float): Float {
    if (clock >= 1f || reshape == null) return clock.coerceIn(0f, 1f)
    val width = reshape.to.width - reshape.from.width
    val height = reshape.to.height - reshape.from.height
    return when {
        width == 0 && height == 0 -> clock
        abs(width) >= abs(height) -> (stage.width - reshape.from.width) / width
        else -> (stage.height - reshape.from.height) / height
    }.coerceIn(0f, 1f)
}

/**
 * The new frame's picture [progress] of the way through a turn that starts [from] degrees round, exactly over the
 * [oldImage] (the old picture's size), and ends upright at [newImage]. Smaller on the way, so its corners stay inside
 * the [stage] it is centred on.
 */
fun turnedPicture(oldImage: Size, newImage: Size, stage: Size, from: Float, progress: Float): TurnedPicture {
    val degrees = from * (1f - progress)
    // A quarter turn round, the new picture's width lies along the old one's height.
    val size = Size(
        oldImage.height + (newImage.width - oldImage.height) * progress,
        oldImage.width + (newImage.height - oldImage.width) * progress,
    )
    return TurnedPicture(size * turnFitScale(size, stage, degrees), degrees)
}

/** The opacity of the old frame's copy [elapsedMillis] into the turn. */
fun oldFrameAlpha(elapsedMillis: Float): Float =
    (1f - (elapsedMillis - OLD_FRAME_HOLD_MILLIS) / OLD_FRAME_FADE_MILLIS).coerceIn(0f, 1f)
