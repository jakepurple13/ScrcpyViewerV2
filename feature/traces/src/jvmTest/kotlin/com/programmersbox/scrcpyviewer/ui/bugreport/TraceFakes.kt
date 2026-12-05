package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolBuild
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolPlatform
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessionStarter
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.nio.file.Path
import java.util.Collections

/**
 * A trace processor manager driven by hand: [download] waits until a test moves [state] past the download. Like the
 * real one, [cancel] only asks: the state leaves the download later, when a test completes [cancelDone] (at once
 * when it is null). [downloadGate] holds [download] before it starts.
 */
class FakeTraceTool(
    override val build: ToolBuild? = TraceProcessorManifest.builds.getValue(ToolPlatform.MacArm64),
    initial: ToolState = ToolState.NotDownloaded,
    scanned: Boolean = true,
) : TraceTool {
    override val state = MutableStateFlow(initial)
    override val scanned = MutableStateFlow(scanned)

    @Volatile var downloads = 0
    @Volatile var cancels = 0
    @Volatile var removes = 0
    var cancelDone: CompletableDeferred<Unit>? = null
    var downloadGate: CompletableDeferred<Unit>? = null

    /** A cancel still cleaning up; like the real tool, a download asked for meanwhile waits for it, then starts anew. */
    @Volatile private var stopping: kotlinx.coroutines.Job? = null

    override suspend fun download() {
        downloadGate?.await()
        stopping?.join()
        downloads++
        val total = build?.bytes ?: 0
        if (state.value !is ToolState.Downloading && state.value != ToolState.Verifying) state.value = ToolState.Downloading(0, total, 0)
        state.first { it !is ToolState.Downloading && it != ToolState.Verifying }
    }

    override fun cancel() {
        cancels++
        val done = cancelDone ?: return run { state.value = ToolState.NotDownloaded }
        stopping = CoroutineScope(Dispatchers.Default).launch {
            done.await()
            state.value = ToolState.NotDownloaded
        }
    }

    /** Like the real one: every version is gone, so the state is [ToolState.NotDownloaded] (or Unsupported without a build). */
    override suspend fun remove() {
        removes++
        state.value = if (build == null) ToolState.Failed(com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure.Unsupported) else ToolState.NotDownloaded
    }
}

/** A processor answering the summary queries: 10 s, 2 CPUs, 3 threads in 2 processes. */
class FakeTraceSession(override val version: String? = "v59.1") : TraceQueries {
    val closed = CompletableDeferred<String>()

    override suspend fun query(sql: String): QueryRows = when {
        "trace_bounds" in sql -> QueryRows(listOf("start_ts", "end_ts"), listOf(listOf(1_000L, 10_000_001_000L)))
        "FROM sched" in sql -> QueryRows(listOf("cpu"), listOf(listOf(0L), listOf(1L)))
        "per_thread" in sql -> QueryRows(
            listOf("utid", "tid", "name", "upid", "pid", "process", "max_depth", "process_slices"),
            listOf(
                listOf(1L, 100L, "main", 1L, 100L, "com.example", 2L, 9L),
                listOf(2L, 101L, "RenderThread", 1L, 100L, "com.example", 1L, 9L),
                listOf(3L, 200L, "main", 2L, 200L, "system_server", 0L, 1L),
            ),
        )
        else -> QueryRows(emptyList(), emptyList())
    }

    override fun close() {
        closed.complete(Thread.currentThread().name)
    }
}

/** Records each start; [hold] keeps a start waiting (until cancelled) so a test can close mid-start. */
class FakeStarter(
    var hold: Boolean = false,
    var version: String? = "v59.1",
    var fail: Exception? = null,
    var progress: List<String> = emptyList(),
) {
    val starts: MutableList<Pair<Path, Path>> = Collections.synchronizedList(mutableListOf())
    val sessions: MutableList<FakeTraceSession> = Collections.synchronizedList(mutableListOf())
    val started = CompletableDeferred<Unit>()
    val cancelled = CompletableDeferred<Unit>()

    /** Set by a test to keep a start waiting until it completes (a start the processor finishes regardless). */
    var gate: CompletableDeferred<Unit>? = null

    val start: TraceSessionStarter = { binary, trace, onProgress ->
        starts += binary to trace
        started.complete(Unit)
        progress.forEach(onProgress)
        if (hold) {
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        gate?.let { g -> kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { g.await() } }
        fail?.let { throw it }
        FakeTraceSession(version).also { sessions += it }
    }
}
