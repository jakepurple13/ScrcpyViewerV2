package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * AI agents' watch lists (MCP agent access, task 2): each tool's apps join the views' apps in what is captured, and
 * an agent never changes the user's views or ends a capture the user started.
 */
class AgentWatchTest {
    private val scopes = CopyOnWriteArrayList<CoroutineScope>()

    @AfterTest
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private class Rig(
        val controller: NetworkController,
        val capture: FakeCapture,
        val registry: CaptureRegistry,
        val notes: List<String>,
        val telemetry: FakeTelemetry,
    )

    private fun TestScope.rig(autoStart: Boolean = false): Rig {
        lateinit var capture: FakeCapture
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
        val registry = CaptureRegistry(scope)
        val notes = CopyOnWriteArrayList<String>()
        val telemetry = FakeTelemetry()
        val controller = NetworkController(
            serial = "serial",
            installer = FakeInstaller(),
            // com.a = 10_001, com.b = 10_002, com.c = 10_003
            setup = FakeSetup(),
            sessionFactory = { sink -> FakeCapture(sink).also { capture = it } },
            probe = FakeProbe(),
            apps = { listOf(app("com.user").copy(debuggable = true)) },
            parentScope = scope,
            registry = registry,
            notify = { notes += it },
            telemetry = telemetry,
            autoStart = autoStart,
            saveAutoStart = {},
            io = EmptyCoroutineContext,
            computerName = { "Studio" },
        )
        runCurrent()
        return Rig(controller, capture, registry, notes, telemetry)
    }

    private fun TestScope.flush() {
        advanceTimeBy(NetworkController.FLUSH_MS + 1)
        runCurrent()
    }

