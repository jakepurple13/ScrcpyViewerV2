package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RotationTurnTest {
    private val workArea = Rectangle(0, 25, 1920, 1000)
    private val portrait = Size(360f, 780f)
    private val landscape = Size(780f, 360f)
    private val reshape = StageReshape(IntSize(360, 780), IntSize(780, 360))

    @Test
    fun `the window turns around its middle`() {
        assertEquals(Rectangle(190, 310, 836, 400), turnedBounds(Rectangle(400, 100, 416, 820), 836, 400, workArea))
    }

    @Test
    fun `the window stays in the work area`() {
        assertEquals(0, turnedBounds(Rectangle(0, 100, 416, 820), 836, 400, workArea).x)
        val right = turnedBounds(Rectangle(1504, 100, 416, 820), 836, 400, workArea)
        assertEquals(1920, right.x + right.width)
        val tooLarge = turnedBounds(Rectangle(400, 100, 416, 820), 2000, 1100, workArea)
        assertEquals(workArea.location, tooLarge.location, "too large for the area: its top-left corner stays reachable")
    }

    @Test
    fun `progress follows the stage's real size`() {
        assertEquals(0f, turnProgress(portrait, reshape, 0.9f))
        assertEquals(0.5f, turnProgress(Size(570f, 570f), reshape, 0.1f), 0.001f)
        assertEquals(1f, turnProgress(landscape, reshape, 0.1f))
        assertEquals(0f, turnProgress(Size(300f, 800f), reshape, 0.5f), "clamped")
        assertEquals(1f, turnProgress(Size(900f, 300f), reshape, 0.5f), "clamped")
    }

    @Test
    fun `progress is the clock's while the window keeps its size`() {
        assertEquals(0.4f, turnProgress(landscape, null, 0.4f))
        assertEquals(0.4f, turnProgress(landscape, StageReshape(IntSize(780, 360), IntSize(780, 360)), 0.4f))
    }

    @Test
    fun `a window stopped short by its minimum size still finishes`() {
        assertEquals(1f, turnProgress(Size(500f, 500f), reshape, 1f))
    }

    @Test
    fun `the turn starts exactly over the old picture`() {
        assertEquals(TurnedPicture(landscape, 90f), turnedPicture(portrait, landscape, portrait, 90f, 0f))
    }

    @Test
    fun `the turned corners stay inside the stage all the way`() {
        for ((old, new, from) in listOf(Triple(portrait, landscape, 90f), Triple(landscape, portrait, -90f))) {
            for (i in 0..20) {
                val p = i / 20f
                val stage = Size(old.width + (new.width - old.width) * p, old.height + (new.height - old.height) * p)
                val picture = turnedPicture(old, new, stage, from, p)
                val rad = Math.toRadians(picture.degrees.toDouble())
                val w = picture.size.width * abs(cos(rad)) + picture.size.height * abs(sin(rad))
                val h = picture.size.width * abs(sin(rad)) + picture.size.height * abs(cos(rad))
                assertTrue(w <= stage.width + 0.5 && h <= stage.height + 0.5, "at $p: $w x $h in $stage")
            }
            val landed = turnedPicture(old, new, new, from, 1f)
            assertEquals(new, landed.size)
            assertEquals(0f, landed.degrees, 0.001f)
        }
    }

    @Test
    fun `the old screen covers the phone's own rotation, then fades`() {
        assertEquals(1f, oldFrameAlpha(0f))
        assertEquals(1f, oldFrameAlpha(300f))
        assertEquals(0.5f, oldFrameAlpha(375f), 0.001f)
        assertEquals(0f, oldFrameAlpha(450f))
        assertEquals(0f, oldFrameAlpha(900f))
    }
}
