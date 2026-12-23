package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.media.Screenshot
import com.programmersbox.scrcpyviewer.media.VideoFrame
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The first frame fades, grows (from [REVEAL_START_SCALE]) and sharpens (from [REVEAL_BLUR]) in over this long. */
const val REVEAL_MILLIS = 420

/** A disconnected stage's last frame goes grey (and back, on reconnect) over this long. */
const val GREY_MILLIS = 500

private const val REVEAL_START_SCALE = 0.94f
private val REVEAL_BLUR = 10.dp
private val GREY_BLUR = 3.dp

/** Brightness of a fully grey (disconnected) frame. */
private const val GREY_BRIGHTNESS = 0.7f

/** How many frames a turn waits for the decoder to deliver a frame of the new shape before it gives up. */
private const val TURN_WAIT_FRAMES = 30

private fun Float.lerpTo(to: Float, t: Float) = this + (to - this) * t

internal fun IntSize.isLandscape() = width > height

/**
 * Where a frame that turned from [old] to [new] (displayed sizes) starts its turn animation, in degrees clockwise
 * (it then turns to 0), or null when the frame did not turn between portrait and landscape.
 *
 * The frame sizes cannot tell which way the device turned, so the most common turn is assumed: portrait to
 * landscape is a counter-clockwise turn of the device (Android's ROTATION_90), so the new frame starts turned +90°
 * (lined up with the device as it was) and turns back counter-clockwise; landscape to portrait is the reverse. A
 * mirrored [flip] display (`flip*` display orientations) turns the other way.
 */
fun turnStartDegrees(old: IntSize?, new: IntSize, flip: Boolean = false): Float? {
    if (old == null || old.width <= 0 || old.height <= 0 || new.width <= 0 || new.height <= 0) return null
    if (old.isLandscape() == new.isLandscape() || old.width == old.height || new.width == new.height) return null
    val degrees = if (new.isLandscape()) 90f else -90f
    return if (flip) -degrees else degrees
}

/**
 * The largest scale (at most 1) at which an [image] turned by [degrees] about its centre still fits a [stage]
 * centred on it: a turned rectangle's bounding box is wider and taller than the rectangle.
 */
fun turnFitScale(image: Size, stage: Size, degrees: Float): Float {
    if (image.width <= 0f || image.height <= 0f || stage.width <= 0f || stage.height <= 0f) return 1f
    val rad = Math.toRadians(degrees.toDouble())
    val cos = abs(cos(rad)).toFloat()
    val sin = abs(sin(rad)).toFloat()
    val boxW = image.width * cos + image.height * sin
    val boxH = image.width * sin + image.height * cos
    return minOf(1f, stage.width / boxW, stage.height / boxH)
}

/**
 * The color filter of a disconnected frame [progress] (0..1) of the way to grey: saturation from 1 to 0 and
 * brightness from 1 to [GREY_BRIGHTNESS]. Null at 0, so a live stage draws without a filter.
 */
fun greyColorFilter(progress: Float): ColorFilter? {
    if (progress <= 0f) return null
    val p = progress.coerceAtMost(1f)
    val matrix = ColorMatrix().apply { setToSaturation(1f - p) }
    val brightness = 1f.lerpTo(GREY_BRIGHTNESS, p)
    matrix.timesAssign(ColorMatrix().apply { setToScale(brightness, brightness, brightness, 1f) })
    return ColorFilter.colorMatrix(matrix)
}

/**
 * The stage image's motion: the first-frame [reveal] and the disconnect [grey], each a 0..1 progress. They are read only
 * inside [stageMotionLayer] and the stage canvas's draw, so a running animation redraws the stage without recomposing
 * it, and a settled stage (reveal at 1, grey at 0) costs nothing. A rotation is [RotationTurn]'s.
 */
class StageMotion(revealed: Boolean, disconnected: Boolean) {
    val reveal = Animatable(if (revealed) 1f else 0f)
    val grey = Animatable(if (disconnected) 1f else 0f)

    /** The oriented frame size the turn effect last saw (a plain holder). */
    internal var lastFrame: IntSize? = null
}

/**
 * The stage image's motion, driven by the session: the first frame is revealed once [revealed] (and hidden again,
 * at once, when a new session starts without one), the last frame greys out while [disconnected], and a frame of
 * [frameSize] (displayed size) that turned between portrait and landscape runs [rotation]: the window reshapes while
 * the picture turns, or both change at once with a fade under [reduceMotion].
 */
