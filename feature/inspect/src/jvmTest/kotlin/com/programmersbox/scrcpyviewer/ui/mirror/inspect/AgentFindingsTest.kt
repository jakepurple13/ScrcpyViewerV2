package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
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
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AgentFindingsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun n(cls: String, id: String? = null, text: String? = null, b: Bounds, clickable: Boolean = false, kids: List<ScreenNode> = emptyList()) =
        ScreenNode(cls, id, text, null, b, "com.trailhead", clickable, false, false, false, false, true, false, kids)

    private val heart = n("android.widget.ImageButton", "com.trailhead:id/fav_0", b = Bounds(900, 300, 1000, 400), clickable = true)
    private val bell = n("android.widget.ImageButton", "com.trailhead:id/bell", b = Bounds(700, 300, 800, 400), clickable = true)
    private val tree = ScreenTree(listOf(n("android.widget.FrameLayout", b = Bounds(0, 0, 1080, 2340), kids = listOf(heart))))

    private val findings = InspectFindings()

    private fun state(serial: String = "s") = InspectState(serial, object : TreeSource {
        override suspend fun read(serial: String) = tree
    }, scope, shell = { cmd -> if (cmd == "wm density") "Physical density: 480" else "Physical size: 1080x2340" }, findings = findings)

    private fun agentDone(vararg nodes: ScreenNode) =
        checkScreen(ScreenTree(listOf(n("android.widget.FrameLayout", b = Bounds(0, 0, 1080, 2340), kids = nodes.toList()))), 480, 1080 to 2340, null, 0)

    @Test
    fun agentCheckReplacesLastAndLeavesUsersOwn() = runBlocking {
        val s = state()
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        withTimeout(5_000) { while (s.a11y.run.value !is A11yRun.Done) delay(10) }
        val users = s.a11y.run.value
        val a = agentDone(heart)
        val b = agentDone(bell)
        findings.put("s", "Claude Code", a)
        findings.put("s", "Cursor", b)
        val seen = assertNotNull(s.a11y.agentCheck.value)
        assertEquals("Cursor", seen.agent)
        assertSame(b, seen.run)
        assertSame(users, s.a11y.run.value)
    }

    @Test
    fun otherPhonesUnaffected() {
        val s = state("a")
        findings.put("b", "Claude Code", agentDone(heart))
        assertNull(s.a11y.agentCheck.value)
    }

    @Test
    fun clearRemovesIt() {
        val s = state()
        findings.put("s", "Claude Code", agentDone(heart))
        findings.clear("s")
        assertNull(s.a11y.agentCheck.value)
    }

    private fun scene(s: InspectState, motion: Boolean) =
        helpScene(420, 1200) { Column { InspectTab(s, 420.dp, motion = motion, onTap = {}) } }.also { it.frames(3) }

    private fun onTab(s: InspectState) {
        s.segment.value = InspectTool.Accessibility
        s.setOn(InspectTool.Accessibility, true)
    }

    @Test
    fun checkedByCardShows() {
        val s = state()
        onTab(s)
        val done = agentDone(heart)
        findings.put("s", "Claude Code", done)
        val d = scene(s, motion = false)
        assertNotNull(d.node("Checked by Claude Code"))
        assertEquals(2, done.issues.size) // no label, and 33 dp at 480 dpi
        assertNotNull(d.node("2 issues"))
        d.click("Dismiss")
        d.frames(3)
        assertNull(findings.of("s").value)
        assertNull(d.node("Checked by Claude Code"))
    }

    @Test
    fun checkedByCardAnimates() {
        val s = state()
        onTab(s)
        val d = scene(s, motion = true)
        findings.put("s", "Claude Code", agentDone(heart, bell))
        val heights = (1..60).map {
            d.frames(1)
            d.card()?.boundsInRoot?.height ?: 0f
        }
        val full = heights.last()
        assertTrue(full > 0f)
        assertTrue(heights.any { it > 0.5f && it < full - 0.5f }, "strictly between 0 and $full: $heights")
    }

    private fun SceneDriver.card(): SemanticsNode? {
        val all = mutableListOf<SemanticsNode>()
        fun walk(x: SemanticsNode) {
            all += x
            x.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return all.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == A11Y_AGENT_TAG }
    }
}
