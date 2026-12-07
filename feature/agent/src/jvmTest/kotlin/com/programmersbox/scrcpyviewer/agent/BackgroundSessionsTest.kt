package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.scrcpy.LocalPairLauncher
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeCapture
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeInstaller
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeProbe
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeSetup
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.ui.mirror.network.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Background sessions (a scrcpy session with no mirror window) as the gate's [DeviceWindow]: a notification asks. */
class BackgroundSessionsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val devices = MutableStateFlow(listOf(device("s")))

    private fun device(serial: String) = Device(serial, DeviceState.Device, "device", null, null, 1, false)

    private val mirrors = MirrorController(
        scope, devices,
        optionsFor = { OptionValues(emptyMap()) },
        newSession = { serial, values -> ScrcpySession(serial, values, LocalPairLauncher(), { _, _ -> null }, { _, _ -> null }, scope) },
    )

    /** Records every notice; [press] runs a button of the last one. */
    private class FakeNotifier : Notifier {
        val notices = CopyOnWriteArrayList<Notice>()
        val dismissed = CopyOnWriteArrayList<Notice>()

        override fun show(notice: Notice): (() -> Unit) {
            notices += notice
            return { dismissed += notice }
        }

        fun press(label: String) = notices.last().buttons.single { it.label == label }.onClick()
    }

    private class Recorder : ControlEvents {
        val log = CopyOnWriteArrayList<String>()
        override fun started(serial: String, tool: String, askedUser: Boolean) {
            log += "start $serial $tool"
        }
        override fun ended(serial: String, tool: String, end: ControlEnd) {
            log += "end $serial $tool $end"
        }
    }

    private val notifier = FakeNotifier()
    private val agentsShown = CopyOnWriteArrayList<String>()
    private var now = 1_000L
    /** The serials whose recording [BackgroundSessions] stopped (an agent taken back while others stay). */
    private val recordingStops = CopyOnWriteArrayList<String>()
    private val sessions = BackgroundSessions(
        mirrors, { "Galaxy A15" }, notifier, { agentsShown += it }, scope, clock = { now }, stopRecording = { recordingStops += it },
    )
    private val events = Recorder()
    private val registry = CaptureRegistry(scope)
    private val board = AgentBoard(
        kotlinx.coroutines.flow.flowOf(emptyList()), sessions.sessions,
        windowActivityFrom(registry.controllers) { it.agentActivity }, { "Galaxy A15" }, scope,
    )
    private val gate = PermissionGate({ AgentSettings(enabled = true) }, registry + sessions, events = events + board)

    /** The user closes "s"'s mirror window: the controller's close path, then the window's network controller goes. */
    private fun closeWindow(window: NetworkController) {
        mirrors.closeWindow("s")
        window.close()
    }

    /** The mirror window composing for "s" after Show window: its controller registers. */
    private fun openWindow(): NetworkController = NetworkController(
        serial = "s", installer = FakeInstaller(), setup = FakeSetup(),
        sessionFactory = { sink -> FakeCapture(sink) }, probe = FakeProbe(),
        apps = { listOf(app("com.a")) }, parentScope = scope, registry = registry, notify = {},
        telemetry = FakeTelemetry(), autoStart = false, saveAutoStart = {}, io = EmptyCoroutineContext,
        computerName = { "Studio" }, deviceName = { "Galaxy A15" },
    )

    @AfterTest
    fun tearDown() {
        runBlocking { mirrors.closeAll() }
        scope.cancel()
    }

    private suspend fun eventually(check: () -> Boolean) = withTimeout(5_000) { while (!check()) delay(10) }

    private suspend fun openInBackground(serial: String = "s"): BackgroundSession {
        mirrors.open(serial, window = false)
        eventually { serial in sessions.sessions.value }
        return sessions.sessions.value.getValue(serial)
    }

    /** [tool] asks to tap on "s" through the gate and the user presses Allow on the notice. */
    private suspend fun grant(tool: String) {
        val asked = notifier.notices.size
        val gated = scope.async { gate.allowChange(tool, "s", "tap", null, phrase = "tap and type") }
        eventually { notifier.notices.size > asked }
        notifier.press("Allow")
        assertEquals(Gate.Allowed, gated.await())
    }

    @Test
    fun askShowsTheBackgroundNotice() = runBlocking<Unit> {
        val session = openInBackground()
        val allowed = scope.async { session.askAgentChange("Claude Code", "tap", null) }
        eventually { notifier.notices.size == 1 }
        val notice = notifier.notices.single()
        assertEquals("Let Claude Code control Galaxy A15 in the background?", notice.title)
        assertEquals("No window opens. You can watch it and take it back in Agents.", notice.message)
        assertEquals(listOf("Don't allow", "Allow"), notice.buttons.map { it.label })
        eventually { session.activity.value.asking }
        notifier.press("Allow")
        assertEquals(AgentAnswer.Allowed, allowed.await())
        assertFalse(session.activity.value.asking)
        assertEquals(listOf(notice), notifier.dismissed)

        val denied = scope.async { session.askAgentChange("Claude Code", "tap", null) }
        eventually { notifier.notices.size == 2 }
        notifier.press("Don't allow")
        assertEquals(AgentAnswer.Denied, denied.await())
    }

    @Test
    fun anAllowOnTheNoticeCountsAsTheUsersOwnActionForFiveSeconds() = runBlocking<Unit> {
        openInBackground()
        assertFalse(sessions.allowedRecently("s"))
        grant("claude-code")
        assertTrue(sessions.allowedRecently("s"))
        now += 5_001
        assertFalse(sessions.allowedRecently("s"))
    }

    @Test
    fun clickingTheNoticeOpensAgents() = runBlocking<Unit> {
        val session = openInBackground()
        val answer = scope.async { session.askAgentChange("Claude Code", "tap", null) }
        eventually { notifier.notices.size == 1 }
        notifier.notices.single().onClick()
        assertEquals(listOf("s"), agentsShown)
        delay(50)
        assertFalse(answer.isCompleted)
        assertTrue(session.activity.value.asking)
        notifier.press("Allow")
        assertEquals(AgentAnswer.Allowed, answer.await())
    }

    @Test
    fun gateSeesBackgroundSessions() = runBlocking<Unit> {
        openInBackground()
        grant("claude-code")
        assertTrue(gate.granted("s", "claude-code"))
        assertEquals(listOf("start s claude-code"), events.log)
        assertEquals(listOf("claude-code"), sessions.sessions.value.getValue("s").activity.value.agents)
    }

    @Test
    fun unpluggingEndsTheBackgroundSession() = runBlocking<Unit> {
        openInBackground()
        grant("claude-code")
        devices.value = emptyList()
        eventually { "s" !in sessions.sessions.value }
        eventually { "end s claude-code WindowClosed" in events.log }
        assertFalse(gate.granted("s", "claude-code"))
    }

    @Test
    fun showWindowWhileAskingKeepsTheQuestion() = runBlocking<Unit> {
        openInBackground()
        val gated = scope.async { gate.allowChange("claude-code", "s", "tap", null, phrase = "tap and type") }
        eventually { notifier.notices.size == 1 }
        mirrors.showWindow("s")
        eventually { "s" !in sessions.sessions.value }
        notifier.press("Allow")
        assertEquals(Gate.Allowed, gated.await())
        assertEquals(1, notifier.notices.size) // the new window was not asked
        assertEquals(listOf("start s claude-code"), events.log) // showing the window ended nothing
        assertTrue("s" in mirrors.open.value)
    }

    @Test
    fun takeBackOneOfTwoAgentsKeepsTheSession() = runBlocking<Unit> {
        openInBackground()
        grant("claude-code")
        grant("codex")
        gate.takeBack("s", "claude-code")
        assertTrue("s" in sessions.sessions.value)
        assertTrue(gate.granted("s", "codex"))
        sessions.end("s")
        eventually { "s" !in sessions.sessions.value }
        eventually { "end s codex WindowClosed" in events.log }
        assertEquals(
            listOf("start s claude-code", "start s codex", "end s claude-code TakenBack", "end s codex WindowClosed"),
            events.log,
        )
        assertTrue("s" !in mirrors.open.value)
    }

    /**
     * The session is handed off before it leaves [BackgroundSessions.sessions]: whoever sees it gone (the gate, the new
     * window registering) finds the grant movable and the shown session to replay. Spins on the flow, so a gap between
     * the two shows within a few rounds.
     */
    @Test
    fun aSessionLeavingForItsWindowIsHandedOffFirst() = runBlocking<Unit> {
        repeat(30) { round ->
            val session = openInBackground()
            mirrors.showWindow("s")
            // A plain spin, not a suspending wait (that could miss the gap), so it checks its own deadline:
            // withTimeout can't stop a loop that never suspends.
            val deadline = System.nanoTime() + 5_000_000_000L
            while ("s" in sessions.sessions.value) {
                assertTrue(System.nanoTime() < deadline, "round $round: still in sessions 5 s after Show window")
                Thread.onSpinWait()
            }
            assertTrue(session.handedOff, "round $round: gone from sessions before its hand-off")
            mirrors.close("s")
            eventually { "s" !in mirrors.open.value && "s" !in mirrors.background.value }
        }
    }

    @Test
    fun showWindowKeepsTheGrant() = runBlocking<Unit> {
        openInBackground()
        grant("claude-code")
        mirrors.showWindow("s")
        eventually { "s" !in sessions.sessions.value }
        val window = openWindow()
        assertTrue(gate.granted("s", "claude-code"))
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "s", "tap", null, phrase = "tap and type"))
        assertEquals(1, notifier.notices.size) // no new question on the notifier
        assertNull(window.confirm) // nor in the window
        eventually { "claude-code" in window.agentsGranted } // the window's chip lists the agent
        assertEquals(listOf("start s claude-code"), events.log)
    }

    @Test
    fun anAllowAfterShowWindowGrantsInTheWindowWithNoControllingNotice() = runBlocking<Unit> {
        val notices = ControlNotices(
            enabled = { true }, notifier = notifier, deviceName = { "Galaxy A15" },
            windowInFront = { sessions.allowedRecently(it) }, showWindow = {}, takeBack = { _, _ -> },
        )
        val noticed = PermissionGate({ AgentSettings(enabled = true) }, registry + sessions, events = notices)
        openInBackground()
        val gated = scope.async { noticed.allowChange("claude-code", "s", "tap", null, phrase = "tap and type") }
        eventually { notifier.notices.size == 1 }
        mirrors.showWindow("s")
        eventually { "s" !in sessions.sessions.value }
        val window = openWindow()
        notifier.press("Allow")
        assertEquals(Gate.Allowed, gated.await())
        assertEquals(1, notifier.notices.size) // no "controlling" notice after the user's own Allow
        assertTrue(noticed.granted("s", "claude-code"))
        eventually { "claude-code" in window.agentsGranted }
    }

    @Test
    fun aTimeoutAfterShowWindowIsNoAnswer() = runBlocking<Unit> {
        val quick = PermissionGate({ AgentSettings(enabled = true) }, registry + sessions, answerTimeoutMs = 500)
        openInBackground()
        val gated = scope.async { quick.allowChange("claude-code", "s", "tap", null, phrase = "tap and type") }
        eventually { notifier.notices.size == 1 }
        mirrors.showWindow("s")
        eventually { "s" !in sessions.sessions.value }
        openWindow()
        assertEquals(Gate.Refused(PermissionGate.NO_ANSWER), gated.await())
    }

    @Test
    fun showWindowCarriesTheRecordingAndLastActionsToTheWindow() = runBlocking<Unit> {
        val session = openInBackground()
        grant("claude-code")
        session.noteAgentCall("claude-code", "tap")
        session.noteAgentRecording("claude-code", 500L)
        mirrors.showWindow("s")
        eventually { "s" !in sessions.sessions.value }
        val window = openWindow()
        // The window's chip shows the recording, so its Take back stops it (the chip checks agentRecording's tool).
        eventually { window.agentRecording == AgentRecordingNote("claude-code", 500L) }
        eventually { window.agentLast["claude-code"] == "tap" }
        assertEquals(AgentRecordingNote("claude-code", 500L), window.agentActivity.value.recording)
        assertEquals("tap", window.agentActivity.value.lastAction["claude-code"])
    }

    @Test
    fun anAnswerInTheAppCompletesTheQuestionAndTakesTheNoticeAway() = runBlocking<Unit> {
        val session = openInBackground()
        val allowed = scope.async { session.askAgentChange("Claude Code", "tap", null) }
        eventually { session.activity.value.asking && notifier.notices.size == 1 }
        assertEquals(listOf("Claude Code"), session.activity.value.askingAgents)
        assertTrue(sessions.answer("s", allowed = true))
        assertEquals(AgentAnswer.Allowed, allowed.await())
        assertEquals(notifier.notices.toList(), notifier.dismissed.toList(), "the notice went")
        assertTrue(sessions.allowedRecently("s"), "an Allow in the app is the user's own action")
        assertFalse(session.activity.value.asking)
        assertEquals(emptyList(), session.activity.value.askingAgents)
        // The notice's own button, pressed late, changes nothing: the first answer won.
        notifier.press("Don't allow")

        val denied = scope.async { session.askAgentChange("Codex", "tap", null) }
        eventually { session.activity.value.asking && notifier.notices.size == 2 }
        notifier.press("Don't allow")
        assertEquals(AgentAnswer.Denied, denied.await())
        assertFalse(sessions.answer("s", allowed = true), "nothing left to answer")
    }

    @Test
    fun aQuestionWhoseNoticeCantShowIsAnsweredInAgents() = runBlocking<Unit> {
        val silent = BackgroundSession("s", { "Galaxy A15" }, Notifier.None, {})
        val answer = scope.async { silent.askAgentChange("Claude Code", "tap", null) }
        eventually { silent.activity.value.asking }
        assertEquals(listOf("Claude Code"), silent.activity.value.askingAgents)
        assertTrue(silent.answer(allowed = true, agent = "Claude Code"))
        assertEquals(AgentAnswer.Allowed, answer.await())
    }

    @Test
    fun anEndedSessionAsksNothing() = runBlocking<Unit> {
        val session = openInBackground()
        session.ended()
        assertEquals(AgentAnswer.Closed, session.askAgentChange("Claude Code", "tap", null))
        assertTrue(notifier.notices.isEmpty(), "no notice flashed")
        assertFalse(session.activity.value.asking)
    }

    @Test
    fun takeBackFromTheAppEndsTheSessionOnlyWithTheLastAgent() = runBlocking<Unit> {
        val session = openInBackground()
        grant("claude-code")
        grant("codex")
        session.noteAgentRecording("claude-code", 500L)
        val windowTakeBacks = CopyOnWriteArrayList<String>()
        val inWindow = { _: String, tool: String -> windowTakeBacks += tool; true }
        takeBackControl("s", "claude-code", gate, sessions, inWindow)
        assertTrue("s" in sessions.sessions.value, "codex still controls it")
        assertTrue(gate.granted("s", "codex"))
        assertFalse(gate.granted("s", "claude-code"))
        assertEquals(listOf("codex"), gate.controllers("s"))
        assertEquals(listOf("s"), recordingStops.toList(), "the taken-back agent's recording stopped")
        takeBackControl("s", "codex", gate, sessions, inWindow)
        eventually { "s" !in sessions.sessions.value }
        eventually { "s" !in mirrors.open.value }
        assertEquals(listOf("s"), recordingStops.toList(), "codex wasn't recording")
        assertTrue(windowTakeBacks.isEmpty(), "a background session takes back here, not in a window")
        assertEquals(
            listOf("start s claude-code", "start s codex", "end s claude-code TakenBack", "end s codex TakenBack"),
            events.log,
        )
    }

    @Test
    fun closingAShownWindowKeepsTheAgentsControlAndRecording() = runBlocking<Unit> {
        val session = openInBackground()
        grant("claude-code")
        session.noteAgentRecording("claude-code", 42L)
        mirrors.showWindow("s")
        eventually { "s" !in sessions.sessions.value }
        val window = openWindow()
        eventually { window.agentActivity.value.recording != null } // replayed into the window
        window.noteAgentCall("claude-code", "typed")
        closeWindow(window)

        eventually { "s" in sessions.sessions.value }
        val back = sessions.sessions.value.getValue("s")
        assertTrue(back === session) // the same session goes on
        assertTrue("s" in mirrors.background.value)
        assertEquals(listOf("start s claude-code"), events.log) // no WindowClosed
        assertTrue(gate.granted("s", "claude-code"))
        val asked = notifier.notices.size
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "s", "tap", null, phrase = "tap and type"))
        assertEquals(asked, notifier.notices.size) // no new prompt
        assertEquals(AgentRecordingNote("claude-code", 42L), back.activity.value.recording)
        assertEquals("typed", back.activity.value.lastAction["claude-code"])
        eventually { board.state.value.controlling.singleOrNull()?.mode == RunMode.Background }
    }

    @Test
    fun aWindowOpenedAsAWindowStillEndsControlWhenClosed() = runBlocking<Unit> {
        val allowing = PermissionGate(
            { AgentSettings(enabled = true, changeMode = ChangeMode.Allow) }, registry + sessions, events = events,
        )
        mirrors.open("s")
        val window = openWindow()
        assertEquals(Gate.Allowed, allowing.allowChange("claude-code", "s", "tap", null, phrase = "tap and type"))
        closeWindow(window)
        eventually { "end s claude-code WindowClosed" in events.log }
        assertTrue("s" !in mirrors.open.value)
        assertTrue("s" !in sessions.sessions.value)
    }

    @Test
    @com.programmersbox.scrcpyviewer.Flaky(
        reason = "On the macOS runner the session stayed in BackgroundSessions.sessions 5 s after Show window " +
            "(line 'eventually { \"s\" !in sessions.sessions.value }'): BackgroundSessions.follow() didn't see " +
            "MirrorController.background drop it. Passes locally every run; no leaked exception. CI run " +
            "47545187701 (PR #155).",
        retries = 1,
    )
    fun showCloseShowAgainKeepsWorking() = runBlocking<Unit> {
        val session = openInBackground()
        grant("claude-code")
        repeat(2) {
            mirrors.showWindow("s")
            assertTrue(mirrors.takeFrontRequest("s")) // the new window comes to the front each time
            eventually { "s" !in sessions.sessions.value }
            val window = openWindow()
            eventually { "claude-code" in window.agentsGranted }
            assertEquals(Gate.Allowed, gate.allowChange("claude-code", "s", "tap", null, phrase = "tap and type"))
            closeWindow(window)
            eventually { "s" in sessions.sessions.value }
            assertTrue(sessions.sessions.value.getValue("s") === session)
            assertEquals(Gate.Allowed, gate.allowChange("claude-code", "s", "tap", null, phrase = "tap and type"))
        }
        assertEquals(1, notifier.notices.size) // asked once, at the start
        assertEquals(listOf("start s claude-code"), events.log)
        // End session still ends it.
        sessions.end("s")
        eventually { "end s claude-code WindowClosed" in events.log }
        assertTrue("s" !in mirrors.open.value)
    }

    @Test
    fun aQuestionInAShownWindowThatClosesBackIsNoAnswer() = runBlocking<Unit> {
        openInBackground()
        grant("claude-code")
        mirrors.showWindow("s")
        eventually { "s" !in sessions.sessions.value }
        val window = openWindow()
        val codex = scope.async { gate.allowChange("codex", "s", "tap", null, phrase = "tap and type") }
        eventually { window.confirm != null } // asked in the window
        closeWindow(window)
        assertEquals(Gate.Refused(PermissionGate.NO_ANSWER), codex.await())
        assertTrue(gate.granted("s", "claude-code"))
    }

    @Test
    fun anAgentTakenBackInAShownWindowStaysGoneInTheBackground() = runBlocking<Unit> {
        val session = openInBackground()
        grant("claude-code")
        grant("codex")
        session.noteAgentCall("claude-code", "tap")
        session.noteAgentCall("codex", "swipe")
        mirrors.showWindow("s")
        eventually { "s" !in sessions.sessions.value }
        val window = openWindow()
        eventually { "codex" in window.agentLast }
        gate.takeBack("s", "codex")
        window.takeBackAgent("codex") // the chip's Take back
        closeWindow(window)
        eventually { "s" in sessions.sessions.value }
        assertEquals(listOf("claude-code"), session.activity.value.agents)
        assertEquals(mapOf("claude-code" to "tap"), session.activity.value.lastAction)
    }

    @Test
    fun aQuestionWithNoNotificationOpensAgents() = runBlocking<Unit> {
        val shownAgents = CopyOnWriteArrayList<String>()
        val silent = object : Notifier {
            override fun show(notice: Notice): (() -> Unit)? = null
        }
        val quiet = BackgroundSessions(mirrors, { "Galaxy A15" }, silent, { shownAgents += it }, scope)
        mirrors.open("s", window = false)
        eventually { "s" in quiet.sessions.value }
        val session = quiet.sessions.value.getValue("s")
        val answer = scope.async { session.askAgentChange("Claude Code", "tap", null) }
        eventually { shownAgents == listOf("s") } // Agents opens on the waiting row
        assertTrue(session.activity.value.asking)
        assertTrue(quiet.answer("s", allowed = true)) // the in-app Allow
        assertEquals(AgentAnswer.Allowed, answer.await())
    }

    @Test
    fun aQuestionStillOpenWhenItsWindowClosesBackOpensAgentsWithNoNotification() = runBlocking<Unit> {
        val shownAgents = CopyOnWriteArrayList<String>()
        val silent = object : Notifier {
            override fun show(notice: Notice): (() -> Unit)? = null
        }
        val quiet = BackgroundSessions(mirrors, { "Galaxy A15" }, silent, { shownAgents += it }, scope)
        mirrors.open("s", window = false)
        eventually { "s" in quiet.sessions.value }
        val session = quiet.sessions.value.getValue("s")
        val answer = scope.async { session.askAgentChange("Claude Code", "tap", null) }
        eventually { shownAgents.size == 1 }
        mirrors.showWindow("s")
        eventually { "s" !in quiet.sessions.value }
        mirrors.closeWindow("s")
        eventually { "s" in quiet.sessions.value }
        assertEquals(listOf("s", "s"), shownAgents)
        assertTrue(quiet.answer("s", allowed = true))
        assertEquals(AgentAnswer.Allowed, answer.await())
    }
}
