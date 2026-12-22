package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PerfHudTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private val inspect = InspectState("s", object : TreeSource {
        override suspend fun read(serial: String) = ScreenTree(emptyList())
    }, scope, shell = { kotlinx.coroutines.awaitCancellation() })
    private val perf = inspect.perf.also {
        it.setReadingForTest(PerfReading("com.android.settings", 58, 7.5, 18.4, 182, emptyList(), 16.67, noFrameData = false))
    }

    private fun scene(motion: Boolean, viewWidth: Int = 600): SceneDriver = helpScene(600, 400) {
        // The outer Box keeps Surface's min constraints off the view, so a narrow view stays narrow.
        Box(Modifier.fillMaxSize()) { Box(Modifier.size(viewWidth.dp, 400.dp)) { PerfHud(perf, motion) } }
    }.also { it.frames(2) }

    // Unmerged: a clickable merges its children into its own node.
    private fun SceneDriver.tagged(tag: String): SemanticsNode? {
        val all = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            all += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return all.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
    }

    private fun SceneDriver.hud() = tagged(PERF_HUD_TAG)

    private fun SceneDriver.width() = hud()!!.boundsInRoot.width

    /** Clicks the HUD's handle, the one part of it that takes clicks. */
    private fun SceneDriver.clickHud() {
        val c = tagged(PERF_HUD_TOGGLE_TAG)!!.boundsInRoot.center
        scene.sendPointerEvent(PointerEventType.Press, c)
        scene.sendPointerEvent(PointerEventType.Release, c)
    }

    @Test
    fun startsCompact() {
        assertEquals(112f, scene(motion = true).width(), 0.5f)
    }

    @Test
    fun clickSwitchesToGraphWithSpring() {
        val d = scene(motion = true)
        d.clickHud()
        val widths = (1..60).map { d.frames(1); d.width() }
        assertTrue(widths.any { it > 112.5f && it < 199.5f }, "strictly between: $widths")
        assertEquals(200f, widths.last(), 0.5f)
        assertEquals(HudMode.Graph, perf.hud.value)
    }

    @Test
    fun snapsWithoutMotion() {
        val d = scene(motion = false)
        d.clickHud()
        d.frames(2)
        assertEquals(200f, d.width(), 0.5f)
    }

    @Test
    fun cornerMovesLeft() {
        val d = scene(motion = true)
        assertEquals(600f - 8f - 112f, d.hud()!!.boundsInRoot.left, 0.5f)
        perf.corner.value = HudCorner.TopLeft
        val lefts = (1..60).map { d.frames(1); d.hud()!!.boundsInRoot.left }
        assertTrue(lefts.any { it > 8.5f && it < 479.5f }, "strictly between: $lefts")
        assertTrue(lefts.all { it in 7.5f..480.5f }, "the spring stays inside the view: $lefts")
        assertEquals(8f, lefts.last(), 0.5f)
    }

    @Test
    fun offDrawsNothing() {
        perf.hud.value = HudMode.Off
        assertNull(scene(motion = false).hud())
    }

    @Test
    fun hudFitsANarrowView() {
        perf.hud.value = HudMode.Graph
        assertEquals(164f, scene(motion = false, viewWidth = 180).width(), 0.5f)
    }

    // The HUD's top sits over the phone's status bar: a click or pull-down there must reach the phone.
    @Test
    fun clicksOutsideTheHandlePassThroughToThePhone() {
        var phoneClicks = 0
        val d = helpScene(600, 400) {
            Box(Modifier.fillMaxSize().clickable { phoneClicks++ }) { Box(Modifier.size(600.dp, 400.dp)) { PerfHud(perf, motion = false) } }
        }.also { it.frames(2) }
        val b = d.hud()!!.boundsInRoot
        val top = androidx.compose.ui.geometry.Offset(b.center.x, b.top + 4f)
        d.scene.sendPointerEvent(PointerEventType.Press, top)
        d.scene.sendPointerEvent(PointerEventType.Release, top)
        d.frames(1)
        assertEquals(1, phoneClicks, "the phone gets the click")
        assertEquals(HudMode.Compact, perf.hud.value, "the HUD didn't toggle")
        d.clickHud()
        d.frames(1)
        assertEquals(HudMode.Graph, perf.hud.value, "the handle toggles")
        assertEquals(1, phoneClicks, "and doesn't reach the phone")
    }
}
