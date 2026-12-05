package com.programmersbox.scrcpyviewer.ui.traces

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad
import com.programmersbox.scrcpyviewer.traces.TraceGroup
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Traces panel's selection and its one loaded trace (spec: Loaded-trace lifetime, pick B). */
class TracesStateTest {
    private val f = TracesFixture(ready = true).standard()
    private val windowsClosed = mutableListOf<TraceKey>()
    private val state = TracesState(f.library, f.sessions, f.scope, closeWindow = { windowsClosed += it })

    init {
        f.reload()
    }

    @AfterTest
    fun tearDown() {
        state.dispose()
        f.close()
    }

    private fun TraceHandle.awaitLoad(what: String, test: (TraceLoad) -> Boolean): TraceLoad = runBlocking {
        try {
            withTimeout(10_000) { state.first(test) }
        } catch (e: Exception) {
            throw AssertionError("$what; state is ${state.value}", e)
        }
    }

    @Test
    fun selectReleasesPrevious() {
        val a = f.key("a15-startup")
        val b = f.key("pixel-scroll")
        state.select(a)
        val first = assertNotNull(state.handle.value)
        assertEquals(a, first.key)
        first.awaitLoad("a ready") { it is TraceLoad.Ready }
        assertEquals(setOf(a), f.sessions.loaded.value)

        state.select(b)
        // Released at the click, before the new trace has loaded: its processor is already closed.
        assertEquals(1, f.closed.size, "a's processor stopped at once")
        assertTrue(a !in f.sessions.loaded.value, "a released")
        assertEquals(b, state.selected.value)
        val second = assertNotNull(state.handle.value)
        assertEquals(b, second.key)
        second.awaitLoad("b ready") { it is TraceLoad.Ready }
        assertEquals(setOf(b), f.sessions.loaded.value)

        // Picking the shown trace again keeps its handle.
        state.select(b)
        assertTrue(second === state.handle.value)
        assertEquals(1, f.closed.size)
    }

    @Test
    fun deleteSelectedMovesToNextAndReleases() {
        val a = f.key("a15-startup")
        val b = f.key("pixel-scroll")
        state.select(a)
        assertNotNull(state.handle.value).awaitLoad("a ready") { it is TraceLoad.Ready }

        state.delete(a)
        assertEquals(listOf(a), windowsClosed, "its trace window closes")
        assertTrue(a !in f.sessions.loaded.value, "released before the file is touched")
        assertEquals(b, state.selected.value, "the next row")
        assertEquals(b, state.handle.value?.key)
        assertTrue(f.library.entries.value.none { it.key == a }, "hidden from the list")
        assertTrue(f.trashed.isEmpty(), "nothing trashed until the undo window ends")

        state.commitDelete(a)
        runBlocking { withTimeout(10_000) { while (f.trashed.isEmpty()) kotlinx.coroutines.delay(10) } }
        assertEquals(listOf((a as TraceKey.File).path), f.trashed.toList())

        // An opened row: the next row is the report's trace below it.
        val opened = f.library.entries.value.first { it.group == TraceGroup.Opened }
        val report = f.library.entries.value.first { it.group == TraceGroup.InReports }
        state.select(opened.key)
        state.delete(opened.key)
        assertEquals(report.key, state.selected.value)
    }

    @Test
    fun deleteLastVisibleRowMovesUp() {
        val a = f.key("a15-startup")
        val b = f.key("pixel-scroll")
        // A search shows only the two recorded rows: b is the last row on screen.
        state.select(b)
        state.delete(b, visible = listOf(a, b))
        assertEquals(a, state.selected.value, "the row before it")
        assertEquals(a, state.handle.value?.key)
        assertTrue(b !in f.sessions.loaded.value)
    }

    @Test
    fun deleteMovesWithinTheSearchResults() {
        val a = f.key("a15-startup")
        val opened = f.library.entries.value.first { it.group == TraceGroup.Opened }.key
        // pixel-scroll sits between them in the library but the search hides it.
        state.select(a)
        state.delete(a, visible = listOf(a, opened))
        assertEquals(opened, state.selected.value, "the next row on screen, not the hidden one")
    }

    @Test
    fun deleteOnlyVisibleRowEmptiesThePanel() {
        val a = f.key("a15-startup")
        state.select(a)
        state.delete(a, visible = listOf(a))
        assertNull(state.selected.value)
        assertNull(state.handle.value)
        assertTrue(f.sessions.loaded.value.isEmpty())
    }

    @Test
    fun deleteOtherRowKeepsSelection() {
        val a = f.key("a15-startup")
        val b = f.key("pixel-scroll")
        state.select(a)
        val held = state.handle.value
        state.delete(b)
        assertEquals(a, state.selected.value)
        assertTrue(held === state.handle.value)
    }

    @Test
    fun undoDeleteRestoresOpenedRowWithItsName() {
        val opened = f.library.entries.value.first { it.group == TraceGroup.Opened }
        state.rename(opened.key, "Login jank")
        val renamed = f.library.entries.value.first { it.key == opened.key }
        assertEquals("Login jank", renamed.name)
        state.delete(opened.key)
        assertTrue(f.library.entries.value.none { it.key == opened.key })
        state.undoDelete(renamed)
        runBlocking { withTimeout(10_000) { f.library.entries.first { e -> e.any { it.key == opened.key } } } }
        assertEquals("Login jank", f.library.entries.value.first { it.key == opened.key }.name)
    }

