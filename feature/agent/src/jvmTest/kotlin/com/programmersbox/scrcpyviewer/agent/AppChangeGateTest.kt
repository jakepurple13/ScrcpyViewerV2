package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [PermissionGate.allowAppChange]: questions about the app's own things (emulators), with no phone, in virtual time. */
class AppChangeGateTest {
    private object NoWindows : DeviceWindows {
        override fun window(serial: String): DeviceWindow? = null
        override fun onClosed(listener: (serial: String) -> Unit) = Unit
    }

    private class Rig(private val test: TestScope, start: AgentSettings) {
        var settings = start
        val questions = AppQuestions()
        val alwaysAllowed = mutableListOf<AgentSwitch>()
        val gate = PermissionGate(
            { settings }, NoWindows, clock = { test.testScheduler.currentTime }, alwaysAllow = { alwaysAllowed += it }, questions = questions,
        )
        val shown get() = questions.current.value

        fun call(tool: String, switch: AgentSwitch, name: String, remember: Boolean = false, always: Boolean = false): Deferred<Gate> =
            test.async {
                val q = appQuestion(tool, name, title = { who, n -> "$who: ${switch.id} $n" }, text = { emptyList() })
                gate.allowAppChange(tool, switch, q, remember, always)
            }.also { test.runCurrent() }

        fun run(tool: String = "claude-code", name: String = "x") = call(tool, AgentSwitch.EmulatorsRun, name, remember = true)
        fun create(tool: String = "claude-code", name: String = "x") = call(tool, AgentSwitch.EmulatorsCreate, name)
        fun delete(tool: String = "claude-code", name: String = "x") = call(tool, AgentSwitch.EmulatorsDelete, name, always = true)

        fun answer(a: AgentAnswer) {
            questions.answer(assertNotNull(shown, "a question shows").id, a)
            test.runCurrent()
        }

        fun level(s: AgentSwitch, l: ChangeLevel) {
            settings = settings.withLevel(s, l)
        }
    }

    private fun TestScope.rig(level: ChangeLevel = ChangeLevel.Ask) = Rig(this, AgentSettings(enabled = true).allLevels(level))

    private val released = Gate.Refused(PermissionGate.RELEASED)
    private fun denied(s: AgentSwitch, tool: String = "claude-code") = Gate.Refused(PermissionGate.appDeniedCopy(tool, s))
    private fun off(s: AgentSwitch) = Gate.Refused(AgentToolsImpl.switchOff(s))

    @Test
    fun offIsRefusedAndAllowNeedsNoQuestion() = runTest {
        val r = rig(ChangeLevel.Off)
        assertEquals(off(AgentSwitch.EmulatorsRun), r.run().await())
        assertEquals(off(AgentSwitch.EmulatorsDelete), r.delete().await())
        r.level(AgentSwitch.EmulatorsRun, ChangeLevel.Allow)
        r.level(AgentSwitch.EmulatorsCreate, ChangeLevel.Allow)
        assertEquals(Gate.Allowed, r.run().await())
        assertEquals(Gate.Allowed, r.create().await())
        assertNull(r.shown)
        r.settings = r.settings.copy(enabled = false)
        assertEquals(released, r.run().await())
    }

    @Test
    fun onlyAChangesSwitchCanBeAsked() = runTest {
        val r = rig()
        val q = appQuestion("codex", "x", title = { _, _ -> "t" }, text = { emptyList() })
        assertFailsWith<IllegalArgumentException> { r.gate.allowAppChange("codex", AgentSwitch.EmulatorsList, q, remember = false, always = false) }
    }

    @Test
    fun noAnswerInAMinuteRefusesAndDoesNotCountTheWait() = runTest {
        val r = rig()
        val a = r.run("claude-code")
        advanceTimeBy(30_000)
        val b = r.run("codex")
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(Gate.Refused(PermissionGate.NO_ANSWER), a.await())
        advanceTimeBy(59_999)
        runCurrent()
        assertFalse(b.isCompleted, "its minute starts when it shows")
        advanceTimeBy(1)
        runCurrent()
        assertEquals(Gate.Refused(PermissionGate.NO_ANSWER), b.await())
        assertNull(r.shown)
        r.run()
        assertNotNull(r.shown, "no answer is no Don't allow").also { r.answer(AgentAnswer.Dismissed) }
    }

