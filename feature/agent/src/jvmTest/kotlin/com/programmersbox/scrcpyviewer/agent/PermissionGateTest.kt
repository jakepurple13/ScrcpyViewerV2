package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeCapture
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeInstaller
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeProbe
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeSetup
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.ui.mirror.network.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Off / Ask me / Allow and "Watch every app" for agent control (MCP agent access, task 5), in virtual time. */
class PermissionGateTest {
    private val scopes = CopyOnWriteArrayList<CoroutineScope>()

    @AfterTest
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private class Rig(val scope: CoroutineScope, val registry: CaptureRegistry, var settings: AgentSettings) {
        lateinit var controller: NetworkController
        lateinit var gate: PermissionGate

        fun open() {
            if (this::controller.isInitialized) controller.close()
            controller = NetworkController(
                serial = "serial", installer = FakeInstaller(), setup = FakeSetup(),
                sessionFactory = { sink -> FakeCapture(sink) }, probe = FakeProbe(),
                apps = { listOf(app("com.a")) }, parentScope = scope, registry = registry, notify = {},
                telemetry = FakeTelemetry(), autoStart = false, saveAutoStart = {}, io = EmptyCoroutineContext,
                computerName = { "Studio" }, deviceName = { "Galaxy A15" },
            )
        }
    }

    private fun TestScope.rig(settings: AgentSettings = AgentSettings(enabled = true).mode(ChangeMode.Ask)): Rig {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
        val r = Rig(scope, CaptureRegistry(scope), settings)
        r.gate = PermissionGate({ r.settings }, r.registry, clock = { testScheduler.currentTime })
        r.open()
        runCurrent()
        return r
    }

    private fun TestScope.ask(r: Rig, tool: String = "claude-code") =
        async { r.gate.allowChange(tool, "serial", "start watching", "com.a") }

    @Test
    fun allowNeedsNoPrompt() = runTest {
        val r = rig(AgentSettings(enabled = true, changeMode = ChangeMode.Allow).normalized())
        assertEquals(Gate.Allowed, r.gate.allowChange("claude-code", "serial", "start watching", "com.a"))
        assertNull(r.controller.confirm)
    }

    @Test
    fun askShowsThePromptAndAllowGrantsUntilTheWindowCloses() = runTest {
        val r = rig()
        val first = ask(r)
        runCurrent()
        val prompt = assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        assertEquals("Let Claude Code control capture?", prompt.title)
        assertTrue("start watching com.a" in prompt.message && "Galaxy A15" in prompt.message, prompt.message)
        r.controller.allowAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(Gate.Allowed, first.await())
        assertNull(r.controller.confirm)
        assertTrue(r.gate.granted("serial", "claude-code"))

        // Later calls don't ask.
        val second = ask(r)
        runCurrent()
        assertNull(r.controller.confirm)
        assertEquals(Gate.Allowed, second.await())

        // Another tool asks for itself.
        val codex = ask(r, "codex")
        runCurrent()
        assertEquals("Let Codex control capture?", r.controller.confirm?.title)
        r.controller.denyAgentControl(r.controller.confirm!!)
        runCurrent()
        assertIs<Gate.Refused>(codex.await())

        // A reopened window asks again.
        r.open()
        runCurrent()
        assertFalse(r.gate.granted("serial", "claude-code"))
        val third = ask(r)
        runCurrent()
        assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        r.controller.allowAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(Gate.Allowed, third.await())
    }

    @Test
    fun dontAllowRefusesForAMinuteWithoutAskingAgain() = runTest {
        val r = rig()
        val first = ask(r)
        runCurrent()
        r.controller.dismissConfirm() // Esc or the dialog's Don't allow.
        runCurrent()
        val refused = assertIs<Gate.Refused>(first.await())
        assertTrue("didn't allow Claude Code" in refused.message, refused.message)

        advanceTimeBy(59_000)
        val again = ask(r)
        runCurrent()
        assertNull(r.controller.confirm)
        assertEquals(refused, again.await())

        advanceTimeBy(2_000)
        val later = ask(r)
        runCurrent()
        assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        r.controller.allowAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(Gate.Allowed, later.await())
    }

