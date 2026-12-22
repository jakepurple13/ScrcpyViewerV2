package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.FakeStepInput
import com.programmersbox.scrcpyviewer.actions.macros.FakeTree
import com.programmersbox.scrcpyviewer.actions.macros.Key
import com.programmersbox.scrcpyviewer.actions.macros.MacroRunner
import com.programmersbox.scrcpyviewer.actions.macros.PlayTiming
import com.programmersbox.scrcpyviewer.actions.macros.WaitFor
import com.programmersbox.scrcpyviewer.actions.macros.screen
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.macros.MacrosScreen
import com.programmersbox.scrcpyviewer.macros.MacrosState
import com.programmersbox.scrcpyviewer.macros.RecordSource
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MacrosWiringTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = ActionStore(Files.createTempDirectory("macros-wiring").resolve("actions.json"))
    private val sent = MutableSharedFlow<ControlMessage>(extraBufferCapacity = 64)
    private val adb = object : AdbClient(adbPath = { error("no real adb in tests") }) {
        override suspend fun shell(serial: String, cmd: String): String = ""
    }

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun macros(control: Boolean = true) = MacrosState(
        "SER", store, MacroRunner({ FakeStepInput(viaSession = true) }, { _, _ -> "" }),
        recordSource = {
            RecordSource(sent, { 1L }, { IntSize(540, 1170) }, { IntSize(1080, 2340) }, FakeTree(screen()), "SER", false, false, controlEnabled = control)
        },
        scope = scope,
    )

    private val runMany = com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation()

    private fun quickActions(m: MacrosState) = QuickActions(
        DeviceQuickActions(adb, "SER"), scope, serial = "SER", store = store, runner = ShellRunner(adb, "SER"),
        console = null, memory = QuickActionsMemory(), macros = m, runMany = runMany,
    ) {}

    private fun until(what: String, cond: () -> Boolean) = runBlocking {
        withTimeout(5_000) { while (!cond()) delay(10) }
    }

    @Test
    fun shortcutOpensMacrosAndRecords() {
        val m = macros()
        val qa = quickActions(m)
        assertFalse(qa.uiState.open)
        qa.onEvent(QuickActionEvent.RecordMacro)
        assertTrue(qa.uiState.open)
        assertEquals(SheetTab.Macros, qa.uiState.tab)
        until("recording") { m.screen.value is MacrosScreen.Recording }
        qa.onEvent(QuickActionEvent.RecordMacro)
        // No steps: back where it was.
        until("stopped") { m.screen.value !is MacrosScreen.Recording }
    }

    @Test
    fun viewOnlyShortcutExplains() {
        val m = macros(control = false)
        val qa = quickActions(m)
        qa.onEvent(QuickActionEvent.RecordMacro)
        assertEquals(SheetTab.Macros, qa.uiState.tab)
        runBlocking { delay(200) }
        assertEquals(MacrosScreen.FirstTime, m.screen.value)
        assertEquals("This window is view only, so there's nothing to record.", m.cantRecord)
    }

    @Test
    fun tileWhileRecordingDoesNothing() {
        store.upsert(StepsAction("m1", "Back", steps = listOf(WaitFor(500), Key(4)), timing = PlayTiming.KeepMyTiming))
        val m = macros()
        val qa = quickActions(m)
        until("library") { m.screen.value == MacrosScreen.Library }
        m.record()
        until("recording") { m.screen.value is MacrosScreen.Recording }
        qa.onEvent(QuickActionEvent.RunCustom("m1", fromChip = false))
        runBlocking { delay(100) }
        assertIs<MacrosScreen.Recording>(m.screen.value)
        m.stopRecording()
        until("library") { m.screen.value == MacrosScreen.Library }
        val before = qa.uiState.tab
        qa.onEvent(QuickActionEvent.RunCustom("m1", fromChip = false))
        until("playing") { m.screen.value is MacrosScreen.Playing }
        assertEquals(before, qa.uiState.tab)
    }

    @Test
    fun escCancelsTheTextPrompt() {
        store.upsert(StepsAction("m2", "Login", steps = listOf(com.programmersbox.scrcpyviewer.actions.macros.Type(null)), timing = PlayTiming.KeepMyTiming))
        val m = macros()
        val qa = quickActions(m)
        until("library") { m.screen.value == MacrosScreen.Library }
        m.play("m2")
        until("asking") { m.screen.value is MacrosScreen.AskText }
        assertTrue(qa.onEscape())
        until("library again") { m.screen.value == MacrosScreen.Library }
    }

    @Test
    fun escStopsOnlyAPlay() {
        store.upsert(StepsAction("m1", "Wait", steps = listOf(WaitFor(5_000)), timing = PlayTiming.KeepMyTiming))
        val m = macros()
        val qa = quickActions(m)
        until("library") { m.screen.value == MacrosScreen.Library }
        assertFalse(qa.onEscape())
        m.play("m1")
        until("playing") { m.screen.value is MacrosScreen.Playing }
        assertTrue(qa.onEscape())
        until("stopped") { m.screen.value == MacrosScreen.Library }
    }

    @Test
    fun minimizeEndsRecordingInReview() {
        val m = macros()
        val qa = quickActions(m)
        m.record()
        until("recording") { m.screen.value is MacrosScreen.Recording }
        runBlocking {
            delay(200)
            sent.emit(ControlMessage.InjectKeycode(0, 4, 0, 0))
        }
        until("a step") { (m.screen.value as? MacrosScreen.Recording)?.recording?.steps?.value?.isNotEmpty() == true }
        qa.onMinimized(true)
        until("review") { m.screen.value is MacrosScreen.Review }
    }

    @Test
    fun sessionDropEndsRecordingInReview() {
        val m = macros()
        val qa = quickActions(m)
        m.record()
        until("recording") { m.screen.value is MacrosScreen.Recording }
        runBlocking {
            delay(200)
            sent.emit(ControlMessage.InjectKeycode(0, 4, 0, 0))
        }
        until("a step") { (m.screen.value as? MacrosScreen.Recording)?.recording?.steps?.value?.isNotEmpty() == true }
        qa.onSessionStatus(SessionStatus.Disconnected)
        until("review") { m.screen.value is MacrosScreen.Review }
    }

    @Test
    fun tileWithTextLeftOutOpensTheTab() {
        store.upsert(com.programmersbox.scrcpyviewer.actions.StepsAction("m", "Log in", steps = listOf(com.programmersbox.scrcpyviewer.actions.macros.Type(null))))
        val m = macros()
        val qa = quickActions(m)
        until("library") { m.screen.value == MacrosScreen.Library }
        qa.onEvent(QuickActionEvent.RunCustom("m"))
        until("ask") { m.screen.value is MacrosScreen.AskText }
        assertTrue(qa.uiState.open)
        assertEquals(SheetTab.Macros, qa.uiState.tab)
    }

    @Test
    fun playOnManyOpensMany() = runBlocking {
        val qa = quickActions(macros())
        val got = async(Dispatchers.Default) { withTimeout(5_000) { runMany.requests.first() } }
        delay(50)
        qa.playOnMany("m")
        assertEquals(
            com.programmersbox.scrcpyviewer.ui.navigation.RunManyRequest(listOf("SER"), com.programmersbox.scrcpyviewer.ui.navigation.RunMode.Action, actionId = "m"),
            got.await(),
        )
    }
}