@Composable
fun rememberStageMotion(
    revealed: Boolean,
    disconnected: Boolean,
    frameSize: IntSize?,
    flip: Boolean,
    latestFrame: () -> VideoFrame?,
    orientation: DisplayOrientation,
    rotation: RotationTurn,
    reduceMotion: Boolean,
): StageMotion {
    val motion = remember { StageMotion(revealed, disconnected) }
    LaunchedEffect(motion, revealed) {
        if (revealed) motion.reveal.animateTo(1f, tween(REVEAL_MILLIS, easing = EmphasizedDecelerate)) else motion.reveal.snapTo(0f)
    }
    LaunchedEffect(motion, disconnected) {
        motion.grey.animateTo(if (disconnected) 1f else 0f, tween(GREY_MILLIS, easing = EmphasizedDecelerate))
    }
    LaunchedEffect(rotation, rotation.presses) {
        if (rotation.presses > 0 && !reduceMotion && motion.reveal.value >= 1f) rotation.leanUntilAnswered(flip)
    }
    DisposableEffect(rotation) { onDispose { rotation.end() } }
    LaunchedEffect(motion, rotation, frameSize) {
        val old = motion.lastFrame
        motion.lastFrame = frameSize ?: old
        val quarter = frameSize?.let { turnStartDegrees(old, it, flip) }
        // A rotation whose first frame never came before this new size did.
        val awaited = rotation.active?.takeIf { it.awaited }
        if (frameSize == null || old == null || (quarter == null && awaited == null)) {
            // No new turn (the size kept its orientation, or there is none). A turn this effect's restart cancelled
            // midway would otherwise stay drawn partly rotated, so finish it.
            if (rotation.active != null) {
                if (awaited == null) rotation.clock.animateTo(ROTATION_MILLIS.toFloat(), tween(ROTATION_MILLIS / 2, easing = LinearEasing))
                rotation.end()
            }
            return@LaunchedEffect
        }
        if (quarter != null) {
            if (motion.reveal.value < 1f) {
                // Nothing on screen to turn from.
                rotation.reshapeWindow(old, frameSize, false)
                return@LaunchedEffect
            }
            if (awaited != null) {
                // Turned back before a frame of the other shape came: the picture on screen has this shape already.
                rotation.end()
                rotation.reshapeWindow(old, frameSize, !reduceMotion)
                rotation.end()
                return@LaunchedEffect
            }
            // The session announces the new size before the decoder delivers a frame of it, so what is drawn is still the
            // old one (or, should the frame have been quicker, what was drawn before it).
            val shown = rotation.drawnFrame
            val start = when {
                shown == null -> null
                shown.isLandscape() == frameSize.isLandscape() -> rotation.drawnBefore
                else -> rotation.drawn
            }
            if (start == null) {
                rotation.reshapeWindow(old, frameSize, false)
                return@LaunchedEffect
            }
            // The latest frame is copied while it is the old one, as the decoder releases it once the next is in.
            var copy = if (reduceMotion) null else latestFrame()?.takeIf {
                orientation.orientedSize(IntSize(it.width, it.height)).isLandscape() == old.isLandscape()
            }?.let(Screenshot::copy)
            try {
                rotation.begin(ActiveTurn(start, old, quarter, copy, fade = reduceMotion))
                copy = null // the turn's now
            } finally {
                copy?.asSkiaBitmap()?.close()
            }
        }
        val turn = rotation.active ?: return@LaunchedEffect
        // The picture stays as it was until a frame of the new shape is drawn; the clock and the window wait for it too.
        var waited = 0
        while (latestFrame()?.let { turn.holds(orientation.orientedSize(IntSize(it.width, it.height))) } != false) {
            if (waited++ >= TURN_WAIT_FRAMES) {
                rotation.end()
                rotation.reshapeWindow(turn.oldShape, frameSize, false)
                return@LaunchedEffect
            }
            withFrameNanos { }
        }
        val millis = if (reduceMotion) ROTATION_FADE_MILLIS else ROTATION_MILLIS
        coroutineScope {
            // Up to its first suspension at once, so the turn's first draw knows whether the window reshapes.
            launch(start = CoroutineStart.UNDISPATCHED) { rotation.reshapeWindow(turn.oldShape, frameSize, !reduceMotion) }
            rotation.clock.animateTo(millis.toFloat(), tween(millis, easing = LinearEasing))
        }
        // Not when cancelled: the next run starts from the picture as it is, or finishes the turn.
        rotation.end()
    }
    return motion
}

/** Applies [motion] to the stage canvas: alpha, scale and blur of the reveal, and the blur of the grey. */
fun Modifier.stageMotionLayer(motion: StageMotion): Modifier = graphicsLayer {
    val reveal = motion.reveal.value
    val grey = motion.grey.value
    if (reveal < 1f) {
        alpha = reveal
        scaleX = REVEAL_START_SCALE.lerpTo(1f, reveal)
        scaleY = scaleX
    }
    val blur = maxOf((1f - reveal) * REVEAL_BLUR.toPx(), grey * GREY_BLUR.toPx())
    renderEffect = if (blur >= 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
}
