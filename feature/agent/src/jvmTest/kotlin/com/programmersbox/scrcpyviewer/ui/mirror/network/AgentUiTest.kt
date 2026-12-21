package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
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
import com.programmersbox.scrcpyviewer.media.VideoFrame
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorContent
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorUiState
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionsUiState
import com.programmersbox.scrcpyviewer.ui.mirror.SheetTab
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
 * The mirror window's side of agent access (MCP agent access, task 8): the Ask me prompt, the mirror window's agent
 * banner with Take back, the "<tool> is watching" chips and the Whole phone chip naming the tool. Motion is passed
 * explicitly: CI runners report reduce motion on. Agent time is the rig's virtual time.
 */
class AgentUiTest {
    private val windows = listOf(360, 520, 700, 1000)
    private val claude = "claude-code"

    /** A watching rig with a real [PermissionGate] whose Take back the controller calls. */
    private class Agents(settings: AgentSettings = AgentSettings(enabled = true).mode(ChangeMode.Ask)) {
        var gate: PermissionGate? = null
        val rig = NetRig(agentTakeBack = { tool -> gate?.takeBack("serial", tool) })
        val controller get() = rig.controller

        init {
            gate = PermissionGate({ settings }, rig.registry, clock = { rig.scheduler.currentTime })
        }

        /** Runs [block] on the controller's dispatcher, then lets it finish. */
        fun agent(block: suspend NetworkController.() -> Unit) {
            rig.scope.launch { controller.block() }
            rig.advance()
        }

        /** [tool] asks for control and the user allows it (in the controller, not through the UI). */
        fun grant(tool: String) {
            val call = rig.scope.async { gate!!.allowChange(tool, "serial", "start watching", null) }
            rig.advance()
            controller.allowAgentControl(controller.confirm!!)
            rig.advance()
            assertEquals(Gate.Allowed, call.getCompleted())
        }
    }

