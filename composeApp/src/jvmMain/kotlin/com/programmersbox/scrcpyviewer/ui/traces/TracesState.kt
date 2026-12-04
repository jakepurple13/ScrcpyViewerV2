package com.programmersbox.scrcpyviewer.ui.traces

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.traces.TraceEntry
import com.programmersbox.scrcpyviewer.traces.TraceGroup
import com.programmersbox.scrcpyviewer.traces.TraceLibrary
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.nio.file.Path
import kotlin.io.path.name

/**
 * The Traces screen's selection and the one trace its panel holds (spec "Loaded-trace lifetime", pick B): picking a
 * row releases the trace shown before at once, then acquires the new one. Leaving the screen keeps it; [closeTrace],
 * [delete] of the shown row and [dispose] (the main window closing) let go of it. Trace windows hold their own handles.
 *
 * [scope] runs work that outlives a click (the delete snackbar, resolving a report's trace); give it the main
 * window's scope so it survives switching rail tabs. [closeWindow] closes a trace's window when it is deleted.
 * Call from the UI thread.
 */
class TracesState(
    val library: TraceLibrary,
    private val sessions: TraceSessions,
    val scope: CoroutineScope,
    private val closeWindow: (TraceKey) -> Unit = {},
) {
    private val _selected = MutableStateFlow<TraceKey?>(null)

    /** The row shown in the panel, or null. */
    val selected: StateFlow<TraceKey?> = _selected.asStateFlow()

    private val _handle = MutableStateFlow<TraceHandle?>(null)

    /** The panel's hold on [selected]'s trace, or null with nothing selected. */
    val handle: StateFlow<TraceHandle?> = _handle.asStateFlow()

    /** Shows [key] in the panel. The trace shown before is released first, so its processor can stop before this loads. */
    fun select(key: TraceKey) {
        if (_selected.value == key && _handle.value != null) return
        _handle.value?.release()
        _handle.value = null
        _selected.value = key
        _handle.value = acquire(key)
    }

    private val _openRequest = MutableStateFlow<TraceKey?>(null)

    /**
     * A trace that should be shown open (a recording that just landed): the screen pushes the viewer over the list in a
     * narrow window, then calls [openHandled]. Kept until then, so a screen shown later still opens it.
     */
    val openRequest: StateFlow<TraceKey?> = _openRequest.asStateFlow()

    /**
     * A recording ended saved as [file] while its dialog was open: the list reads the disk again (the new row slides in
     * at the top of Recorded), the trace is selected, and the viewer opens ([openRequest]).
     */
    fun landRecorded(file: Path) {
        val key = TraceKey.File(file.toAbsolutePath().normalize())
        library.refresh()
        select(key)
        _openRequest.value = key
    }

    /** The screen opened the viewer for [openRequest]. */
    fun openHandled() {
        _openRequest.value = null
    }

    private val _failures = MutableSharedFlow<TraceRecordJob>(extraBufferCapacity = 16)

    /**
     * Recordings that ended without a trace while no record dialog showed them (its state is [RecordState.Failed]):
     * show the message with a Try again that reopens the dialog on [TraceRecordJob.serial] with
     * [TraceRecordJob.options]. Fed by [followFinished]; not replayed.
     */
    val failures: SharedFlow<TraceRecordJob> = _failures.asSharedFlow()

    // The phone whose running or failed view a record dialog shows; its failure is already on screen there.
    @Volatile
    private var showing: String? = null

    /** A record dialog shows [serial]'s job (null: none). Pass to the record dialog's onShowing. */
    fun showingRecording(serial: String?) {
        showing = serial
    }

    /**
     * Follows the recording jobs' [finished]: one that ends saved reads the disk again, so its row shows even when no
     * dialog was open to land it; one that fails goes to [failures] unless a dialog shows it. Start it once, on a
     * scope that lives as long as the main window (each call adds a collector, and two would refresh and report
     * twice). Runs on [scope] until the returned job is cancelled.
     */
    fun followFinished(finished: Flow<TraceRecordJob>): Job = scope.launch {
        finished.collect { job ->
            when (job.state) {
                is RecordState.Done -> library.refresh()
                is RecordState.Failed -> if (job.serial != showing) _failures.emit(job)
                else -> Unit
            }
        }
    }

    /** ⋮ › Close trace: the panel lets go of its trace and returns to its empty state. */
    fun closeTrace() {
        _handle.value?.release()
        _handle.value = null
        _selected.value = null
    }

    /**
     * The load failed: loads the same trace again, in the shared session, so a trace window showing it loads too. The
     * panel takes a new handle (its viewer state starts over) before letting go of the old one, so the session stays.
     */
    fun retry() {
        val key = _selected.value ?: return
        val old = _handle.value
        _handle.value = acquire(key)
        old?.release()
        sessions.retry(key)
    }

    /** Reads the panel's trace again for every holder when [stuck] is still its session (a SQL query that wouldn't stop). */
    fun reload(stuck: TraceQueries) {
        val key = _selected.value ?: return
        sessions.reload(key, stuck)
    }

    /**
     * Delete… / Remove from list: closes [key]'s trace window, and when the panel shows it, moves the panel to the next
     * row of [visible] (the rows on screen, in order: search applied), or the one before at the end, and releases it,
     * so its processor stops before the file is touched. The row is hidden; [commitDelete] (the undo window ended) or
     * [undoDelete] finish it. A trace in a report is kept.
     */
    fun delete(key: TraceKey, visible: List<TraceKey> = library.entries.value.map { it.key }) {
        if (key !is TraceKey.File) return
        closeWindow(key)
        if (_selected.value == key) {
            val at = visible.indexOf(key)
            val next = if (at < 0) null else visible.getOrNull(at + 1) ?: visible.getOrNull(at - 1)
            _handle.value?.release()
            _handle.value = null
            _selected.value = null
            if (next != null) select(next)
        }
        library.remove(key)
    }

    /** The delete whose Undo snackbar is up or queued; kept here so it outlives the screen leaving composition. */
    internal var pendingDelete: Job? = null

    /**
     * The undo window ended: a recorded trace's file goes to the trash (an opened file was only forgotten). When the
     * move fails the file and its row stay, and [onFailed] runs (off the UI thread).
     */
    fun commitDelete(key: TraceKey, onFailed: () -> Unit = {}) = library.commitRemove(key, onFailed)

    /** Undo: the row comes back; an opened file is remembered again, with the name it had. */
    fun undoDelete(entry: TraceEntry) {
        val key = entry.key as? TraceKey.File ?: return
        if (entry.group == TraceGroup.Opened) {
            library.addOpened(listOf(key.path))
            if (entry.name != key.path.name) library.rename(key, entry.name)
        } else {
            library.undoRemove(key)
        }
    }

    /** Sets the row's display name (never the file's). Blank resets it. */
    fun rename(key: TraceKey, name: String) = library.rename(key, name)

    /** The trace as a file on disk (a report's trace is copied out of its zip once). */
    suspend fun resolve(key: TraceKey): Path = library.resolve(key)

    /** The main window closed: lets go of the panel's trace. */
    fun dispose() {
        _handle.value?.release()
        _handle.value = null
    }

    private fun acquire(key: TraceKey): TraceHandle = sessions.acquire(key) { library.resolve(key) }
}