    @Test
    fun closingTheWindowEndsItsRefusals() = runTest {
        val r = rig()
        val first = ask(r)
        runCurrent()
        r.controller.denyAgentControl(r.controller.confirm!!)
        runCurrent()
        assertIs<Gate.Refused>(first.await())
        // The window closed and a new one opened within the minute: the refusal went with the old window.
        r.open()
        runCurrent()
        val again = ask(r)
        runCurrent()
        assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        r.controller.allowAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(Gate.Allowed, again.await())
    }

    @Test
    fun noAnswerInAMinuteRefusesAndTakesThePromptAway() = runTest {
        val r = rig()
        val call = ask(r)
        runCurrent()
        assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        advanceTimeBy(59_999)
        runCurrent()
        assertFalse(call.isCompleted)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(Gate.Refused("No answer from the user"), call.await())
        assertNull(r.controller.confirm)
    }

    @Test
    fun closingTheWindowEndsAPendingPromptAndEveryGrant() = runTest {
        val r = rig()
        val call = ask(r)
        runCurrent()
        r.controller.close()
        runCurrent()
        assertEquals(Gate.Refused(PermissionGate.closed("serial")), call.await())
        assertEquals(Gate.Refused(PermissionGate.noWindow("serial")), r.gate.allowChange("claude-code", "serial", "x", null))
    }

    @Test
    fun takeBackAsksAgain() = runTest {
        val r = rig()
        val first = ask(r)
        runCurrent()
        r.controller.allowAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(Gate.Allowed, first.await())
        r.gate.takeBack("serial", "claude-code")
        assertFalse(r.gate.granted("serial", "claude-code"))
        ask(r)
        runCurrent()
        assertIs<NetConfirm.AgentControl>(r.controller.confirm)
    }

    @Test
    fun aUsersDialogCoversTheAgentsQuestionUntilAnswered() = runTest {
        val r = rig()
        r.controller.requestMode(CaptureMode.All) // The user's own "Watch every app?".
        val call = ask(r)
        runCurrent()
        assertIs<NetConfirm.WholePhone>(r.controller.confirm)
        r.controller.dismissConfirm()
        runCurrent()
        assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        assertFalse(call.isCompleted)
        r.controller.allowAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(Gate.Allowed, call.await())
    }

    @Test
    fun allAppsUnderAllowNeedsNoClick() = runTest {
        val r = rig(AgentSettings(enabled = true, changeMode = ChangeMode.Allow, switches = mapOf("all_apps" to true)).normalized())
        assertEquals(Gate.Allowed, r.gate.allowAllApps("claude-code", "serial"))
        assertNull(r.controller.confirm)
    }

    @Test
    fun allAppsUnderAskShowsTheWholePhoneConfirm() = runTest {
        val r = rig(AgentSettings(enabled = true, changeMode = ChangeMode.Ask, switches = mapOf("all_apps" to true)).normalized())
        val call = async { r.gate.allowAllApps("claude-code", "serial") }
        runCurrent()
        val ask = assertIs<NetConfirm.WholePhone>(r.controller.confirm)
        assertEquals(NetConfirm.WholePhone("Galaxy A15", tool = "Claude Code"), ask)
        // The agent's question names it, and its dismiss button says what it does (a minute's refusal).
        assertEquals("Let Claude Code watch every app?", ask.title)
        assertEquals("Don't allow", ask.dismiss)
        assertEquals("Cancel", NetConfirm.WholePhone("Galaxy A15").dismiss)
        r.controller.confirmWholePhone()
        runCurrent()
        assertEquals(Gate.Allowed, call.await())
        // The answer was the agent's: the user's own mode didn't change.
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertEquals(CaptureMode.Picked, r.controller.agentState().userMode)

        val denied = async { r.gate.allowAllApps("claude-code", "serial") }
        runCurrent()
        r.controller.dismissConfirm()
        runCurrent()
        assertEquals(Gate.Refused(PermissionGate.ALL_DENIED), denied.await())
        // Within the minute: refused without asking.
        val again = async { r.gate.allowAllApps("claude-code", "serial") }
        runCurrent()
        assertNull(r.controller.confirm)
        assertEquals(Gate.Refused(PermissionGate.ALL_DENIED), again.await())
    }

