package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.arrange.MirrorWindows
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** System notifications when an agent takes or loses control of a phone: the gate's events, rule B, and presence. */
class ControlNoticesTest {
    private class Window(override val serial: String) : DeviceWindow {
        var asks = 0

        /** When set, the next prompt waits for it. */
        var answer: CompletableDeferred<AgentAnswer>? = null
        override suspend fun askAgentChange(tool: String, action: String, app: String?, phrase: String, everyTime: Boolean): AgentAnswer {
            asks++
            return answer?.await() ?: AgentAnswer.Allowed
        }
        override suspend fun askAgentWholePhone(tool: String): AgentAnswer = AgentAnswer.Allowed
        override suspend fun noteAgentGranted(tool: String) = Unit
        override suspend fun noteAgentCall(tool: String, action: String) = Unit
    }

    private class Windows(vararg windows: DeviceWindow) : DeviceWindows {
        private val open = windows.associateBy { it.serial }.toMutableMap()
        private val listeners = mutableListOf<(String) -> Unit>()
        override fun window(serial: String): DeviceWindow? = open[serial]
        override fun onClosed(listener: (serial: String) -> Unit) {
            listeners += listener
        }
        fun close(serial: String) {
            open.remove(serial)
            listeners.forEach { it(serial) }
        }
    }

    private class Recorder : ControlEvents {
        val log = mutableListOf<String>()
        override fun started(serial: String, tool: String, askedUser: Boolean) {
            log += "start $serial $tool asked=$askedUser"
        }
        override fun ended(serial: String, tool: String, end: ControlEnd) {
            log += "end $serial $tool $end"
        }
    }

    private fun gate(mode: ChangeMode, events: ControlEvents, vararg serials: String): Triple<PermissionGate, Windows, List<Window>> =
        gate({ mode }, events, *serials)

    private fun gate(mode: () -> ChangeMode, events: ControlEvents, vararg serials: String): Triple<PermissionGate, Windows, List<Window>> {
        val ws = serials.map(::Window)
        val windows = Windows(*ws.toTypedArray())
        return Triple(PermissionGate({ AgentSettings(enabled = true, changeMode = mode()).normalized() }, windows, events = events), windows, ws)
    }

    @Test
    fun switchingAllowToAskMeEndsTheOldControlAndTheAllowStartsItAgain() = runTest {
        val r = Recorder()
        var mode = ChangeMode.Allow
        val (gate, _, ws) = gate({ mode }, r, "a")
        gate.allowChange("claude-code", "a", "tap", null)
        mode = ChangeMode.Ask
        gate.allowChange("claude-code", "a", "tap", null)
        assertEquals(
            listOf("start a claude-code asked=false", "end a claude-code ModeChanged", "start a claude-code asked=true"),
            r.log,
        )
        assertEquals(1, ws[0].asks)
    }

    @Test
    fun emulatorsAtAllowDoNotKeepControlOfAPhone() = runTest {
        val r = Recorder()
        val (_, windows, _) = gate(ChangeMode.Ask, r, "a")
        var settings = AgentSettings(enabled = true).allLevels(ChangeLevel.Allow)
        val gate = PermissionGate({ settings }, windows, events = r)
        gate.allowChange("claude-code", "a", "tap", null)
        settings = settings.allLevels(ChangeLevel.Ask).withLevel(AgentSwitch.EmulatorsRun, ChangeLevel.Allow)
        gate.allowChange("claude-code", "a", "tap", null)
        assertEquals("end a claude-code ModeChanged", r.log[1])
    }

    @Test
    fun anAllowAnsweredAfterAccessTurnedOffGrantsNothing() = runTest {
        val r = Recorder()
        val (gate, _, ws) = gate(ChangeMode.Ask, r, "a")
        val answer = CompletableDeferred<AgentAnswer>()
        ws[0].answer = answer
        val call = async { gate.allowChange("claude-code", "a", "tap", null) }
        runCurrent()
        gate.accessOff()
        answer.complete(AgentAnswer.Allowed)
        assertEquals(Gate.Refused(PermissionGate.RELEASED), call.await())
        assertTrue(!gate.granted("a", "claude-code"))
        assertTrue(r.log.isEmpty())
    }

