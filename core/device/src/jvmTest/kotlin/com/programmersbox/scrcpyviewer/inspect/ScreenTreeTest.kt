package com.programmersbox.scrcpyviewer.inspect

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ScreenTreeTest {
    private val settings = checkNotNull(javaClass.getResource("/uidump-settings.xml")).readText()

    @Test
    fun parsesFixture() {
        val tree = parseScreenTree(settings)
        assertEquals(1, tree.roots.size)
        val nodes = tree.all().toList()
        val (title, depth) = nodes.first { it.first.text == "Network & internet" }
        assertEquals(false, title.clickable)
        assertEquals("android:id/title", title.resourceId)
        assertEquals("android.widget.TextView", title.cls)
        assertEquals("com.android.settings", title.pkg)
        // Its row is clickable and sits above it.
        val row = nodes.last { (n, d) -> d < depth && n.clickable && n.bounds.contains(title.bounds.center.first, title.bounds.center.second) }
        assertTrue(row.first.clickable)
        assertEquals(Bounds(0, 0, 1080, 2072), tree.size, "the app window, above the navigation bar")
    }

    @Test
    fun deepestAtPrefersChildAndLaterSibling() {
        val xml = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0">
            |<node class="Frame" package="p" bounds="[0,0][100,100]">
            |<node class="A" resource-id="p:id/a" package="p" bounds="[0,0][60,60]"><node class="A1" package="p" bounds="[10,10][20,20]"/></node>
            |<node class="B" resource-id="p:id/b" package="p" bounds="[40,40][100,100]"/>
            |</node></hierarchy>""".trimMargin()
        val tree = parseScreenTree(xml)
        assertEquals("A1", tree.deepestAt(15, 15)?.cls)
        assertEquals("B", tree.deepestAt(50, 50)?.cls, "the later sibling is drawn on top")
        assertEquals("Frame", tree.deepestAt(90, 10)?.cls)
        assertEquals(null, tree.deepestAt(200, 200))
    }

    @Test
    fun nullRootIsReadError() {
        val e = assertFailsWith<TreeReadException> { parseScreenTree("\nERROR: null root node returned by UiTestAutomationBridge.\n") }
        assertEquals("ERROR: null root node returned by UiTestAutomationBridge.", e.reason)
    }

    @Test
    fun timeoutIsReadError(): Unit = runBlocking {
        val source = UiAutomatorSource({ _, _ -> awaitCancellation() }, timeoutMs = 50)
        val e = assertFailsWith<TreeReadException> { source.read("s") }
        assertEquals("The phone didn't finish reading the screen in 10 s", e.reason)
    }

    @Test
    fun sourceRunsTheDumpCommand(): Unit = runBlocking {
        var ran: String? = null
        val tree = UiAutomatorSource({ _, cmd -> ran = cmd; settings }).read("s")
        assertNotNull(ran)
        assertTrue(ran!!.startsWith("uiautomator dump /data/local/tmp/svwr_ui_"), ran)
        assertEquals(1, tree.roots.size)
    }

    @Test
    fun densityPrefersOverride() {
        assertEquals(480, parseWmDensity("Physical density: 420\nOverride density: 480\n"))
        assertEquals(440, parseWmDensity("Physical density: 440\n"))
        assertEquals(null, parseWmDensity("nope"))
    }

    @Test
    fun sizePrefersOverride() {
        assertEquals(1080 to 2340, parseWmSize("Physical size: 1080x2340\n"))
        assertEquals(720 to 1560, parseWmSize("Physical size: 1080x2340\nOverride size: 720x1560\n"))
        assertEquals(null, parseWmSize(""))
    }
}
