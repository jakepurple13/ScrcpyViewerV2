package com.programmersbox.scrcpyviewer.bugreport.trace

/** A thread that has slices, with its process. [maxDepth] is the deepest nesting level of its slices (0 = flat). */
data class ThreadTrack(
    val utid: Long,
    val tid: Long,
    val name: String?,
    val upid: Long?,
    val pid: Long?,
    val process: String?,
    val maxDepth: Int,
)

/**
 * One slice on a thread track. Times are in trace nanoseconds; an unfinished slice runs to the trace's end. [merged]
 * over 1: a pixel-wide stand-in for that many slices too short to draw, named after the longest of them.
 */
data class TraceSlice(
    val id: Long,
    val trackUtid: Long,
    val ts: Long,
    val dur: Long,
    val name: String,
    val depth: Int,
    val merged: Int = 1,
)

/** A frame SurfaceFlinger marked as janky. [type] is Perfetto's `jank_type`, such as "App Deadline Missed". */
data class JankFrame(val ts: Long, val dur: Long, val type: String, val layer: String?)

/** The first and last timestamps in the trace, in trace nanoseconds. */
data class TraceBounds(val start: Long, val end: Long)

/** One CPU that has scheduling data. */
data class CpuTrack(val cpu: Int)

/** A thread running on a CPU. Idle time (the swapper) isn't included. */
data class SchedSlice(
    val cpu: Int,
    val ts: Long,
    val dur: Long,
    val utid: Long,
    val thread: String?,
    val process: String?,
    /** Over 1: a pixel-wide stand-in for that many runs too short to draw, named after the longest of them. */
    val merged: Int = 1,
)

/** At most this many slices come back from one [TraceTimeline.slices] call. */
internal const val MAX_TIMELINE_SLICES = 200_000

/** At most this many scheduling slices come back from one [TraceTimeline.sched] call. */
internal const val MAX_SCHED_SLICES = 200_000

/** At most this many jank frames come back from one [TraceTimeline.jank] call. */
internal const val MAX_JANK_FRAMES = 50_000

/** At most this many thread tracks come back from [TraceTimeline.tracks]. */
internal const val MAX_THREAD_TRACKS = 10_000

/** At most this many instants (zero-length slices) come back from one [TraceTimeline.instants] call. */
internal const val MAX_TIMELINE_INSTANTS = 2_000

/** What the built-in timeline asks of a loaded trace ([TraceTimeline]; a fake in tests). Times are trace nanoseconds. */
interface TimelineSource {
    suspend fun bounds(): TraceBounds
    suspend fun tracks(): List<ThreadTrack>
    suspend fun slices(start: Long, end: Long, minDur: Long): List<TraceSlice>
    suspend fun instants(start: Long, end: Long, minDur: Long): List<TraceSlice>
    suspend fun jank(start: Long, end: Long): List<JankFrame>
    suspend fun hasJank(): Boolean
    suspend fun cpus(): List<CpuTrack>
    suspend fun sched(start: Long, end: Long, minDur: Long): List<SchedSlice>
}

/**
 * The built-in timeline's view of a loaded trace: every call is one windowed or aggregated query to the processor,
 * so a fast zoom only ever asks for what's on screen. Slices shorter than `minDur` (narrower than a pixel) are
 * merged in SQL into pixel-wide stand-ins. Only numbers are formatted into the SQL, never text.
 *
 * Traces with no atrace data (a bug report trace with only `sched freq`) have no slices, so [tracks] and [slices]
 * come back empty; [cpus] and [sched] still draw a CPU timeline for them.
 */
class TraceTimeline(private val query: suspend (String) -> QueryRows) : TimelineSource {

    override suspend fun bounds(): TraceBounds {
        val row = query("SELECT start_ts, end_ts FROM trace_bounds").rows.firstOrNull()
        val start = row?.long(0) ?: 0L
        val end = row?.long(1) ?: start
        return TraceBounds(start, maxOf(start, end))
    }

