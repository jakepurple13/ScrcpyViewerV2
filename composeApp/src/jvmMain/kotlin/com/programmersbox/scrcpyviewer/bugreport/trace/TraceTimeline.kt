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

/** One slice on a thread track. Times are in trace nanoseconds; an unfinished slice runs to the trace's end. */
data class TraceSlice(val id: Long, val trackUtid: Long, val ts: Long, val dur: Long, val name: String, val depth: Int)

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
)

/** At most this many slices come back from one [TraceTimeline.slices] call. */
internal const val MAX_TIMELINE_SLICES = 200_000

/** At most this many scheduling slices come back from one [TraceTimeline.sched] call. */
internal const val MAX_SCHED_SLICES = 200_000

/** At most this many jank frames come back from one [TraceTimeline.jank] call. */
internal const val MAX_JANK_FRAMES = 50_000

/** At most this many thread tracks come back from [TraceTimeline.tracks]. */
internal const val MAX_THREAD_TRACKS = 10_000

/**
 * The built-in timeline's view of a loaded trace: every call is one windowed or aggregated query to the processor,
 * so a fast zoom only ever asks for what's on screen. Slices shorter than `minDur` (narrower than a pixel) are
 * dropped in SQL. Only numbers are formatted into the SQL, never text.
 *
 * Traces with no atrace data (a bug report trace with only `sched freq`) have no slices, so [tracks] and [slices]
 * come back empty; [cpus] and [sched] still draw a CPU timeline for them.
 */
class TraceTimeline(private val query: suspend (String) -> QueryRows) {

    suspend fun bounds(): TraceBounds {
        val row = query("SELECT start_ts, end_ts FROM trace_bounds").rows.firstOrNull()
        val start = row?.long(0) ?: 0L
        val end = row?.long(1) ?: start
        return TraceBounds(start, maxOf(start, end))
    }

    /** Threads that have slices, grouped by process; processes with the most slices first, then their busiest threads. */
    suspend fun tracks(): List<ThreadTrack> = query(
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
     * Thread slices that overlap [start, end), at least [minDur] long (instants always kept). An unfinished slice
     * (`dur` -1) is open to the trace's end.
     */
    suspend fun slices(start: Long, end: Long, minDur: Long): List<TraceSlice> = query(
        """
        SELECT s.id, tt.utid, s.ts,
          CASE WHEN s.dur < 0 THEN (SELECT end_ts FROM trace_bounds) - s.ts ELSE s.dur END AS dur,
          s.name, s.depth
        FROM slice s JOIN thread_track tt ON s.track_id = tt.id
        WHERE s.ts < $end AND (s.dur < 0 OR s.ts + s.dur > $start)
          AND (s.dur >= $minDur OR s.dur <= 0)
        ORDER BY tt.utid, s.depth, s.ts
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
        )
    }

    /** Janky frames overlapping [start, end). Empty when the trace has no frame timeline. */
    suspend fun jank(start: Long, end: Long): List<JankFrame> = orEmptyWhenMissing {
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
    suspend fun cpus(): List<CpuTrack> = orEmptyWhenMissing {
        query("SELECT DISTINCT cpu FROM sched ORDER BY cpu").rows.mapNotNull { r -> r.long(0)?.let { CpuTrack(it.toInt()) } }
    }

    /**
     * Threads running on each CPU over [start, end), at least [minDur] long, idle time left out. An unfinished
     * slice (`dur` -1, the last one on a CPU) is open to the trace's end.
     */
    suspend fun sched(start: Long, end: Long, minDur: Long): List<SchedSlice> = orEmptyWhenMissing {
        query(
            """
            SELECT s.cpu, s.ts,
              CASE WHEN s.dur < 0 THEN (SELECT end_ts FROM trace_bounds) - s.ts ELSE s.dur END AS dur,
              s.utid, t.name, p.name AS process
            FROM sched s JOIN thread t USING (utid) LEFT JOIN process p USING (upid)
            WHERE s.utid != 0 AND t.tid != 0
              AND s.ts < $end AND (s.dur < 0 OR s.ts + s.dur > $start)
              AND (s.dur >= $minDur OR s.dur < 0)
            ORDER BY s.cpu, s.ts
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
