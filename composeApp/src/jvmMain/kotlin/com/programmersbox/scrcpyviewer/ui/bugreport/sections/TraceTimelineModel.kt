package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.trace.CpuTrack
import com.programmersbox.scrcpyviewer.bugreport.trace.JankFrame
import com.programmersbox.scrcpyviewer.bugreport.trace.MAX_SCHED_SLICES
import com.programmersbox.scrcpyviewer.bugreport.trace.MAX_TIMELINE_SLICES
import com.programmersbox.scrcpyviewer.bugreport.trace.SchedSlice
import com.programmersbox.scrcpyviewer.bugreport.trace.ThreadTrack
import com.programmersbox.scrcpyviewer.bugreport.trace.TimelineSource
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceBounds
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSlice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The span of the trace on screen, in trace nanoseconds. [glide]: the view eases to it (buttons, keys, ⌘-scroll);
 * otherwise it follows at once (a drag).
 */
data class TimeWindow(val start: Long, val end: Long, val glide: Boolean = false) {
    val span: Long get() = end - start
}

/**
 * What the timeline draws: each kind as last fetched (a newer window's kinds arrive one by one, and everything is
 * placed by its own timestamps, so a mix still lines up). [truncated] when a result filled its LIMIT.
 */
data class TimelineFrame(
    val sched: List<SchedSlice> = emptyList(),
    val slices: List<TraceSlice> = emptyList(),
    val instants: List<TraceSlice> = emptyList(),
    val jank: List<JankFrame> = emptyList(),
    val truncated: Boolean = false,
)

/** What a click picked; its details card shows it. */
sealed interface TimelinePick {
    data class Slice(val slice: TraceSlice, val track: ThreadTrack?) : TimelinePick
    data class Sched(val slice: SchedSlice) : TimelinePick
    data class Jank(val frame: JankFrame) : TimelinePick
}

/** The narrowest window the timeline zooms to: 1 µs. */
const val MinWindowNs = 1_000L

/**
 * The built-in timeline's state for one loaded trace: the visible [window], what was fetched for it ([frame]) and the
 * picked item. Every window change asks [source] again, after [debounceMs] of quiet: one query at a time, kind after
 * kind, and a newer window cancels the queries of the older one. Slices narrower than a pixel ([setWidth]) are dropped
 * in SQL. Instants come from their own small query, so thousands of them never crowd longer slices out of the LIMIT.
 */
class TraceTimelineModel(
    private val source: TimelineSource,
    val bounds: TraceBounds,
    val cpus: List<CpuTrack>,
    val tracks: List<ThreadTrack>,
    val hasJank: Boolean,
    parentScope: CoroutineScope,
    debounceMs: Long = 80,
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val full = TimeWindow(bounds.start, maxOf(bounds.end, bounds.start + MinWindowNs))
    private val _window = MutableStateFlow(full)
    private val width = MutableStateFlow(0)

    val window: StateFlow<TimeWindow> = _window.asStateFlow()

    private val _frame = MutableStateFlow(TimelineFrame())
    val frame: StateFlow<TimelineFrame> = _frame.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _picked = MutableStateFlow<TimelinePick?>(null)
    val picked: StateFlow<TimelinePick?> = _picked.asStateFlow()

    /** Threads by utid, for a picked slice's thread and process. */
    val trackByUtid: Map<Long, ThreadTrack> = tracks.associateBy { it.utid }

    init {
        @OptIn(FlowPreview::class)
        scope.launch {
            combine(_window, width) { w, px -> Request(w.start, w.end, px) }
                .filter { it.px > 0 }
                .distinctUntilChanged()
                .debounce(debounceMs)
                .collectLatest(::fetch)
        }
    }

    private data class Request(val start: Long, val end: Long, val px: Int)

    /** The tracks' drawing width in pixels; slices narrower than one pixel of it are left out. */
    fun setWidth(px: Int) {
        // In steps, so a window drag doesn't ask again for every pixel.
        width.value = if (px <= 0) 0 else maxOf(32, px / 32 * 32)
    }

    /**
     * Zooms by [factor] (under 1 zooms in) around the time at [anchor] (0 = left edge, 1 = right edge of the window),
     * which stays where it is on screen unless the window hits the trace's ends.
     */
    fun zoom(factor: Double, anchor: Double = 0.5, glide: Boolean = true) {
        val w = _window.value
        val at = w.start + w.span * anchor.coerceIn(0.0, 1.0)
        val span = (w.span * factor).toLong().coerceIn(MinWindowNs, full.span)
        val start = (at - span * anchor.coerceIn(0.0, 1.0)).toLong()
        _window.value = clamp(start, span, glide)
    }

    fun zoomIn() = zoom(0.5)
    fun zoomOut() = zoom(2.0)
    fun fit() {
        _window.value = full.copy(glide = true)
    }

    /** Moves the window by [fraction] of its span (A/D: ±0.2), easing. */
    fun pan(fraction: Double) {
        val w = _window.value
        _window.value = clamp(w.start + (w.span * fraction).toLong(), w.span, glide = true)
    }

    /** Moves the window by [ns] at once (a drag). */
    fun panBy(ns: Long) {
        val w = _window.value
        if (ns != 0L) _window.value = clamp(w.start + ns, w.span, glide = false)
    }

    fun pick(pick: TimelinePick?) {
        _picked.value = pick
    }

    /** Stops every query; the session is closing. */
    fun close() {
        scope.cancel()
    }

    private fun clamp(start: Long, span: Long, glide: Boolean): TimeWindow {
        val s = start.coerceIn(full.start, full.end - span)
        return TimeWindow(s, s + span, glide)
    }

    private suspend fun fetch(r: Request) {
        val span = r.end - r.start
        // Half a window either side, so a short pan shows what's already there while the next fetch runs.
        val from = maxOf(full.start, r.start - span / 2)
        val to = minOf(full.end, r.end + span / 2)
        val minDur = maxOf(1L, span / r.px)
        _loading.value = true
        try {
            if (cpus.isNotEmpty()) {
                val sched = source.sched(from, to, minDur)
                _frame.update { it.copy(sched = sched, truncated = sched.size >= MAX_SCHED_SLICES) }
            }
            if (tracks.isNotEmpty()) {
                val slices = source.slices(from, to, minDur)
                _frame.update { it.copy(slices = slices, truncated = it.truncated || slices.size >= MAX_TIMELINE_SLICES) }
                val instants = source.instants(from, to)
                _frame.update { it.copy(instants = instants) }
            }
            if (hasJank) {
                val jank = source.jank(from, to)
                _frame.update { it.copy(jank = jank) }
            }
            _error.value = null
            _loading.value = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _error.value = e.message ?: e.toString()
            _loading.value = false
        }
    }
}
