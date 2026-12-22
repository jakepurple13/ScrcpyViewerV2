package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class A11yPinsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun n(id: String, b: Bounds, desc: String? = null) =
        ScreenNode("android.widget.ImageButton", "p:id/$id", null, desc, b, "p", true, false, false, false, false, true, false, emptyList())

    // At 160 dpi: "a" has no label (Error, 1); "b" is small (Warning, 2); "edge" is small at the right edge (Warning, 3).
    private val a = n("a", Bounds(0, 0, 100, 100))
    private val b = n("b", Bounds(200, 300, 230, 330), desc = "B")
    private val edge = n("edge", Bounds(570, 100, 600, 130), desc = "E")
    private val state = InspectState("s", object : TreeSource {
        override suspend fun read(serial: String) = ScreenTree(listOf(a, b, edge))
    }, scope, shell = { if (it == "wm density") "Physical density: 160" else "Physical size: 600x600" })

    private fun checked() = runBlocking {
        state.setOn(InspectTool.Accessibility, true)
        state.a11y.check()
        withTimeout(5_000) { while (state.a11y.run.value !is A11yRun.Done) delay(10) }
        assertEquals(3, (state.a11y.run.value as A11yRun.Done).issues.size)
    }

    private fun scene(motion: Boolean): SceneDriver = helpScene(600, 600) {
        Box(Modifier.fillMaxSize()) {
            A11yPins(state, rectOf = { Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }, motion = motion)
        }
    }

    // Unmerged: the pin's clickable merges its text into its own node.
    private fun SceneDriver.tagged(tag: String): SemanticsNode? {
        val all = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            all += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return all.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
    }

    private fun SceneDriver.scale(number: Int) = (tagged("$A11Y_PIN_TAG-$number")?.boundsInRoot?.width ?: 0f) / 22f

    @Test
    fun pinsPopInStaggered() {
        checked()
        val d = scene(motion = true)
        var sawStagger = false
        repeat(12) {
            d.frames(1)
            if (d.scale(1) > 0.05f && d.scale(1) < 0.95f && d.scale(3) == 0f) sawStagger = true
        }
        assertTrue(sawStagger, "pin 1 mid-pop while pin 3 waits")
        d.frames(90)
        for (k in 1..3) assertEquals(1f, d.scale(k), 0.02f)
    }

    @Test
    fun pinsSnapWithoutMotion() {
        checked()
        val d = scene(motion = false)
        d.frames(2)
        for (k in 1..3) assertEquals(1f, d.scale(k), 0.01f)
    }

    @Test
    fun pinSitsAtTheNodesTopRightClampedInside() {
        checked()
        val d = scene(motion = false)
        d.frames(2)
        val one = d.tagged("$A11Y_PIN_TAG-1")!!.boundsInRoot
        assertEquals(78f, one.left, 0.5f)
        assertEquals(0f, one.top, 0.5f)
        val three = d.tagged("$A11Y_PIN_TAG-3")!!.boundsInRoot
        assertEquals(578f, three.left, 0.5f)
        assertTrue(three.right <= 600f, "inside: $three")
    }

    @Test
    fun filterHidesPins() {
        checked()
        state.a11y.filter.value = IssueKind.Labels
        val d = scene(motion = false)
        d.frames(2)
        assertNotNull(d.tagged("$A11Y_PIN_TAG-1"))
        assertNull(d.tagged("$A11Y_PIN_TAG-2"))
        assertNull(d.tagged("$A11Y_PIN_TAG-3"))
    }

    @Test
    fun expandedIssueGetsTheBox() {
        checked()
        val d = scene(motion = false)
        d.frames(2)
        assertNull(d.tagged(INSPECT_PICKED_TAG))
        state.a11y.expanded.value = (state.a11y.run.value as A11yRun.Done).issues[1]
        d.frames(3)
        val box = d.tagged(INSPECT_PICKED_TAG)!!.boundsInRoot
        assertEquals(200f, box.left, 0.5f)
        assertEquals(300f, box.top, 0.5f)
    }

    @Test
    fun clickingAPinExpandsItsIssue() {
        checked()
        val d = scene(motion = false)
        d.frames(2)
        val pin = d.tagged("$A11Y_PIN_TAG-2")!!.boundsInRoot
        d.scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, pin.center)
        d.scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, pin.center)
        d.frames(2)
        assertEquals((state.a11y.run.value as A11yRun.Done).issues[1], state.a11y.expanded.value)
    }

    @Test
    fun staleResultHidesPins() {
        checked()
        state.onScreenChanged(sizeChanged = true)
        val d = scene(motion = false)
        d.frames(2)
        assertNull(d.tagged("$A11Y_PIN_TAG-1"))
    }

    // Review 1: pins stay up while checking again, and unchanged ones don't pop in again.
    @Test
    fun recheckKeepsPinsUp() {
        checked()
        val d = scene(motion = true)
        d.frames(90)
        state.a11y.check()
        repeat(30) {
            d.frames(1)
            assertEquals(1f, d.scale(1), 0.02f, "pin 1 stays up")
        }
        runBlocking { withTimeout(5_000) { while (state.a11y.run.value !is A11yRun.Done) delay(10) } }
        repeat(5) {
            d.frames(1)
            assertEquals(1f, d.scale(1), 0.02f, "pin 1 doesn't pop again")
        }
    }

    // Zoomed in, nodes off the view have no pin to show: it would stick to the edge and point at nothing.
    @Test
    fun pinsOfNodesOutsideTheViewAreHidden() {
        checked()
        val d = helpScene(600, 600) {
            Box(Modifier.fillMaxSize()) {
                A11yPins(
                    state,
                    rectOf = { Rect(it.left + 450f, it.top.toFloat(), it.right + 450f, it.bottom.toFloat()) },
                    motion = false,
                )
            }
        }
        d.frames(3)
        assertNotNull(d.tagged("$A11Y_PIN_TAG-1"), "node a is at 450..550")
        assertNull(d.tagged("$A11Y_PIN_TAG-2"), "node b is at 650..680, off the view")
        assertNull(d.tagged("$A11Y_PIN_TAG-3"))
    }

    @Test
    fun aPartlyVisibleNodeKeepsItsPinInsideTheView() {
        checked()
        val d = helpScene(600, 600) {
            Box(Modifier.fillMaxSize()) {
                A11yPins(
                    state,
                    rectOf = { Rect(it.left + 560f, it.top.toFloat(), it.right + 560f, it.bottom.toFloat()) },
                    motion = false,
                )
            }
        }
        d.frames(3)
        val one = d.tagged("$A11Y_PIN_TAG-1")!!.boundsInRoot
        assertTrue(one.right <= 600f, "clamped inside: $one")
    }
}
