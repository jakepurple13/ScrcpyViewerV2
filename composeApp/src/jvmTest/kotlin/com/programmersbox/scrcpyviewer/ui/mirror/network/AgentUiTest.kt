package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.Gate
import com.programmersbox.scrcpyviewer.agent.PermissionGate
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The mirror window's side of agent access (MCP agent access, task 8): the Ask me prompt, the agent banner with Take
 * back, the "<tool> is watching" chips and the Whole phone chip naming the tool. Motion is passed explicitly: CI
 * runners report reduce motion on. Agent time is the rig's virtual time.
 */
class AgentUiTest {
    private val windows = listOf(360, 520, 700, 1000)
    private val claude = "claude-code"

    /** A watching rig with a real [PermissionGate] whose Take back the controller calls. */
    private class Agents {
        var gate: PermissionGate? = null
        val rig = NetRig(agentTakeBack = { tool -> gate?.takeBack("serial", tool) })
        val controller get() = rig.controller

        init {
            gate = PermissionGate({ AgentSettings(enabled = true) }, rig.registry, clock = { rig.scheduler.currentTime })
        }

        /** Runs [block] on the controller's dispatcher, then lets it finish. */
        fun agent(block: suspend NetworkController.() -> Unit) {
            rig.scope.launch { controller.block() }
            rig.advance()
        }

        /** [tool] asks for control and the user allows it (in the controller, not through the UI). */
        fun grant(tool: String) {
            val call = rig.scope.async { gate!!.allowControl(tool, "serial", "start watching", null) }
            rig.advance()
            controller.allowAgentControl(controller.confirm!!)
            rig.advance()
            assertEquals(Gate.Allowed, call.getCompleted())
        }
    }

    private fun SceneDriver.settle(rig: NetRig) = repeat(4) {
        rig.advance()
        frames(40)
    }

    private fun SceneDriver.described(label: String): SemanticsNode? =
        nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun SemanticsNode.displayed(width: Int): Boolean {
        val laid = Rect(positionInRoot, size.toSize())
        return layoutInfo.isPlaced && laid.width > 0f && laid.height > 0f && boundsInRoot.width > 0f &&
            boundsInRoot.height > 0f && laid.left >= -0.5f && laid.right <= width + 0.5f
    }

    private fun SceneDriver.shownContaining(text: String, width: Int = Int.MAX_VALUE) =
        nodes().any { n -> n.texts().any { text in it } && n.displayed(width) }