    @Test
    fun agentAppsStartCaptureWithoutTouchingViews() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.sheet.appFilter = setOf("com.a")
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        assertEquals(setOf("com.a", "com.b"), r.capture.starts.single().first)
        assertEquals(setOf("com.a", "com.b"), r.controller.watched())
        assertEquals("com.a", r.controller.sheet.app?.packageName)
        assertEquals(setOf("com.a"), r.controller.sheet.appFilter)
        assertEquals(mapOf("claude" to setOf("com.b")), r.controller.agentApps.value)
        assertFalse(r.controller.userStarted)
    }

    @Test
    fun agentStartNeverPicksAnAppForTheSheet() = runTest {
        val r = rig()
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        assertNull(r.controller.sheet.app)
        assertEquals(setOf("com.b"), r.capture.starts.single().first)
    }

    @Test
    fun agentAppsChangeWhatARunningCaptureWatches() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        assertEquals(setOf("com.a", "com.b"), r.capture.packageSets.last())
        assertEquals(1, r.capture.starts.size)
    }

    @Test
    fun removingOneToolKeepsTheOthersApps() = runTest {
        val r = rig()
        r.controller.setAgentApps("claude", setOf("com.a"))
        r.controller.setAgentApps("codex", setOf("com.b"))
        advanceUntilIdle()
        r.controller.removeAgent("claude")
        advanceUntilIdle()
        assertEquals(setOf("com.b"), r.controller.watched())
        assertEquals(setOf("com.b"), r.capture.packageSets.last())
        assertEquals(0, r.capture.stops)
        assertTrue(r.controller.session is SessionState.Watching)
        r.controller.removeAgent("codex")
        advanceUntilIdle()
        assertEquals(1, r.capture.stops, "nothing watched and the user didn't start it")
    }

    @Test
    fun removingAnAgentNeverStopsAUserStartedCapture() = runTest {
        val r = rig()
        r.controller.start()
        advanceUntilIdle()
        assertTrue(r.controller.userStarted)
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        r.controller.removeAgent("claude")
        advanceUntilIdle()
        assertEquals(0, r.capture.stops)
        assertTrue(r.controller.session is SessionState.Watching)
    }

    @Test
    fun anAgentKeepsCaptureWhenAViewStillWatches() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        r.controller.removeAgent("claude")
        advanceUntilIdle()
        assertEquals(0, r.capture.stops)
    }

    @Test
    fun startingByAnAgentKeepsTheViewsAppFilter() = runTest {
        val r = rig()
        r.controller.sheet.appFilter = setOf("com.c")
        r.controller.setAgentMode("claude", CaptureMode.All)
        advanceUntilIdle()
        assertEquals(setOf("com.c"), r.controller.sheet.appFilter)
        assertEquals(CaptureMode.All, r.capture.startModes.single())
    }

    @Test
    fun agentAllModeSkipsTheQuestionAndRestoresTheUsersMode() = runTest {
        val r = rig()
        r.controller.start()
        advanceUntilIdle()
        r.controller.setAgentMode("claude", CaptureMode.All)
        advanceUntilIdle()
        assertNull(r.controller.confirm)
        assertEquals(CaptureMode.All, r.controller.mode)
        r.controller.removeAgent("claude")
        advanceUntilIdle()
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertEquals(listOf(CaptureMode.All, CaptureMode.Picked), r.capture.modeSets)
    }

    @Test
    fun allModeStaysWhileAnotherToolHoldsIt() = runTest {
        val r = rig()
        r.controller.setAgentMode("claude", CaptureMode.All)
        r.controller.setAgentMode("codex", CaptureMode.All)
        advanceUntilIdle()
        r.controller.removeAgent("claude")
        advanceUntilIdle()
        assertEquals(CaptureMode.All, r.controller.mode)
        assertEquals(0, r.capture.stops)
        r.controller.removeAgent("codex")
        advanceUntilIdle()
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertEquals(1, r.capture.stops)
    }

    @Test
    fun agentAllModeOnAPhoneWithoutTheTunnelIsRefused() = runTest {
        val r = rig()
        r.capture.tunnelAvailable.value = false
        runCurrent()
        r.controller.setAgentMode("claude", CaptureMode.All)
        advanceUntilIdle()
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertTrue(r.capture.starts.isEmpty())
    }

    @Test
    fun userModeStillAsksFirst() = runTest {
        val r = rig()
        r.controller.requestMode(CaptureMode.All)
        assertEquals(NetConfirm.WholePhone("serial"), r.controller.confirm)
    }

    @Test
    fun pickedModeRecordsAgentApps() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        r.capture.onExchange(exchange(1, 10_001))
        r.capture.onExchange(exchange(2, 10_002))
        r.capture.onExchange(exchange(3, 10_003))
        flush()
        assertEquals(setOf("com.a", "com.b"), r.controller.appsSeen().map { it.pkg }.toSet())
        assertEquals(1, r.controller.unattributed)
    }

    @Test
    fun clearAgentRowsRemovesOnlyItsApps() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        r.capture.onExchange(exchange(1, 10_001))
        r.capture.onExchange(exchange(2, 10_002))
        r.capture.onExchange(exchange(3, 10_002))
        flush()
        assertEquals(2, r.controller.clearAgentRows("claude").removed)
        assertEquals(listOf(1L), r.controller.sheet.appRows.map { it.id })
        assertNull(r.controller.exchange(2))
        assertEquals(0, r.controller.clearAgentRows("nobody").removed)
    }

    @Test
    fun clearAgentRowsInAllModeWithoutAListTakesRowsSinceTheSwitch() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.capture.onExchange(exchange(1, 10_001))
        flush()
        r.controller.setAgentMode("claude", CaptureMode.All)
        advanceUntilIdle()
        r.capture.onExchange(exchange(2, 10_002))
        r.capture.onExchange(exchange(3, 10_003))
        flush()
        assertEquals(2, r.controller.clearAgentRows("claude").removed)
        assertEquals(listOf(1L), r.controller.sheet.appRows.map { it.id })
    }

    @Test
    fun clearAgentRowsKeepsItsAppsWhileTheUserWatchesAllApps() = runTest {
        val r = rig()
        r.controller.requestMode(CaptureMode.All)
        r.controller.confirmWholePhone()
        r.controller.start()
        advanceUntilIdle()
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        r.capture.onExchange(exchange(1, 10_001))
        r.capture.onExchange(exchange(2, 10_002))
        flush()
        val result = r.controller.clearAgentRows("claude")
        assertEquals(0, result.removed)
        assertTrue(result.kept)
        assertEquals(2L, result.lastId)
        assertEquals(setOf(1L, 2L), r.controller.sheet.appRows.map { it.id }.toSet())
    }

    @Test
    fun hidingTheTabKeepsAnAgentsCapture() = runTest {
        val r = rig(autoStart = true)
        r.controller.onTabVisible(true)
        advanceUntilIdle()
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        r.controller.onTabVisible(false)
        advanceUntilIdle()
        assertEquals(0, r.capture.stops)
    }

    @Test
    fun registryFindsTheController() = runTest {
        val r = rig()
        assertSame(r.controller, r.registry.controller("serial"))
        assertNull(r.registry.controller("other"))
    }

    @Test
    fun anAutoStartedCaptureStopsWhenTheLastAgentLeavesAHiddenTab() = runTest {
        val r = rig(autoStart = true)
        r.controller.onTabVisible(true)
        advanceUntilIdle()
        r.controller.setAgentApps("claude", setOf("com.b"))
        r.controller.onTabVisible(false)
        advanceUntilIdle()
        assertEquals(0, r.capture.stops)
        r.controller.removeAgent("claude")
        advanceUntilIdle()
        assertEquals(1, r.capture.stops)
        val stopped = r.telemetry.events.filterIsInstance<TelemetryEvent.NetworkCaptureStopped>().single()
        assertEquals("autostart", stopped.props()["reason"])
    }

    @Test
    fun anAgentsStopIsReportedAsAgent() = runTest {
        val r = rig()
        r.controller.setAgentApps("claude", setOf("com.b"))
        advanceUntilIdle()
        r.controller.removeAgent("claude")
        advanceUntilIdle()
        val stopped = r.telemetry.events.filterIsInstance<TelemetryEvent.NetworkCaptureStopped>().single()
        assertEquals("agent", stopped.props()["reason"])
    }

    @Test
    fun clearAfterTheUserLeftAllAppsKeepsRowsStoredSince() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.setAgentMode("claude", CaptureMode.All)
        advanceUntilIdle()
        r.capture.onExchange(exchange(1, 10_002))
        flush()
        r.controller.requestMode(CaptureMode.Picked)
        r.capture.onExchange(exchange(2, 10_001))
        flush()
        assertEquals(1, r.controller.clearAgentRows("claude").removed)
        assertNull(r.controller.exchange(1))
        assertEquals(listOf(2L), r.controller.sheet.appRows.map { it.id })
    }

    @Test
    fun aHoldTheUserEndedNoLongerKeepsAnAgentCapture() = runTest {
        val r = rig()
        r.controller.setAgentMode("claude", CaptureMode.All)
        advanceUntilIdle()
        r.controller.requestMode(CaptureMode.Picked)
        r.controller.setAgentApps("claude", emptySet())
        advanceUntilIdle()
        assertEquals(1, r.capture.stops, "nothing watched, no hold in effect, the agent started it")
    }

    @Test
    fun theUsersStopTakesBackAllApps() = runTest {
        val r = rig()
        r.controller.setAgentMode("claude", CaptureMode.All)
        advanceUntilIdle()
        r.controller.stop()
        advanceUntilIdle()
        assertEquals(CaptureMode.Picked, r.controller.mode)
        r.controller.start()
        advanceUntilIdle()
        assertEquals(CaptureMode.Picked, r.capture.startModes.last())
    }

    @Test
    fun agentCallsFromOtherThreadsWhileExchangesFlush() {
        val executor = Executors.newSingleThreadExecutor()
        val home = executor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + home)
        val notes = CopyOnWriteArrayList<String>()
        lateinit var capture: FakeCapture
        try {
            val controller = runBlocking(home) {
                NetworkController(
                    serial = "serial",
                    installer = FakeInstaller(),
                    setup = FakeSetup(),
                    sessionFactory = { sink -> FakeCapture(sink).also { capture = it } },
                    probe = FakeProbe(),
                    apps = { null },
                    parentScope = scope,
                    registry = CaptureRegistry(scope),
                    notify = { notes += it },
                    telemetry = FakeTelemetry(),
                    autoStart = false,
                    saveAutoStart = {},
                    io = EmptyCoroutineContext,
                    computerName = { "Studio" },
                    flushMs = 1,
                )
            }
            runBlocking {
                controller.setAgentApps("claude", setOf("com.a", "com.b", "com.c"))
                val feed = launch(Dispatchers.Default) {
                    var id = 0L
                    while (isActive) {
                        id++
                        capture.onExchange(exchange(id, 10_001 + (id % 3).toInt()))
                        if (id % 50 == 0L) delay(1)
                    }
                }
                coroutineScope {
                    repeat(8) { n ->
                        launch(Dispatchers.Default) {
                            val tool = "tool$n"
                            repeat(50) { i ->
                                controller.setAgentApps(tool, setOf(if (i % 2 == 0) "com.a" else "com.b"))
                                controller.clearAgentRows(tool)
                                if (i % 5 == 0) controller.setAgentMode(tool, CaptureMode.All)
                                if (i % 7 == 0) controller.setAgentMode(tool, CaptureMode.Picked)
                            }
                            controller.removeAgent(tool)
                        }
                    }
                }
                feed.cancelAndJoin()
            }
            assertEquals(mapOf("claude" to setOf("com.a", "com.b", "com.c")), runBlocking(home) { controller.agentApps.value })
            assertEquals(CaptureMode.Picked, runBlocking(home) { controller.mode })
            assertTrue(notes.isEmpty(), "no failure reported: $notes")
        } finally {
            scope.cancel()
            executor.shutdownNow()
        }
    }
}
