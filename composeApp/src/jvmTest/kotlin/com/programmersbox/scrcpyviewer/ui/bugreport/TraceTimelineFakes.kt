package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.trace.CpuTrack
import com.programmersbox.scrcpyviewer.bugreport.trace.JankFrame
import com.programmersbox.scrcpyviewer.bugreport.trace.SchedSlice
import com.programmersbox.scrcpyviewer.bugreport.trace.ThreadTrack
import com.programmersbox.scrcpyviewer.bugreport.trace.TimelineSource
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceBounds
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSlice
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceTimelineModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import java.util.Collections

private const val MS = 1_000_000L

/**
 * A loaded trace for the timeline, 1 s long: 2 CPUs, com.example (main with nested slices, RenderThread) and
 * system_server, one janky frame. Records each query ("kind start end minDur"); while [gate] is set, sched waits on
 * it and a cancelled wait is recorded in [cancelled].
 */
class FakeTimelineSource : TimelineSource {
    val bounds = TraceBounds(0, 1_000 * MS)
    var cpuList = listOf(CpuTrack(0), CpuTrack(1))
    val trackList = listOf(
        ThreadTrack(1, 100, "main", 1, 100, "com.example", 1),
        ThreadTrack(2, 101, "RenderThread", 1, 100, "com.example", 0),
        ThreadTrack(3, 200, "binder:200_1", 2, 200, "system_server", 0),
    )
    var schedRows = listOf(
        SchedSlice(0, 50 * MS, 200 * MS, 1, "main", "com.example"),
        SchedSlice(1, 300 * MS, 100 * MS, 3, "binder:200_1", "system_server"),
    )
    val doFrame = TraceSlice(10, 1, 400 * MS, 30 * MS, "doFrame", 0)
    val traversal = TraceSlice(11, 1, 405 * MS, 10 * MS, "traversal", 1)
    val drawFrame = TraceSlice(12, 2, 420 * MS, 8 * MS, "DrawFrame", 0)
    var sliceRows = listOf(doFrame, traversal, drawFrame)
    var jankRows = listOf(JankFrame(400 * MS, 30 * MS, "App Deadline Missed", "com.example"))

    val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val cancelled: MutableList<String> = Collections.synchronizedList(mutableListOf())
    @Volatile var gate: CompletableDeferred<Unit>? = null

    override suspend fun bounds() = bounds
    override suspend fun tracks() = trackList
    override suspend fun cpus() = cpuList
    override suspend fun hasJank() = jankRows.isNotEmpty()

    override suspend fun sched(start: Long, end: Long, minDur: Long): List<SchedSlice> {
        calls += "sched $start $end $minDur"
        gate?.let { g ->
            try {
                g.await()
            } catch (e: CancellationException) {
                cancelled += "sched $start $end"
                throw e
            }
        }
        return schedRows.filter { it.ts < end && it.ts + it.dur > start && it.dur >= minDur }
    }

    override suspend fun slices(start: Long, end: Long, minDur: Long): List<TraceSlice> {
        calls += "slices $start $end $minDur"
        return sliceRows.filter { it.ts < end && it.ts + it.dur > start && it.dur >= minDur }
    }

    var instantRows = emptyList<TraceSlice>()

    override suspend fun instants(start: Long, end: Long, minDur: Long): List<TraceSlice> {
        calls += "instants $start $end"
        return instantRows.filter { it.ts in start until end }
    }

    override suspend fun jank(start: Long, end: Long): List<JankFrame> {
        calls += "jank $start $end"
        return jankRows.filter { it.ts < end && it.ts + it.dur > start }
    }

    /** A model over this trace in [scope], asking at once (no debounce). */
    fun model(scope: CoroutineScope) = TraceTimelineModel(this, bounds, cpuList, trackList, jankRows.isNotEmpty(), scope, debounceMs = 0)
}
