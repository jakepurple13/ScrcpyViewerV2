package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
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

    private fun TestScope.rig(settings: AgentSettings = AgentSettings(enabled = true)): Rig {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
        val r = Rig(scope, CaptureRegistry(scope), settings)
        r.gate = PermissionGate({ r.settings }, r.registry, clock = { testScheduler.currentTime })
        r.open()
        runCurrent()
        return r
    }

    private fun TestScope.ask(r: Rig, tool: String = "claude-code") =
        async { r.gate.allowControl(tool, "serial", "start watching", "com.a") }

    @Test
    fun offRefusesWithTheSettingsCopy() = runTest {
        val r = rig(AgentSettings(enabled = true, control = AgentControl.Off, allApps = true))
        assertEquals(Gate.Refused(PermissionGate.OFF), r.gate.allowControl("claude-code", "serial", "start watching", null))
        assertEquals(Gate.Refused(PermissionGate.OFF), r.gate.allowAllApps("claude-code", "serial"))
        assertEquals("The user turned off agent control in Scrcpy Vwr Settings › AI", PermissionGate.OFF)
        assertNull(r.controller.confirm)
    }

    @Test
    fun allowNeedsNoPrompt() = runTest {
        val r = rig(AgentSettings(enabled = true, control = AgentControl.Allow))
        assertEquals(Gate.Allowed, r.gate.allowControl("claude-code", "serial", "start watching", "com.a"))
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
        r.controller.allowAgentControl()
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
        r.controller.denyAgentControl()
        runCurrent()
        assertIs<Gate.Refused>(codex.await())

        // A reopened window asks again.
        r.open()
        runCurrent()
        assertFalse(r.gate.granted("serial", "claude-code"))
        val third = ask(r)
        runCurrent()
        assertIs<NetConfirm.AgentControl>(r.controller.confirm)
        r.controller.allowAgentControl()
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
        r.controller.allowAgentControl()
        runCurrent()
        assertEquals(Gate.Allowed, later.await())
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
        assertEquals(Gate.Refused(PermissionGate.noWindow("serial")), r.gate.allowControl("claude-code", "serial", "x", null))
    }

    @Test
    fun takeBackAsksAgain() = runTest {
        val r = rig()
        val first = ask(r)
        runCurrent()
        r.controller.allowAgentControl()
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
        r.controller.allowAgentControl()
        runCurrent()
        assertEquals(Gate.Allowed, call.await())
    }

    @Test
    fun allAppsNeedsTheWatchEveryAppSwitch() = runTest {
        val r = rig(AgentSettings(enabled = true, control = AgentControl.Allow, allApps = false))
        val refused = assertIs<Gate.Refused>(r.gate.allowAllApps("claude-code", "serial"))
        assertTrue("\"Watch every app\"" in refused.message && "Settings › AI" in refused.message, refused.message)
    }

    @Test
    fun allAppsUnderAllowNeedsNoClick() = runTest {
        val r = rig(AgentSettings(enabled = true, control = AgentControl.Allow, allApps = true))
        assertEquals(Gate.Allowed, r.gate.allowAllApps("claude-code", "serial"))
        assertNull(r.controller.confirm)
    }

    @Test
    fun allAppsUnderAskShowsTheWholePhoneConfirm() = runTest {
        val r = rig(AgentSettings(enabled = true, control = AgentControl.Ask, allApps = true))
        val call = async { r.gate.allowAllApps("claude-code", "serial") }
        runCurrent()
        assertEquals(NetConfirm.WholePhone("Galaxy A15"), r.controller.confirm)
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
    fun labelsForKnownTools() {
        assertEquals("Claude Code", AgentLabels.label("claude-code"))
        assertEquals("Gemini CLI", AgentLabels.label("gemini-cli"))
        assertEquals("Codex", AgentLabels.label("codex"))
        assertEquals("Grok CLI", AgentLabels.label("grok"))
        assertEquals("my-agent", AgentLabels.label("my-agent"))
    }
}
