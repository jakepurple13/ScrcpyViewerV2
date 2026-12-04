package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.bugreport.trace.normalized
import com.programmersbox.scrcpyviewer.ui.traces.ToolWait
import com.programmersbox.scrcpyviewer.ui.traces.TraceHold
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import java.nio.file.Path

/**
 * A report window's trace: the one trace of [zip] its Trace section shows, held through the shared [sessions] (so the
 * report, the Traces panel and a trace window showing it share one processor). [resolve] gives a trace's file; it
 * should outlive the window (`TraceLibrary.resolve`), so a retry from a trace window still finds the file after the
 * report has closed. One trace at a time: [show] on another releases the current one. [close] lets go of it.
 */
class ReportTrace(
    private val zip: Path,
    sessions: TraceSessions,
    tool: TraceTool,
    resolve: suspend (TraceKey) -> Path,
    scope: CoroutineScope,
) : AutoCloseable {
    private val scope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val hold = TraceHold(sessions, resolve)
    private val lock = Any()
    private var closed = false

    /**
     * This window's side of the tool download while its trace waits for it. The section's viewer uses it, so the
     * sidebar ring stops at once on its Cancel.
     */
    internal val wait = ToolWait(tool, this.scope)

    private val _selected = MutableStateFlow<TraceFile?>(null)

    /** The trace held (whose card shows the viewer), or null. */
    val selected: StateFlow<TraceFile?> = _selected.asStateFlow()

    /** The hold's handle on [selected]'s trace, or null; a [retry] replaces it. */
    val handle: StateFlow<TraceHandle?> = hold.handle

    private val _closedByUser = MutableStateFlow(false)

    /** Close trace was pressed: [showFirst] holds nothing until the user picks a trace again ([show]). */
    val closedByUser: StateFlow<Boolean> = _closedByUser.asStateFlow()

    /**
     * The sidebar ring on Trace: the tool's download progress while the held trace waits for the tool and the tool
     * downloads (or verifies), else null. Null at once after this window's Cancel, while the tool still stops.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val downloadRing: StateFlow<Float?> =
        hold.handle.flatMapLatest { h -> h?.state ?: flowOf(null) }
            .let { load -> combine(load, tool.state, wait.flags) { l, s, f -> ring(l, s, f.canceling) } }
            .stateIn(this.scope, SharingStarted.Eagerly, null)

    /** [trace]'s key in the shared sessions: this report's zip (by its real path) and the trace's entry. */
    fun key(trace: TraceFile): TraceKey.InReport = TraceKey.InReport(zip, trace.entry).normalized() as TraceKey.InReport

    /** Open here on [trace]: holds it, releasing the trace held before. Auto-hold is back on. */
    fun show(trace: TraceFile) {
        synchronized(lock) {
            if (closed) return
            _closedByUser.value = false
            _selected.value = trace
            hold.hold(key(trace))
        }
    }

    /** The section showed [data]: holds its first trace, unless one is held or the user closed the trace. */
    fun showFirst(data: TraceData) {
        synchronized(lock) {
            if (closed || _closedByUser.value || hold.handle.value != null) return
            val first = data.traces.firstOrNull() ?: return
            _selected.value = first
            hold.hold(key(first))
        }
    }

    /** ⋮ › Close trace: lets go of the trace; the section offers Open here instead. */
    fun closeTrace() {
        synchronized(lock) {
            hold.release()
            _selected.value = null
            _closedByUser.value = true
        }
    }

    /** Try again after the load failed, in the shared session. */
    fun retry() {
        synchronized(lock) { if (closed) return }
        hold.retry()
    }

    /** Reads the trace again for every holder when [stuck] is still its session. */
    fun reload(stuck: TraceQueries) {
        synchronized(lock) { if (closed) return }
        hold.reload(stuck)
    }

    /**
     * The window closed: lets go of the trace (another holder keeps it loaded) and stops following the tool. A later
     * [show] or [showFirst] holds nothing, so no session outlives the window.
     */
    override fun close() {
        synchronized(lock) {
            closed = true
            hold.release()
            _selected.value = null
        }
        scope.cancel()
    }
}

private fun ring(load: TraceLoad?, state: ToolState, canceling: Boolean): Float? {
    if (load != TraceLoad.WaitingForTool || canceling) return null
    return when (state) {
        is ToolState.Downloading -> if (state.total > 0) (state.bytes.toFloat() / state.total).coerceIn(0f, 1f) else 0f
        ToolState.Verifying -> 1f
        else -> null
    }
}