    @Test
    fun askPlusAllAppsAsksOnceNamingTheWholePhone() = runTest {
        val r = rig(AgentSettings(enabled = true, changeMode = ChangeMode.Ask, switches = mapOf("all_apps" to true)).normalized())
        val call = async { r.gate.allowAllAppsControl("claude-code", "serial") }
        runCurrent()
        val prompt = assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        assertEquals("Don't allow", prompt.dismiss)
        assertTrue("Claude Code wants to watch every app on Galaxy A15." in prompt.message, prompt.message)
        // It names the whole phone and carries "Watch every app?"'s warnings.
        assertEquals("Let Claude Code watch the whole phone?", prompt.title)
        val whole = NetConfirm.WholePhone("Galaxy A15")
        assertTrue(whole.message in prompt.message, prompt.message)
        assertEquals(whole.bullets, prompt.bullets)
        r.controller.allowAgentControl(prompt)
        runCurrent()
        // Allow covered control and the whole phone: no second question.
        assertNull(r.controller.confirm)
        assertEquals(Gate.Allowed, call.await())
        assertTrue(r.gate.granted("serial", "claude-code"))

        // Holding a grant, the next All apps still asks "Watch every app?".
        val again = async { r.gate.allowAllAppsControl("claude-code", "serial") }
        runCurrent()
        assertEquals(NetConfirm.WholePhone("Galaxy A15", tool = "Claude Code"), r.controller.confirm)
        r.controller.dismissConfirm()
        runCurrent()
        assertEquals(Gate.Refused(PermissionGate.ALL_DENIED), again.await())
    }

    @Test
    fun escOrAClickOutsideRefusesThisCallOnly() = runTest {
        val r = rig(AgentSettings(enabled = true, changeMode = ChangeMode.Ask, switches = mapOf("all_apps" to true)).normalized())
        val first = ask(r)
        runCurrent()
        r.controller.escapeConfirm()
        runCurrent()
        assertEquals(Gate.Refused("The user dismissed the prompt"), first.await())
        val all = async { r.gate.allowAllAppsControl("claude-code", "serial") }
        runCurrent()
        r.controller.escapeConfirm()
        runCurrent()
        assertEquals(Gate.Refused(PermissionGate.DISMISSED), all.await())
        // No minute's lock: asked again at once.
        ask(r)
        runCurrent()
        assertIs<NetConfirm.AgentControl>(r.controller.confirm)
    }

    @Test
    fun deniedChangeIsTheGatesOwnRefusalAndAKeptOneOutlivesTheWindow() = runTest {
        val r = rig()
        assertNull(r.gate.deniedChange("claude-code", "serial", AgentSwitch.Input, "tap and type"))
        val tap = async { r.gate.allowChange("claude-code", "serial", "tap", null, phrase = "tap and type") }
        runCurrent()
        r.controller.denyAgentControl(r.controller.confirm!!)
        runCurrent()
        val refused = assertIs<Gate.Refused>(tap.await())
        assertEquals(refused, r.gate.deniedChange("claude-code", "serial", AgentSwitch.Input, "tap and type"))
        assertNull(r.gate.deniedChange("codex", "serial", AgentSwitch.Input, "tap and type"), "another tool isn't refused")

        // Kept, the refusal survives the window closing (a background session ended after Don't allow).
        r.gate.keepDenial("claude-code", "serial")
        r.controller.close()
        runCurrent()
        assertEquals(refused, r.gate.deniedChange("claude-code", "serial", AgentSwitch.Input, "tap and type"))
        // Under Allow nothing is refused; after the minute neither is it.
        r.settings = r.settings.mode(ChangeMode.Allow)
        assertNull(r.gate.deniedChange("claude-code", "serial", AgentSwitch.Input, "tap and type"))
        r.settings = r.settings.mode(ChangeMode.Ask)
        advanceTimeBy(PermissionGate.DENY_MS + 1)
        assertNull(r.gate.deniedChange("claude-code", "serial", AgentSwitch.Input, "tap and type"))
    }

