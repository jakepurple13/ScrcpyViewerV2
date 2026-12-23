package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.media.VideoFrame
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** A device rotation on the stage: a red portrait frame turns into a blue landscape one, in a 400 x 400 stage. */
class StageTurnSceneTest {
    private val portrait = IntSize(100, 200)
    private val landscape = IntSize(200, 100)
    private val portraitBox = IntRect(100, 0, 400 - 100, 400)
    private val landscapeBox = IntRect(0, 100, 400, 400 - 100)

    private fun solid(size: IntSize, color: Int): VideoFrame = VideoFrame.of(
        Bitmap().apply {
            allocPixels(ImageInfo(size.width, size.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))
            erase(color)
        },
    )

    private inner class Rig(val driver: SceneDriver, val rotation: RotationTurn) {
        val state = mutableStateOf(MirrorUiState(model = "Phone", details = "USB", status = SessionStatus.Running, frameSize = portrait))
        val frame = mutableStateOf<VideoFrame?>(solid(portrait, RED))

        /** The session announces the new size a frame before the decoder delivers one of it. */
        fun rotate(to: IntSize) {
            state.value = state.value.copy(frameSize = to)
            driver.frame()
            frame.value = solid(to, if (to == landscape) BLUE else RED)
        }

        /** Published by the scene after the stage has looked for a new frame, before it draws: as the decoder's thread can. */
        val late = mutableStateOf<VideoFrame?>(null)

        fun rotateWithLateFrame(to: IntSize) {
            state.value = state.value.copy(frameSize = to)
            late.value = solid(to, if (to == landscape) BLUE else RED)
            driver.frame()
        }

        /** Runs [ms] of frames and gives the last one's pixels. */
        fun after(ms: Int): PixelMap {
            driver.frames(ms / 16 - 1)
            return driver.snapshot()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun stage(reduceMotion: Boolean = false, size: IntSize = IntSize(400, 400), zoom: Float? = null, block: Rig.() -> Unit) = onEdt {
        val rotation = RotationTurn()
        lateinit var rig: Rig
        val scene = ImageComposeScene(size.width, size.height, Density(1f))
        try {
            rig = Rig(SceneDriver(scene), rotation)
            rig.state.value = rig.state.value.copy(zoom = zoom)
            scene.setContent {
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                    ScrcpyViewerTheme(ThemeMode.Dark) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            Stage(rig.state.value, rig.frame, { rig.frame.value }, {}, {}, null, rotation = rotation)
                            rig.late.value?.let { LaunchedEffect(it) { withFrameNanos { _ -> rig.frame.value = it } } }
                        }
                    }
                }
            }
            rig.driver.frames(40) // past the first frame's reveal
            rig.block()
        } finally {
            scene.close()
        }
    }

    /** The box of what isn't background. */
    private fun PixelMap.box(above: Float = 0.3f): IntRect {
        var left = width; var top = height; var right = 0; var bottom = 0
        for (y in 0 until height) for (x in 0 until width) {
            val c = this[x, y]
            if (c.red + c.blue < above) continue
            left = minOf(left, x); top = minOf(top, y); right = maxOf(right, x + 1); bottom = maxOf(bottom, y + 1)
        }
        return IntRect(left, top, right, bottom)
    }

    private fun IntRect.near(other: IntRect, by: Int) =
        abs(left - other.left) <= by && abs(top - other.top) <= by && abs(right - other.right) <= by && abs(bottom - other.bottom) <= by

    private fun PixelMap.middle() = this[200, 200]

    @Test
    fun `the old picture covers the new one, then gives way`() = stage {
        rotate(landscape)
        assertEquals(Color.Red, after(200).middle(), "Android is still turning the live video")
        val fading = after(176).middle()
        assertTrue(fading.red in 0.1f..0.9f && fading.blue in 0.1f..0.9f, "$fading")
        assertEquals(Color.Blue, after(160).middle())
    }

    @Test
    fun `the picture turns from the old shape to the new one`() = stage {
        assertTrue(after(16).box().near(portraitBox, 1))
        rotate(landscape)
        assertTrue(after(16).box().near(portraitBox, 60), "starts over the old picture")
        val half = after(80).box()
        assertFalse(half.near(portraitBox, 4) || half.near(landscapeBox, 4), "$half")
        assertTrue(half.width > 210 && half.height > 210, "turned, so wider and taller than either's short side: $half")
        val end = after(480).box()
        assertTrue(end.near(landscapeBox, 1), "$end")
    }

    @Test
    fun `a frame drawn before the stage has noticed it turns too`() = stage {
        rotateWithLateFrame(landscape)
        assertTrue(after(16).box().near(portraitBox, 60), "starts over the old picture")
        val half = after(96)
        assertTrue(half.box().width > 210 && half.box().height > 210, "turned: ${half.box()}")
        assertEquals(Color.Red, half.middle(), "under the old frame")
        rotateWithLateFrame(portrait)
        assertTrue(after(16).box().near(half.box(), 40), "and back from where it is")
        assertTrue(after(560).box().near(portraitBox, 1))
        assertFalse(rotation.holdsOldFrame)
    }

    @Test
    fun `a frame that comes before its size is announced turns too`() = stage {
        frame.value = solid(landscape, BLUE)
        after(32)
        state.value = state.value.copy(frameSize = landscape)
        val turning = after(112).box()
        assertTrue(turning.width > 210 && turning.height > 210, "turned: $turning")
        assertTrue(after(560).box().near(landscapeBox, 1))
    }

    @Test
    fun `a new resolution while the turn waits for its frame does not turn the old one`() = stage {
        state.value = state.value.copy(frameSize = landscape)
        after(32)
        state.value = state.value.copy(frameSize = IntSize(landscape.width / 2, landscape.height / 2))
        repeat(6) { assertTrue(after(16).box().near(portraitBox, 1)) }
        frame.value = solid(landscape, BLUE)
        assertTrue(after(32).box().near(portraitBox, 60), "the turn starts now")
        assertTrue(after(560).box().near(landscapeBox, 1))
    }

    @Test
    fun `reduce motion fades without turning`() = stage(reduceMotion = true) {
        rotate(landscape)
        var last = after(16)
        repeat(12) {
            val box = last.box()
            if (box.width > 0 && box != IntRect(400, 400, 0, 0)) assertTrue(box.near(landscapeBox, 1), "$box")
            assertEquals(0f, last.middle().red, "no copy of the old frame")
            last = after(16)
        }
        assertEquals(Color.Blue, last.middle())
        assertFalse(rotation.holdsOldFrame)
    }

    @Test
    fun `a second rotation mid-turn starts where the picture is`() = stage {
        rotate(landscape)
        val before = after(96).box()
        rotate(portrait)
        val next = after(16).box()
        assertTrue(next.near(before, 40), "from $before to $next")
        assertTrue(after(560).box().near(portraitBox, 1))
        assertFalse(rotation.holdsOldFrame, "both copies are freed")
    }

    @Test
    fun `a rotation undone before its first frame leaves the picture alone`() = stage {
        var asked = 0
        rotation.reshapeWindow = { _, _, _ -> asked++ }
        state.value = state.value.copy(frameSize = landscape)
        after(48)
        state.value = state.value.copy(frameSize = portrait)
        repeat(10) { assertTrue(after(16).box().near(portraitBox, 1)) }
        assertFalse(rotation.holdsOldFrame)
        assertEquals(0, asked, "nor is the window asked to turn")
    }

    @Test
    fun `disconnecting mid-turn still ends upright and frees the old frame`() = stage {
        rotate(landscape)
        after(96)
        assertTrue(rotation.holdsOldFrame)
        state.value = state.value.copy(status = SessionStatus.Disconnected)
        assertTrue(after(560).box(above = 0.05f).near(landscapeBox, 8), "blue greys to nearly black, with blurred edges")
        assertFalse(rotation.holdsOldFrame)
    }

    @Test
    fun `leaving mid-turn frees the old frame`() {
        lateinit var turn: RotationTurn
        stage {
            turn = rotation
            rotate(landscape)
            after(96)
            assertTrue(rotation.holdsOldFrame)
        }
        assertFalse(turn.holdsOldFrame)
    }

    @Test
    fun `the window is asked once per rotation`() = stage {
        val asked = mutableListOf<Triple<IntSize, IntSize, Boolean>>()
        rotation.reshapeWindow = { old, new, animate -> asked += Triple(old, new, animate) }
        state.value = state.value.copy(frameSize = IntSize(50, 100))
        after(96)
        assertEquals(emptyList(), asked, "a new resolution of the same shape is no rotation")
        rotate(landscape)
        after(560)
        assertEquals(listOf(Triple(IntSize(50, 100), landscape, true)), asked)
    }

    @Test
    fun `reduce motion asks the window to snap`() = stage(reduceMotion = true) {
        val asked = mutableListOf<Boolean>()
        rotation.reshapeWindow = { _, _, animate -> asked += animate }
        rotate(landscape)
        after(320)
        assertEquals(listOf(false), asked)
    }

    @Test
    fun `the picture follows the window's size, not the clock`() = stage {
        // A reshape whose target the stage (a fixed 400 x 400) is exactly half way to.
        rotation.reshapeWindow = { _, _, _ ->
            rotation.reshape = StageReshape(IntSize(200, 600), IntSize(600, 200))
            kotlinx.coroutines.awaitCancellation()
        }
        rotate(landscape)
        val early = after(48).box()
        val late = after(240).box()
        assertTrue(early.near(late, 1), "$early then $late: the stage hasn't moved, so neither has the picture")
        assertNotEquals(landscapeBox, late)
    }

    @Test
    fun `at a fixed scale the turn starts over the old picture, in the stage's middle`() = stage(size = IntSize(200, 400), zoom = 2f) {
        rotation.reshapeWindow = { _, _, _ ->
            rotation.reshape = StageReshape(IntSize(200, 400), IntSize(400, 200))
            kotlinx.coroutines.awaitCancellation() // the window hasn't moved yet
        }
        rotate(landscape)
        val start = after(16)
        assertTrue(start.box().near(IntRect(0, 0, 200, 400), 1), "the landscape canvas is wider than the stage and starts at its left edge: ${start.box()} ${start[100, 200]} ${start[20, 200]} ${start[100, 20]}")
    }

    @Test
    fun `at a fixed scale past the window the picture ends where it scrolls`() = stage(size = IntSize(200, 400), zoom = 2f) {
        rotate(landscape)
        val end = after(560)
        assertEquals(listOf(Color.Black, Color.Blue, Color.Blue, Color.Black), listOf(90, 110, 290, 310).map { end[100, it] })
        assertTrue(end[50, 395] != Color.Black, "a scroll bar for the rest of it")
    }

    @Test
    fun `pressing Rotate leans the picture until the phone answers`() = stage {
        rotation.pressed()
        val leaning = after(208).box()
        assertTrue(leaning.width > portraitBox.width, "$leaning")
        assertTrue(leaning.height <= 400 && leaning.near(portraitBox, 30), "a little, inside the stage: $leaning")
        rotate(landscape)
        assertTrue(after(16).box().near(leaning, 40), "the turn starts from the lean")
        assertTrue(after(560).box().near(landscapeBox, 1))
        assertTrue(after(1600).box().near(landscapeBox, 1), "and no lean comes back")
    }

    @Test
    fun `a phone that does not turn puts the picture back`() = stage {
        rotation.pressed()
        after(208)
        assertTrue(after(1500).box().near(portraitBox, 1))
    }

    @Test
    fun `pressing Rotate mid-turn does not lean the turned picture`() = stage {
        rotate(landscape)
        after(96)
        rotation.pressed()
        assertTrue(after(560).box().near(landscapeBox, 1))
    }

    @Test
    fun `reduce motion does not lean`() = stage(reduceMotion = true) {
        rotation.pressed()
        repeat(4) { assertTrue(after(48).box().near(portraitBox, 1)) }
    }

    private companion object {
        const val RED = 0xFFFF0000.toInt()
        const val BLUE = 0xFF0000FF.toInt()
    }
}
