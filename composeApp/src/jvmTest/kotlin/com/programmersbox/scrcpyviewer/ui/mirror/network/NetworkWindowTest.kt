package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Network's own windows: one view (app, filter, selection, pause) per window, the sheet's card listing them with Put
 * back, and Watch another app. Motion is passed explicitly: CI runners report reduce motion on.
 */
class NetworkWindowTest {
    private fun withRig(rig: NetRig, block: (NetRig) -> Unit) = try {
        block(rig)
    } finally {
        rig.close()
    }

    private fun SceneDriver.settle(rig: NetRig) = repeat(4) {
        rig.advance()
        frames(30)
    }

    private fun SceneDriver.texts(text: String) =
        nodes().filter { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true && n.layoutInfo.isPlaced }

    @Test
    fun `popping out twice opens two windows, the second on an app not yet watched`() = withRig(NetRig(apps = listOf(NOTES, CHROME, MAPS)).watching()) { r ->
        val one = r.controller.popOut()
        val two = r.controller.popOut()
        r.advance()
        assertEquals(listOf(one.id, two.id), r.controller.windows.map { it.id })
        assertEquals(NOTES, one.app, "the first window takes the sheet's app")
        assertTrue(r.controller.sheetAway)
        assertEquals(MAPS, two.app, "the second preselects a user app no view watches, never a system app")
        assertEquals(setOf(NOTES.packageName, MAPS.packageName), r.controller.watched())
        assertEquals(setOf(NOTES.packageName, MAPS.packageName), r.capture.packageSets.last())
        val three = r.controller.popOut()
        assertNull(three.app, "every user app is watched: the third starts on Pick an app")
    }

    @Test
    fun `each window keeps its own filter, selection and pause`() = withRig(NetRig().watching()) { r ->
        val one = r.controller.popOut()
        val two = r.controller.popOut()
        two.app = NOTES
        one.kinds = setOf(KindChip.Errors)
        one.selected = 5
        two.paused = true
        assertEquals(setOf(KindChip.All), two.kinds)
        assertNull(two.selected)
        assertFalse(one.paused)
    }

    @Test
    fun `the window title names the app, or Pick an app, and the device`() = withRig(NetRig().watching()) { r ->
        val one = r.controller.popOut()
        assertEquals("Network · Notes · Galaxy A15", networkWindowTitle(one, "Galaxy A15"))
        one.app = null
        assertEquals("Network · Pick an app · Galaxy A15", networkWindowTitle(one, "Galaxy A15"))
    }

    @Test
    fun `Put back moves that window's view into the sheet and closes the window`() = withRig(NetRig(apps = listOf(NOTES, CHROME, MAPS)).watching()) { r ->
        val one = r.controller.popOut()
        val two = r.controller.popOut()
        one.kinds = setOf(KindChip.Errors)
        r.controller.dock(two.id)
        r.advance()
        assertFalse(r.controller.sheetAway)
        assertEquals(MAPS, r.controller.sheet.app)
        assertEquals(listOf(one.id), r.controller.windows.map { it.id })
        assertEquals(NOTES, one.app, "the other window keeps its view")
        assertEquals(setOf(KindChip.Errors), one.kinds)
        assertEquals(setOf(NOTES.packageName, MAPS.packageName), r.controller.watched())
    }

    @Test
    fun `putting back while the sheet shows another app never drops an app`() = withRig(NetRig(apps = listOf(NOTES, CHROME, MAPS)).watching()) { r ->
        val one = r.controller.popOut()
        val two = r.controller.popOut()
        r.controller.dock(two.id)
        assertFalse(r.controller.canDock(one.id), "the sheet already shows Maps")
        r.controller.dock(one.id)
        r.advance()
        assertEquals(MAPS, r.controller.sheet.app)
        assertEquals(listOf(one.id), r.controller.windows.map { it.id })
        assertEquals(setOf(NOTES.packageName, MAPS.packageName), r.controller.watched())
        one.app = MAPS
        assertTrue(r.controller.canDock(one.id), "the same app as the sheet's loses nothing")
    }

