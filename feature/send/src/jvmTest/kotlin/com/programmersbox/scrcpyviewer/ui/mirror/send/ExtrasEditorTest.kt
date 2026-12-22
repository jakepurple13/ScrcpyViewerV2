package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.links.Extra
import com.programmersbox.scrcpyviewer.links.ExtraType
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExtrasEditorTest {
    private class Holder(initial: List<Extra>) {
        var extras by mutableStateOf(initial)
    }

    private fun scene(h: Holder, width: Int = 700, motion: Boolean = false): SceneDriver = helpScene(width, 700) {
        CompositionLocalProvider(LocalReduceMotion provides !motion) {
            // The scene's Surface stretches its child; a Column lets the editor take its own height.
            androidx.compose.foundation.layout.Column { ExtrasEditor(h.extras, { h.extras = it }, motion = motion) }
        }
    }.also { it.frames(20) }

    private fun SceneDriver.described(label: String) =
        nodes().firstOrNull { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == label } == true }

    private fun SceneDriver.field(label: String) =
        assertNotNull(nodes().lastOrNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }, "no $label")

    private fun SceneDriver.editorHeight() = assertNotNull(
        nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == EXTRAS_TAG },
    ).boundsInRoot.height

    @Test
    fun addRowAddsABlankStringExtra() = onEdt {
        val h = Holder(emptyList())
        val d = scene(h)
        d.click("Add extra")
        d.frames(10)
        assertEquals(listOf(Extra(ExtraType.String, "", "")), h.extras)
        d.scene.close()
    }

    @Test
    fun removeRowRemovesThatRow() = onEdt {
        val h = Holder(listOf(Extra(ExtraType.String, "a", "1"), Extra(ExtraType.String, "b", "2")))
        val d = scene(h)
        d.click(assertNotNull(d.described("Remove extra b")).boundsInRoot.center)
        d.frames(60)
        assertEquals(listOf(Extra(ExtraType.String, "a", "1")), h.extras)
        assertNull(d.described("Remove extra b"))
        assertNotNull(d.described("Remove extra a"))
        d.scene.close()
    }

    @Test
    fun badIntShowsItsProblem() = onEdt {
        val d = scene(Holder(listOf(Extra(ExtraType.Int, "n", "x"))))
        assertNotNull(d.node("Not a whole number"))
        d.scene.close()
    }

    @Test
    fun stacksAtNarrowWidth() = onEdt {
        for ((width, stacked) in listOf(300 to true, 700 to false)) {
            val d = scene(Holder(listOf(Extra(ExtraType.String, "k", "v"))), width)
            val key = d.field("Key").boundsInRoot.top
            val value = d.field("Value").boundsInRoot.top
            assertEquals(stacked, value > key + 20, "at $width: Key top $key, Value top $value")
            d.scene.close()
        }
    }

    @Test
    fun removedRowLeavesWithMotion() = onEdt {
        val h = Holder(listOf(Extra(ExtraType.String, "a", "1"), Extra(ExtraType.String, "b", "2")))
        val d = scene(h, motion = true)
        d.frames(60)
        val before = d.editorHeight()
        d.click(assertNotNull(d.described("Remove extra b")).boundsInRoot.center)
        d.frames(3)
        val mid = d.editorHeight()
        d.frames(120)
        val after = d.editorHeight()
        assertTrue(mid < before && mid > after, "height glides: $before -> $mid -> $after")
        assertNull(d.described("Remove extra b"), "settled")
        d.scene.close()
    }

    @Test
    fun twoQuickRemovesRemoveBoth() = onEdt {
        val h = Holder(listOf(Extra(ExtraType.String, "a", "1"), Extra(ExtraType.String, "b", "2"), Extra(ExtraType.String, "c", "3")))
        val d = scene(h)
        val a = assertNotNull(d.described("Remove extra a")).boundsInRoot.center
        val b = assertNotNull(d.described("Remove extra b")).boundsInRoot.center
        // Both clicks land before the editor recomposes (the shared click helper renders frames after each).
        for (at in listOf(a, b)) {
            d.scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, at, type = androidx.compose.ui.input.pointer.PointerType.Mouse)
            d.scene.sendPointerEvent(
                androidx.compose.ui.input.pointer.PointerEventType.Press, at, type = androidx.compose.ui.input.pointer.PointerType.Mouse,
                button = androidx.compose.ui.input.pointer.PointerButton.Primary,
            )
            d.scene.sendPointerEvent(
                androidx.compose.ui.input.pointer.PointerEventType.Release, at, type = androidx.compose.ui.input.pointer.PointerType.Mouse,
                button = androidx.compose.ui.input.pointer.PointerButton.Primary,
            )
        }
        d.frames(60)
        assertEquals(listOf(Extra(ExtraType.String, "c", "3")), h.extras)
        d.scene.close()
    }

    @Test
    fun typeLabelFitsOnOneLine() = onEdt {
        for (width in listOf(300, 700)) {
            val d = scene(Holder(listOf(Extra(ExtraType.String, "k", "v"), Extra(ExtraType.Float, "f", "1"))), width)
            for (label in listOf("string", "float")) {
                val n = d.field(label)
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                assertTrue(layouts.isNotEmpty() && layouts.all { it.lineCount == 1 && !it.hasVisualOverflow }, "$label fits at $width")
            }
            d.scene.close()
        }
    }
}