    private fun SceneDriver.assertNoShortTexts(where: String) {
        val squeezed = nodes().filter { node ->
            if (!node.layoutInfo.isPlaced) return@filter false
            if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "$where: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
    }

    @Test
    fun `the prompt names the tool and the device and its answers reach the gate`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            val call = a.rig.scope.async { a.gate!!.allowControl(claude, "serial", "start watching", "com.example.shop") }
            a.rig.advance()
            // The mirror window shows it whatever tab is open; the tab's own dialog host leaves it alone.
            val d = netScene(a.rig, 1000) {
                NetworkSheetTab(a.controller, 1000.dp, motion = false)
                AgentPromptDialog(a.controller)
            }
            d.settle(a.rig)
            assertEquals(1, d.nodes().count { n -> n.texts().any { it == "Let Claude Code control capture?" } })
            assertNotNull(
                d.nodeContaining(
                    "Claude Code wants to start watching com.example.shop on serial. It can then start, stop and change " +
                        "apps in this window until you close it.",
                ),
            )
            assertNotNull(d.node("Don't allow"))
            d.click("Allow")
            d.settle(a.rig)
            assertEquals(Gate.Allowed, call.getCompleted())
            assertTrue(a.gate!!.granted("serial", claude))
            assertNull(d.node("Let Claude Code control capture?"))

            val codex = a.rig.scope.async { a.gate!!.allowControl("codex", "serial", "start watching", null) }
            d.settle(a.rig)
            d.click("Don't allow")
            d.settle(a.rig)
            assertTrue(codex.getCompleted() is Gate.Refused)
            assertFalse(a.gate!!.granted("serial", "codex"))
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `the user's own questions keep Cancel and stay in the tab`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            val d = netScene(a.rig, 1000) {
                NetworkSheetTab(a.controller, 1000.dp, motion = false)
                AgentPromptDialog(a.controller)
            }
            a.controller.requestUninstall()
            d.settle(a.rig)
            assertEquals(1, d.nodes().count { n -> n.texts().any { it == "Uninstall the companion app?" } })
            assertNotNull(d.node("Cancel"))
            assertNull(d.node("Don't allow"))
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `take back ends the grant and the tool's watch list`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            a.grant(claude)
            a.agent {
                setAgentApps(claude, setOf(CHROME.packageName))
                noteAgentCall(claude)
            }
            val d = netScene(a.rig, 1000)
            d.settle(a.rig)
            assertTrue(d.shownContaining("Claude Code started watching Chrome · 1 agent reading"), "banner")
            d.click("Take back")
            d.settle(a.rig)
            assertFalse(a.gate!!.granted("serial", claude))
            assertFalse(claude in a.controller.agentApps.value)
            assertFalse(d.shownContaining("started watching"), "banner gone")
            assertFalse(d.shownContaining("is watching:"), "chips gone")
            // The user's own app is still watched.
            assertEquals(setOf(NOTES.packageName), a.controller.watched())
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `the chip's x removes only that app`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            a.agent { setAgentApps(claude, linkedSetOf(MAPS.packageName, CHROME.packageName)) }
            val d = netScene(a.rig, 1000)
            d.settle(a.rig)
            assertTrue(d.shownContaining("Claude Code is watching:"), "chip row")
            d.click(assertNotNull(d.described("Stop Claude Code watching Chrome")).boundsInRoot.center)
            d.settle(a.rig)
            assertEquals(setOf(MAPS.packageName), a.controller.agentApps.value[claude])
            assertNull(d.described("Stop Claude Code watching Chrome"))
            assertNotNull(d.described("Stop Claude Code watching com.example.maps"))
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `removing an app with x never starts a stopped capture`() = onEdt {
        val a = Agents()
        try {
            a.agent { setAgentApps(claude, setOf(MAPS.packageName, CHROME.packageName), start = false) }
            assertFalse(a.controller.starting)
            a.agent { removeAgentApp(claude, CHROME.packageName) }
            assertFalse(a.controller.starting)
            assertEquals(setOf(MAPS.packageName), a.controller.agentApps.value[claude])
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `the banner goes 30 s after the last agent call`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            val d = netScene(a.rig, 1000)
            a.agent { noteAgentCall(claude) }
            d.frames(20)
            assertTrue(d.shownContaining("Claude Code is reading captures"), "banner for a reading tool")
            a.rig.advance(20_000)
            a.agent { noteAgentCall("codex") }
            d.frames(20)
            assertTrue(d.shownContaining("Codex is reading captures · 2 agents reading"), "two tools")
            a.rig.advance(10_100)
            d.frames(20)
            assertTrue(d.shownContaining("Codex is reading captures"), "Codex still recent")
            assertFalse(d.shownContaining("2 agents reading"), "Claude Code's 30 s are over")
            a.rig.advance(20_000)
            d.frames(20)
            assertEquals(listOf<String>(), a.controller.agentRecent)
            assertFalse(d.shownContaining("is reading captures"), "banner gone")
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `whole phone names the tool holding All apps`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            a.agent {
                setAgentMode(claude, CaptureMode.All)
                noteAgentCall(claude)
            }
            val d = netScene(a.rig, 1000)
            d.settle(a.rig)
            assertNotNull(d.node("Whole phone · Claude Code"))
            assertTrue(d.shownContaining("Claude Code started watching every app"), "banner")
            a.agent { setAgentMode(claude, CaptureMode.Picked) }
            d.settle(a.rig)
            assertNull(d.node("Whole phone · Claude Code"))
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `the banner and chips glide in, strictly between, then settle`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            val d = netScene(a.rig, 1000, motion = true)
            d.settle(a.rig)
            fun clearY() = assertNotNull(d.described("Clear list")).positionInRoot.y
            val before = clearY()
            a.agent {
                setAgentApps(claude, setOf(CHROME.packageName))
                noteAgentCall(claude)
            }
            d.frames(3)
            val mid = clearY()
            d.frames(90)
            val after = clearY()
            assertTrue(after > before, "the bar moved down: $before -> $after")
            assertTrue(mid > before && mid < after, "strictly between: $before < $mid < $after")
            d.frames(10)
            assertEquals(after, clearY(), "settled")
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `under reduce motion the banner fades in place`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            val d = netScene(a.rig, 1000, motion = false)
            d.settle(a.rig)
            fun clearY() = assertNotNull(d.described("Clear list")).positionInRoot.y
            val before = clearY()
            a.agent { noteAgentCall(claude) }
            d.frames(2)
            val first = clearY()
            d.frames(60)
            assertTrue(first > before, "the banner takes its room at once: $before -> $first")
            assertEquals(first, clearY(), "no glide")
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `banner, Take back and chips fit at every width`() {
        for (w in windows) onEdt {
            val a = Agents()
            a.rig.watching()
            try {
                a.agent {
                    setAgentApps(claude, linkedSetOf(MAPS.packageName, CHROME.packageName))
                    setAgentApps("codex", setOf(CHROME.packageName))
                    noteAgentCall("codex")
                    noteAgentCall(claude)
                }
                val d = netScene(a.rig, w)
                d.settle(a.rig)
                assertTrue(d.shownContaining("Claude Code started watching Chrome · 2 agents reading", w), "banner at $w")
                val takeBack = assertNotNull(d.node("Take back"), "Take back at $w")
                assertTrue(takeBack.displayed(w), "Take back inside $w")
                assertTrue(d.shownContaining("Claude Code is watching:", w), "chips at $w")
                assertTrue(d.shownContaining("Codex is watching:", w), "Codex's chips at $w")
                assertTrue(assertNotNull(d.described("Stop Codex watching Chrome")).displayed(w), "x inside $w")
                assertTrue(assertNotNull(d.described("Save all as HAR")).displayed(w), "toolbar inside $w")
                d.assertNoShortTexts("agent bars at $w")
                d.scene.close()
            } finally {
                a.rig.close()
            }
        }
    }
}