    @Test
    fun rememberHoldsForThatToolAndSwitchOnly() = runTest {
        val r = rig()
        val a = r.run()
        r.answer(AgentAnswer.Allowed)
        assertEquals(Gate.Allowed, a.await())
        assertEquals(Gate.Allowed, r.run(name = "other").await())
        assertNull(r.shown)
        r.call("claude-code", AgentSwitch.EmulatorsRun, "x", remember = false)
        assertNotNull(r.shown, "a change asked one at a time doesn't use it")
        r.answer(AgentAnswer.Dismissed)
        val other = r.run("codex")
        assertEquals("Codex: emulators_run x", r.shown?.title)
        r.answer(AgentAnswer.Dismissed)
        other.await()
        repeat(2) {
            val c = r.create()
            assertEquals("Claude Code: emulators_create x", r.shown?.title, "asked for each one")
            r.answer(AgentAnswer.Allowed)
            assertEquals(Gate.Allowed, c.await())
        }
    }

    @Test
    fun aGrantedChangeDoesNotWaitForTheToolsOpenQuestion() = runTest {
        val r = rig()
        r.run()
        r.answer(AgentAnswer.Allowed)
        val create = r.create()
        assertEquals(Gate.Allowed, r.run().await())
        assertFalse(create.isCompleted)
        r.answer(AgentAnswer.Dismissed)
    }

    @Test
    fun alwaysAsksAtAllowAndWithAGrantAndGrantsNothing() = runTest {
        val r = rig(ChangeLevel.Allow)
        repeat(2) {
            val d = r.delete()
            assertNotNull(r.shown)
            r.answer(AgentAnswer.Allowed)
            assertEquals(Gate.Allowed, d.await())
        }
        // Even asked with remember, an every-time Allow leaves nothing behind, and a grant doesn't answer it.
        r.level(AgentSwitch.EmulatorsRun, ChangeLevel.Ask)
        r.call("codex", AgentSwitch.EmulatorsRun, "x", remember = true, always = true)
        r.answer(AgentAnswer.Allowed)
        val plain = r.run("codex")
        assertNotNull(r.shown, "nothing was granted")
        r.answer(AgentAnswer.Allowed)
        assertEquals(Gate.Allowed, plain.await())
        r.call("codex", AgentSwitch.EmulatorsRun, "x", remember = true, always = true)
        assertNotNull(r.shown, "asked although granted")
        r.answer(AgentAnswer.Dismissed)
    }

    @Test
    fun dontAllowRefusesThatToolAndSwitchForAMinute() = runTest {
        val r = rig()
        val a = r.run()
        r.answer(AgentAnswer.Denied)
        assertEquals(denied(AgentSwitch.EmulatorsRun), a.await())
        assertEquals(
            "The user didn't allow Claude Code to start and stop emulators. Don't ask again for a minute.",
            PermissionGate.appDeniedCopy("claude-code", AgentSwitch.EmulatorsRun),
        )
        advanceTimeBy(59_999)
        assertEquals(denied(AgentSwitch.EmulatorsRun), r.run().await())
        assertNull(r.shown)
        r.create()
        assertNotNull(r.shown, "another switch still asks")
        r.answer(AgentAnswer.Dismissed)
        r.run("codex")
        assertNotNull(r.shown, "another tool still asks")
        r.answer(AgentAnswer.Dismissed)
        advanceTimeBy(1)
        r.run()
        assertNotNull(r.shown, "after the minute")
        r.answer(AgentAnswer.Dismissed)
    }

    @Test
    fun aDeniedDeleteStaysDeniedAtAllowAndAcrossAReconnect() = runTest {
        val r = rig(ChangeLevel.Allow)
        r.delete()
        r.answer(AgentAnswer.Denied)
        assertEquals(denied(AgentSwitch.EmulatorsDelete), r.delete().await())
        r.gate.toolLeft("claude-code")
        assertEquals(denied(AgentSwitch.EmulatorsDelete), r.delete().await())
    }

    @Test
    fun dontAllowAnswersTheToolsWaitingCallsForThatSwitchAtOnce() = runTest {
        val r = rig()
        val first = r.run(name = "1")
        val create = r.create()
        val waiting = List(3) { r.run(name = "w$it") }
        val codex = r.run("codex")
        r.answer(AgentAnswer.Denied)
        assertEquals(denied(AgentSwitch.EmulatorsRun), first.await())
        // At once: behind the create question, they could outlast the minute and ask again.
        waiting.forEach { assertTrue(it.isCompleted); assertEquals(denied(AgentSwitch.EmulatorsRun), it.await()) }
        assertFalse(create.isCompleted)
        assertFalse(codex.isCompleted)
        repeat(2) { r.answer(AgentAnswer.Allowed) }
        assertEquals(Gate.Allowed, create.await())
        assertEquals(Gate.Allowed, codex.await())
        assertNull(r.shown)
    }

