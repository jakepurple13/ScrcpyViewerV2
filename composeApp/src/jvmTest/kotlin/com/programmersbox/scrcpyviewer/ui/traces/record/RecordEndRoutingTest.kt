package com.programmersbox.scrcpyviewer.ui.traces.record

import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHostState
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceLength
import com.programmersbox.scrcpyviewer.traces.record.TracePreset
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Where a recording's end is reported: in the window it was started from while that window is open (a mirror window's
 * snackbar, unless its own dialog shows it), else in the main window.
 */
class RecordEndRoutingTest {
    private val options = TraceRecordOptions(TracePreset.Memory, length = TraceLength.S30)
    private fun failed(serial: String) = TraceRecordJob(serial, "Pixel 8 Pro", options, RecordState.Failed("Pixel 8 Pro disconnected. The trace stopped."), 0)
    private fun done(serial: String, file: Path) = TraceRecordJob(serial, "Pixel 8 Pro", options, RecordState.Done(file), 0)

    @Test
    fun mainWindowSkipsFailuresAMirrorStillReports() = runBlocking<Unit> {
        val requests = MainWindowRequests()
        val mirror = Any()
        requests.recordStartedIn(mirror, "A")
        // Started in the mirror, which is open: the mirror reports it.
        assertEquals(emptyList(), mainWindowFailures(flowOf(failed("A")), requests).toList())
        assertTrue(requests.recordingReportedElsewhere("A"))
        // The main window started the next one on that phone: the main window reports it.
        requests.recordStartedIn(null, "A")
        assertEquals(listOf(failed("A")), mainWindowFailures(flowOf(failed("A")), requests).toList())
        // Started in a mirror that then closed: back to the main window.
        requests.recordStartedIn(mirror, "A")
        requests.showingRecording(mirror, "A")
        requests.windowClosed(mirror)
        assertFalse(requests.recordingReportedElsewhere("A"))
        assertNull(requests.recordOrigin("A"))
        assertNull(requests.shownIn(mirror))
        assertEquals(listOf(failed("A")), mainWindowFailures(flowOf(failed("A")), requests).toList())
        // A mirror whose open dialog shows the phone (it was started elsewhere): still not the main window's.
        val other = Any()
        requests.showingRecording(other, "A")
        assertEquals(emptyList(), mainWindowFailures(flowOf(failed("A")), requests).toList())
    }

    @Test
    fun mirrorReportsItsOwnFailureWithTryAgain() = runBlocking<Unit> {
        val requests = MainWindowRequests()
        val mirror = Any()
        val snackbar = SnackbarHostState()
        val ends = MutableSharedFlow<TraceRecordJob>(extraBufferCapacity = 4)
        val retried = mutableListOf<TraceRecordJob>()
        val opened = mutableListOf<Path>()
        val collector = launch(Dispatchers.Default) {
            showRecordEndsInWindow(ends, snackbar, reportsHere = { requests.reportsIn(mirror, it.serial) }, onTryAgain = { retried += it }, onOpen = { opened.add(it) })
        }
        try {
            withTimeout(5_000) { while (ends.subscriptionCount.value == 0) delay(10) }
            // Not started here: nothing.
            ends.emit(failed("B"))
            delay(300)
            assertNull(snackbar.currentSnackbarData)

            requests.recordStartedIn(mirror, "A")
            // Its own dialog shows it: the dialog says it, the snackbar doesn't.
            requests.showingRecording(mirror, "A")
            ends.emit(failed("A"))
            delay(300)
            assertNull(snackbar.currentSnackbarData)

            // The dialog closed: the window's snackbar says it, with Try again for that phone and its choices.
            requests.showingRecording(mirror, null)
            ends.emit(failed("A"))
            val shown = awaitSnackbar(snackbar)
            assertEquals("Pixel 8 Pro disconnected. The trace stopped.", shown.visuals.message)
            assertEquals(TryAgainText, shown.visuals.actionLabel)
            shown.performAction()
            withTimeout(5_000) { while (retried.isEmpty()) delay(10) }
            assertEquals(listOf(failed("A")), retried)
            assertTrue(opened.isEmpty())
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun mirrorSaysSavedWithOpenWhenItsDialogIsClosed() = runBlocking<Unit> {
        val requests = MainWindowRequests()
        val mirror = Any()
        val snackbar = SnackbarHostState()
        val ends = MutableSharedFlow<TraceRecordJob>(extraBufferCapacity = 4)
        val opened = mutableListOf<Path>()
        val collector = launch(Dispatchers.Default) {
            showRecordEndsInWindow(ends, snackbar, reportsHere = { requests.reportsIn(mirror, it.serial) }, onTryAgain = {}, onOpen = { opened.add(it) })
        }
        try {
            withTimeout(5_000) { while (ends.subscriptionCount.value == 0) delay(10) }
            requests.recordStartedIn(mirror, "A")
            val file = Path.of("trace.perfetto-trace")
            ends.emit(done("A", file))
            val shown = awaitSnackbar(snackbar)
            assertEquals(TraceSavedText, shown.visuals.message)
            assertEquals(OpenSavedTraceText, shown.visuals.actionLabel)
            shown.performAction()
            withTimeout(5_000) { while (opened.isEmpty()) delay(10) }
            assertEquals(listOf(file), opened)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun savedTraceThatMayBeCutShortSaysSo() = runBlocking<Unit> {
        val snackbar = SnackbarHostState()
        val ends = MutableSharedFlow<TraceRecordJob>(extraBufferCapacity = 4)
        val collector = launch(Dispatchers.Default) {
            showRecordEndsInWindow(ends, snackbar, reportsHere = { true }, onTryAgain = {}, onOpen = {})
        }
        try {
            withTimeout(5_000) { while (ends.subscriptionCount.value == 0) delay(10) }
            ends.emit(TraceRecordJob("A", "Pixel 8 Pro", options, RecordState.Done(Path.of("t.perfetto-trace"), incomplete = true), 0))
            val shown = awaitSnackbar(snackbar)
            assertEquals(TraceSavedIncompleteText, shown.visuals.message)
            assertEquals(OpenSavedTraceText, shown.visuals.actionLabel)
            shown.dismiss()
        } finally {
            collector.cancel()
        }
    }

    private suspend fun awaitSnackbar(snackbar: SnackbarHostState): SnackbarData = withTimeout(5_000) {
        var data = snackbar.currentSnackbarData
        while (data == null) {
            delay(10)
            data = snackbar.currentSnackbarData
        }
        data
    }
}
