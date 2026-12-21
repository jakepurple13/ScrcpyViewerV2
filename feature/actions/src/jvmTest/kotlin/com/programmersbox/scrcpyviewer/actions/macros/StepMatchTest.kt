package com.programmersbox.scrcpyviewer.actions.macros

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class StepMatchTest {
    @Test
    fun idMatchesAfterLayoutMove() {
        val tree = screen(xmlNode("[0,1800][1080,1900]", id = "com.x:id/add", text = "Add"))
        val hit = assertNotNull(tree.find(StepTarget(resourceId = "com.x:id/add", text = "Add"), Point(0.5f, 0.2f)))
        assertEquals(1800, hit.bounds.top)
    }

    @Test
    fun idMatchSurvivesLanguageChange() {
        val tree = screen(xmlNode("[0,1800][1080,1900]", id = "com.x:id/add", text = "Añadir"))
        assertNotNull(tree.find(StepTarget(resourceId = "com.x:id/add", text = "Add"), Point(0.5f, 0.2f)))
    }

    @Test
    fun textAloneMatches() {
        val tree = screen(xmlNode("[0,100][1080,200]", text = "Sign in"), xmlNode("[0,300][1080,400]", desc = "Sign in"))
        assertEquals(100, tree.find(StepTarget(text = "Sign in"), Point(0.5f, 0.5f))?.bounds?.top)
        assertEquals(300, tree.find(StepTarget(desc = "Sign in"), Point(0.5f, 0.05f))?.bounds?.top)
    }

    @Test
    fun noMatchIsNull() {
        val tree = screen(xmlNode("[0,100][1080,200]", id = "com.x:id/add"))
        assertNull(tree.find(StepTarget(resourceId = "com.x:id/gone"), Point(0.5f, 0.5f)))
    }

    @Test
    fun repeatedIdPrefersTextThenNearest() {
        val tree = screen(
            xmlNode("[0,250][1080,350]", id = "com.x:id/row", text = "A"),
            xmlNode("[0,850][1080,950]", id = "com.x:id/row", text = "B"),
            xmlNode("[0,1950][1080,2050]", id = "com.x:id/row", text = "B"),
        )
        assertEquals(1950, tree.find(StepTarget(resourceId = "com.x:id/row", text = "B"), Point(0.5f, 0.85f))?.bounds?.top)
        assertEquals(250, tree.find(StepTarget(resourceId = "com.x:id/row", text = "Z"), Point(0.5f, 0.1f))?.bounds?.top)
    }

    @Test
    fun offScreenNodesDontMatch() {
        val tree = screen(xmlNode("[0,2400][1080,2500]", id = "com.x:id/add"), xmlNode("[0,0][0,0]", id = "com.x:id/add"))
        assertNull(tree.find(StepTarget(resourceId = "com.x:id/add"), Point(0.5f, 0.5f)))
    }

    @Test
    fun findTextContains() {
        val tree = screen(xmlNode("[0,100][1080,200]", text = "Added to cart ✓"))
        assertNotNull(tree.findText("added to cart"))
    }
}