    @Test
    fun askPlusAllAppsDontAllowRefusesControlForAMinute() = runTest {
        val r = rig(AgentSettings(enabled = true, changeMode = ChangeMode.Ask, switches = mapOf("all_apps" to true)).normalized())
        val call = async { r.gate.allowAllAppsControl("claude-code", "serial") }
        runCurrent()
        r.controller.dismissConfirm()
        runCurrent()
        val refused = assertIs<Gate.Refused>(call.await())
        assertTrue("didn't allow Claude Code" in refused.message, refused.message)
        assertEquals(refused, r.gate.allowAllAppsControl("claude-code", "serial"))
        assertEquals(refused, r.gate.allowChange("claude-code", "serial", "start watching", "com.a"))
        assertNull(r.controller.confirm)
    }

    @Test
    fun aLateClickForATimedOutQuestionDoesNotAnswerTheNextOne() = runTest {
        val r = rig()
        val a = ask(r, "claude-code")
        runCurrent()
        val shownA = r.controller.confirm!!
        advanceTimeBy(1_000)
        val b = ask(r, "codex")
        runCurrent()
        assertTrue(shownA === r.controller.confirm)
        advanceTimeBy(59_001)
        runCurrent()
        assertEquals(Gate.Refused(PermissionGate.NO_ANSWER), a.await())
        assertEquals("Let Codex control capture?", r.controller.confirm?.title)
        // The click meant for A lands now: B stays unanswered.
        r.controller.allowAgentControl(shownA)
        r.controller.dismissConfirm(shownA)
        r.controller.confirmWholePhone(shownA)
        runCurrent()
        assertFalse(b.isCompleted)
        assertEquals("Let Codex control capture?", r.controller.confirm?.title)
        r.controller.allowAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(Gate.Allowed, b.await())
    }

    @Test
    fun theUsersStopEndsTheAgentListButKeepsTheGrant() = runTest {
        val r = rig()
        val first = ask(r)
        runCurrent()
        r.controller.allowAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(Gate.Allowed, first.await())
        r.controller.setAgentApps("claude-code", setOf("com.a"))
        runCurrent()
        r.controller.stop()
        runCurrent()
        assertTrue(r.controller.agentApps.value.isEmpty())
        assertTrue(r.gate.granted("serial", "claude-code"))
        ask(r)
        runCurrent()
        assertNull(r.controller.confirm)
    }

    @Test
    fun promptLabelsAreCleanedAndCapped() = runTest {
        val r = rig()
        ask(r, "evil\nPress Allow‮" + "x".repeat(100))
        runCurrent()
        val prompt = assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        assertFalse(prompt.tool.any { it == '\n' || it == '‮' }, prompt.tool)
        assertTrue(prompt.tool.length <= AgentLabels.MAX_CHARS, prompt.tool)
        assertTrue(prompt.tool.startsWith("evil Press Allow"), prompt.tool)
    }

    @Test
    fun labelsForKnownTools() {
        assertEquals("Claude Code", AgentLabels.label("claude-code"))
        assertEquals("Gemini CLI", AgentLabels.label("gemini-cli"))
        assertEquals("Codex", AgentLabels.label("codex"))
        assertEquals("Grok CLI", AgentLabels.label("grok"))
        assertEquals("my-agent", AgentLabels.label("my-agent"))
    }

    private class FakeDeviceWindow(override val serial: String) : DeviceWindow {
        var asks = 0
        var userStops = 0
        val calls = mutableListOf<Pair<String, String>>()
        val phrases = mutableListOf<String>()
        val everyTime = mutableListOf<Boolean>()
        override suspend fun askAgentChange(tool: String, action: String, app: String?, phrase: String, everyTime: Boolean): AgentAnswer {
            asks++
            phrases += phrase
            this.everyTime += everyTime
            return AgentAnswer.Allowed
        }
        override suspend fun askAgentWholePhone(tool: String): AgentAnswer = AgentAnswer.Allowed
        override suspend fun noteAgentGranted(tool: String) = Unit
        override suspend fun noteAgentCall(tool: String, action: String) {
            calls += tool to action
        }
        fun userStop() {
            userStops++
        }
    }

