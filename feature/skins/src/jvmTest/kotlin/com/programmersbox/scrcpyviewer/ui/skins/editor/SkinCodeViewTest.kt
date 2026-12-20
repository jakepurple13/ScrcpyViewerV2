package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.BuiltinSkins
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.editor.DraftError
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class SkinCodeViewTest {
    private val equalizer = BuiltinSkins.files.first().second.first

    @Test
    fun slotRangeFindsComponentBlock() {
        val range = assertNotNull(slotRange(equalizer, SkinSlot.Button))
        assertEquals(equalizer.indexOf("\"button\""), range.first)
        assertEquals('}', equalizer[range.last])
        // The block parses as an object on its own.
        val block = equalizer.substring(range.first, range.last + 1)
        assertTrue(block.startsWith("\"button\""), block)
        assertEquals(block.count { it == '{' }, block.count { it == '}' })
    }

    @Test
    fun slotRangeIgnoresBracesInStrings() {
        val text = """{"name":"} {","components":{"panel":{"text":"}}{{"},"card":{"fill":"#fff"}}}"""
        val panel = assertNotNull(slotRange(text, SkinSlot.Panel))
        assertEquals("\"panel\":{\"text\":\"}}{{\"}", text.substring(panel))
        val card = assertNotNull(slotRange(text, SkinSlot.Card))
        assertEquals("\"card\":{\"fill\":\"#fff\"}", text.substring(card))
    }

    @Test
    fun slotRangeHandlesEscapedQuotes() {
        val a = """{"components":{"panel":{"text":"x\"}{"},"card":{"fill":"#fff"}}}"""
        assertEquals(""""panel":{"text":"x\"}{"}""", a.substring(assertNotNull(slotRange(a, SkinSlot.Panel))))
        assertEquals(""""card":{"fill":"#fff"}""", a.substring(assertNotNull(slotRange(a, SkinSlot.Card))))
        // A string that ends in an escaped backslash: the quote after it closes the string.
        val b = """{"components":{"panel":{"text":"a\\"},"card":{"fill":"#fff"}}}"""
        assertEquals(""""panel":{"text":"a\\"}""", b.substring(assertNotNull(slotRange(b, SkinSlot.Panel))))
        assertEquals(""""card":{"fill":"#fff"}""", b.substring(assertNotNull(slotRange(b, SkinSlot.Card))))
    }

    @Test
    fun slotRangeNullWhenAbsent() {
        assertNull(slotRange("""{"components":{"panel":{}}}""", SkinSlot.Card))
        assertNull(slotRange("""{"name":"x"}""", SkinSlot.Card))
        assertNull(slotRange("not json", SkinSlot.Card))
        // A string that merely says "card" is not the slot.
        assertNull(slotRange("""{"name":"card","components":{}}""", SkinSlot.Card))
    }

    @Test
    fun colorsAndTypeMapsToColorsBlock() {
        val range = assertNotNull(partRange(equalizer, SkinPart.ColorsAndType))
        assertEquals(equalizer.indexOf("\"colors\""), range.first)
        assertEquals('}', equalizer[range.last])
    }

    @Test
    fun highlightsKeysAndStrings() {
        val key = Color.Red
        val string = Color.Green
        val colors = JsonColors(key, string, Color.Blue, Color.Magenta, Color.Gray)
        val text = """{"name":"Mine","corner":4,"on":true}"""
        val out = jsonHighlight(text, colors)
        assertEquals(text, out.text)
        fun colorAt(i: Int) = out.spanStyles.lastOrNull { i in it.start until it.end }?.item?.color
        assertEquals(key, colorAt(text.indexOf("\"name\"") + 2))
        assertEquals(string, colorAt(text.indexOf("\"Mine\"") + 2))
        assertEquals(Color.Blue, colorAt(text.indexOf("4")))
        assertEquals(Color.Magenta, colorAt(text.indexOf("true")))
        assertEquals(Color.Gray, colorAt(text.indexOf(":")))
        assertTrue(out.spanStyles.any { it.item.color == key && it.start == text.indexOf("\"name\"") && it.end == text.indexOf("\"name\"") + 6 })
    }

    private fun scene(
        text: String = """{"format":1,"name":"Mine"}""",
        readOnly: Boolean = false,
        error: DraftError? = null,
        onEdit: (String) -> Unit = {},
        block: (SceneDriver, () -> List<SemanticsNode>) -> Unit,
    ) = onEdt {
        val d = SceneDriver(ImageComposeScene(500, 400, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    SkinCodeView(text, readOnly, error, null, onEdit, Modifier)
                }
            }
        })
        try {
            d.frames(10)
            block(d) {
                val out = mutableListOf<SemanticsNode>()
                fun walk(n: SemanticsNode) {
                    out += n
                    n.children.forEach(::walk)
                }
                d.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
                out
            }
        } finally {
            d.scene.close()
        }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    @Test
    fun errorShowsLineAndNote() {
        scene(error = DraftError("Expected a color", 3)) { _, nodes ->
            val all = nodes().flatMap { it.texts() }
            assertTrue("Line 3: Expected a color" in all, all.toString())
            assertTrue("The preview shows the last version that worked." in all)
        }
        scene(error = DraftError("Not valid JSON", null)) { _, nodes ->
            val all = nodes().flatMap { it.texts() }
            assertTrue("Not valid JSON" in all, all.toString())
        }
    }

    @Test
    fun readOnlyRefusesTyping() {
        var edits = 0
        scene(readOnly = true, onEdit = { edits++ }) { d, nodes ->
            assertTrue("Samples are read only. Duplicate to edit a copy." in nodes().flatMap { it.texts() })
            val field = nodes().first { SemanticsProperties.EditableText in it.config }
            assertTrue(SemanticsActions.SetText !in field.config, "a read-only field offers SetText")
            assertTrue(SemanticsActions.InsertTextAtCursor !in field.config)
            d.frames(2)
        }
        assertEquals(0, edits)
        scene(readOnly = false, onEdit = { edits++ }) { d, nodes ->
            assertTrue("Samples are read only. Duplicate to edit a copy." !in nodes().flatMap { it.texts() })
            val field = nodes().first { SemanticsProperties.EditableText in it.config }
            field.config[SemanticsActions.SetText].action?.invoke(androidx.compose.ui.text.AnnotatedString("""{"x":1}"""))
            d.frames(2)
        }
        assertEquals(1, edits)
    }
}