    @Test
    fun askMeStartsOnAllowAndEndsOnTakeBack() = runTest {
        val r = Recorder()
        val (gate, _, ws) = gate(ChangeMode.Ask, r, "a")
        gate.allowChange("claude-code", "a", "tap", null)
        gate.allowChange("claude-code", "a", "type", null)
        assertEquals(listOf("start a claude-code asked=true"), r.log)
        gate.takeBack("a", "claude-code")
        gate.takeBack("a", "claude-code")
        assertEquals(listOf("start a claude-code asked=true", "end a claude-code TakenBack"), r.log)
        gate.allowChange("claude-code", "a", "tap", null)
        assertEquals(2, ws[0].asks)
        assertEquals("start a claude-code asked=true", r.log.last())
    }

    @Test
    fun allowModeStartsWithoutAskingAndEndsWhenTheWindowCloses() = runTest {
        val r = Recorder()
        val (gate, windows, ws) = gate(ChangeMode.Allow, r, "a", "b")
        gate.allowChange("claude-code", "a", "tap", null)
        gate.allowAllAppsControl("codex", "b")
        gate.allowChange("claude-code", "a", "tap", null)
        assertEquals(0, ws[0].asks)
        assertEquals(listOf("start a claude-code asked=false", "start b codex asked=false"), r.log)
        windows.close("a")
        assertEquals("end a claude-code WindowClosed", r.log.last())
        assertEquals(3, r.log.size)
    }

    @Test
    fun aConfirmEveryTimeChangeIsNotControl() = runTest {
        val r = Recorder()
        val (gate, _, _) = gate(ChangeMode.Ask, r, "a")
        gate.askEveryTime("claude-code", "a", "run action", "run an action on")
        assertTrue(r.log.isEmpty())
    }

    @Test
    fun anAgentLeavingEndsItsControlOnEveryPhoneAndItsGrants() = runTest {
        val r = Recorder()
        val (gate, _, ws) = gate(ChangeMode.Ask, r, "a", "b")
        gate.allowChange("claude-code", "a", "tap", null)
        gate.allowChange("claude-code", "b", "tap", null)
        gate.allowChange("codex", "a", "tap", null)
        r.log.clear()
        gate.toolLeft("claude-code")
        assertEquals(setOf("end a claude-code AgentLeft", "end b claude-code AgentLeft"), r.log.toSet())
        assertTrue(gate.granted("a", "codex"))
        gate.allowChange("claude-code", "a", "tap", null)
        assertEquals(3, ws[0].asks, "a new session asks again")
    }

    @Test
    fun accessOffEndsEveryAgent() = runTest {
        val r = Recorder()
        val (gate, _, _) = gate(ChangeMode.Ask, r, "a")
        gate.allowChange("claude-code", "a", "tap", null)
        gate.allowChange("codex", "a", "tap", null)
        r.log.clear()
        gate.accessOff()
        assertEquals(setOf("end a claude-code AccessOff", "end a codex AccessOff"), r.log.toSet())
        assertTrue(!gate.granted("a", "codex"))
    }

    private class Rig(var enabled: Boolean = true, var front: Boolean = false, var background: Boolean = false) {
        val agentsShown = mutableListOf<String>()
        val shown = mutableListOf<Notice>()
        val dismissed = mutableListOf<String>()
        var prepares = 0
        val focused = mutableListOf<String>()
        val takenBack = mutableListOf<Pair<String, String>>()
        val notices = ControlNotices(
            enabled = { enabled },
            notifier = object : Notifier {
                override fun prepare() {
                    prepares++
                }

                override fun show(notice: Notice): (() -> Unit) {
                    shown += notice
                    return { dismissed += notice.title }
                }
            },
            deviceName = { if (it == "a") "Galaxy A15" else it },
            windowInFront = { front },
            showWindow = { focused += it },
            takeBack = { s, t -> takenBack += s to t },
            inBackground = { background },
            showAgents = { agentsShown += it },
        )
    }

