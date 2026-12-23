package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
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

/** Under reduce motion the new frame fades in over this long instead, and the window snaps. */
const val ROTATION_FADE_MILLIS = 150

/** The turn's curve (cubic-bezier x1, y1, x2, y2), for the picture and the window alike. */
val ROTATION_CURVE = floatArrayOf(0.2f, 0f, 0f, 1f)

/** Rotate was pressed: the picture leans this far, and this much smaller, until the phone answers or time is up. */
private const val LEAN_DEGREES = 3f
private const val LEAN_SCALE = 0.97f
private const val LEAN_MILLIS = 180
private const val LEAN_HOLD_MILLIS = 1000
private const val LEAN_BACK_MILLIS = 350

private val UNBOUNDED = Size(Float.MAX_VALUE, Float.MAX_VALUE)

private val RotationEasing = CubicBezierEasing(ROTATION_CURVE[0], ROTATION_CURVE[1], ROTATION_CURVE[2], ROTATION_CURVE[3])

/** The stage's size (px) before and after the window reshapes for a rotation. */
data class StageReshape(val from: IntSize, val to: IntSize)

/**
 * How a turning picture is drawn: [size] is its size before it is turned by [degrees] (clockwise) about the stage's
 * middle, or about a point [offset] (px) from it for a zoomed picture that is scrolled.
 */
data class TurnedPicture(val size: Size, val degrees: Float, val offset: Offset = Offset.Zero)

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

/**
 * A running turn: the new frame's picture starts [from] degrees round over the [oldImage] (the picture as it was drawn,
 * before its own turn), whose middle was [oldOffset] from the stage's, and [oldFrame], a copy of the old frame, lies a
 * [quarter] turn back from it. With [fade] (reduce motion) nothing turns: the new frame fades in.
 */
internal class ActiveTurn(
    /** The picture on screen when the rotation came, where the turn starts, and the displayed size it turned from. */
    val start: TurnedPicture,
    val oldShape: IntSize,
    val quarter: Float,
    val oldFrame: ImageBitmap?,
    val fade: Boolean,
) {
    val from: Float get() = start.degrees + quarter
    val oldImage: Size get() = start.size
    val oldOffset: Offset get() = start.offset

    /**
     * True until a frame of the new shape is there. The size is announced first, and the frame can be drawn before the
     * stage has noticed it, so drawing decides this for itself (a plain holder).
     */
    var awaited = true

    /** True while a frame of this [shape] is still the old one, which stays as it was in [start]. */
    fun holds(shape: IntSize): Boolean {
        if (shape.isLandscape() != oldShape.isLandscape()) awaited = false
        return awaited
    }
}

/**
 * A mirror window's rotation, shared by the window (which reshapes) and its stage (which turns the picture). The stage
 * runs it (see [rememberStageMotion]); its state is read at draw time only.
 */
@Stable
class RotationTurn {
    /** Set by the window while it reshapes for the running turn; null when it keeps its size. The stage clears it. */
    var reshape: StageReshape? by mutableStateOf(null)

    /**
     * Set by the window: reshapes it for a frame that turned from one displayed size to another, animated or at once.
     * Returns when the window has its final bounds.
     */
    var reshapeWindow: suspend (oldFrame: IntSize, newFrame: IntSize, animate: Boolean) -> Unit = { _, _, _ -> }

    internal var active: ActiveTurn? by mutableStateOf(null)
        private set

    /** Milliseconds into the running turn. */
    internal val clock = Animatable(0f)

    /** The live picture as last drawn, where an interrupting turn starts (a plain holder). */
    internal var drawn = TurnedPicture(Size.Zero, 0f)
        private set

    /** The displayed size of the frame [drawn] shows; null before the first (a plain holder). */
    internal var drawnFrame: IntSize? = null
        private set

    /** [drawn] before the last change between portrait and landscape; null before the first (a plain holder). */
    internal var drawnBefore: TurnedPicture? = null
        private set