    @Test
    fun closeTraceReleases() {
        val a = f.key("a15-startup")
        state.select(a)
        assertNotNull(state.handle.value).awaitLoad("ready") { it is TraceLoad.Ready }
        state.closeTrace()
        assertNull(state.selected.value)
        assertNull(state.handle.value)
        assertTrue(f.sessions.loaded.value.isEmpty())
        assertEquals(1, f.closed.size)
    }

    @Test
    fun retryReacquires() {
        f.starter.fail = java.io.IOException("Failed to parse trace")
        val a = f.key("a15-startup")
        state.select(a)
        val failed = assertNotNull(state.handle.value)
        assertIs<TraceLoad.Failed>(failed.awaitLoad("failed") { it is TraceLoad.Failed })
        f.starter.fail = null
        state.retry()
        val again = assertNotNull(state.handle.value)
        assertTrue(again !== failed, "a new handle")
        assertEquals(a, state.selected.value)
        again.awaitLoad("ready after retry") { it is TraceLoad.Ready }
        assertEquals(setOf(a), f.sessions.loaded.value, "the old handle was let go")
    }

    @Test
    fun retryWithAWindowOnTheSameTraceLoadsItForBoth() {
        f.starter.fail = java.io.IOException("Failed to parse trace")
        val a = f.key("a15-startup")
        state.select(a)
        // A trace window holds the same trace.
        val window = f.sessions.acquire(a) { f.library.resolve(a) }
        try {
            assertIs<TraceLoad.Failed>(assertNotNull(state.handle.value).awaitLoad("failed") { it is TraceLoad.Failed })
            f.starter.fail = null
            state.retry()
            assertNotNull(state.handle.value).awaitLoad("panel ready after retry") { it is TraceLoad.Ready }
            window.awaitLoad("window ready after retry") { it is TraceLoad.Ready }
        } finally {
            window.release()
        }
    }

    @Test
    fun disposeReleases() {
        state.select(f.key("a15-startup"))
        assertNotNull(state.handle.value).awaitLoad("ready") { it is TraceLoad.Ready }
        state.dispose()
        assertTrue(f.sessions.loaded.value.isEmpty())
        assertNull(state.handle.value)
    }

    @Test
    fun landRecordedSelectsAndAsksToOpen() {
        val file = f.trace(f.tracesDir, "landed.perfetto-trace", 0)
        state.landRecorded(file)
        val key = TraceKey.File(file.toAbsolutePath().normalize())
        assertEquals(key, state.selected.value)
        assertEquals(key, state.handle.value?.key)
        assertEquals(key, state.openRequest.value, "the screen is asked to open the viewer")
        runBlocking { withTimeout(10_000) { f.library.entries.first { list -> list.any { it.key == key } } } }
        state.openHandled()
        assertNull(state.openRequest.value)
    }

    @Test
    fun finishedRecordingRefreshesTheList() {
        val finished = kotlinx.coroutines.flow.MutableSharedFlow<com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob>(extraBufferCapacity = 4)
        val watch = state.followFinished(finished)
        try {
            val file = f.trace(f.tracesDir, "elsewhere-done.perfetto-trace", 0)
            val key = TraceKey.File(file.toAbsolutePath().normalize())
            runBlocking {
                withTimeout(10_000) { finished.subscriptionCount.first { it > 0 } }
                finished.emit(
                    com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob(
                        "S", "Galaxy A15", com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions(),
                        com.programmersbox.scrcpyviewer.traces.record.RecordState.Done(file), 0L,
                    ),
                )
                withTimeout(10_000) { f.library.entries.first { list -> list.any { it.key == key } } }
            }
            assertNull(state.selected.value, "a trace finishing with the dialog closed is listed, not opened")
        } finally {
            watch.cancel()
        }
    }

    @Test
    fun failuresReportedUnlessTheDialogShowsThem() {
        val finished = kotlinx.coroutines.flow.MutableSharedFlow<com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob>(extraBufferCapacity = 4)
        val watch = state.followFinished(finished)
        val reported = java.util.Collections.synchronizedList(mutableListOf<com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob>())
        val listen = f.scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { state.failures.collect { reported += it } }
        val options = com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions(preset = com.programmersbox.scrcpyviewer.traces.record.TracePreset.Memory)
        fun failed(serial: String) = com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob(
            serial, "Galaxy A15", options,
            com.programmersbox.scrcpyviewer.traces.record.RecordState.Failed("Galaxy A15 disconnected. The trace stopped."), 0L,
        )
        try {
            runBlocking {
                withTimeout(10_000) { finished.subscriptionCount.first { it > 0 } }
                // The dialog shows A's job: its failure is already on screen there.
                state.showingRecording("A")
                finished.emit(failed("A"))
                // No dialog for B: reported, with what Try again needs.
                finished.emit(failed("B"))
                withTimeout(10_000) { while (reported.isEmpty()) kotlinx.coroutines.delay(5) }
                // The dialog closed: A's next failure is reported too.
                state.showingRecording(null)
                finished.emit(failed("A"))
                withTimeout(10_000) { while (reported.size < 2) kotlinx.coroutines.delay(5) }
            }
            assertEquals(listOf("B", "A"), reported.map { it.serial })
            assertEquals(options, reported.first().options)
            assertEquals("Galaxy A15 disconnected. The trace stopped.", (reported.first().state as com.programmersbox.scrcpyviewer.traces.record.RecordState.Failed).message)
        } finally {
            listen.cancel()
            watch.cancel()
        }
    }
}