    @Test
    fun aBackgroundSessionsControllingNoticeOpensAgents() {
        val rig = Rig(background = true)
        rig.notices.started("a", "claude-code", askedUser = false)
        val n = rig.shown.single()
        assertEquals("Claude Code is controlling Galaxy A15", n.title)
        assertEquals("It can act on this phone until you take it back in Agents.", n.message)
        assertEquals(ControlNotices.BACKGROUND_CONTROLLING_MESSAGE, n.message)
        n.onClick()
        assertEquals(listOf("a"), rig.agentsShown, "the body opens Agents on that phone")
        assertTrue(rig.focused.isEmpty(), "clicking the body makes no window")
        n.buttons.single { it.label == "Show window" }.onClick()
        assertEquals(listOf("a"), rig.focused, "Show window still gives it a window")
    }

    @Test
    fun aBackgroundSessionsStoppedNoticeOpensAgents() {
        val rig = Rig(background = true)
        rig.notices.ended("a", "claude-code", ControlEnd.AgentLeft)
        val n = rig.shown.single()
        assertEquals("Claude Code stopped controlling Galaxy A15", n.title)
        n.onClick()
        assertEquals(listOf("a"), rig.agentsShown, "the body opens Agents on that phone")
        assertTrue(rig.focused.isEmpty(), "clicking the body makes no window of the background session")
    }

    @Test
    fun aStoppedNoticeForAPhoneThatWasInTheBackgroundOpensAgentsEvenOnceItsSessionEnded() {
        // Take back ends a background session with its last agent, before the notice shows and is clicked.
        val rig = Rig(background = true)
        val notices = ControlNotices(
            enabled = { true },
            notifier = object : Notifier {
                override fun show(notice: Notice): (() -> Unit) {
                    rig.shown += notice
                    return {}
                }
            },
            deviceName = { "Galaxy A15" },
            windowInFront = { false },
            showWindow = { rig.focused += it },
            takeBack = { _, _ -> rig.background = false },
            inBackground = { rig.background },
            showAgents = { rig.agentsShown += it },
        )
        notices.ended("a", "claude-code", ControlEnd.AccessOff)
        rig.shown.single().onClick()
        assertEquals(listOf("a"), rig.agentsShown)
        assertTrue(rig.focused.isEmpty(), "no new mirror window for a phone the user had in the background")
    }

    @Test
    fun aStoppedNoticeForAWindowStillShowsTheWindow() {
        val rig = Rig()
        rig.notices.ended("a", "claude-code", ControlEnd.AgentLeft)
        rig.shown.single().onClick()
        assertEquals(listOf("a"), rig.focused)
        assertTrue(rig.agentsShown.isEmpty())
    }

    @Test
    fun theControllingNoticeNamesTheAgentAndPhoneAndItsButtonsAct() {
        val rig = Rig()
        rig.notices.started("a", "claude-code", askedUser = true)
        val n = rig.shown.single()
        assertEquals("Claude Code is controlling Galaxy A15", n.title)
        assertEquals(ControlNotices.CONTROLLING_MESSAGE, n.message)
        assertEquals(listOf("Show window", "Take back"), n.buttons.map { it.label })
        n.buttons[0].onClick()
        n.buttons[1].onClick()
        n.onClick()
        assertEquals(listOf("a", "a"), rig.focused)
        assertEquals(listOf("a" to "claude-code"), rig.takenBack)
    }