    /** Threads that have slices, grouped by process; processes with the most slices first, then their busiest threads. */
    override suspend fun tracks(): List<ThreadTrack> = query(
        """
        WITH per_thread AS (
          SELECT tt.utid, count(*) AS n, max(s.depth) AS max_depth
          FROM slice s JOIN thread_track tt ON s.track_id = tt.id
          GROUP BY tt.utid
        )
        SELECT t.utid, t.tid, t.name, t.upid, p.pid, p.name AS process, pt.max_depth,
          sum(pt.n) OVER (PARTITION BY t.upid) AS process_slices
        FROM per_thread pt JOIN thread t USING (utid) LEFT JOIN process p USING (upid)
        ORDER BY process_slices DESC, t.upid, pt.n DESC, t.tid
        LIMIT $MAX_THREAD_TRACKS
        """.trimIndent(),
    ).rows.map { r ->
        ThreadTrack(
            utid = r.long(0) ?: 0L,
            tid = r.long(1) ?: 0L,
            name = r.string(2),
            upid = r.long(3),
            pid = r.long(4),
            process = r.string(5),
            maxDepth = (r.long(6) ?: 0L).toInt(),
        )
    }

    /**
     * Thread slices that overlap [start, end). An unfinished slice (`dur` -1) is open to the trace's end. Slices
     * shorter than [minDur] (one pixel) are merged in SQL: one [minDur]-wide slice per thread, depth and pixel, named
     * after the longest one in it (a pixel with only one keeps its own times; the view draws it a pixel wide), so a zoomed-out view still shows where a thread was busy. Instants (`dur` 0) never
     * come back here: thousands of them would fill the LIMIT before the longer slices ([instants] has them).
     */
    override suspend fun slices(start: Long, end: Long, minDur: Long): List<TraceSlice> = query(
        """
        WITH w AS (
          SELECT s.id, tt.utid, s.ts,
            CASE WHEN s.dur < 0 THEN (SELECT end_ts FROM trace_bounds) - s.ts ELSE s.dur END AS dur,
            s.name, s.depth
          FROM slice s JOIN thread_track tt ON s.track_id = tt.id
          WHERE s.ts < $end AND (s.dur < 0 OR s.ts + s.dur > $start) AND s.dur != 0
        )
        SELECT id, utid, ts, dur, name, depth, 1 AS n FROM w WHERE dur >= $minDur
        UNION ALL
        SELECT id, utid,
          CASE WHEN n = 1 THEN ts ELSE (ts / $minDur) * $minDur END,
          CASE WHEN n = 1 THEN dur ELSE $minDur END, name, depth, n FROM (
          SELECT id, utid, ts, max(dur) AS dur, name, depth, count(*) AS n
          FROM w WHERE dur < $minDur GROUP BY utid, depth, ts / $minDur
        )
        ORDER BY utid, depth, ts
        LIMIT $MAX_TIMELINE_SLICES
        """.trimIndent(),
    ).rows.map { r ->
        TraceSlice(
            id = r.long(0) ?: 0L,
            trackUtid = r.long(1) ?: 0L,
            ts = r.long(2) ?: 0L,
            dur = (r.long(3) ?: 0L).coerceAtLeast(0L),
            name = r.string(4).orEmpty(),
            depth = (r.long(5) ?: 0L).toInt(),
            merged = (r.long(6) ?: 1L).toInt(),
        )
    }

    /**
     * Instants (zero-length thread slices) in [start, end): one per thread, depth and [minDur]-wide pixel (the first in
     * it, with [TraceSlice.merged] counting them), so a zoomed-out view spreads them over the whole window instead of
     * showing only the earliest. At most [MAX_TIMELINE_INSTANTS], earliest first.
     */
    override suspend fun instants(start: Long, end: Long, minDur: Long): List<TraceSlice> = query(
        """
        SELECT id, utid, min(ts) AS first_ts, name, depth, count(*) AS n FROM (
          SELECT s.id, tt.utid, s.ts, s.name, s.depth
          FROM slice s JOIN thread_track tt ON s.track_id = tt.id
          WHERE s.dur = 0 AND s.ts >= $start AND s.ts < $end
        )
        GROUP BY utid, depth, ts / ${maxOf(1L, minDur)}
        ORDER BY first_ts
        LIMIT $MAX_TIMELINE_INSTANTS
        """.trimIndent(),
    ).rows.map { r ->
        TraceSlice(
            id = r.long(0) ?: 0L,
            trackUtid = r.long(1) ?: 0L,
            ts = r.long(2) ?: 0L,
            dur = 0L,
            name = r.string(3).orEmpty(),
            depth = (r.long(4) ?: 0L).toInt(),
            merged = (r.long(5) ?: 1L).toInt(),
        )
    }

