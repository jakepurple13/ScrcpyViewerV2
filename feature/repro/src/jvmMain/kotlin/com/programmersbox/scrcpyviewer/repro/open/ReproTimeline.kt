package com.programmersbox.scrcpyviewer.repro.open

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.nio.file.Path

/** What a timeline mark stands for. */
enum class MarkKind { Step, LogError, Crash, FailedRequest, Reconnected }

/** One mark on a repro's timeline. */
data class TimelineMark(val atMs: Long, val kind: MarkKind)

/**
 * A repro window's timeline: its span, its [marks] (steps, failed requests, log errors and crashes from [errorTimes]
 * and [crashTimes], and each Reconnect), and the playhead every pane follows. [durations] are the videos' lengths once
 * read; until then a video lasts up to the next one's start, or the end.
 */
@Stable
class ReproTimeline(
    private val repro: OpenedRepro,
    crashTimes: List<Long>,
    errorTimes: List<Long>,
    durations: Map<Path, Long> = emptyMap(),
) {
    val startMs: Long = (listOf(repro.manifest.startMs) + repro.videos.map { it.startMs } + repro.steps.map { it.atMs } + repro.requests.map { it.atMs }).min()
    val endMs: Long = maxOf(startMs, (listOf(repro.manifest.endMs) + repro.steps.map { it.atMs } + repro.requests.map { it.atMs }).max())

    val marks: List<TimelineMark> = (
        repro.steps.map { TimelineMark(it.atMs, MarkKind.Step) } +
            repro.requests.filter { it.failed }.map { TimelineMark(it.atMs, MarkKind.FailedRequest) } +
            errorTimes.map { TimelineMark(it, MarkKind.LogError) } +
            crashTimes.map { TimelineMark(it, MarkKind.Crash) } +
            repro.videos.drop(1).map { TimelineMark(it.startMs, MarkKind.Reconnected) }
        ).sortedBy { it.atMs }

    private val segmentEnds = androidx.compose.runtime.mutableStateListOf<Long>().apply {
        repro.videos.forEachIndexed { i, v -> add(durations[v.path]?.let { v.startMs + it } ?: repro.videos.getOrNull(i + 1)?.startMs ?: endMs) }
    }

    private val segmentCapped = androidx.compose.runtime.mutableStateListOf<Boolean>().apply { repeat(repro.videos.size) { add(false) } }

    /**
     * [path]'s video turned out to last [ms] (its frames are read): it ends there, not at the next one's start.
     * [capped] says the video really goes on, but the window holds only its first [ms].
     */
    fun videoLength(path: Path, ms: Long, capped: Boolean = false) {
        val i = repro.videos.indexOfFirst { it.path == path }
        if (i >= 0) {
            segmentEnds[i] = repro.videos[i].startMs + ms
            segmentCapped[i] = capped
        }
    }

    /** True when [ms] lies past the end of a video the window cut short (not in a gap between two videos). */
    fun cutShortAt(ms: Long): Boolean {
        val i = repro.videos.indices.lastOrNull { repro.videos[it].startMs <= ms } ?: return false
        return segmentCapped[i] && ms > segmentEnds[i]
    }

    private var playhead by mutableLongStateOf(startMs)

    /** The playhead, always inside [startMs]..[endMs]. */
    var playheadMs: Long
        get() = playhead
        set(value) {
            playhead = value.coerceIn(startMs, endMs)
        }

    var playing by mutableStateOf(false)

    /** Plays or pauses; a play from the end starts over. */
    fun togglePlay() {
        if (!playing && playhead >= endMs) playheadMs = startMs
        playing = !playing
    }

    private var playingBeforeScrub: Boolean? = null

    /** A drag on the bar began: playback pauses (the playhead would fight the pointer) until [endScrub]. */
    fun beginScrub() {
        if (playingBeforeScrub == null) playingBeforeScrub = playing
        playing = false
    }

    /** The drag ended: playback goes on if it was playing, unless the playhead is at the end. */
    fun endScrub() {
        val was = playingBeforeScrub ?: return
        playingBeforeScrub = null
        if (was && playhead < endMs) playing = true
    }

    fun seek(ms: Long) {
        playheadMs = ms
    }

    fun step(deltaMs: Long) {
        playheadMs = playhead + deltaMs
    }

    /** The video playing at [ms], or null between videos (a Reconnect) or outside them. */
    fun segmentAt(ms: Long): ReproSegmentFile? =
        repro.videos.indices.lastOrNull { repro.videos[it].startMs <= ms }?.takeIf { ms <= segmentEnds[it] }?.let { repro.videos[it] }

    /** The last step at or before [ms]. */
    fun stepIndexAt(ms: Long): Int? = lastAtOrBefore(repro.steps.map { it.atMs }, ms)

    /** The last request started at or before [ms]. */
    fun requestIndexAt(ms: Long): Int? = lastAtOrBefore(repro.requests.map { it.atMs }, ms)

    private fun lastAtOrBefore(times: List<Long>, ms: Long): Int? = times.indexOfLast { it <= ms }.takeIf { it >= 0 }
}