    @Test
    fun ruleBSkipsWhatTheUserJustDid() {
        val rig = Rig(front = true)
        rig.notices.started("a", "claude-code", askedUser = true)
        assertTrue(rig.shown.isEmpty(), "pressed Allow in the window that is still in front")
        rig.notices.started("a", "claude-code", askedUser = false)
        assertEquals(1, rig.shown.size, "Allow mode showed no prompt, so the notice always shows")
        rig.notices.ended("a", "claude-code", ControlEnd.TakenBack)
        rig.notices.ended("a", "claude-code", ControlEnd.WindowClosed)
        assertEquals(1, rig.shown.size)
        rig.notices.ended("a", "claude-code", ControlEnd.AgentLeft)
        rig.notices.ended("a", "codex", ControlEnd.AccessOff)
        assertEquals(
            listOf("Claude Code stopped controlling Galaxy A15", "Codex stopped controlling Galaxy A15"),
            rig.shown.drop(1).map { it.title },
        )
        assertEquals(listOf("Claude Code disconnected from Scrcpy Vwr.", ControlNotices.ACCESS_OFF_MESSAGE), rig.shown.drop(1).map { it.message })
    }

    @Test
    fun endingControlTakesItsNoticeAwayAndALeavingAgentLeavesTheWindow() {
        val rig = Rig()
        rig.notices.started("a", "claude-code", askedUser = false)
        assertEquals(1, rig.prepares, "asks to notify before the first notice")
        rig.notices.ended("a", "claude-code", ControlEnd.TakenBack)
        assertEquals(listOf("Claude Code is controlling Galaxy A15"), rig.dismissed)
        assertTrue(rig.takenBack.isEmpty(), "the user's own Take back already ran")
        rig.notices.started("a", "claude-code", askedUser = false)
        rig.notices.ended("a", "claude-code", ControlEnd.AgentLeft)
        assertEquals(2, rig.dismissed.size)
        assertEquals(listOf("a" to "claude-code"), rig.takenBack, "the window drops the agent too")
        rig.enabled = false
        rig.notices.ended("b", "codex", ControlEnd.AccessOff)
        assertEquals(listOf("a" to "claude-code", "b" to "codex"), rig.takenBack, "even with notices off")
    }

    @Test
    fun mirrorWindowsKnowWhichWindowHasFocusNow() {
        val windows = MirrorWindows()
        windows.focusChanged("a", true)
        assertTrue(windows.isFocused("a"))
        assertTrue(!windows.isFocused("b"))
        windows.focusChanged("a", false)
        assertTrue(!windows.isFocused("a"))
    }

    @Test
    fun theSwitchOffShowsNothing() {
        val rig = Rig(enabled = false)
        rig.notices.started("a", "claude-code", askedUser = false)
        rig.notices.ended("a", "claude-code", ControlEnd.AgentLeft)
        assertTrue(rig.shown.isEmpty())
    }

    private fun session(tool: String, id: String = tool) = AgentSession(id, tool, Instant.EPOCH, null)

    @Test
    fun controlEndsAfterTheAgentStaysGoneAndAReconnectKeepsIt() = runTest {
        val r = Recorder()
        val (gate, _, _) = gate(ChangeMode.Ask, r, "a")
        val sessions = MutableStateFlow(listOf(session("claude-code")))
        val enabled = MutableStateFlow(true)
        var agentsSeen = 0
        val job = backgroundScope.followAgentPresence(sessions, enabled, gate, onAgents = { agentsSeen++ }, graceMs = 1_000)
        runCurrent()
        assertEquals(1, agentsSeen)
        gate.allowChange("claude-code", "a", "tap", null)
        r.log.clear()

        sessions.value = emptyList()
        runCurrent()
        advanceTimeBy(900)
        sessions.value = listOf(session("claude-code", "s2"))
        runCurrent()
        advanceTimeBy(2_000)
        assertTrue(r.log.isEmpty(), "back within the grace: still in control")

        sessions.value = emptyList()
        runCurrent()
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(listOf("end a claude-code AgentLeft"), r.log)

        gate.allowChange("claude-code", "a", "tap", null)
        r.log.clear()
        enabled.value = false
        runCurrent()
        assertEquals(listOf("end a claude-code AccessOff"), r.log)
        job.cancel()
    }
}