    @Test
    fun dismissedRefusesThisOnce() = runTest {
        val r = rig()
        val a = r.run()
        r.answer(AgentAnswer.Dismissed)
        assertEquals(Gate.Refused(PermissionGate.DISMISSED), a.await())
        r.run()
        assertNotNull(r.shown)
        r.answer(AgentAnswer.Dismissed)
    }

    @Test
    fun alwaysAllowCountsAsAllowOnceAndChangesNoSetting() = runTest {
        val r = rig()
        val before = r.settings
        val c = r.create()
        r.answer(AgentAnswer.AlwaysAllowed)
        assertEquals(Gate.Allowed, c.await())
        val a = r.run()
        r.answer(AgentAnswer.AlwaysAllowed)
        assertEquals(Gate.Allowed, a.await())
        r.run()
        assertNotNull(r.shown, "once: no grant either")
        r.answer(AgentAnswer.Dismissed)
        assertEquals(emptyList(), r.alwaysAllowed)
        assertEquals(before, r.settings)
    }

    @Test
    fun aGrantEndsWhenTheToolLeavesOrAccessTurnsOff() = runTest {
        for (end in listOf<(PermissionGate) -> Unit>({ it.toolLeft("claude-code") }, { it.accessOff() })) {
            val r = rig()
            r.run()
            r.answer(AgentAnswer.Allowed)
            r.gate.toolLeft("codex")
            assertEquals(Gate.Allowed, r.run().await(), "another tool leaving changes nothing")
            end(r.gate)
            r.run()
            assertNotNull(r.shown, "asks again")
            r.answer(AgentAnswer.Dismissed)
        }
    }

    @Test
    fun aToolLeavingTakesItsQuestionsAwayAndTheNextShows() = runTest {
        val r = rig()
        val a = r.run()
        val id = r.shown!!.id
        val waiting = r.create()
        val codex = r.run("codex")
        r.gate.toolLeft("claude-code")
        r.questions.answer(id, AgentAnswer.Allowed)
        runCurrent()
        assertEquals(released, a.await())
        assertEquals(released, waiting.await())
        assertEquals("Codex: emulators_run x", r.shown?.title)
        r.answer(AgentAnswer.Allowed)
        assertEquals(Gate.Allowed, codex.await())
        r.run()
        assertNotNull(r.shown, "the late Allow granted nothing")
        r.answer(AgentAnswer.Dismissed)
    }

    @Test
    fun anAllowJustBeforeTheToolLeftGrantsNothing() = runTest {
        val r = rig()
        val a = r.run()
        r.questions.answer(r.shown!!.id, AgentAnswer.Allowed)
        r.gate.toolLeft("claude-code")
        runCurrent()
        assertEquals(released, a.await())
        r.run()
        assertNotNull(r.shown)
        r.answer(AgentAnswer.Dismissed)
    }

    @Test
    fun accessOffEndsEveryQuestionAndNoWaitingOneShows() = runTest {
        val r = rig()
        val titles = mutableListOf<String?>()
        val watch = async(kotlinx.coroutines.Dispatchers.Unconfined) { r.questions.current.collect { titles += it?.title } }
        val calls = listOf(r.run(), r.create(), r.run("codex"), r.delete("gemini-cli"))
        r.gate.accessOff()
        runCurrent()
        calls.forEach { assertEquals(released, it.await()) }
        assertEquals(listOf(null, "Claude Code: emulators_run x", null), titles)
        watch.cancel()
    }

    @Test
    fun aSwitchTurnedOffWhileTheQuestionIsOpenRefusesTheAllow() = runTest {
        val r = rig()
        val a = r.run()
        r.level(AgentSwitch.EmulatorsRun, ChangeLevel.Off)
        r.answer(AgentAnswer.Allowed)
        assertEquals(released, a.await())
        r.level(AgentSwitch.EmulatorsRun, ChangeLevel.Ask)
        r.run()
        assertNotNull(r.shown, "nothing was granted")
        r.settings = r.settings.copy(enabled = false)
        r.answer(AgentAnswer.Allowed)
        r.settings = r.settings.copy(enabled = true)
        r.run()
        assertNotNull(r.shown, "nor with access off")
        r.answer(AgentAnswer.Dismissed)
    }