    /** True when the trace has at least one janky frame (one row, so the timeline knows to keep a jank strip). */
    override suspend fun hasJank(): Boolean = orEmptyWhenMissing {
        query(
            "SELECT 1 FROM actual_frame_timeline_slice WHERE jank_type IS NOT NULL AND jank_type != 'None' LIMIT 1",
        ).rows
    }.isNotEmpty()

    /** Janky frames overlapping [start, end). Empty when the trace has no frame timeline. */
    override suspend fun jank(start: Long, end: Long): List<JankFrame> = orEmptyWhenMissing {
        query(
            """
            SELECT ts, dur, jank_type, layer_name
            FROM actual_frame_timeline_slice
            WHERE jank_type IS NOT NULL AND jank_type != 'None'
              AND ts < $end AND (dur < 0 OR ts + dur > $start)
            ORDER BY ts
            LIMIT $MAX_JANK_FRAMES
            """.trimIndent(),
        ).rows.map { r ->
            JankFrame(
                ts = r.long(0) ?: 0L,
                dur = (r.long(1) ?: 0L).coerceAtLeast(0L),
                type = r.string(2).orEmpty(),
                layer = r.string(3),
            )
        }
    }

    /** CPUs that have scheduling data, lowest first. Empty when the trace has none. */
    override suspend fun cpus(): List<CpuTrack> = orEmptyWhenMissing {
        query("SELECT DISTINCT cpu FROM sched ORDER BY cpu").rows.mapNotNull { r -> r.long(0)?.let { CpuTrack(it.toInt()) } }
    }

    /**
     * Threads running on each CPU over [start, end), idle time left out. An unfinished slice (`dur` -1, the last one
     * on a CPU) is open to the trace's end. Runs shorter than [minDur] (one pixel) are merged in SQL: one
     * [minDur]-wide run per CPU and pixel, for the thread of the longest run in it (a lone run keeps its own times), so a zoomed-out lane still shows
     * how busy the CPU was.
     */
    override suspend fun sched(start: Long, end: Long, minDur: Long): List<SchedSlice> = orEmptyWhenMissing {
        query(
            """
            WITH w AS (
              SELECT s.cpu, s.ts,
                CASE WHEN s.dur < 0 THEN (SELECT end_ts FROM trace_bounds) - s.ts ELSE s.dur END AS dur,
                s.utid
              FROM sched s JOIN thread t USING (utid)
              WHERE s.utid != 0 AND t.tid != 0
                AND s.ts < $end AND (s.dur < 0 OR s.ts + s.dur > $start)
            ),
            m AS (
              SELECT cpu, ts, dur, utid, 1 AS n FROM w WHERE dur >= $minDur
              UNION ALL
              SELECT cpu,
                CASE WHEN n = 1 THEN ts ELSE (ts / $minDur) * $minDur END AS ts,
                CASE WHEN n = 1 THEN dur ELSE $minDur END AS dur, utid, n FROM (
                SELECT cpu, ts, max(dur) AS dur, utid, count(*) AS n
                FROM w WHERE dur < $minDur GROUP BY cpu, ts / $minDur
              )
            )
            SELECT m.cpu, m.ts, m.dur, m.utid, t.name, p.name AS process, m.n
            FROM m JOIN thread t USING (utid) LEFT JOIN process p USING (upid)
            ORDER BY m.cpu, m.ts
            LIMIT $MAX_SCHED_SLICES
            """.trimIndent(),
        ).rows.map { r ->
            SchedSlice(
                cpu = (r.long(0) ?: 0L).toInt(),
                ts = r.long(1) ?: 0L,
                dur = (r.long(2) ?: 0L).coerceAtLeast(0L),
                utid = r.long(3) ?: 0L,
                thread = r.string(4),
                process = r.string(5),
                merged = (r.long(6) ?: 1L).toInt(),
            )
        }
    }

    private inline fun <T> orEmptyWhenMissing(block: () -> List<T>): List<T> = try {
        block()
    } catch (e: QueryException) {
        if (e.message.orEmpty().contains("no such table", ignoreCase = true)) emptyList() else throw e
    }
}

private fun List<Any?>.long(i: Int): Long? = when (val v = getOrNull(i)) {
    is Long -> v
    is Int -> v.toLong()
    is Double -> v.toLong()
    is String -> v.toLongOrNull()
    else -> null
}

private fun List<Any?>.string(i: Int): String? = when (val v = getOrNull(i)) {
    null -> null
    is String -> v
    is ByteArray -> v.decodeToString()
    else -> v.toString()
}
