package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.ui.window.ScreenArea
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Start-aligned at its own width but never narrower than the space it is given (so it can overflow, to be clipped,
 * but leaves no gap).
 */
internal val AtLeastAvailableWidth: Modifier = Modifier.layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth, maxWidth = Constraints.Infinity))
    layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(0, 0) }
}

/** How long the stage size must hold still before the aspect ratio lock corrects the window. */
internal const val ASPECT_SETTLE_MS = 150L

/** How long after the window resizes itself (new frame size, Fit) its bounds changes still count as the app's. */
internal const val APP_RESIZE_HOLD_MS = 500L

/**
 * Heights (window units) on the screen [window] is on: the screen's height less the menu bar and the Dock or taskbar,
 * and the room from the window's top down to the screen's bottom (less the Dock or taskbar; negative when the window
 * hangs below it).
 */
internal fun screenRoom(window: java.awt.Rectangle, area: ScreenArea): Pair<Int, Int> {
    val work = area.workArea
    return work.height to (work.y + work.height - window.y)
}

/** The smallest height the aspect ratio lock lets the stage have (px), whatever room the screen has. */
private const val ASPECT_MIN_STAGE_HEIGHT = 200

/**
 * The tallest stage (px) the aspect ratio lock allows: the room from the window's top to the screen's bottom
 * ([roomBelow]), no more than the screen's [usable] height. Never under the stage's [current] height (up to [usable]),
 * so a window that hangs low or below the screen's bottom is not shrunk by a resize, and never under
 * [ASPECT_MIN_STAGE_HEIGHT].
 */
fun aspectMaxHeight(roomBelow: Int, usable: Int, current: Int): Int =
    maxOf(minOf(roomBelow, usable), minOf(current, usable), ASPECT_MIN_STAGE_HEIGHT)

/**
 * Whether the aspect ratio lock looks at the stage: after the user resized the window ([windowResized]), when the
 * frame changed size or turned ([lastFrame] to [frame]), or when Fit came back on ([wasFit] to [fit]). Not when only
 * the stage changed inside a window that kept its size: the quick actions sheet's drag bar moved, and the stage's new
 * shape is the user's choice.
 */
fun aspectLockNeeded(windowResized: Boolean, lastFrame: IntSize?, frame: IntSize, wasFit: Boolean, fit: Boolean): Boolean =
    windowResized || lastFrame != frame || (fit && !wasFit)

/**
 * Whether a stage change is the sheet's, not the user's, so the aspect ratio lock takes the new stage at once as the
 * base the next resize is measured from (no settle delay, no correction): with the frame and Fit as they were, the
 * stage is [pinned] while the quick actions sheet opens, closes or switches tabs, or the window kept its size (the
 * sheet's drag bar moved). A new frame or a Fit change always goes through the lock, even during a sheet animation.
 */
fun stageChangeIsSheets(pinned: Boolean, windowResized: Boolean, lastFrame: IntSize?, frame: IntSize, wasFit: Boolean, fit: Boolean): Boolean =
    lastFrame == frame && wasFit == fit && (pinned || !windowResized)

/**
 * Stage size that keeps the frame's aspect ratio after the user resized the stage from [old] (the stage right before
 * the resize) to [new]; the dimension that changed most wins. A stage at the frame's aspect (within 1 px) is rebuilt
 * from that dimension, so rounding never adds up. A stage the sheet's drag bar made wider or narrower than the frame
 * keeps that difference: the other dimension changes by the user's change scaled by the aspect ratio, so a small
 * resize never turns into a large one. For a new frame (another size, or the first) or when Fit came back on
 * ([refit]) the stage is rebuilt too. When the frame turned (rotation), the longer side is kept. A stage taller than
 * [maxHeight] (what the screen can show) is [maxHeight] tall, its width taken from that height: as much of the
 * user's change as fits.
 */
fun aspectLockedStage(
    old: IntSize,
    new: IntSize,
    oldFrame: IntSize?,
    frame: IntSize,
    maxHeight: Int = Int.MAX_VALUE,
    refit: Boolean = false,
): IntSize {
    if (frame.width <= 0 || frame.height <= 0 || new.width <= 0 || new.height <= 0) return new
    val aspect = frame.width.toDouble() / frame.height
    val rotated = oldFrame != null && (oldFrame.width > oldFrame.height) != (frame.width > frame.height)
    val onAspect = abs(old.width - old.height * aspect) <= 1.0
    val fromScratch = rotated || refit || oldFrame != frame || onAspect
    // The width for a height, kept to the frame's aspect from scratch or from the stage before the resize.
    fun widthFor(height: Int): Int =
        if (fromScratch) (height * aspect).roundToInt() else old.width + ((height - old.height) * aspect).roundToInt()
    val widthWins = abs(new.width - old.width) >= abs(new.height - old.height)
    val locked = when {
        rotated -> {
            val long = maxOf(new.width, new.height)
            if (frame.width >= frame.height) IntSize(long, (long / aspect).roundToInt()) else IntSize(widthFor(long), long)
        }
        widthWins && fromScratch -> IntSize(new.width, (new.width / aspect).roundToInt())
        widthWins -> IntSize(new.width, old.height + ((new.width - old.width) / aspect).roundToInt())
        else -> IntSize(widthFor(new.height), new.height)
    }
    if (locked.height <= maxHeight) return IntSize(locked.width.coerceAtLeast(1), locked.height.coerceAtLeast(1))
    return IntSize(widthFor(maxHeight).coerceAtLeast(1), maxHeight.coerceAtLeast(1))
}
