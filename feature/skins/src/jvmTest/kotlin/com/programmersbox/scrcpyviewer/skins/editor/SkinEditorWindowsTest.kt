package com.programmersbox.scrcpyviewer.skins.editor

import com.programmersbox.scrcpyviewer.skins.SkinId
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkinEditorWindowsTest {
    private val a = SkinId("a.json")
    private val b = SkinId("b.json")

    @Test
    fun openAddsOneEditor() {
        val w = SkinEditorWindows()
        w.open(a)
        assertEquals(listOf(a), w.open.value.map { it.id })
    }

    @Test
    fun reopenSameIdFocuses() = runTest {
        val w = SkinEditorWindows()
        val got = mutableListOf<SkinId>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { w.focusRequests.toList(got) }
        w.open(a)
        w.open(a)
        assertEquals(listOf(a), w.open.value.map { it.id })
        assertEquals(listOf(a), got)
        job.cancel()
    }

    @Test
    fun openWhileClosingMakesNewWindow() {
        val w = SkinEditorWindows()
        w.open(a)
        val first = w.open.value.single()
        w.closing(a)
        w.open(a)
        val second = w.open.value.single()
        assertEquals(a, second.id)
        assertTrue(second.cascade > first.cascade)
        // The old window finishing its close must not remove the new one.
        w.closed(first)
        assertEquals(listOf(second), w.open.value)
    }

    @Test
    fun closedRemovesOnlyThatWindow() {
        val w = SkinEditorWindows()
        w.open(a)
        w.open(b)
        w.closed(w.open.value.first { it.id == a })
        assertEquals(listOf(b), w.open.value.map { it.id })
    }

    @Test
    fun retargetSwapsIdKeepsCascade() {
        val w = SkinEditorWindows()
        w.open(a)
        val cascade = w.open.value.single().cascade
        w.retarget(a, b)
        assertEquals(listOf(OpenEditor(b, cascade)), w.open.value)
    }
    @Test
    fun unsavedFollowsReportsAndClose() {
        val w = SkinEditorWindows()
        w.open(a)
        val e = w.open.value.single()
        w.setUnsaved(e.cascade, true)
        assertEquals(setOf(e.cascade), w.unsaved.value)
        w.setUnsaved(e.cascade, false)
        assertEquals(emptySet(), w.unsaved.value)
        w.setUnsaved(e.cascade, true)
        w.closed(e)
        assertEquals(emptySet(), w.unsaved.value)
    }

    @Test
    fun firstUnsavedEditorPicksInWindowOrder() {
        val open = listOf(OpenEditor(a, 0), OpenEditor(b, 1))
        assertEquals(null, firstUnsavedEditor(open, emptySet()))
        assertEquals(open[1], firstUnsavedEditor(open, setOf(1)))
        assertEquals(open[0], firstUnsavedEditor(open, setOf(1, 0)))
        // A cascade no open window has doesn't count.
        assertEquals(null, firstUnsavedEditor(open, setOf(7)))
    }

    @Test
    fun quitWithNothingUnsavedProceedsAtOnce() {
        val w = SkinEditorWindows()
        w.open(a)
        var quits = 0
        w.requestQuit { quits++ }
        assertEquals(1, quits)
        assertEquals(null, w.quitAsk.value)
    }

    @Test
    fun quitAsksEachUnsavedEditorThenProceeds() {
        val w = SkinEditorWindows()
        w.open(a)
        w.open(b)
        val (ea, eb) = w.open.value
        w.setUnsaved(ea.cascade, true)
        w.setUnsaved(eb.cascade, true)
        var quits = 0
        w.requestQuit { quits++ }
        assertEquals(ea.cascade, w.quitAsk.value)
        assertEquals(0, quits)
        // Another quit while asking is ignored; an answer from an editor not asked too.
        w.requestQuit { quits += 10 }
        w.quitAnswered(eb.cascade, keepGoing = true)
        assertEquals(ea.cascade, w.quitAsk.value)
        w.quitAnswered(ea.cascade, keepGoing = true)
        assertEquals(eb.cascade, w.quitAsk.value)
        assertEquals(0, quits)
        w.quitAnswered(eb.cascade, keepGoing = true)
        assertEquals(null, w.quitAsk.value)
        assertEquals(1, quits)
    }

    @Test
    fun cancelStopsTheQuit() {
        val w = SkinEditorWindows()
        w.open(a)
        val e = w.open.value.single()
        w.setUnsaved(e.cascade, true)
        var quits = 0
        w.requestQuit { quits++ }
        w.quitAnswered(e.cascade, keepGoing = false)
        assertEquals(null, w.quitAsk.value)
        assertEquals(0, quits)
        assertEquals(setOf(e.cascade), w.unsaved.value)
        // A later quit asks again.
        w.requestQuit { quits++ }
        assertEquals(e.cascade, w.quitAsk.value)
    }
    @Test
    fun failedSaveInTheQuitPromptLeavesTheGateClear() {
        val w = SkinEditorWindows()
        w.open(a)
        val e = w.open.value.single()
        w.setUnsaved(e.cascade, true)
        var quits = 0
        w.requestQuit { quits++ }
        assertEquals(e.cascade, w.quitAsk.value)
        // The prompt's Save failed to write: the content reports it as a cancel, and the edits stay unsaved.
        w.quitAnswered(e.cascade, keepGoing = false)
        assertEquals(null, w.quitAsk.value)
        assertEquals(0, quits)
        // The gate isn't stuck: a later quit asks again, and goes ahead once the edits are saved.
        w.requestQuit { quits++ }
        assertEquals(e.cascade, w.quitAsk.value)
        w.setUnsaved(e.cascade, false)
        w.quitAnswered(e.cascade, keepGoing = true)
        assertEquals(1, quits)
    }

    @Test
    fun askedEditorClosingMovesTheQuitOn() {
        val w = SkinEditorWindows()
        w.open(a)
        w.open(b)
        val (ea, eb) = w.open.value
        w.setUnsaved(ea.cascade, true)
        w.setUnsaved(eb.cascade, true)
        var quits = 0
        w.requestQuit { quits++ }
        assertEquals(ea.cascade, w.quitAsk.value)
        w.closed(ea)
        assertEquals(eb.cascade, w.quitAsk.value, "on to the next unsaved editor")
        assertEquals(0, quits)
        w.closed(eb)
        assertEquals(null, w.quitAsk.value)
        assertEquals(1, quits, "nothing left: the quit goes ahead")
        // A closed editor that wasn't being asked doesn't start anything.
        w.open(a)
        w.closed(w.open.value.single())
        assertEquals(1, quits)
    }
}
