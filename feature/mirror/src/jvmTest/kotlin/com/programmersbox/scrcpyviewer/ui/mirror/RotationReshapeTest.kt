package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.unit.IntSize
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RotationReshapeTest {
    private val workArea = Rectangle(0, 25, 1920, 1000)
    private val portrait = IntSize(1080, 2340)
    private val landscape = IntSize(2340, 1080)
    private val upright = Rectangle(400, 100, 416, 820) // a 360 x 780 stage and 56 x 40 of chrome

    private fun target(
        window: Rectangle = upright,
        stage: IntSize = IntSize(360, 780),
        old: IntSize = portrait,
        new: IntSize = landscape,
        density: Float = 1f,
        floating: Boolean = true,
        held: Boolean = false,
        fit: Boolean = true,
        aspectLock: Boolean = true,
        picture: IntSize = stage,
    ) = reshapeTarget(window, stage, picture, old, new, workArea, density, floating, held, fit, aspectLock)

    @Test
    fun `portrait to landscape keeps the long side and the middle`() {
        val target = assertNotNull(target())
        assertEquals(Rectangle(190, 310, 836, 400), target.bounds)
        assertEquals(StageReshape(IntSize(360, 780), IntSize(780, 360)), target.stage)
    }

    @Test
    fun `there and back returns to the same bounds`() {
        val there = assertNotNull(target())
        assertEquals(upright, target(there.bounds, there.stage.to, landscape, portrait)?.bounds)
    }

    @Test
    fun `only the stage is in pixels`() {
        assertEquals(Rectangle(190, 310, 836, 400), target(stage = IntSize(720, 1560), density = 2f)?.bounds)
    }

    @Test
    fun `a window that would be taller than the screen is held to the work area`() {
        val target = assertNotNull(target(Rectangle(100, 100, 1456, 686), IntSize(1400, 646), landscape, portrait))
        assertEquals(25, target.bounds.y)
        assertEquals(1000, target.bounds.height)
        assertOnAspect(target.stage.to, portrait)
    }

    @Test
    fun `a window that would be wider than the screen is held to the work area`() {
        val tall = Rectangle(100, 25, 499, 1000)
        val target = assertNotNull(target(tall, IntSize(443, 960)))
        assertEquals(0, target.bounds.x)
        assertTrue(target.bounds.width <= 1920, "${target.bounds}")
        assertOnAspect(target.stage.to, landscape)
        val back = assertNotNull(target(target.bounds, target.stage.to, landscape, portrait))
        assertEquals(1000, back.bounds.height, "turning back is as tall as it was")
    }

    @Test
    fun `the window keeps its size when it isn't the rotation's to change`() {
        assertNull(target(floating = false), "maximized or fullscreen")
        assertNull(target(held = true), "arranged, or its open / close animation runs")
        assertNull(target(fit = false, picture = IntSize(720, 1560)), "zoomed in past the window")
        assertNull(target(aspectLock = false))
        assertNull(target(stage = IntSize.Zero))
        assertNull(target(stage = IntSize(780, 361), old = portrait, new = landscape), "already that shape")
    }

    @Test
    fun `at a fixed scale the window turns when it shows the whole picture`() {
        assertEquals(Rectangle(190, 310, 836, 400), target(fit = false)?.bounds)
        val roomy = assertNotNull(target(Rectangle(400, 100, 456, 820), IntSize(400, 780), fit = false, picture = IntSize(300, 650)))
        assertEquals(IntSize(780, 400), roomy.stage.to, "the room around the picture turns along")
    }

    @Test
    fun `a fixed scale only shrinks, and only when the turned picture would not fit`() {
        assertEquals(1f / 3, turnedZoom(1f / 3, IntSize(780, 360), landscape), 0.001f)
        assertEquals(1f / 3, turnedZoom(1f / 3, IntSize(1000, 500), landscape), 0.001f)
        assertEquals(0.25f, turnedZoom(1f / 3, IntSize(585, 360), landscape), 0.001f)
    }

    private fun assertOnAspect(stage: IntSize, frame: IntSize) =
        assertTrue(abs(stage.width - stage.height * frame.width.toFloat() / frame.height) <= 1.2f * maxOf(1f, frame.width.toFloat() / frame.height), "$stage")
}
