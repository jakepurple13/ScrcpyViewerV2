package com.programmersbox.scrcpyviewer.capture.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LayoutXmlTest {
    private fun node(
        text: String? = null,
        id: String? = null,
        cls: String? = "android.widget.TextView",
        clickable: Boolean = false,
        bounds: IntArray = intArrayOf(0, 0, 10, 10),
        children: List<LayoutNode> = emptyList(),
    ) = LayoutNode(
        text = text, resourceId = id, cls = cls, pkg = "com.example", desc = null,
        checkable = false, checked = false, clickable = clickable, enabled = true, focusable = false, focused = false,
        scrollable = false, longClickable = false, password = false, selected = false,
        left = bounds[0], top = bounds[1], right = bounds[2], bottom = bounds[3], children = children,
    )

    @Test
    fun matchesUiAutomatorsShape() {
        val root = node(cls = "android.widget.FrameLayout", bounds = intArrayOf(0, 0, 1080, 2340), children = listOf(
            node(text = "Hi", id = "com.example:id/title", clickable = true, bounds = intArrayOf(10, 20, 30, 40)),
        ))
        assertEquals(
            "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"1\">" +
                "<node index=\"0\" text=\"\" resource-id=\"\" class=\"android.widget.FrameLayout\" package=\"com.example\" content-desc=\"\" checkable=\"false\" checked=\"false\" clickable=\"false\" enabled=\"true\" focusable=\"false\" focused=\"false\" scrollable=\"false\" long-clickable=\"false\" password=\"false\" selected=\"false\" bounds=\"[0,0][1080,2340]\">" +
                "<node index=\"0\" text=\"Hi\" resource-id=\"com.example:id/title\" class=\"android.widget.TextView\" package=\"com.example\" content-desc=\"\" checkable=\"false\" checked=\"false\" clickable=\"true\" enabled=\"true\" focusable=\"false\" focused=\"false\" scrollable=\"false\" long-clickable=\"false\" password=\"false\" selected=\"false\" bounds=\"[10,20][30,40]\" />" +
                "</node></hierarchy>",
            uiAutomatorXml(listOf(root), rotation = 1),
        )
    }

    @Test
    fun severalRootsAreSiblingsUnderHierarchy() {
        val xml = uiAutomatorXml(listOf(node(text = "a"), node(text = "b")), rotation = 0)
        assertTrue("<hierarchy rotation=\"0\"><node index=\"0\" text=\"a\"" in xml, xml)
        assertTrue("<node index=\"1\" text=\"b\"" in xml, xml)
    }

    @Test
    fun specialCharactersEscaped() {
        val xml = uiAutomatorXml(listOf(node(text = "a&b<c>\"d'e\nf😀")), rotation = 0)
        assertTrue("text=\"a&amp;b&lt;c&gt;&quot;d&apos;e&#10;f😀\"" in xml, xml)
    }

    @Test
    fun aGivenIndexWinsOverThePosition() {
        // uiautomator skips an invisible child but keeps counting: the next one says index 2.
        val xml = uiAutomatorXml(listOf(node(children = listOf(node(text = "a"), node(text = "c").copy(index = 2)))), rotation = 0)
        assertTrue("<node index=\"0\" text=\"a\"" in xml, xml)
        assertTrue("<node index=\"2\" text=\"c\"" in xml, xml)
    }

    @Test
    fun charactersXmlForbidsBecomeDots() {
        // As uiautomator's stripInvalidXMLChars does: C0 controls, C1 controls, noncharacters, lone surrogates.
        val xml = uiAutomatorXml(listOf(node(text = "a\u0001b\u0086c\uFDD0d\uFFFEe\uFFFFf\uD83Dg\uDE00h😀")), rotation = 0)
        assertTrue("text=\"a.b.c.d.e.f.g.h😀\"" in xml, xml)
    }

    @Test
    fun negativeBoundsAreKept() {
        val xml = uiAutomatorXml(listOf(node(bounds = intArrayOf(-5, -10, 20, 30))), rotation = 0)
        assertTrue("bounds=\"[-5,-10][20,30]\"" in xml, xml)
    }
}
