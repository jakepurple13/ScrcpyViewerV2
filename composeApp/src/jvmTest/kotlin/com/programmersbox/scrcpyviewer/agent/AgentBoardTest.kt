package com.programmersbox.scrcpyviewer.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class AgentBoardTest {
    private val agents = MutableStateFlow<List<AgentSession>>(emptyList())
    private val background = MutableStateFlow<Map<String, BackgroundSession>>(emptyMap())
    private var now = 1_000L

    private val shows = object : Notifier {
        override fun show(notice: Notice): (() -> Unit)? = {}
    }

    private fun session(serial: String) = BackgroundSession(serial, { "Phone $serial" }, shows, {})

    private fun board(scope: CoroutineScope, windowActivity: (String) -> Flow<SessionActivity> = { emptyFlow() }) =
        AgentBoard(agents, background, windowActivity, { "Phone $it" }, scope) { now++ }

    @Test
    fun aStartAddsARowAndAnEndRemovesIt() = runTest(UnconfinedTestDispatcher()) {
        val board = board(backgroundScope)
        board.started("a", "claude-code", false)
        board.started("b", "codex", true)
        val rows = board.state.value.controlling
        assertEquals(listOf("b", "a"), rows.map { it.serial })
        assertEquals("Phone a", rows[1].phone)
        assertEquals("Claude Code", rows[1].agent)
        assertEquals("claude-code", rows[1].tool)
        board.ended("b", "codex", ControlEnd.TakenBack)
        assertEquals(listOf("a"), board.state.value.controlling.map { it.serial })
    }

    @Test
    fun rowsSayWindowOrBackgroundAndFollowShowWindow() = runTest(UnconfinedTestDispatcher()) {
        background.value = mapOf("a" to session("a"))
        val board = board(backgroundScope)
        board.started("a", "claude-code", false)
        board.started("b", "claude-code", false)
        assertEquals(RunMode.Window, board.state.value.controlling.first { it.serial == "b" }.mode)
        assertEquals(RunMode.Background, board.state.value.controlling.first { it.serial == "a" }.mode)
        background.value = emptyMap()
        assertEquals(RunMode.Window, board.state.value.controlling.first { it.serial == "a" }.mode)
    }

    @Test
    fun lastActionAndRecordingFollowTheSession() = runTest(UnconfinedTestDispatcher()) {
        val s = session("a")
        background.value = mapOf("a" to s)
        val board = board(backgroundScope)
        board.started("a", "claude-code", false)
        assertNull(board.state.value.controlling.single().lastAction)
        s.noteAgentCall("claude-code", "tap")
        s.noteAgentRecording("claude-code", 500L)
        val row = board.state.value.controlling.single()
        assertEquals("tap", row.lastAction)
        assertEquals(500L, row.recordingSince)
        s.noteAgentRecording("claude-code", null)
        assertNull(board.state.value.controlling.single().recordingSince)
    }

    @Test
    fun windowRowsReadTheWindowActivity() = runTest(UnconfinedTestDispatcher()) {
        val activity = MutableStateFlow(SessionActivity())
        val board = board(backgroundScope) { activity }
        board.started("w", "codex", false)
        activity.value = SessionActivity(lastAction = mapOf("codex" to "swipe"), recording = AgentRecordingNote("codex", 9L))
        val row = board.state.value.controlling.single()
        assertEquals("swipe", row.lastAction)
        assertEquals(9L, row.recordingSince)
    }

    @Test
    fun connectedListsSessionsByConnectTime() = runTest(UnconfinedTestDispatcher()) {
        val board = board(backgroundScope)
        agents.value = listOf(
            AgentSession("1", "codex", Instant.ofEpochSecond(10), null),
            AgentSession("2", "claude-code", Instant.ofEpochSecond(30), null),
            AgentSession("3", "grok", Instant.ofEpochSecond(20), null),
        )
        assertEquals(listOf("2", "3", "1"), board.state.value.connected.map { it.id })
    }

    @Test
    fun askingHoldsSerialsWithAnOpenBackgroundQuestion() = runTest(UnconfinedTestDispatcher()) {
        val a = session("a")
        val b = session("b")
        background.value = mapOf("a" to a, "b" to b)
        val board = board(backgroundScope)
        assertEquals(emptySet(), board.state.value.asking)
        val question = launch { a.askAgentChange("claude-code", "tap", null) }
        assertEquals(setOf("a"), board.state.value.asking)
        a.ended()
        question.join()
        assertEquals(emptySet(), board.state.value.asking)
    }

    @Test
    fun aQuestionShowsAWaitingRowWithItsAgent() = runTest(UnconfinedTestDispatcher()) {
        val a = session("a")
        background.value = mapOf("a" to a)
        val board = board(backgroundScope)
        val question = launch { a.askAgentChange("Claude Code", "tap", null) }
        assertEquals(
            listOf(ControlRow("a", "Phone a", "Claude Code", "Claude Code", RunMode.Background, null, null, RowKind.Asking)),
            board.state.value.waiting,
        )
        assertEquals(emptyList(), board.state.value.idle, "a phone that is asking is not idle")
        assertEquals(emptyList(), board.state.value.controlling)
        a.ended()
        question.join()
        assertEquals(emptyList(), board.state.value.waiting)
    }

    @Test
    fun aBackgroundSessionNoAgentControlsIsAnIdleRow() = runTest(UnconfinedTestDispatcher()) {
        val a = session("a")
        background.value = mapOf("a" to a)
        val board = board(backgroundScope)
        assertEquals(
            listOf(ControlRow("a", "Phone a", "", "No agent", RunMode.Background, null, null, RowKind.NoAgent)),
            board.state.value.idle,
        )
        board.started("a", "claude-code", false)
        assertEquals(emptyList(), board.state.value.idle)
        assertEquals(listOf("a"), board.state.value.controlling.map { it.serial })
        board.ended("a", "claude-code", ControlEnd.ModeChanged)
        assertEquals(listOf("a"), board.state.value.idle.map { it.serial }, "control ended but the session runs on")
        // A window's phone with no agent is the user's: no row.
        board.started("w", "codex", false)
        board.ended("w", "codex", ControlEnd.TakenBack)
        assertEquals(listOf("a"), board.state.value.idle.map { it.serial })
        background.value = emptyMap()
        assertEquals(emptyList(), board.state.value.idle)
    }

    @Test
    fun aWindowThatRegistersAfterTheStartFillsTheRow() = runTest(UnconfinedTestDispatcher()) {
        val controllers = MutableStateFlow<Map<String, MutableStateFlow<SessionActivity>>>(emptyMap())
        val board = board(backgroundScope, windowActivityFrom(controllers) { it })
        board.started("w", "codex", false)
        assertNull(board.state.value.controlling.single().lastAction)
        val activity = MutableStateFlow(SessionActivity(lastAction = mapOf("codex" to "tap")))
        controllers.value = mapOf("w" to activity)
        assertEquals("tap", board.state.value.controlling.single().lastAction)
        controllers.value = emptyMap()
        assertNull(board.state.value.controlling.single().lastAction)
    }

    @Test
    fun anActivityWrittenFromAnotherThreadReachesTheRow() = kotlinx.coroutines.runBlocking {
        val activity = MutableStateFlow(SessionActivity())
        val scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val board = board(scope, windowActivityFrom(MutableStateFlow(mapOf("w" to activity))) { it })
        board.started("w", "codex", false)
        Thread { activity.value = SessionActivity(lastAction = mapOf("codex" to "swipe")) }.start()
        val row = kotlinx.coroutines.withTimeout(5_000) {
            board.state.first { it.controlling.singleOrNull()?.lastAction != null }
        }
        assertEquals("swipe", row.controlling.single().lastAction)
        scope.cancel()
    }

    @Test
    fun aThrowingListenerDoesNotStarveTheOther() {
        val seen = mutableListOf<String>()
        val bad = object : ControlEvents {
            override fun started(serial: String, tool: String, askedUser: Boolean) = error("boom")
            override fun ended(serial: String, tool: String, end: ControlEnd) = error("boom")
        }
        val good = object : ControlEvents {
            override fun started(serial: String, tool: String, askedUser: Boolean) { seen += "start" }
            override fun ended(serial: String, tool: String, end: ControlEnd) { seen += "end" }
        }
        (bad + good).started("a", "t", false)
        (bad + good).ended("a", "t", ControlEnd.TakenBack)
        assertEquals(listOf("start", "end"), seen)
    }
}
