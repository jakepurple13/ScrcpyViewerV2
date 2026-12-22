package com.programmersbox.scrcpyviewer.inspect

import com.programmersbox.scrcpyviewer.capture.protocol.LayoutNode
import com.programmersbox.scrcpyviewer.capture.protocol.uiAutomatorXml
import kotlin.test.Test
import kotlin.test.assertEquals

/** The companion's live dumps must read exactly like `uiautomator dump` to every parser in the app. */
class LayoutXmlContractTest {
    private fun node(text: String?, desc: String?, id: String?, b: List<Int>, children: List<LayoutNode> = emptyList()) = LayoutNode(
        text = text, resourceId = id, cls = "android.widget.TextView", pkg = "com.example", desc = desc,
        checkable = true, checked = true, clickable = true, enabled = false, focusable = true, focused = false,
        scrollable = true, longClickable = true, password = false, selected = false,
        left = b[0], top = b[1], right = b[2], bottom = b[3], children = children,
    )

    @Test
    fun specialCharactersRoundTrip() {
        val odd = "a&b<c>\"d'e\nf😀 \\ ]]>"
        val tree = listOf(
            node(null, null, null, listOf(0, 0, 1080, 2340), listOf(
                node(odd, odd, "com.example:id/x", listOf(10, 20, 30, 40)),
                node("plain", null, "tag", listOf(-5, 0, 5, 10)),
            )),
            node("second window", null, null, listOf(0, 2000, 1080, 2340)),
        )
        val parsed = parseScreenTree(uiAutomatorXml(tree, rotation = 0))
        fun flat(n: LayoutNode): List<LayoutNode> = listOf(n) + n.children.flatMap(::flat)
        val expected = tree.flatMap(::flat)
        val got = parsed.all().map { it.first }.toList()
        assertEquals(expected.size, got.size)
        expected.zip(got).forEach { (e, g) ->
            assertEquals(e.text, g.text)
            assertEquals(e.desc, g.desc)
            assertEquals(e.resourceId, g.resourceId)
            assertEquals(e.cls, g.cls)
            assertEquals(e.pkg, g.pkg)
            assertEquals(Bounds(e.left, e.top, e.right, e.bottom), g.bounds)
            assertEquals(listOf(e.clickable, e.longClickable, e.focusable, e.checkable, e.checked, e.enabled, e.scrollable),
                listOf(g.clickable, g.longClickable, g.focusable, g.checkable, g.checked, g.enabled, g.scrollable))
        }
        assertEquals(2, parsed.roots.size)
    }

    @Test
    fun charactersXmlForbidsDontBreakTheRead() {
        val tree = listOf(node("x\uFFFFy\uFFFE\u0001\uD83D", null, null, listOf(0, 0, 10, 10)))
        assertEquals("x.y...", parseScreenTree(uiAutomatorXml(tree, rotation = 0)).roots.single().text)
    }
}