    @Test
    fun aSwitchTurnedOffWhileACallWaitsNeverShowsIt() = runTest {
        val r = rig()
        r.run("codex")
        val a = r.create()
        r.level(AgentSwitch.EmulatorsCreate, ChangeLevel.Off)
        r.answer(AgentAnswer.Dismissed)
        assertNull(r.shown)
        assertEquals(released, a.await())
    }

    @Test
    fun offThenOnAgainEndsTheGrantAndTheOpenQuestion() = runTest {
        val r = rig()
        val flow = MutableStateFlow(r.settings)
        fun set(s: AgentSettings) {
            r.settings = s
            flow.value = s
        }
        val job = followAgentSettings(flow, r.gate)
        val ask = r.settings
        r.run()
        r.answer(AgentAnswer.Allowed)
        val create = r.create()
        val id = r.shown!!.id
        // No coroutine runs between Off and Ask: neither may be missed.
        set(ask.withLevel(AgentSwitch.EmulatorsRun, ChangeLevel.Off))
        set(ask)
        runCurrent()
        assertEquals(id, r.shown?.id, "another switch's question stays")
        set(ask.withLevel(AgentSwitch.EmulatorsCreate, ChangeLevel.Off))
        set(ask)
        r.questions.answer(id, AgentAnswer.Allowed)
        runCurrent()
        assertEquals(released, create.await())
        r.run()
        assertNotNull(r.shown, "the grant is gone")
        r.answer(AgentAnswer.Allowed)
        set(ask.copy(enabled = false))
        set(ask)
        r.run()
        assertNotNull(r.shown, "and with access off and on")
        r.answer(AgentAnswer.Dismissed)
        job.cancel()
    }

    @Test
    fun allowThenAskAgainEndsTheGrantButNotTheOpenQuestion() = runTest {
        val r = rig()
        val flow = MutableStateFlow(r.settings)
        fun run(level: ChangeLevel) {
            r.level(AgentSwitch.EmulatorsRun, level)
            flow.value = r.settings
        }
        val job = followAgentSettings(flow, r.gate)
        r.run()
        r.answer(AgentAnswer.Allowed)
        val codex = r.run("codex")
        run(ChangeLevel.Allow)
        runCurrent()
        assertFalse(codex.isCompleted, "its question stays")
        assertEquals(Gate.Allowed, r.run().await())
        r.answer(AgentAnswer.Allowed)
        assertEquals(Gate.Allowed, codex.await())
        run(ChangeLevel.Ask)
        for (tool in listOf("claude-code", "codex")) {
            r.run(tool)
            assertNotNull(r.shown, "$tool is asked about again")
            r.answer(AgentAnswer.Dismissed)
        }
        job.cancel()
    }

    @Test
    fun oneToolHasOneQuestionAndOthersGetTheirTurn() = runTest {
        val r = rig()
        repeat(3) { r.create(name = "$it") }
        val codex = r.create("codex")
        r.answer(AgentAnswer.Dismissed)
        assertEquals("Codex: emulators_create x", r.shown?.title, "before the first tool's queue")
        r.answer(AgentAnswer.Allowed)
        assertEquals(Gate.Allowed, codex.await())
        assertEquals("Claude Code: emulators_create 1", r.shown?.title)
        repeat(2) { r.answer(AgentAnswer.Dismissed) }
        assertNull(r.shown)
    }

    @Test
    fun aWaitingCallUsesTheGrantItsToolJustGot() = runTest {
        val r = rig()
        val calls = List(3) { r.run(name = "$it") }
        r.answer(AgentAnswer.Allowed)
        calls.forEach { assertEquals(Gate.Allowed, it.await()) }
        assertNull(r.shown)
    }

    @Test
    fun aCanceledCallTakesItsQuestionAway() = runTest {
        val r = rig()
        val shown = r.create(name = "1")
        val waiting = r.create(name = "2")
        val last = r.create(name = "3")
        waiting.cancel()
        shown.cancel()
        runCurrent()
        assertEquals("Claude Code: emulators_create 3", r.shown?.title)
        r.answer(AgentAnswer.Allowed)
        assertEquals(Gate.Allowed, last.await())
    }
}