    @Test
    fun `closing a window drops its app from the watched set but keeps capture running`() = withRig(NetRig(apps = listOf(NOTES, CHROME, MAPS)).watching()) { r ->
        val one = r.controller.popOut()
        val two = r.controller.popOut()
        r.advance()
        r.controller.closeWindow(two.id)
        r.advance()
        assertEquals(setOf(NOTES.packageName), r.capture.packageSets.last())
        assertTrue(r.controller.sheetAway, "one window is still out")
        r.controller.closeWindow(one.id)
        r.advance()
        assertFalse(r.controller.sheetAway)
        assertEquals(0, r.capture.stops)
        assertTrue(r.controller.session is SessionState.Watching)
    }

    @Test
    fun `the sheet's card lists the windows with Put back`() = onEdt {
        withRig(NetRig(apps = listOf(NOTES, CHROME, MAPS)).watching()) { r ->
            r.controller.popOut()
            val d = netScene(r, 560)
            d.settle(r)
            assertNotNull(d.node("Network is open in its own window"))
            assertEquals(1, d.texts("Put back").size)
            assertNotNull(d.node("Notes"))
            d.click("Watch another app")
            d.settle(r)
            assertEquals(2, r.controller.windows.size)
            assertNotNull(d.node("Network is open in 2 windows"))
            assertEquals(2, d.texts("Put back").size)
            assertNotNull(d.node("Maps"))
            d.click(d.texts("Put back").last().boundsInRoot.center)
            d.settle(r)
            assertEquals(MAPS, r.controller.sheet.app)
            assertEquals(1, r.controller.windows.size)
            assertNull(d.node("Network is open in its own window"), "the sheet shows its panel again")
            assertTrue(d.texts("Maps").isNotEmpty(), "the picker names the put-back app")
            d.scene.close()
        }
    }

    @Test
    fun `a window row brings that window to the front`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val one = r.controller.popOut()
            val d = netScene(r, 560)
            d.settle(r)
            val before = one.raiseRequests
            d.click("Notes")
            assertEquals(before + 1, one.raiseRequests)
            d.scene.close()
        }
    }

    // ---- the window's content at 360, 520, 700 and 1000 dp ----

    private val windows = listOf(360, 520, 700, 1000)

    private fun SceneDriver.placed(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described(label: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true

    private fun SemanticsNode.displayed(width: Int): Boolean {
        val laid = Rect(positionInRoot, size.toSize())
        return laid.width > 0f && laid.height > 0f && laid.left >= -0.5f && laid.right <= width + 0.5f
    }

    private fun SceneDriver.shown(label: String, width: Int) =
        placed().any { (label in it.texts() || it.described(label)) && it.displayed(width) }

    private fun SceneDriver.assertShown(label: String, width: Int, where: String) =
        assertTrue(shown(label, width), "$where: \"$label\" is displayed inside $width (texts ${placed().flatMap { it.texts() }.distinct().take(40)})")

    private fun SceneDriver.assertNoShortTexts(where: String) {
        val squeezed = placed().filter { node ->
            if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "$where: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
    }

    @Test
    fun `a window shows its own app's requests at every width, two panes from 840`() {
        for (w in windows) onEdt {
            withRig(NetRig().watching()) { r ->
                val view = r.controller.popOut()
                val d = netScene(r, w) { NetworkWindowContent(r.controller, view, motion = false, shown = true, onRaise = {}) }
                d.settle(r)
                d.assertShown("Save all as HAR", w, "window list at $w")
                d.assertShown("/v1/notes?folder=all&limit=50", w, "window list at $w")
                d.assertNoShortTexts("window list at $w")
                d.click("/v1/notes?folder=all&limit=50")
                d.settle(r)
                d.assertShown("Copy as cURL", w, "window detail at $w")
                d.assertNoShortTexts("window detail at $w")
                assertEquals(1L, view.selected)
                assertNull(r.controller.sheet.selected, "the sheet's view is its own")
                if (w < 840) d.assertShown("Back to list", w, "window detail at $w") else assertFalse(d.shown("Back to list", w), "two panes at $w")
                d.scene.close()
            }
        }
    }

    @Test
    fun `the popped card keeps Watch another app and Put back inside narrow sheets`() {
        for (w in listOf(360, 520, 700)) onEdt {
            withRig(NetRig().watching()) { r ->
                r.controller.popOut()
                r.controller.popOut()
                val d = netScene(r, w)
                d.settle(r)
                d.assertShown("Watch another app", w, "card at $w")
                d.assertShown("Put back", w, "card at $w")
                d.assertShown("Network is open in 2 windows", w, "card at $w")
                d.assertNoShortTexts("card at $w")
                d.scene.close()
            }
        }
    }
}
