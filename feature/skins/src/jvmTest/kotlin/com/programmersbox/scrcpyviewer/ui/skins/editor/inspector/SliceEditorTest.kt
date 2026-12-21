package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.skin.SkinBitmap
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class SliceEditorTest {
    private fun checker(): SkinBitmap {
        val bmp = org.jetbrains.skia.Bitmap()
        bmp.allocN32Pixels(2, 2)
        for (x in 0..1) for (y in 0..1) {
            bmp.erase(if ((x + y) % 2 == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt(), org.jetbrains.skia.IRect.makeXYWH(x, y, 1, 1))
        }
        return SkinBitmap(org.jetbrains.skia.Image.makeFromBitmap(bmp).toComposeImageBitmap(), 1)
    }

    private class Log {
        val slices = mutableListOf<List<Int>>()
        var done = 0
    }

    private fun editor(
        width: Int,
        size: Pair<Int, Int>,
        slice: List<Int>,
        log: Log,
        bitmap: SkinBitmap? = null,
        pixelated: Boolean = false,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, 3000, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    SliceEditor(bitmap, size, slice, pixelated, true, { log.slices += it }, { log.done++ })
                }
            }
        })
        try {
            d.frames(5)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SceneDriver.tagged(tag: String) = nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun SceneDriver.texts() = nodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    @Test
    fun dragSliceClamps() {
        val size = 40 to 20
        assertContentEquals(listOf(20 - 1 - 5, 3, 5, 2), dragSlice(listOf(1, 3, 5, 2), 0, 100f, size))
        assertContentEquals(listOf(1, 3, 5, 0), dragSlice(listOf(1, 3, 5, 2), 3, -5f, size))
        // Only the dragged edge changes, and it rounds to whole pixels.
        assertContentEquals(listOf(1, 3, 5, 4), dragSlice(listOf(1, 3, 5, 2), 3, 1.6f, size))
        // Bottom and right grow when the pointer moves up or left.
        assertContentEquals(listOf(1, 3, 7, 2), dragSlice(listOf(1, 3, 5, 2), 2, -2f, size))
        assertContentEquals(listOf(1, 40 - 1 - 2, 5, 2), dragSlice(listOf(1, 3, 5, 2), 1, -100f, size))
    }

    @Test
    fun guidesFollowPointer() {
        val log = Log()
        editor(300, 30 to 30, listOf(3, 3, 3, 3), log, bitmap = checker()) {
            scene.sendPointerEvent(PointerEventType.Move, Offset(30f, 100f), type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Press, Offset(30f, 100f), type = PointerType.Mouse, button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Move, Offset(50f, 100f), type = PointerType.Mouse)
            // No frame in between: the guide follows in the same frame.
            assertContentEquals(listOf(3, 3, 3, 5), log.slices.last())
            assertEquals(0, log.done)
            scene.sendPointerEvent(PointerEventType.Release, Offset(50f, 100f), type = PointerType.Mouse, button = PointerButton.Primary)
            assertEquals(1, log.done)
        }
    }

    @Test
    fun arrowKeysNudge() {
        val log = Log()
        editor(300, 30 to 30, listOf(0, 3, 3, 3), log, bitmap = checker()) {
            frames(3)
            tagged("guide-top").config[SemanticsActions.RequestFocus].action?.invoke()
            frames(3)
            fun press(key: Key) {
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
            }
            press(Key.DirectionDown)
            assertContentEquals(listOf(1, 3, 3, 3), log.slices.last())
            assertEquals(1, log.done)
            press(Key.DirectionUp)
            assertContentEquals(listOf(0, 3, 3, 3), log.slices.last())
            assertEquals(2, log.done)
            assertEquals(2, log.slices.size)
        }
    }

    @Test
    fun leftGuideStopsOnePixelShortOfTheRightOne() {
        assertContentEquals(listOf(0, 10, 0, 29), dragSlice(listOf(0, 10, 0, 0), 3, 100f, 40 to 20))
        assertContentEquals(listOf(0, 10, 0, 29), withEdge(listOf(0, 10, 0, 0), 3, 35, 40 to 20))
    }

    @Test
    fun heldArrowKeyIsOneEdit() {
        val log = Log()
        editor(300, 30 to 30, listOf(0, 3, 3, 3), log, bitmap = checker()) {
            frames(3)
            tagged("guide-top").config[SemanticsActions.RequestFocus].action?.invoke()
            frames(3)
            repeat(10) { scene.sendKeyEvent(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown)) }
            assertEquals(10, log.slices.size)
            assertEquals(0, log.done, "still held")
            scene.sendKeyEvent(KeyEvent(Key.DirectionDown, KeyEventType.KeyUp))
            assertEquals(1, log.done)
        }
    }

    @Test
    fun losingFocusMidHoldEndsTheEdit() {
        val log = Log()
        editor(300, 30 to 30, listOf(5, 3, 3, 3), log, bitmap = checker()) {
            frames(3)
            tagged("guide-top").config[SemanticsActions.RequestFocus].action?.invoke()
            frames(3)
            repeat(3) { scene.sendKeyEvent(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown)) }
            assertEquals(0, log.done)
            tagged("guide-left").config[SemanticsActions.RequestFocus].action?.invoke()
            frames(3)
            assertEquals(1, log.done, "focus moved away with the key still down")
            scene.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyUp))
            assertEquals(2, log.done)
        }
    }

    @Test
    fun changingKeyWhileHeldEndsTheEdit() {
        val log = Log()
        editor(300, 30 to 30, listOf(5, 3, 3, 3), log, bitmap = checker()) {
            frames(3)
            tagged("guide-top").config[SemanticsActions.RequestFocus].action?.invoke()
            frames(3)
            scene.sendKeyEvent(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.DirectionUp, KeyEventType.KeyDown))
            assertEquals(1, log.done)
            scene.sendKeyEvent(KeyEvent(Key.DirectionUp, KeyEventType.KeyUp))
            assertEquals(2, log.done)
        }
    }

    @Test
    fun focusedGuideIsDrawnApartFromUnfocused() {
        var plain: List<Color> = emptyList()
        var focused: List<Color> = emptyList()
        // The left guide sits at x = 30 (a 10x scale); sample the columns around it.
        fun column(d: SceneDriver) = (20..40).map { d.pixel(it, 150) }
        editor(300, 30 to 30, listOf(3, 3, 3, 3), Log(), bitmap = checker()) {
            plain = column(this)
            tagged("guide-left").config[SemanticsActions.RequestFocus].action?.invoke()
            frames(5)
            focused = column(this)
        }
        assertNotEquals(plain, focused)
    }

    @Test
    fun numberFieldsEdit() {
        val log = Log()
        editor(300, 30 to 30, listOf(3, 3, 3, 3), log, bitmap = checker()) {
            val fields = nodes().filter { it.config.getOrNull(SemanticsProperties.EditableText) != null }
            assertEquals(4, fields.size)
            fields[2].config[SemanticsActions.SetText].action?.invoke(AnnotatedString("7"))
            frames(3)
            assertContentEquals(listOf(3, 3, 7, 3), log.slices.last())
            fields[2].config[SemanticsActions.SetText].action?.invoke(AnnotatedString("99"))
            frames(3)
            assertContentEquals(listOf(3, 3, 26, 3), log.slices.last())
        }
    }

    @Test
    fun emptiedFieldResetsOnBlur() {
        editor(300, 30 to 30, listOf(3, 4, 5, 6), Log(), bitmap = checker()) {
            fun fields() = nodes().filter { it.config.getOrNull(SemanticsProperties.EditableText) != null }
            fun SemanticsNode.shown() = config.getOrNull(SemanticsProperties.EditableText)!!.text
            fields()[0].config[SemanticsActions.RequestFocus].action?.invoke()
            frames(3)
            fields()[0].config[SemanticsActions.SetText].action?.invoke(AnnotatedString(""))
            frames(3)
            assertEquals("", fields()[0].shown(), "empty while typing")
            fields()[1].config[SemanticsActions.RequestFocus].action?.invoke()
            frames(5)
            assertEquals("3", fields()[0].shown(), "back to the value after blur")
        }
    }

    @Test
    fun guideLabels() {
        editor(300, 30 to 30, listOf(8, 2, 3, 4), Log(), bitmap = checker()) {
            val t = texts()
            for (v in listOf("8 px", "2 px", "3 px", "4 px")) assertTrue(v in t, "$v in $t")
        }
    }

    @Test
    fun scalesToWidth() {
        for (w in listOf(200, 360, 520)) {
            editor(w, 40 to 20, listOf(0, 0, 0, 0), Log(), bitmap = checker()) {
                val b = tagged("sliceImage").boundsInRoot
                assertEquals(w.toFloat(), b.width, 1f, "fills $w")
                assertEquals(w / 2f, b.height, 1f, "keeps aspect at $w")
            }
        }
    }

    @Test
    fun pixelatedDrawsHardEdges() {
        for (pixelated in listOf(true, false)) {
            editor(100, 2 to 2, listOf(0, 0, 0, 0), Log(), bitmap = checker(), pixelated = pixelated) {
                if (pixelated) {
                    // One flat color across each quarter, right up to the seam: the center and beside the edge.
                    assertEquals(Color.Black, pixel(25, 30))
                    assertEquals(Color.Black, pixel(47, 30), "hard edge, left of the seam")
                    assertEquals(Color.White, pixel(53, 30), "hard edge, right of the seam")
                    assertEquals(Color.White, pixel(75, 30))
                    assertEquals(Color.White, pixel(25, 75))
                    assertEquals(Color.Black, pixel(75, 75))
                } else {
                    assertNotEquals(Color.Black, pixel(47, 30), "smooth edge")
                }
            }
        }
    }
}
