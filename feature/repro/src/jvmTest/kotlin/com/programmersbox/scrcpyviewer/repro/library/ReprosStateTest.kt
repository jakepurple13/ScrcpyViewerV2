package com.programmersbox.scrcpyviewer.repro.library

import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReprosStateTest {
    private val trashed = CopyOnWriteArrayList<Path>()
    private val a = Path.of("/r/a.vwrrepro")
    private val b = Path.of("/r/b.vwrrepro")

    private suspend fun waitFor(what: String, cond: () -> Boolean) = withTimeout(3_000) {
        while (!cond()) delay(10)
    }.also { assertTrue(cond(), what) }

    @Test
    fun leavingTheTabDuringUndoTrashesTheFile() = runBlocking {
        val state = ReprosState(CoroutineScope(Dispatchers.Default + Job())) { trashed.add(it); true }
        val ui = CoroutineScope(Dispatchers.Default + Job())
        state.delete(a, SnackbarHostState(), ui)
        delay(100)
        assertTrue(trashed.isEmpty(), "waits for Undo")
        ui.cancel()
        waitFor("trashed after leaving") { trashed.toList() == listOf(a) }
        waitFor("row unhidden") { state.hidden.isEmpty() }
    }

    @Test
    fun theMainWindowClosingDuringUndoTrashesTheFile() = runBlocking {
        // The app's scope and the screen's scope are cancelled together when the window goes.
        val app = Job()
        val state = ReprosState(CoroutineScope(Dispatchers.Default + app)) { trashed.add(it); true }
        val ui = CoroutineScope(Dispatchers.Default + app)
        state.delete(a, SnackbarHostState(), ui)
        delay(100)
        app.cancel()
        waitFor("trashed after the window closed") { trashed.toList() == listOf(a) }
    }

    @Test
    fun twoDeletesInARowTrashBoth() = runBlocking {
        val state = ReprosState(CoroutineScope(Dispatchers.Default + Job())) { trashed.add(it); true }
        val ui = CoroutineScope(Dispatchers.Default + Job())
        val snackbar = SnackbarHostState()
        state.delete(a, snackbar, ui)
        delay(100)
        state.delete(b, snackbar, ui)
        // The second delete ends the first's Undo: a goes to the trash while b still waits.
        waitFor("a trashed") { a in trashed }
        assertEquals(setOf(b), state.hidden)
        assertTrue(b !in trashed)
        ui.cancel()
        waitFor("b trashed") { trashed.toSet() == setOf(a, b) }
        waitFor("nothing hidden") { state.hidden.isEmpty() }
    }
}
