package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.ui.window.ScreenArea
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.StateFlow
import java.awt.Rectangle
import kotlin.math.roundToInt

/**
 * What a window's code needs from the native window (a Nucleus Tao window, see [TaoMirrorWindowHandle]). All sizes and
 * positions are in window units (points on macOS).
 */
interface MirrorWindowHandle {
    /** The window's outer bounds on screen; setting them moves and resizes the window in one step. */
    var bounds: Rectangle

    /** The window's outer size. */
    val size: IntSize
    val isShowing: Boolean

    /**
     * A signal for every move or resize of the window, whoever caused it (the user, the app, the OS); none replayed.
     * Empty where the platform does not report them.
     */
    val boundsChanges: Flow<Unit> get() = emptyFlow()

    /** Whether the window has the keyboard focus; the current value first, then each change. */
    val focused: StateFlow<Boolean>

    /**
     * Every focus change as it happens (true gained, false lost), none replayed. Unlike [focused], a quick loss and
     * gain are two events, so held device keys are still released.
     */
    val focusEvents: SharedFlow<Boolean>

    /** The window's NSWindow on macOS. Null off macOS or before the window has a native peer. */
    val nsWindow: Pointer?

    /** The window's HWND on Windows. Null elsewhere or before the window has a native peer. */
    val hwnd: Pointer? get() = null

    /** Brings the window to the front and asks for the keyboard focus. */
    fun toFront()

    /** The screen the window mostly lies on, or null when the platform cannot say. */
    fun screen(): ScreenArea?

    /** Where the window's content area (Compose's root) starts on screen, below any native title bar. */
    fun contentOrigin(): IntOffset

    /**
     * Keeps the window's stage at [lock]'s aspect ratio while the user resizes it (live, natively), or stops doing so
     * when null. Returns false when the platform has no live lock: the caller then corrects the size once the resize
     * settles.
     */
    fun lockAspect(lock: AspectLock?): Boolean = false
}

/**
 * The aspect ratio a window keeps while the user resizes it: its stage shows a [frameWidth] x [frameHeight] frame, and
 * the rest of the window around the stage (title bar, toolbars, an open sheet) is [chromeWidth] x [chromeHeight]
 * window units of its outer size, which do not scale with the window.
 */
data class AspectLock(val frameWidth: Int, val frameHeight: Int, val chromeWidth: Double, val chromeHeight: Double) {
    /** The outer height (window units) that keeps the stage at the frame's aspect ratio for an outer [width]. */
    fun outerHeight(width: Double): Double =
        chromeHeight + (width - chromeWidth).coerceAtLeast(1.0) * frameHeight / frameWidth
}

/** The window's handle, provided by the window's content (Main.kt, MirrorWindow); null outside a window. */
val LocalMirrorWindowHandle: ProvidableCompositionLocal<MirrorWindowHandle?> = staticCompositionLocalOf { null }

/**
 * Animates [growth] (window units the window has grown by for the quick actions sheet) to [to] along [spec]: [base]
 * grown by the growth, moved left only as far as [screenRight] needs. [onFrame] gets each frame's left shift (`base.x`
 * less the window's x) and how far along the animation is (0 to 1).
 *
 * [nativeFrame], when given, is asked to animate the window to its final bounds natively (AppKit on macOS) and returns
 * whether it started. Then the window gets no bounds per frame: every setBounds makes Nucleus render a whole frame
 * synchronously inside the resize, which stalled the sheet for a second or two before it jumped open. Otherwise the
 * window moves and resizes once per frame, at its current height (the user may drag it meanwhile).
 *
 * With nothing to grow by (a mirror opening with its sheet closed) the window is left alone.
 */
suspend fun growForSheet(
    handle: MirrorWindowHandle,
    growth: Animatable<Float, AnimationVector1D>,
    base: Rectangle,
    to: Float,
    spec: AnimationSpec<Float>,
    screenRight: Int,
    nativeFrame: ((Rectangle) -> Boolean)? = null,
    onFrame: (shift: Int, progress: Float) -> Unit,
) {
    val from = growth.value
    val height = handle.size.height
    val final = sheetFrameBounds(base, to.roundToInt(), screenRight, height)
    if (to == from) {
        onFrame(base.x - final.x, 1f)
        return
    }
    val native = nativeFrame?.invoke(final) == true
    growth.animateTo(to, spec) {
        val grown = sheetFrameBounds(base, value.roundToInt(), screenRight, if (native) height else handle.size.height)
        if (!native) handle.bounds = grown
        onFrame(base.x - grown.x, (value - from) / (to - from))
    }
    // In step with AppKit's last frame, should a resize event be still on its way.
    if (native) handle.bounds = final
}

/**
 * One frame of the sheet's open, close or tab switch: [grownBounds] at [growth], with the window's [height] now (a
 * height the user drags meanwhile is kept). The top always comes from [base], never from the window as it is now:
 * mid-resize, macOS can report a window at y = 0 for an instant, and writing that back moves the window to the top
 * of the screen.
 */
fun sheetFrameBounds(base: Rectangle, growth: Int, screenRight: Int, height: Int): Rectangle =
    grownBounds(base, growth, screenRight).apply { this.height = height }

/**
 * [base] grown to the right by [growth], moved left only as far as needed to end by [screenRight]. The shift applied
 * is `base.x - result.x`; it goes back to 0 as the growth shrinks.
 */
fun grownBounds(base: Rectangle, growth: Int, screenRight: Int): Rectangle {
    val width = base.width + growth
    val overflow = (base.x + width - screenRight).coerceAtLeast(0)
    return Rectangle(base.x - overflow, base.y, width, base.height)
}
