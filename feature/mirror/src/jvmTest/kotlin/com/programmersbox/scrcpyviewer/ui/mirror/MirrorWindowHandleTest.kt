package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.ui.window.ScreenArea
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.IntOffset
import java.awt.Rectangle
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A window that only records what is done to it. */
private class FakeMirrorWindowHandle(initial: Rectangle) : MirrorWindowHandle {
    val sets = mutableListOf<Rectangle>()
    private var current = Rectangle(initial)
    override var bounds: Rectangle
        get() = Rectangle(current)
        set(value) {
            sets += Rectangle(value)
            current = Rectangle(value)
        }
    override val size: IntSize get() = IntSize(current.width, current.height)
    override val isShowing = true
    override val focused: StateFlow<Boolean> = MutableStateFlow(true)
    override val focusEvents: SharedFlow<Boolean> = MutableSharedFlow()
    override val nsWindow: Pointer? = null
    override fun toFront() = Unit
    override fun screen(): ScreenArea? = null
    override fun contentOrigin(): IntOffset = IntOffset(current.x, current.y)
}

/** A virtual clock: 16 ms a frame. */
private class Frames : MonotonicFrameClock {
    var time = 0L
    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
        time += 16_000_000
        return onFrame(time)
    }
}

class MirrorWindowHandleTest {
    @Test
    fun sheetGrowth_setsBoundsPerFrame() = runBlocking {
        val screenRight = 1920
        val base = Rectangle(1200, 40, 600, 800)
        // The user dragged the height meanwhile: every frame keeps the window's current height, not the base's.
        val handle = FakeMirrorWindowHandle(Rectangle(1200, 40, 600, 830))
        val growth = Animatable(0f)
        val values = mutableListOf<Float>()
        val shifts = mutableListOf<Int>()
        val progress = mutableListOf<Float>()
        withContext(Frames()) {
            growForSheet(handle, growth, base, 280f, tween(160), screenRight) { shift, p ->
                values += growth.value
                shifts += shift
                progress += p
            }
        }
        assertTrue(handle.sets.size > 3, "one setBounds per frame, got ${handle.sets.size}")
        assertEquals(values.map { sheetFrameBounds(base, it.roundToInt(), screenRight, 830) }, handle.sets)
        assertEquals(handle.sets.map { base.x - it.x }, shifts)
        assertEquals(Rectangle(1040, 40, 880, 830), handle.sets.last())
        assertEquals(1f, progress.last())
        assertEquals(280f, growth.value)
    }

    @Test
    fun sheetGrowth_native_animatesOnceAndSetsOnlyTheFinalBounds() = runBlocking {
        val screenRight = 1920
        val base = Rectangle(1200, 40, 600, 800)
        val handle = FakeMirrorWindowHandle(Rectangle(1200, 40, 600, 830))
        val growth = Animatable(0f)
        val nativeTargets = mutableListOf<Rectangle>()
        val shifts = mutableListOf<Int>()
        val progress = mutableListOf<Float>()
        withContext(Frames()) {
            growForSheet(handle, growth, base, 280f, tween(160), screenRight, nativeFrame = { nativeTargets += it; true }) { shift, p ->
                shifts += shift
                progress += p
            }
        }
        // One native animation to the final bounds; no setBounds per frame (each makes Nucleus render synchronously).
        assertEquals(listOf(Rectangle(1040, 40, 880, 830)), nativeTargets)
        assertEquals(listOf(Rectangle(1040, 40, 880, 830)), handle.sets)
        // The stage pin still follows the animation frame by frame.
        assertTrue(progress.size > 3, "onFrame per frame, got ${progress.size}")
        assertEquals(1f, progress.last())
        assertEquals(160, shifts.last())
    }

    @Test
    fun sheetGrowth_nativeNotStarted_fallsBackToPerFrameBounds() = runBlocking {
        val handle = FakeMirrorWindowHandle(Rectangle(100, 40, 600, 800))
        withContext(Frames()) {
            growForSheet(handle, Animatable(0f), Rectangle(100, 40, 600, 800), 280f, tween(160), 1920, nativeFrame = { false }) { _, _ -> }
        }
        assertTrue(handle.sets.size > 3, "one setBounds per frame, got ${handle.sets.size}")
        assertEquals(Rectangle(100, 40, 880, 800), handle.sets.last())
    }

    @Test
    fun sheetGrowth_byNothing_leavesTheWindowAlone() = runBlocking {
        // A mirror opens with its sheet closed. An animation to the bounds it opened with would undo the size the first
        // frame gives it meanwhile.
        val handle = FakeMirrorWindowHandle(Rectangle(1200, 40, 600, 800))
        val nativeTargets = mutableListOf<Rectangle>()
        val frames = mutableListOf<Pair<Int, Float>>()
        withContext(Frames()) {
            growForSheet(handle, Animatable(0f), Rectangle(1200, 40, 600, 800), 0f, tween(160), 1920, nativeFrame = { nativeTargets += it; true }) { shift, p ->
                frames += shift to p
            }
        }
        assertEquals(emptyList(), nativeTargets)
        assertEquals(emptyList(), handle.sets)
        assertEquals(listOf(0 to 1f), frames, "the stage's pin still ends")
    }
}