    /** The Network tab over the mirror window's agent banner, as the window stacks them. */
    private fun window(a: Agents, width: Int, motion: Boolean = false) = netScene(a.rig, width, motion = motion) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { NetworkSheetTab(a.controller, width.dp, motion) }
            AgentWindowBanner(a.controller)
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
            val call = a.rig.scope.async { a.gate!!.allowChange(claude, "serial", "start watching", "com.example.shop") }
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
                    "Claude Code wants to start watching com.example.shop on serial. Allow lets it make any change you've " +
                        "switched on in Settings › AI until this window closes.",
                ),
            )
            assertNotNull(d.node("Don't allow"))
            d.click("Allow")
            d.settle(a.rig)
            assertEquals(Gate.Allowed, call.getCompleted())
            assertTrue(a.gate!!.granted("serial", claude))
            assertNull(d.node("Let Claude Code control capture?"))

            val codex = a.rig.scope.async { a.gate!!.allowChange("codex", "serial", "start watching", null) }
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
    fun `asking for All apps names the whole phone and carries its warnings`() = onEdt {
        val a = Agents(AgentSettings(enabled = true).mode(ChangeMode.Ask).withSwitch(AgentSwitch.AllApps, true))
        a.rig.watching()
        try {
            val call = a.rig.scope.async { a.gate!!.allowAllAppsControl(claude, "serial") }
            a.rig.advance()
            val d = netScene(a.rig, 360) {
                NetworkSheetTab(a.controller, 360.dp, motion = false)
                AgentPromptDialog(a.controller)
            }
            d.settle(a.rig)
            assertNotNull(d.node("Let Claude Code watch the whole phone?"))
            assertNotNull(d.nodeContaining("Claude Code wants to watch every app on serial."))
            assertNotNull(d.nodeContaining("Every app on serial sends its traffic through this computer while watching."))
            for (b in NetConfirm.WholePhone("serial").bullets) assertNotNull(d.node(b), "bullet: $b")
            assertNotNull(d.node("Don't allow"))
            d.click("Allow")
            d.settle(a.rig)
            assertEquals(Gate.Allowed, call.getCompleted())
            assertNull(a.controller.confirm)
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `Esc refuses only this call`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            val call = a.rig.scope.async { a.gate!!.allowChange(claude, "serial", "start watching", null) }
            a.rig.advance()
            a.controller.escapeConfirm(a.controller.confirm)
            a.rig.advance()
            assertEquals(Gate.Refused(PermissionGate.DISMISSED), call.getCompleted())
            // No minute's lock: the next call asks again.
            a.rig.scope.async { a.gate!!.allowChange(claude, "serial", "start watching", null) }
            a.rig.advance()
            assertTrue(a.controller.confirm is NetConfirm.AgentControl)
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
    fun `the banner shows in the mirror window with the sheet closed and on another tab`() {
        val base = MirrorUiState(model = "Galaxy A15", details = "Android 14 · USB", status = SessionStatus.Running)
        val states = listOf(
            "sheet closed" to base,
            "Actions tab" to base.copy(quickActions = QuickActionsUiState(open = true, enabled = true, tab = SheetTab.Actions)),
        )
        for ((where, state) in states) for (w in listOf(344, 1000)) onEdt {
            val a = Agents()
            a.rig.watching()
            try {
                a.agent {
                    setAgentApps(claude, setOf(CHROME.packageName))
                    noteAgentCall(claude, "read requests")
                }
                val frame = mutableStateOf<VideoFrame?>(null)
                val d = netScene(a.rig, w, height = 760) {
                    MirrorContent(state, frame, {}, {}, {}, {}, {}, {}, showTopStrip = false, network = a.controller)
                }
                d.settle(a.rig)
                assertTrue(d.shownContaining("Claude Code started watching Chrome", w), "$where at $w")
                val takeBack = assertNotNull(d.node("Take back"), "$where at $w")
                assertTrue(takeBack.displayed(w), "Take back inside $w ($where)")
                d.click("Take back")
                d.settle(a.rig)
                assertFalse(claude in a.controller.agentApps.value, "$where at $w")
                assertFalse(d.shownContaining("started watching"), "banner gone, $where at $w")
                d.scene.close()
            } finally {
                a.rig.close()
            }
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
                noteAgentCall(claude, "read requests")
            }
            val d = window(a, 1000)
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
    fun `a call in flight never undoes a take back`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            a.grant(claude)
            var epoch = 0L
            a.agent { epoch = agentEpoch(claude) }
            a.agent { takeBackAgent(claude) }
            var applied = true
            a.agent {
                applied = setAgentApps(claude, setOf(CHROME.packageName), epoch = epoch) &&
                    setAgentMode(claude, CaptureMode.All, epoch = epoch)
            }
            assertFalse(applied)
            assertFalse(claude in a.controller.agentApps.value)
            assertEquals(CaptureMode.Picked, a.controller.mode)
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
    fun `an Allow mode agent that watches apps keeps the chip with no recent call`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            // Allow mode records no grant: only the watch list shows the agent can change the phone.
            a.agent { setAgentApps(claude, setOf(CHROME.packageName)) }
            a.rig.advance(61_000)
            var seen: List<com.programmersbox.scrcpyviewer.ui.mirror.agent.AgentPresence>? = null
            val d = netScene(a.rig, 700) {
                seen = com.programmersbox.scrcpyviewer.ui.mirror.agent.rememberAgentStrip(a.controller, true)?.agents
            }
            d.settle(a.rig)
            assertEquals(listOf<String>(), a.controller.agentRecent, "no recent call")
            assertEquals(listOf<String>(), a.controller.agentsGranted, "no grant")
            val agent = assertNotNull(seen?.singleOrNull(), "chip still lists the watching agent")
            assertEquals(claude, agent.tool)
            assertTrue(agent.granted, "listed as able to change the phone")
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `take back on the recording agent also stops its recording`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            a.agent { noteAgentCall(claude, "recording_start") }
            a.agent { noteAgentCall("codex", "list_dir") }
            a.agent { noteAgentRecording(claude, 0L) }
            var stops = 0
            var strip: com.programmersbox.scrcpyviewer.ui.mirror.agent.AgentStrip? = null
            val d = netScene(a.rig, 700) {
                strip = com.programmersbox.scrcpyviewer.ui.mirror.agent.rememberAgentStrip(a.controller, true) { stops++ }
            }
            d.settle(a.rig)
            assertNotNull(strip).onTakeBack("codex")
            d.settle(a.rig)
            assertEquals(0, stops, "an agent that isn't recording leaves the recording alone")
            assertNotNull(strip).onTakeBack(claude)
            d.settle(a.rig)
            assertEquals(1, stops, "taking back the recording agent stops its recording")
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `a reading-only banner goes a minute after the last call`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            val d = window(a, 1000)
            a.agent { noteAgentCall(claude, "read requests") }
            d.frames(20)
            assertTrue(d.shownContaining("Claude Code is reading captures"), "banner for a reading tool")
            a.rig.advance(50_000)
            a.agent { noteAgentCall("codex", "read requests") }
            d.frames(20)
            assertTrue(d.shownContaining("Codex is reading captures · 2 agents reading"), "two tools")
            a.rig.advance(10_100)
            d.frames(20)
            assertTrue(d.shownContaining("Codex is reading captures"), "Codex still recent")
            assertFalse(d.shownContaining("2 agents reading"), "Claude Code's minute is over")
            a.rig.advance(50_000)
            d.frames(20)
            assertEquals(listOf<String>(), a.controller.agentRecent)
            assertFalse(d.shownContaining("is reading captures"), "banner gone")
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `a tool's last action goes with its recent timer unless it holds a grant, and on close`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            a.agent { noteAgentCall("codex", "read requests") }
            a.grant(claude)
            a.agent { noteAgentCall(claude, "set_apps Chrome") }
            assertEquals(mapOf("codex" to "read requests", claude to "set_apps Chrome"), a.controller.agentLast)
            a.rig.advance(61_000)
            assertEquals(mapOf(claude to "set_apps Chrome"), a.controller.agentLast, "no grant: pruned; grant: kept")
            a.controller.close()
            assertEquals(emptyMap(), a.controller.agentLast)
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `the banner stays while an agent controls, past its minute`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            a.grant(claude)
            a.agent {
                setAgentApps(claude, setOf(CHROME.packageName))
                noteAgentCall(claude, "read requests")
            }
            val d = window(a, 1000)
            d.settle(a.rig)
            a.rig.advance(61_000)
            d.frames(20)
            assertTrue(d.shownContaining("Claude Code started watching Chrome"), "watching, no recent call")
            assertFalse(d.shownContaining("agents reading") || d.shownContaining("agent reading"), "nobody read lately")

            // × on its last app leaves the grant: the banner stays with Take back, the only way to end it.
            d.click(assertNotNull(d.described("Stop Claude Code watching Chrome")).boundsInRoot.center)
            d.settle(a.rig)
            assertTrue(d.shownContaining("Claude Code can control capture"), "granted, watching nothing")
            assertTrue(a.gate!!.granted("serial", claude))
            d.click("Take back")
            d.settle(a.rig)
            assertFalse(a.gate!!.granted("serial", claude))
            assertFalse(d.shownContaining("Claude Code"), "banner gone")

            // All apps held by a tool with no grant (Allow) keeps it too.
            a.agent { setAgentMode("codex", CaptureMode.All) }
            a.rig.advance(61_000)
            d.frames(20)
            assertTrue(d.shownContaining("Codex started watching every app"), "holding All apps")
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
                noteAgentCall(claude, "read requests")
            }
            val d = window(a, 1000)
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
    fun `two holders' whole phone chip ends in an ellipsis inside 360`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            a.agent {
                setAgentMode(claude, CaptureMode.All)
                setAgentMode("gemini-cli", CaptureMode.All)
            }
            val d = window(a, 360)
            d.settle(a.rig)
            val chip = assertNotNull(d.node("Whole phone · Claude Code, Gemini CLI"))
            assertTrue(chip.displayed(360), "inside 360: ${chip.boundsInRoot}")
            assertTrue(chip.size.width <= 220, "capped: ${chip.size.width}")
            d.scene.close()
        } finally {
            a.rig.close()
        }
    }

    @Test
    fun `the banner glides in, strictly between, then settles`() = onEdt {
        val a = Agents()
        a.rig.watching()
        try {
            val d = window(a, 1000, motion = true)
            d.settle(a.rig)
            fun height() = d.node("Take back")?.boundsInRoot?.height ?: 0f
            a.agent {
                setAgentApps(claude, setOf(CHROME.packageName))
                noteAgentCall(claude, "read requests")
            }
            val seen = List(90) {
                d.frame()
                height()
            }
            val full = height()
            assertTrue(full > 0f, "shown")
            assertTrue(seen.any { it > 0f && it < full }, "strictly between 0 and $full on the way: $seen")
            d.frames(10)
            assertEquals(full, height(), "settled")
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
            val d = window(a, 1000, motion = false)
            d.settle(a.rig)
            fun height() = d.nodes().firstOrNull { n -> n.texts().any { "is reading" in it } }?.boundsInRoot?.height ?: 0f
            a.agent { noteAgentCall(claude, "read requests") }
            d.frames(2)
            val first = height()
            d.frames(60)
            assertTrue(first > 0f, "the banner takes its room at once")
            assertEquals(first, height(), "no glide")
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
                    noteAgentCall("codex", "read requests")
                    noteAgentCall(claude, "read requests")
                }
                val d = window(a, w)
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
