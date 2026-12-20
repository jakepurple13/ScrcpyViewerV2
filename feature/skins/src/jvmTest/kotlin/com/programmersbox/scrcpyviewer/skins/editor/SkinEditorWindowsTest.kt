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
}
