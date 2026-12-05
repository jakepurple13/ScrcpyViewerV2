package com.programmersbox.scrcpyviewer.agent.tools

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UiTreeTest {
    private val dump: String = checkNotNull(javaClass.getResource("/agent/window_dump.xml")).readText()

    private fun node(
        text: String = "",
        clickable: Boolean = false,
        scrollable: Boolean = false,
        children: String = "",
    ) =
        """<node text="$text" resource-id="" class="android.view.View" package="p" content-desc="" checkable="false" checked="false" clickable="$clickable" enabled="true" scrollable="$scrollable" bounds="[0,0][1,1]">$children</node>"""

    private fun clickable(text: String, children: String = "") = node(text, clickable = true, children = children)

    @Test
    fun wrappersAreDroppedAndChildrenLifted() {
        val tree = parseUiTree(dump)
        // The layout wrappers are gone: the title, the controls and the clock all sit at the top.
        assertEquals(listOf("TextView", "Button", "CheckBox", "ImageView", "TextView"), tree.nodes.map { it.cls })
        assertEquals(5, tree.count)
        val title = tree.nodes[0]
        assertEquals("Settings", title.text)
        assertEquals("title", title.id)
        assertNull(title.clickable)
        assertNull(title.checked)
        assertNull(title.enabled)
        assertNull(title.desc)
        val save = tree.nodes[1]
        assertEquals(true, save.clickable)
        assertNull(save.checked)
        assertEquals(true, tree.nodes[2].checked)
        val more = tree.nodes[3]
        assertEquals("More options", more.desc)
        assertNull(more.text)
        assertEquals(false, more.enabled)
    }

    @Test
    fun keptNodesKeepTheirChildren() {
        val xml = "<hierarchy>${node("List", scrollable = true, children = clickable("Row"))}</hierarchy>"
        val tree = parseUiTree(xml)
        assertEquals("Row", tree.nodes.single().children!!.single().text)
        assertEquals(2, tree.count)
    }

    @Test
    fun boundsParse() {
        assertEquals(listOf(0, 63, 1080, 210), parseUiTree(dump).nodes.first().bounds)
    }

    @Test
    fun textFilterReturnsFlatMatches() {
        val tree = parseUiTree(dump, text = "wi-fi")
        assertEquals(listOf("Wi-Fi"), tree.nodes.map { it.text })
        assertNull(tree.nodes.single().children)
        assertEquals(listOf("ImageView"), parseUiTree(dump, text = "MORE").nodes.map { it.cls })
        assertEquals(listOf("12:00"), parseUiTree(dump, pkg = "com.android.systemui").nodes.map { it.text })
        assertEquals(0, parseUiTree(dump, text = "nothing here").count)
    }

    @Test
    fun capSaysWhatWasCut() {
        val rows = (1..10).joinToString("") { clickable("r$it") }
        val tree = parseUiTree("<hierarchy>$rows</hierarchy>", maxNodes = 4)
        assertEquals(listOf("r1", "r2", "r3", "r4"), tree.nodes.map { it.text })
        assertEquals(4, tree.count)
        assertEquals("Showing 4 of 10 nodes. Pass text to narrow it.", tree.note)
        assertNull(parseUiTree(dump).note)
    }

    @Test
    fun filteredCapDoesNotSuggestText() {
        val rows = (1..10).joinToString("") { clickable("r$it") }
        val tree = parseUiTree("<hierarchy>$rows</hierarchy>", text = "r", maxNodes = 4)
        assertEquals(4, tree.count)
        assertEquals("Showing 4 of 10 matching nodes.", tree.note)
    }

    @Test
    fun capKeepsBreadthFirst() {
        val xml = "<hierarchy>${clickable("a", clickable("a1"))}${clickable("b")}</hierarchy>"
        val tree = parseUiTree(xml, maxNodes = 2)
        assertEquals(listOf("a", "b"), tree.nodes.map { it.text })
        assertNull(tree.nodes.first().children)
    }

    @Test
    fun xxeIsNotResolved() {
        val xml = """<?xml version="1.0"?><!DOCTYPE hierarchy [<!ENTITY x SYSTEM "file:///etc/passwd">]><hierarchy>${node("&x;")}</hierarchy>"""
        val e = assertFailsWith<IllegalArgumentException> { parseUiTree(xml) }
        assertTrue("DOCTYPE" in e.message.orEmpty(), e.message)
    }
}
