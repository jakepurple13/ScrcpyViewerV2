package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InspectTabTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun n(cls: String, id: String? = null, text: String? = null, desc: String? = null, b: Bounds, clickable: Boolean = false, kids: List<ScreenNode> = emptyList()) =
        ScreenNode(cls, id, text, desc, b, "com.trailhead", clickable, false, false, false, false, true, false, kids)

    private val add = n("android.widget.Button", "com.trailhead:id/add_to_cart_0", "Add", b = Bounds(0, 0, 1080, 120), clickable = true)
    private val heart = n("android.widget.ImageButton", "com.trailhead:id/fav_0", b = Bounds(900, 200, 970, 270), clickable = true)
    private val tree = ScreenTree(listOf(n("android.widget.FrameLayout", b = Bounds(0, 0, 1080, 2340), kids = listOf(add, heart))))

    private class Source(var fail: String? = null, val tree: ScreenTree) : TreeSource {
        override suspend fun read(serial: String): ScreenTree = fail?.let { throw TreeReadException(it) } ?: tree
    }

    private fun state(source: TreeSource = Source(tree = tree)) = InspectState("s", source, scope, shell = { cmd ->
        if (cmd == "wm density") "Physical density: 480" else "Physical size: 1080x2340"
    })

    private fun ready(s: InspectState) = runBlocking {
        s.setOn(InspectTool.Layout, true)
        withTimeout(5_000) { while (s.layout.value !is LayoutRead.Ready || s.densityDpi.value == null) kotlinx.coroutines.delay(10) }
    }

    private fun scene(s: InspectState, width: Int = 420, onTap: (ScreenNode) -> Unit = {}, onCopy: (String) -> Unit = {}, motion: Boolean = false) =
        helpScene(width, 900) { Column { InspectTab(s, width.dp, motion = motion, onTap = onTap, onCopy = onCopy) } }.also { it.frames(3) }

    @Test
    fun offCardShowsCostsAndTurnOn() {
        val s = state()
        val d = scene(s)
        for (t in listOf(
            "Layout inspector", "Off. Costs nothing while off.",
            "Hover the mirror to see each view and Compose node: its ID, text, bounds and size.",
            "On the phone, while on", "In Scrcpy Vwr, while on",
            "Each read runs uiautomator dump: about 0.5 to 2 s of work on one CPU core.",
            "No effect on the mirror video.", "Turns itself off when this window is minimized or closed.",
        )) assertNotNull(d.node(t), t)
        d.click("Turn on")
        assertTrue(InspectTool.Layout in s.on.value)
    }

    @Test
    fun treeRowsIndentByDepth() {
        val s = state()
        ready(s)
        val d = scene(s)
        d.frames(3)
        val root = assertNotNull(d.nodeContaining("FrameLayout"))
        val child = assertNotNull(d.nodeContaining("#add_to_cart_0"))
        assertTrue(child.boundsInRoot.left > root.boundsInRoot.left, "${child.boundsInRoot} vs ${root.boundsInRoot}")
    }

    @Test
    fun hoveringRowSetsHovered() {
        val s = state()
        ready(s)
        val d = scene(s)
        val row = assertNotNull(d.nodeContaining("#fav_0")).boundsInRoot.center
        d.scene.sendPointerEvent(PointerEventType.Enter, row)
        d.scene.sendPointerEvent(PointerEventType.Move, row)
        d.frames(2)
        assertEquals(heart, s.hovered.value)
        d.scene.sendPointerEvent(PointerEventType.Move, Offset(1f, 899f))
        d.frames(2)
        assertNull(s.hovered.value)
    }

    @Test
    fun clickingRowPicks() {
        val s = state()
        ready(s)
        val d = scene(s)
        d.click(assertNotNull(d.nodeContaining("#add_to_cart_0")).boundsInRoot.center)
        assertEquals(add, s.picked.value)
    }

    @Test
    fun propertiesShowSizeInDp() {
        val s = state()
        ready(s)
        s.picked.value = add
        val d = scene(s)
        // 1080 × 120 px at 480 dpi.
        assertNotNull(d.node("360 × 40 dp"))
        assertNotNull(d.node("[0,0][1080,120]"))
        assertNotNull(d.node("com.trailhead:id/add_to_cart_0"))
    }

    @Test
    fun missingBadgeOnUnlabeledClickable() {
        val s = state()
        ready(s)
        s.picked.value = heart
        val d = scene(s)
        assertNotNull(d.node("missing"))
        s.picked.value = add
        d.frames(3)
        assertNull(d.node("missing"))
    }

    @Test
    fun copySelectorCopiesFirstSelector() {
        val s = state()
        ready(s)
        s.picked.value = add
        var copied: String? = null
        val d = scene(s, onCopy = { copied = it })
        d.click("Copy selector")
        assertEquals("By.res(\"com.trailhead:id/add_to_cart_0\")", copied)
    }

    @Test
    fun tapItCallsOnTap() {
        val s = state()
        ready(s)
        s.picked.value = heart
        var tapped: ScreenNode? = null
        val d = scene(s, onTap = { tapped = it })
        d.click("Tap it")
        assertEquals(heart, tapped)
    }

    @Test
    fun failedShowsReasonAndRetry() {
        val src = Source(fail = "ERROR: null root node returned by UiTestAutomationBridge.", tree = tree)
        val s = state(src)
        runBlocking {
            s.setOn(InspectTool.Layout, true)
            withTimeout(5_000) { while (s.layout.value !is LayoutRead.Failed) kotlinx.coroutines.delay(10) }
        }
        val d = scene(s)
        assertNotNull(d.node("Couldn't read this screen"))
        assertNotNull(d.node("ERROR: null root node returned by UiTestAutomationBridge."))
        src.fail = null
        d.click("Try again")
        runBlocking { withTimeout(5_000) { while (s.layout.value !is LayoutRead.Ready) kotlinx.coroutines.delay(10) } }
    }

    @Test
    fun freezeChecksFrozen() {
        val s = state()
        ready(s)
        val d = scene(s)
        d.click("Freeze screen")
        assertTrue(s.frozen.value)
    }

    @Test
    fun noSegmentSaysComingNext() {
        val s = state()
        for (tool in InspectTool.entries) {
            s.segment.value = tool
            val d = scene(s)
            assertNull(d.node("Coming next"), tool.name)
            assertNotNull(d.node("Turn on"), tool.name)
            d.scene.close()
        }
    }

    @Test
    fun splitFlipsAt1000() {
        val s = state()
        ready(s)
        s.picked.value = add
        fun sideBySide(width: Int): Boolean {
            val d = scene(s, width)
            d.frames(3)
            val tree = d.nodes().first { it.config.toString().contains(INSPECT_TREE_TAG) }.boundsInRoot
            val props = d.nodes().first { it.config.toString().contains(INSPECT_PROPS_TAG) }.boundsInRoot
            return props.left >= tree.right
        }
        assertTrue(sideBySide(1000))
        assertTrue(!sideBySide(999))
    }

    @Test
    fun failedCardFadesOutWithMotion() {
        val src = Source(fail = "boom", tree = tree)
        val s = state(src)
        runBlocking {
            s.setOn(InspectTool.Layout, true)
            withTimeout(5_000) { while (s.layout.value !is LayoutRead.Failed) kotlinx.coroutines.delay(10) }
        }
        val d = scene(s, motion = true)
        d.frames(30)
        assertNotNull(d.node("boom"))
        src.fail = null
        d.click("Try again")
        runBlocking { withTimeout(5_000) { while (s.layout.value !is LayoutRead.Ready) kotlinx.coroutines.delay(10) } }
        d.frames(2)
        assertNotNull(d.node("boom"), "still fading out")
        d.frames(60)
        assertNull(d.node("boom"), "gone once settled")
    }

    @Test
    fun aShortPanelScrollsToThePickedViewsDetails() {
        // The tab is taller than a short panel: it scrolls as a whole, so the details card's last row can be reached.
        val s = state()
        ready(s)
        s.picked.value = add
        val height = 400
        val d = helpScene(420, height) {
            Column(Modifier.fillMaxSize()) { InspectTab(s, 420.dp, motion = false, onTap = {}, onCopy = {}) }
        }.also { it.frames(5) }
        val row = { assertNotNull(d.node("Package"), "the details' last row") }
        assertTrue(row().positionInRoot.y > height, "starts below the fold: ${row().positionInRoot.y}")
        val scroller = assertNotNull(
            d.nodes().firstOrNull {
                it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) != null &&
                    it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)?.let { r -> r.maxValue() > 0f && r.maxValue() < 10_000f } == true &&
                    it.boundsInRoot.height >= height - 40
            },
            "a vertical scroll over the whole tab",
        )
        scroller.config[androidx.compose.ui.semantics.SemanticsActions.ScrollBy].action?.invoke(0f, 10_000f)
        d.frames(5)
        val r = row()
        assertTrue(r.positionInRoot.y + r.size.height <= height + 0.5f, "Package reachable: ends at ${r.positionInRoot.y + r.size.height}")
    }
}
