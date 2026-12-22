package com.programmersbox.scrcpyviewer.ui

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation

/** Runs [block] on the Swing thread (Navigation 3 lifecycles require it) and rethrows its failure. */
fun onEdt(block: () -> Unit) {
    var error: Throwable? = null
    SwingUtilities.invokeAndWait {
        try {
            block()
        } catch (t: Throwable) {
            error = t
        }
    }
    error?.let { throw it }
}

/**
 * An [ImageBitmap] for a test that has no scene. `ImageBitmap(w, h)` needs Compose's graphics backend, which is
 * registered when the first window or scene starts. Tests fork every 25 classes, so a bitmap-only class that runs
 * first in its fork would fail with "No Compose UI graphics implementation is registered". Registering again is a no-op.
 */
fun testImageBitmap(width: Int, height: Int): ImageBitmap {
    ensureComposeGraphics()
    return ImageBitmap(width, height)
}

/**
 * Registers Compose's Skiko graphics backend. Tests that build a low-level scene (`CanvasLayersComposeScene`) or an
 * [ImageBitmap] without an `ImageComposeScene` or window must call this first, or they fail when they are the first
 * Compose user in their fork. Calling it again is a no-op.
 */
@OptIn(InternalComposeUiApi::class)
fun ensureComposeGraphics() {
    registerSkikoComposeImplementation()
}

/** This rendered image's pixels, read onto the heap; the image and the bitmap copied from it are closed. */
fun org.jetbrains.skia.Image.pixelsAndClose(): androidx.compose.ui.graphics.PixelMap = use { image ->
    val bitmap = image.toComposeImageBitmap()
    try {
        bitmap.toPixelMap()
    } finally {
        bitmap.asSkiaBitmap().close()
    }
}

/**
 * A scene's coroutine context (`ImageComposeScene(…, coroutineContext = endlessAnimationsHeld)`) in which endless
 * animations, such as a pulsing dot, stay at their start, as in Compose's own test rule. With one running, the scene
 * is never still and [SceneDriver.framesUntilStill] draws every frame.
 */
val endlessAnimationsHeld: CoroutineContext = Dispatchers.Unconfined + object : InfiniteAnimationPolicy {
    override suspend fun <R> onInfiniteOperation(block: suspend () -> R): R = awaitCancellation()
}

/** Drives an offscreen scene with a virtual clock: frames, mouse drags. */
@OptIn(ExperimentalComposeUiApi::class)
class SceneDriver(val scene: ImageComposeScene) {
    private var time = 0L

    fun frame() {
        time += 16_000_000
        // Each render snapshots the scene into a new native image. Closed at once, not left to the GC: with CI's
        // 2 GB heap the GC seldom runs, and these piled up by gigabytes of native memory.
        scene.render(time).close()
    }

    fun frames(count: Int) = repeat(count) { frame() }

    /**
     * Like [frames], but draws only the frames that have work: animations, recomposition, layout or drawing. Once a
     * scene is still, a frame changes nothing and drawing it is most of a large scene's test time. Only for a scene
     * whose state the test sets itself: idle frames take no real time here, so work on another thread (a flow on
     * Dispatchers.Default, a delay) gets no time to arrive. Use [frames] for those.
     */
    fun framesUntilStill(count: Int) = repeat(count) {
        // render() sends these itself; without it a state the test just wrote doesn't count as work yet.
        Snapshot.sendApplyNotifications()
        if (scene.hasInvalidations()) frame() else time += 16_000_000
    }

    /** The next frame's pixels. */
    fun snapshot(): androidx.compose.ui.graphics.PixelMap {
        time += 16_000_000
        return scene.render(time).pixelsAndClose()
    }

    /**
     * The next frame's pixel at ([x], [y]), read alone: a test that samples many frames keeps one color per frame, not
     * a whole pixel map (22 maps of a 700×800 scene ran the test JVM out of heap).
     */
    fun pixel(x: Int, y: Int): androidx.compose.ui.graphics.Color {
        time += 16_000_000
        return scene.render(time).use { image ->
            org.jetbrains.skia.Bitmap().use { bitmap ->
                bitmap.allocN32Pixels(1, 1)
                check(image.readPixels(bitmap, x, y)) { "no pixel at ($x, $y)" }
                androidx.compose.ui.graphics.Color(bitmap.getColor(0, 0))
            }
        }
    }

    fun drag(fromX: Float, toX: Float, y: Float = 300f) {
        scene.sendPointerEvent(PointerEventType.Move, Offset(fromX, y), type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, Offset(fromX, y), type = PointerType.Mouse, button = PointerButton.Primary)
        frame()
        val steps = 20
        for (i in 1..steps) {
            scene.sendPointerEvent(PointerEventType.Move, Offset(fromX + (toX - fromX) * i / steps, y), type = PointerType.Mouse)
            frame()
        }
        scene.sendPointerEvent(PointerEventType.Release, Offset(toX, y), type = PointerType.Mouse, button = PointerButton.Primary)
        frames(60)
    }
}
