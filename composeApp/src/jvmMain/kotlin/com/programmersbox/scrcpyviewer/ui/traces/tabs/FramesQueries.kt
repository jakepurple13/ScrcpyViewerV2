package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryException
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.long
import com.programmersbox.scrcpyviewer.bugreport.trace.string
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.HistogramBucket

/**
 * What the Frames tab shows. [count] finished frames in the trace's frame timeline (app and display frames), [janky]
 * of them with a jank type; their durations' 50th, 90th and 99th percentiles; the frame budget (the expected frames'
 * median duration); the frame-time [histogram] (its last bar also counts every longer frame); and the janky frames by
 * time, at most [JankyFramesLimit] of them.
 */
data class FramesFacts(
    val count: Int,
    val janky: Int,
    val p50Ns: Long,
    val p90Ns: Long,
    val p99Ns: Long,
    val budgetNs: Long,
    val histogram: List<HistogramBucket>,
    val jankyRows: List<JankyFrame>,
)

/** One janky frame: when it started ([tsNs], trace time), how long it took, its jank type, layer and frame token. */
data class JankyFrame(val tsNs: Long, val durNs: Long, val jankType: String, val layer: String, val frame: Long)

/** The most janky frames the table lists; past this it notes that it shows the first ones. */
const val JankyFramesLimit = 5000

/** The budget when the trace has no expected frames: one frame at 60 Hz. */
const val DefaultFrameBudgetNs = 16_666_667L

/** The histogram's bars. */
internal const val FrameHistogramBars = 24

/** A frame the frame timeline marked janky. */
private const val JankyWhere = "jank_type IS NOT NULL AND jank_type != 'None'"

/** The frames counted: finished ones (an unfinished frame has a dur of -1). */
private const val Frames = "actual_frame_timeline_slice WHERE dur >= 0"

/** Finished frames and how many of them are janky; null when the trace has none (or no frame timeline). */
private suspend fun frameCounts(q: suspend (String) -> QueryRows): Pair<Int, Int>? {
    val row = rows(q, "SELECT count(*), sum(CASE WHEN $JankyWhere THEN 1 ELSE 0 END) FROM $Frames").firstOrNull() ?: return null
    val count = (row.long(0) ?: 0L).toInt()
    return if (count == 0) null else count to (row.long(1) ?: 0L).toInt()
}

/**
 * How many frames of the trace are janky: one count query, cheap enough to ask when the trace opens (the Frames tab's
 * label shows it). Null when the trace has no frame timeline.
 */
suspend fun jankyFrameCount(q: suspend (String) -> QueryRows): Int? = frameCounts(q)?.second

/**
 * The Frames tab's facts from the trace's frame timeline (`actual_frame_timeline_slice`, the budget from
 * `expected_frame_timeline_slice`), or null when the trace has no frames. A few small queries; only numbers are
 * formatted into the SQL.
 */
suspend fun framesFacts(q: suspend (String) -> QueryRows): FramesFacts? {
    val (count, janky) = frameCounts(q) ?: return null

    // [from] is a table and its filter, as in [Frames].
    suspend fun durAt(from: String, index: Int): Long =
        rows(q, "SELECT dur FROM $from ORDER BY dur LIMIT 1 OFFSET $index").firstOrNull()?.long(0) ?: 0L

    val p50 = durAt(Frames, percentileIndex(count, 50))
    val p90 = durAt(Frames, percentileIndex(count, 90))
    val p99 = durAt(Frames, percentileIndex(count, 99))

    val expectedFrames = "expected_frame_timeline_slice WHERE dur >= 0"
    val expected = rows(q, "SELECT count(*) FROM $expectedFrames").firstOrNull()?.long(0)?.toInt() ?: 0
    val budget = if (expected > 0) durAt(expectedFrames, expected / 2).takeIf { it > 0 } else null

    val width = histogramWidth(p99, budget ?: DefaultFrameBudgetNs)
    val last = FrameHistogramBars - 1
    val counted = rows(
        q,
        "SELECT min(dur / $width, $last) AS bar, count(*) FROM $Frames GROUP BY bar",
    ).associate { (it.long(0) ?: 0L).toInt() to (it.long(1) ?: 0L).toInt() }
    val histogram = (0..last).map { i -> HistogramBucket(i * width, (i + 1) * width, counted[i] ?: 0) }

    val jankyRows = if (janky == 0) emptyList() else rows(
        q,
        "SELECT ts, dur, jank_type, layer_name, name FROM $Frames AND $JankyWhere " +
            "ORDER BY ts LIMIT $JankyFramesLimit",
    ).mapNotNull { r ->
        val ts = r.long(0) ?: return@mapNotNull null
        JankyFrame(ts, r.long(1) ?: 0L, r.string(2).orEmpty(), r.string(3) ?: DisplayLayer, r.long(4) ?: 0L)
    }
    return FramesFacts(count, janky, p50, p90, p99, budget ?: DefaultFrameBudgetNs, histogram, jankyRows)
}

/** A display frame (SurfaceFlinger's own, with no layer) in the Layer column. */
const val DisplayLayer = "Display"

/** The 0-based index of the [percent]th percentile of [count] sorted values (nearest rank). */
internal fun percentileIndex(count: Int, percent: Int): Int =
    ((count.toLong() * percent + 99) / 100 - 1).toInt().coerceIn(0, (count - 1).coerceAtLeast(0))

/**
 * Each bar's width: the bars span a little past the 99th percentile, and at least two budgets, so the budget line
 * falls inside the plot and the slowest 1 % don't flatten the rest.
 */
internal fun histogramWidth(p99Ns: Long, budgetNs: Long): Long {
    val span = maxOf(p99Ns + p99Ns / 4, budgetNs * 2)
    return ((span + FrameHistogramBars - 1) / FrameHistogramBars).coerceAtLeast(1L)
}

private suspend fun rows(q: suspend (String) -> QueryRows, sql: String): List<List<Any?>> = try {
    q(sql).rows
} catch (_: QueryException) {
    emptyList()
}
