package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.inspect.parseScreenTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private val SCREEN = IntSize(1080, 2340)

class StepMatchTest {
    @Test
    fun dialogRootMapsToTheWholeScreen() {
        // uiautomator dumps only the active window: a dialog's root doesn't start at (0, 0).
        val tree = parseScreenTree(
            "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">" +
                xmlNode("[60,900][1020,1500]", cls = "android.widget.FrameLayout", children = xmlNode("[700,1350][900,1450]", text = "Allow")) +
                "</hierarchy>",
        )
        val hit = assertNotNull(tree.find(StepTarget(text = "Allow"), Point(0.7f, 0.6f), SCREEN))
        val at = tree.centerOf(hit, SCREEN)
        assertEquals(800f / 1080, at.x, 0.001f)
        assertEquals(1400f / 2340, at.y, 0.001f)
    }

    @Test
    fun idMatchesAfterLayoutMove() {
        val tree = screen(xmlNode("[0,1800][1080,1900]", id = "com.x:id/add", text = "Add"))
        val hit = assertNotNull(tree.find(StepTarget(resourceId = "com.x:id/add", text = "Add"), Point(0.5f, 0.2f), SCREEN))
        assertEquals(1800, hit.bounds.top)
    }

    @Test
    fun idMatchSurvivesLanguageChange() {
        val tree = screen(xmlNode("[0,1800][1080,1900]", id = "com.x:id/add", text = "Añadir"))
        assertNotNull(tree.find(StepTarget(resourceId = "com.x:id/add", text = "Add"), Point(0.5f, 0.2f), SCREEN))
    }

    @Test
    fun textAloneMatches() {
        val tree = screen(xmlNode("[0,100][1080,200]", text = "Sign in"), xmlNode("[0,300][1080,400]", desc = "Sign in"))
        assertEquals(100, tree.find(StepTarget(text = "Sign in"), Point(0.5f, 0.5f), SCREEN)?.bounds?.top)
        assertEquals(300, tree.find(StepTarget(desc = "Sign in"), Point(0.5f, 0.05f), SCREEN)?.bounds?.top)
    }

    @Test
    fun noMatchIsNull() {
        val tree = screen(xmlNode("[0,100][1080,200]", id = "com.x:id/add"))
        assertNull(tree.find(StepTarget(resourceId = "com.x:id/gone"), Point(0.5f, 0.5f), SCREEN))
    }

    @Test
    fun repeatedIdPrefersTextThenNearest() {
        val tree = screen(
            xmlNode("[0,250][1080,350]", id = "com.x:id/row", text = "A"),
            xmlNode("[0,850][1080,950]", id = "com.x:id/row", text = "B"),
            xmlNode("[0,1950][1080,2050]", id = "com.x:id/row", text = "B"),
        )
        assertEquals(1950, tree.find(StepTarget(resourceId = "com.x:id/row", text = "B"), Point(0.5f, 0.85f), SCREEN)?.bounds?.top)
        // Several rows share the id and none has the recorded text: not found, never the nearest other row.
        assertNull(tree.find(StepTarget(resourceId = "com.x:id/row", text = "Z"), Point(0.5f, 0.1f), SCREEN))
    }

    @Test
    fun offScreenNodesDontMatch() {
        val tree = screen(xmlNode("[0,2400][1080,2500]", id = "com.x:id/add"), xmlNode("[0,0][0,0]", id = "com.x:id/add"))
        assertNull(tree.find(StepTarget(resourceId = "com.x:id/add"), Point(0.5f, 0.5f), SCREEN))
    }

    @Test
    fun findTextContains() {
        val tree = screen(xmlNode("[0,100][1080,200]", text = "Added to cart ✓"))
        assertNotNull(tree.findText("added to cart", SCREEN))
    }

    @Test
    fun findTextIgnoresTextOffScreen() {
        // A row scrolled below the display is in the dump but isn't showing.
        val below = screen(xmlNode("[0,2400][1080,2500]", text = "Added to cart"))
        assertNull(below.findText("Added", SCREEN))
        val straddling = screen(xmlNode("[0,2300][1080,2500]", text = "Added to cart"))
        assertNotNull(straddling.findText("Added", SCREEN))
    }
}