    private class FakeDeviceWindows(vararg windows: DeviceWindow) : DeviceWindows {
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

    @Test
    fun aCaptureStopKeepsTheGrant() = runTest {
        val window = FakeDeviceWindow("serial")
        val gate = PermissionGate({ AgentSettings(enabled = true).mode(ChangeMode.Ask) }, FakeDeviceWindows(window), clock = { testScheduler.currentTime })
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "start watching", null))
        window.userStop()
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "tap", null))
        assertEquals(1, window.asks)
    }

    @Test
    fun allowModeStillNeedsTheWindow() = runTest {
        val windows = FakeDeviceWindows(FakeDeviceWindow("serial"))
        val gate = PermissionGate({ AgentSettings(enabled = true, changeMode = ChangeMode.Allow).normalized() }, windows)
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "tap", null))
        windows.close("serial")
        assertEquals(Gate.Refused(PermissionGate.noWindow("serial")), gate.allowChange("claude-code", "serial", "tap", null))
    }

    @Test
    fun promptTitleNamesTheChange() = runTest {
        val r = rig()
        val tap = async { r.gate.allowChange("claude-code", "serial", "tap", null, phrase = "tap and type") }
        runCurrent()
        val prompt = assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        assertEquals("Let Claude Code tap and type on Galaxy A15?", prompt.title)
        assertTrue(
            prompt.message.endsWith("Allow lets it make any change you've switched on in Settings › AI until this window closes."),
            prompt.message,
        )
        r.controller.allowAgentControl(prompt)
        runCurrent()
        assertEquals(Gate.Allowed, tap.await())

        // A phrase that already ends with its preposition keeps it; capture keeps its own title.
        assertEquals(
            "Let Codex copy files to Pixel 8?",
            NetConfirm.AgentControl("Codex", "copy a file", null, "Pixel 8", phrase = "copy files to").title,
        )
        assertEquals("Let Codex control capture?", NetConfirm.AgentControl("Codex", "start watching", null, "Pixel 8").title)
        val capture = async { r.gate.allowChange("codex", "serial", "start watching", "com.a") }
        runCurrent()
        assertEquals("Let Codex control capture?", r.controller.confirm?.title)
        r.controller.denyAgentControl(r.controller.confirm!!)
        runCurrent()
        assertIs<Gate.Refused>(capture.await())
    }

    @Test
    fun aGrantFromOneChangeCoversTheOthers() = runTest {
        val window = FakeDeviceWindow("serial")
        val gate = PermissionGate({ AgentSettings(enabled = true).mode(ChangeMode.Ask) }, FakeDeviceWindows(window))
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "start watching", null))
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "tap", null, phrase = "tap and type"))
        assertEquals(listOf(PermissionGate.CAPTURE_PHRASE), window.phrases)
    }

    @Test
    fun askEveryTimeIgnoresGrants() = runTest {
        val r = rig()
        // A grant first.
        val first = async { r.gate.allowChange("claude-code", "serial", "tap", null, phrase = "tap and type") }
        runCurrent()
        r.controller.allowAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(Gate.Allowed, first.await())
        assertTrue(r.gate.granted("serial", "claude-code"))

        // Still asks, and its own Allow grants nothing more.
        val once = async { r.gate.askEveryTime("claude-code", "serial", "run Wipe cache", "run quick actions on") }
        runCurrent()
        val prompt = assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        assertEquals("Let Claude Code run quick actions on Galaxy A15?", prompt.title)
        assertTrue("run Wipe cache on Galaxy A15" in prompt.message, prompt.message)
        assertTrue(prompt.message.endsWith(NetConfirm.AgentControl.EVERY_TIME), prompt.message)
        r.controller.allowAgentControl(prompt)
        runCurrent()
        assertEquals(Gate.Allowed, once.await())

        // Again: asks again.
        val twice = async { r.gate.askEveryTime("claude-code", "serial", "run Wipe cache", "run quick actions on") }
        runCurrent()
        assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        r.controller.denyAgentControl(r.controller.confirm!!)
        runCurrent()
        assertIs<Gate.Refused>(twice.await())

        // Don't allow's minute: no prompt, refused.
        val blocked = async { r.gate.askEveryTime("claude-code", "serial", "run Wipe cache", "run quick actions on") }
        runCurrent()
        assertNull(r.controller.confirm)
        assertIs<Gate.Refused>(blocked.await())
    }

    @Test
    fun askEveryTimeAllowWithoutAGrantGrantsNothing() = runTest {
        val r = rig()
        val once = async { r.gate.askEveryTime("claude-code", "serial", "run Wipe cache", "run quick actions on") }
        runCurrent()
        r.controller.allowAgentControl(assertIs<NetConfirm.AgentControl>(r.controller.confirm))
        runCurrent()
        assertEquals(Gate.Allowed, once.await())
        assertFalse(r.gate.granted("serial", "claude-code"), "the every-time Allow is for that change alone")

        // The next ordinary change still asks.
        val next = async { r.gate.allowChange("claude-code", "serial", "tap", null, phrase = "tap and type") }
        runCurrent()
        val prompt = assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        assertFalse(prompt.everyTime)
        r.controller.allowAgentControl(prompt)
        runCurrent()
        assertEquals(Gate.Allowed, next.await())
        assertTrue(r.gate.granted("serial", "claude-code"))
    }

    @Test
    fun askEveryTimeAsksUnderAllowAndNeedsTheWindow() = runTest {
        val window = FakeDeviceWindow("serial")
        val windows = FakeDeviceWindows(window)
        val gate = PermissionGate({ AgentSettings(enabled = true, changeMode = ChangeMode.Allow).normalized() }, windows)
        assertEquals(Gate.Allowed, gate.askEveryTime("claude-code", "serial", "run Wipe cache", "run quick actions on"))
        assertEquals(Gate.Allowed, gate.askEveryTime("claude-code", "serial", "run Wipe cache", "run quick actions on"))
        assertEquals(2, window.asks)
        assertEquals(listOf(true, true), window.everyTime)
        windows.close("serial")
        assertEquals(
            Gate.Refused(PermissionGate.noWindow("serial")),
            gate.askEveryTime("claude-code", "serial", "run Wipe cache", "run quick actions on"),
        )
        assertEquals(2, window.asks)
    }

    @Test
    fun aRefusalNamesTheChange() = runTest {
        val r = rig()
        val tap = async { r.gate.allowChange("claude-code", "serial", "tap", null, phrase = "tap and type") }
        runCurrent()
        r.controller.denyAgentControl(r.controller.confirm!!)
        runCurrent()
        assertEquals(
            Gate.Refused(PermissionGate.deniedCopy("claude-code", "serial", "tap and type")),
            tap.await(),
        )
        assertEquals(
            "The user didn't allow Claude Code to tap and type on serial. Don't ask again for a minute.",
            PermissionGate.deniedCopy("claude-code", "serial", "tap and type"),
        )
        assertTrue("control capture on serial" in PermissionGate.deniedCopy("claude-code", "serial"))
    }

    @Test
    fun thePromptSaysItCoversEveryChange() {
        assertTrue(
            NetConfirm.AgentControl("Claude Code", "tap and type", null, "Pixel 8").message.endsWith(
                "Allow lets it make any change you've switched on in Settings › AI until this window closes.",
            ),
        )
    }

    @Test
    fun allowLevelSkipsThePrompt() = runTest {
        val window = FakeDeviceWindow("serial")
        val settings = AgentSettings(enabled = true).withLevel(AgentSwitch.Input, ChangeLevel.Allow).withLevel(AgentSwitch.LogcatClear, ChangeLevel.Ask)
        val gate = PermissionGate({ settings }, FakeDeviceWindows(window))
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "tap", null, switch = AgentSwitch.Input))
        assertEquals(0, window.asks)
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "clear the log", null, switch = AgentSwitch.LogcatClear))
        assertEquals(1, window.asks)
    }

    @Test
    fun allAppsControlNeedsBothAllowed() = runTest {
        var wholePhoneAsks = 0
        val window = object : DeviceWindow by FakeDeviceWindow("serial") {
            override suspend fun askAgentWholePhone(tool: String): AgentAnswer = AgentAnswer.Allowed.also { wholePhoneAsks++ }
        }
        val settings = AgentSettings(enabled = true).withLevel(AgentSwitch.CaptureControl, ChangeLevel.Allow)
            .withLevel(AgentSwitch.AllApps, ChangeLevel.Ask)
        val gate = PermissionGate({ settings }, FakeDeviceWindows(window))
        assertEquals(Gate.Allowed, gate.allowAllAppsControl("claude-code", "serial"))
        assertEquals(1, wholePhoneAsks)
    }

    @Test
    fun deniedChangeIgnoredOnceAllowed() = runTest {
        var settings = AgentSettings(enabled = true).withLevel(AgentSwitch.Input, ChangeLevel.Ask)
        val window = object : DeviceWindow by FakeDeviceWindow("serial") {
            override suspend fun askAgentChange(tool: String, action: String, app: String?, phrase: String, everyTime: Boolean) = AgentAnswer.Denied
        }
        val gate = PermissionGate({ settings }, FakeDeviceWindows(window), clock = { testScheduler.currentTime })
        assertIs<Gate.Refused>(gate.allowChange("claude-code", "serial", "tap", null, switch = AgentSwitch.Input))
        assertNotNull(gate.deniedChange("claude-code", "serial", AgentSwitch.Input))
        settings = settings.withLevel(AgentSwitch.Input, ChangeLevel.Allow)
        assertNull(gate.deniedChange("claude-code", "serial", AgentSwitch.Input))
    }

    @Test
    fun alwaysAllowSetsTheToolToAllow() = runTest {
        val window = object : DeviceWindow by FakeDeviceWindow("serial") {
            override suspend fun askAgentChange(tool: String, action: String, app: String?, phrase: String, everyTime: Boolean) =
                AgentAnswer.AlwaysAllowed
        }
        val always = mutableListOf<AgentSwitch>()
        val settings = AgentSettings(enabled = true).mode(ChangeMode.Ask)
        val gate = PermissionGate({ settings }, FakeDeviceWindows(window), alwaysAllow = { always += it })
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "tap", null, switch = AgentSwitch.Input))
        assertEquals(listOf(AgentSwitch.Input), always)
        assertTrue(gate.granted("serial", "claude-code"))
        // An every-time question allows this change alone, whatever the answer says.
        assertEquals(Gate.Allowed, gate.askEveryTime("codex", "serial", "run Wi-Fi", "run quick actions on"))
        assertEquals(listOf(AgentSwitch.Input), always)
    }

    @Test
    fun anAskToolInItsDontAllowMinuteLeavesAnAllowToolsControlAlone() = runTest {
        val events = mutableListOf<String>()
        val window = object : DeviceWindow by FakeDeviceWindow("serial") {
            override suspend fun askAgentChange(tool: String, action: String, app: String?, phrase: String, everyTime: Boolean) = AgentAnswer.Denied
        }
        val gate = PermissionGate(
            { AgentSettings(enabled = true) }, FakeDeviceWindows(window), clock = { testScheduler.currentTime },
            events = object : ControlEvents {
                override fun started(serial: String, tool: String, askedUser: Boolean) { events += "started" }
                override fun ended(serial: String, tool: String, end: ControlEnd) { events += "ended" }
            },
        )
        // Defaults: Tap at Allow, apps at Ask.
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "tap", null, switch = AgentSwitch.Input))
        assertIs<Gate.Refused>(gate.allowChange("claude-code", "serial", "launch", null, switch = AgentSwitch.AppControl))
        assertIs<Gate.Refused>(gate.allowChange("claude-code", "serial", "launch", null, switch = AgentSwitch.AppControl))
        assertEquals(Gate.Allowed, gate.allowChange("claude-code", "serial", "tap", null, switch = AgentSwitch.Input))
        assertEquals(listOf("started"), events, "control by the Allow tool is never ended and started again")
    }
}