    /** The live picture was drawn like this, showing a frame of this displayed size. */
    internal fun drew(picture: TurnedPicture, frame: IntSize) {
        drawnFrame?.let { if (it.isLandscape() != frame.isLandscape()) drawnBefore = drawn }
        drawn = picture
        drawnFrame = frame
    }

    /** How often Rotate was pressed in this window: each press leans the picture and spins the button's icon. */
    var presses: Int by mutableIntStateOf(0)
        private set

    /** Rotate was pressed: the picture leans at once, until the phone answers. */
    fun pressed() {
        presses++
    }

    /** The lean, 0..1, towards [leanDegrees]. */
    private val lean = Animatable(0f)
    private var leanDegrees = 0f

    /**
     * Leans the picture the way the coming turn goes ([flip]: a mirrored display turns the other way), holds, and puts it
     * back. A turn that starts meanwhile takes over from the lean.
     */
    internal suspend fun leanUntilAnswered(flip: Boolean) {
        val frame = drawnFrame ?: return
        val quarter = turnStartDegrees(frame, IntSize(frame.height, frame.width), flip) ?: return
        if (active != null) return
        leanDegrees = if (quarter > 0f) -LEAN_DEGREES else LEAN_DEGREES
        lean.animateTo(1f, tween(LEAN_MILLIS, easing = RotationEasing))
        // The hold is an animation too, so it runs on the frame clock like the rest.
        animate(0f, 1f, animationSpec = tween(LEAN_HOLD_MILLIS - LEAN_MILLIS, easing = LinearEasing)) { _, _ -> }
        lean.animateTo(0f, tween(LEAN_BACK_MILLIS, easing = RotationEasing))
    }

    internal val turning: Boolean get() = active != null
    internal val holdsOldFrame: Boolean get() = active?.oldFrame != null

    /** Starts [turn] in place of any running one. */
    internal suspend fun begin(turn: ActiveTurn) {
        end()
        clock.snapTo(0f)
        lean.snapTo(0f) // the turn starts from the picture as the lean left it
        active = turn
    }

    /** Ends the running turn, if any: the picture is upright, and the old frame's copy is freed. */
    internal fun end() {
        val turn = active
        active = null
        reshape = null
        turn?.oldFrame?.asSkiaBitmap()?.close()
    }

    /**
     * The live picture on a [stage] of this size now: [imageIn] gives its resting size in a stage, [restOffset] is where
     * its middle rests from the stage's. A picture that fits the stage stays inside it while it turns; one zoomed in past
     * it is cut off by the stage anyway.
     */
    internal fun picture(stage: Size, restOffset: Offset = Offset.Zero, imageIn: (Size) -> Size): TurnedPicture {
        fun bounds(image: Size, within: Size) =
            if (image.width <= within.width + 2f && image.height <= within.height + 2f) stage else UNBOUNDED
        val turn = active
        if (turn == null || turn.fade) {
            val image = imageIn(stage)
            val leaning = lean.value
            if (turn != null || leaning <= 0f) return TurnedPicture(image, 0f, restOffset)
            val degrees = leanDegrees * leaning
            val scale = minOf(1f + (LEAN_SCALE - 1f) * leaning, turnFitScale(image, bounds(image, stage), degrees))
            return TurnedPicture(image * scale, degrees, restOffset)
        }
        val eased = RotationEasing.transform((clock.value / ROTATION_MILLIS).coerceIn(0f, 1f))
        val shape = reshape
        // The window can lag the clock: until it is done, its size alone decides.
        val progress = turnProgress(stage, shape, if (shape != null) eased.coerceAtMost(0.999f) else eased)
        val rest = shape?.to?.let { Size(it.width.toFloat(), it.height.toFloat()) } ?: stage
        val image = imageIn(rest)
        return turnedPicture(turn.oldImage, image, bounds(image, rest), turn.from, progress)
            .copy(offset = lerp(turn.oldOffset, restOffset, progress))
    }

    /** The live picture's opacity: below 1 only while it fades in under reduce motion. */
    internal fun liveAlpha(): Float =
        if (active?.fade == true) (clock.value / ROTATION_FADE_MILLIS).coerceIn(0f, 1f) else 1f
}
