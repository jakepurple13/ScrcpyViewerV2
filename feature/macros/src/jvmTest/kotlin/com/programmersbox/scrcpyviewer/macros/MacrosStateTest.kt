package com.programmersbox.scrcpyviewer.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.FakeStepInput
import com.programmersbox.scrcpyviewer.actions.macros.FakeTree
import com.programmersbox.scrcpyviewer.actions.macros.Key
import com.programmersbox.scrcpyviewer.actions.macros.MacroRunner
import com.programmersbox.scrcpyviewer.actions.macros.PlayResult
import com.programmersbox.scrcpyviewer.actions.macros.PlayTiming
import com.programmersbox.scrcpyviewer.actions.macros.Tap
import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.actions.macros.WaitFor
import com.programmersbox.scrcpyviewer.actions.macros.screen
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.Position
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MacrosStateTest {
    private val store = ActionStore(Files.createTempDirectory("macros").resolve("actions.json"))
    private val sent = MutableSharedFlow<ControlMessage>(extraBufferCapacity = 64)
    private val input = FakeStepInput()
    private var session: (String) -> com.programmersbox.scrcpyviewer.actions.macros.StepInput? = { input }
    private val runner = MacroRunner({ session(it) }, { _, _ -> "" })

    private fun TestScope.state() = MacrosState(
        "s", store, runner,
        recordSource = {
            RecordSource(sent, { 1L }, { IntSize(540, 1170) }, { IntSize(1080, 2340) }, FakeTree(screen()), "s", false, false)
        },
        scope = backgroundScope, clock = { testScheduler.currentTime },
    )

    private suspend fun tap() {
        sent.emit(ControlMessage.InjectTouch(0, -1, Position(270, 500, 540, 1170), 1f, 0, 0))
        sent.emit(ControlMessage.InjectTouch(1, -1, Position(270, 500, 540, 1170), 0f, 0, 0))
    }

    private fun macro(vararg steps: com.programmersbox.scrcpyviewer.actions.macros.MacroStep, id: String = "m1", name: String = "Mine") =
        StepsAction(id, name, steps = steps.toList(), timing = PlayTiming.KeepMyTiming)

    @Test
    fun firstTimeThenLibrary() = runTest {
        val s = state(); runCurrent()
        assertEquals(MacrosScreen.FirstTime, s.screen.value)
        store.upsert(macro(Key(4))); runCurrent()
        assertEquals(MacrosScreen.Library, s.screen.value)
    }

    @Test
    fun recordStopReview() = runTest {
        val s = state(); runCurrent()
        s.record(); runCurrent()
        assertIs<MacrosScreen.Recording>(s.screen.value)
        advanceTimeBy(1_100)
        tap(); runCurrent()
        s.stopRecording(); runCurrent()
        val review = assertIs<MacrosScreen.Review>(s.screen.value)
        assertEquals(null, review.draft.id)
        assertEquals("Macro 1", review.draft.name)
        assertEquals(PlayTiming.WaitForScreen, review.draft.timing)
        assertIs<Tap>(review.draft.steps.single())
    }

    @Test
    fun emptyRecordingGoesBack() = runTest {
        val s = state(); runCurrent()
        s.record(); runCurrent()
        s.stopRecording(); runCurrent()
        assertEquals(MacrosScreen.FirstTime, s.screen.value)
    }

    @Test
    fun saveRenamesTakenName() = runTest {
        store.upsert(RunOnceAction("r", "Macro 1", command = "ls"))
        val s = state(); runCurrent()
        s.record(); runCurrent(); advanceTimeBy(1_100); tap(); runCurrent()
        s.stopRecording(); runCurrent()
        val draft = assertIs<MacrosScreen.Review>(s.screen.value).draft
        s.updateDraft(draft.copy(name = "Macro 1"))
        s.save(); runCurrent()
        assertEquals(listOf("Macro 1 (2)"), store.actions.value.filterIsInstance<StepsAction>().map { it.name })
        assertEquals(MacrosScreen.Library, s.screen.value)
    }

    @Test
    fun editDeleteSave() = runTest {
        store.upsert(macro(Key(4), Key(3)))
        val s = state(); runCurrent()
        s.edit("m1"); runCurrent()
        s.deleteStep(0)
        s.save(); runCurrent()
        val saved = store.actions.value.single() as StepsAction
        assertEquals("m1", saved.id)
        assertEquals("Mine", saved.name)
        assertEquals(listOf(Key(3)), saved.steps)
    }

    @Test
    fun playReportsProgressAndResult() = runTest {
        store.upsert(macro(WaitFor(1000), WaitFor(1000)))
        val s = state(); runCurrent()
        s.play("m1"); runCurrent()
        assertEquals(1, assertIs<MacrosScreen.Playing>(s.screen.value).step)
        advanceTimeBy(1_100)
        assertEquals(2, assertIs<MacrosScreen.Playing>(s.screen.value).step)
        advanceTimeBy(1_000); runCurrent()
        assertEquals(MacrosScreen.Library, s.screen.value)
        assertEquals(PlayResult.Done, s.lastResult.value)
    }

    @Test
    fun stopCancelsPlay() = runTest {
        store.upsert(macro(WaitFor(10_000), Key(4)))
        val s = state(); runCurrent()
        s.play("m1"); runCurrent()
        advanceTimeBy(500)
        s.stop(); runCurrent()
        advanceTimeBy(20_000)
        assertEquals(MacrosScreen.Library, s.screen.value)
        assertNull(s.lastResult.value)
        assertTrue("key 4" !in input.calls)
    }

    @Test
    fun minimizeStopsRecordingIntoReview() = runTest {
        val s = state(); runCurrent()
        s.record(); runCurrent(); advanceTimeBy(1_100); tap(); runCurrent()
        s.onMinimized(); runCurrent()
        assertIs<MacrosScreen.Review>(s.screen.value)
    }

    @Test
    fun adbWarningNamesSteps() = runTest {
        session = { null }
        store.upsert(macro(Type("ok"), Type("👋")))
        store.upsert(macro(Type("é"), Key(4), Type("👋"), id = "m2", name = "Two"))
        val s = state(); runCurrent()
        assertEquals("Step 2 has text adb can't type. Open the mirror window to play it.", s.adbWarning("m1"))
        assertEquals("Steps 1 and 3 have text adb can't type. Open the mirror window to play them.", s.adbWarning("m2"))
        session = { input }
        assertNull(s.adbWarning("m1"))
    }

    @Test
    fun recordingIgnoresARunnerPlayInThisWindow() = runTest {
        val s = state(); runCurrent()
        s.record(); runCurrent(); advanceTimeBy(1_100)
        val play = backgroundScope.launch { runner.play("s", listOf(WaitFor(2_000)), PlayTiming.KeepMyTiming) }
        runCurrent()
        tap(); runCurrent()
        advanceTimeBy(2_500); play.join()
        tap(); runCurrent()
        s.stopRecording(); runCurrent()
        assertEquals(1, assertIs<MacrosScreen.Review>(s.screen.value).draft.steps.size)
    }

    @Test
    fun playErrorReturnsToLibrary() = runTest {
        session = { error("boom") }
        store.upsert(macro(Key(4)))
        val s = state(); runCurrent()
        s.play("m1"); runCurrent()
        assertEquals(MacrosScreen.Library, s.screen.value)
        assertEquals(PlayResult.Failed(1, "Step 1: couldn't reach the phone (boom)"), s.lastResult.value)
        s.dismissResult()
        assertNull(s.lastResult.value)
    }

    @Test
    fun recordStepAgainReplacesThatStep() = runTest {
        val first = Tap(com.programmersbox.scrcpyviewer.actions.macros.Point(0.1f, 0.1f), com.programmersbox.scrcpyviewer.actions.macros.StepTarget(text = "A"))
        store.upsert(macro(first, Tap(com.programmersbox.scrcpyviewer.actions.macros.Point(0.9f, 0.9f)), Key(4)))
        val s = state(); runCurrent()
        s.edit("m1"); runCurrent()
        s.recordStepAgain(1); runCurrent()
        assertIs<MacrosScreen.Recording>(s.screen.value)
        advanceTimeBy(1_100); tap(); runCurrent()
        val d = assertIs<MacrosScreen.Review>(s.screen.value).draft
        assertEquals("m1", d.id)
        assertEquals(3, d.steps.size)
        assertEquals(first, d.steps[0])
        assertEquals(0.5f, assertIs<Tap>(d.steps[1]).at.x)
        assertEquals(Key(4), d.steps[2])
    }

    @Test
    fun blankWaitBlocksSave() = runTest {
        store.upsert(macro(Key(4)))
        val s = state(); runCurrent()
        s.edit("m1"); runCurrent()
        s.addWaitAfter(0); runCurrent()
        assertEquals(com.programmersbox.scrcpyviewer.actions.macros.WaitForText("", 10_000), assertIs<MacrosScreen.Review>(s.screen.value).draft.steps[1])
        assertEquals(false, s.canSave)
        s.setWaitUntilText(1, false)
        s.setWaitTime(1, 3_000); runCurrent()
        assertEquals(WaitFor(3_000), assertIs<MacrosScreen.Review>(s.screen.value).draft.steps[1])
        assertEquals(true, s.canSave)
    }

    @Test
    fun elapsedTicks() = runTest {
        val s = state(); runCurrent()
        s.record(); runCurrent()
        advanceTimeBy(2_500)
        assertEquals(2_000, s.elapsedMs.value)
    }

    @Test
    fun recordStepAgainWaitsForATapNotTyping() = runTest {
        store.upsert(macro(Key(4), Tap(com.programmersbox.scrcpyviewer.actions.macros.Point(0.9f, 0.9f)), Key(3)))
        val s = state(); runCurrent()
        s.edit("m1"); runCurrent()
        s.recordStepAgain(1); runCurrent()
        advanceTimeBy(1_100)
        // "h" typed first: it isn't the step being replaced, so the recording goes on.
        sent.emit(ControlMessage.InjectKeycode(0, 36, 0, 0))
        sent.emit(ControlMessage.InjectKeycode(1, 36, 0, 0))
        runCurrent()
        assertIs<MacrosScreen.Recording>(s.screen.value)
        tap(); runCurrent()
        val d = assertIs<MacrosScreen.Review>(s.screen.value).draft
        assertEquals(3, d.steps.size)
        assertIs<Tap>(d.steps[1])
        assertEquals(Key(3), d.steps[2])
    }

    @Test
    fun waitForTextTimesOutNoSoonerThanASecond() = runTest {
        store.upsert(macro(Key(4)))
        val s = state(); runCurrent()
        s.edit("m1"); runCurrent()
        s.addWaitAfter(0)
        s.setWaitTime(1, 0); runCurrent()
        assertEquals(1_000, assertIs<com.programmersbox.scrcpyviewer.actions.macros.WaitForText>(assertIs<MacrosScreen.Review>(s.screen.value).draft.steps[1]).timeoutMs)
    }

    @Test
    fun stepKeysStayWithTheirSteps() = runTest {
        store.upsert(macro(Key(4), Key(3)))
        val s = state(); runCurrent()
        s.edit("m1"); runCurrent()
        val before = assertIs<MacrosScreen.Review>(s.screen.value).draft.stepKeys
        assertEquals(2, before.toSet().size)
        s.addWaitAfter(0); runCurrent()
        val added = assertIs<MacrosScreen.Review>(s.screen.value).draft.stepKeys
        assertEquals(listOf(before[0], added[1], before[1]), added)
        assertTrue(added[1] !in before, "a new step gets a new key")
        s.deleteStep(0); runCurrent()
        assertEquals(listOf(added[1], before[1]), assertIs<MacrosScreen.Review>(s.screen.value).draft.stepKeys)
        s.rename("Renamed"); runCurrent()
        val d = assertIs<MacrosScreen.Review>(s.screen.value).draft
        assertEquals("Renamed", d.name)
        assertEquals(2, d.steps.size, "a rename keeps the delete")
    }

    @Test
    fun textLeftOutAsksThenPlays() = runTest {
        store.upsert(macro(Key(4), Type(null)))
        val s = state(); runCurrent()
        assertTrue(s.needsText("m1"))
        s.play("m1"); runCurrent()
        val ask = assertIs<MacrosScreen.AskText>(s.screen.value)
        assertEquals(listOf(2), ask.steps)
        assertTrue(input.calls.isEmpty(), "nothing played yet")
        s.cancelAskText(); runCurrent()
        assertEquals(MacrosScreen.Library, s.screen.value)
        s.play("m1"); runCurrent()
        s.playWithTexts(mapOf(2 to "pw")); runCurrent()
        advanceTimeBy(30_000); runCurrent()
        assertEquals(PlayResult.Done, s.lastResult.value)
        assertTrue("type pw" in input.calls, "${input.calls}")
    }

    @Test
    fun exportThenImportRoundTrip() = runTest {
        store.upsert(macro(Type("hunter2"), Key(4)))
        val s = state(); runCurrent()
        val file = s.exportJson(listOf("m1"), leaveTypedTextOut = true)
        assertTrue("hunter2" !in file, file)
        s.beginImport(file)
        val import = assertNotNull(s.import.value)
        assertEquals(com.programmersbox.scrcpyviewer.presets.ConflictChoice.Replace, import.items.single().choice)
        assertEquals("Imported 1 macro", s.confirmImport())
        assertNull(s.import.value)
        assertEquals(Type(null), assertIs<StepsAction>(store.actions.value.single()).steps[0])
    }

    @Test
    fun importCountsMacrosAndQuickActions() = runTest {
        val s = state(); runCurrent()
        s.beginImport(com.programmersbox.scrcpyviewer.actions.ActionCodec.encode(listOf(
            macro(Key(4), id = "a", name = "A"), macro(Key(3), id = "b", name = "B"), RunOnceAction("q", "Reboot", command = "reboot"),
        )))
        assertEquals("Imported 2 macros and 1 quick action", s.confirmImport())
    }

    @Test
    fun setWaitTimeClampsAPause() = runTest {
        store.upsert(macro(WaitFor(1_000)))
        val s = state(); runCurrent()
        s.edit("m1"); runCurrent()
        s.setWaitTime(0, 900_000); runCurrent()
        assertEquals(WaitFor(com.programmersbox.scrcpyviewer.actions.macros.MAX_WAIT_MS), assertIs<MacrosScreen.Review>(s.screen.value).draft.steps[0])
    }

    @Test
    fun reviewOpensADraftFromIdleAndFromPlaying() = runTest {
        val s = state(); runCurrent()
        s.review("Repro", listOf(Key(4)))
        runCurrent()
        val r = s.screen.value as MacrosScreen.Review
        assertEquals("Repro" to listOf<com.programmersbox.scrcpyviewer.actions.macros.MacroStep>(Key(4)), r.draft.name to r.draft.steps)
        s.review("Again", listOf(Key(3)))
        runCurrent()
        assertEquals("Again", (s.screen.value as MacrosScreen.Review).draft.name)
    }
}
