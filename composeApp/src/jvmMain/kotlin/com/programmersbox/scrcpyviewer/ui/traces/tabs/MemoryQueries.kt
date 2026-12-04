package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryException
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.double
import com.programmersbox.scrcpyviewer.bugreport.trace.long
import com.programmersbox.scrcpyviewer.bugreport.trace.string
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.ChartSeries
import java.util.Locale
import kotlin.math.roundToLong

/**
 * What the Memory tab shows: RSS over time for the processes with the highest peaks ([rssSeries], at most
 * [RssSeriesLimit], biggest peak first, values in bytes), the system's free memory over time ([systemFree]; its label
 * says which meminfo counter: [SystemAvailableLabel] or [SystemFreeLabel]), low-memory kills ([lmks]) and GC events
 * ([gcs]) oldest first, and each process's memory at the end ([atEnd], biggest RSS first). [rangeNs] is the trace's
 * bounds, the charts' time axis. Each table stops at its limit, which its `…Capped` flag says.
 */
data class MemoryFacts(
    val rssSeries: List<ChartSeries>,
    val systemFree: ChartSeries?,
    val lmks: List<Lmk>,
    val gcs: List<GcEvent>,
    val atEnd: List<ProcessMemory>,
    val rangeNs: LongRange = 0L..0L,
    val lmksCapped: Boolean = false,
    val gcsCapped: Boolean = false,
    val atEndCapped: Boolean = false,
)

/** A low-memory kill at [tsNs] of [process] (keyed by [upid] when known), at [oomAdj], for [reason] when lmkd said. */
data class Lmk(val tsNs: Long, val upid: Long?, val pid: Long?, val process: String, val oomAdj: Long?, val reason: String?)

/**
 * An ART garbage collection in [process] from [tsNs] for [durNs]: its [type] ("full", "young", or the GC slice's name
 * without the stdlib), the megabytes it freed ([freedMb], null when unknown), and how long it paused the app's threads
 * ([pausedNs], the GC thread's pause slices; null when the trace has none).
 */
data class GcEvent(
    val tsNs: Long,
    val durNs: Long,
    val upid: Long?,
    val pid: Long?,
    val process: String,
    val type: String?,
    val freedMb: Double?,
    val pausedNs: Long?,
)

/** A process's last memory values in the trace, in bytes; a part the trace doesn't record is null. */
data class ProcessMemory(
    val upid: Long,
    val pid: Long?,
    val name: String,
    val rssBytes: Long,
    val anonBytes: Long?,
    val fileBytes: Long?,
    val swapBytes: Long?,
    val oomAdj: Long?,
)

/** The most processes the RSS chart draws; the others are only in the at-end table. */
const val RssSeriesLimit = 8

/** The most points one chart line keeps; longer lines keep every nth sample and the last. */
const val ChartPointsLimit = 1_000

/** The most rows of the kills, GC and at-end tables. */
const val LmksLimit = 500
const val GcsLimit = 500
const val AtEndLimit = 500

/** The system line's label when it is meminfo's MemAvailable, and when it falls back to MemFree. */
const val SystemAvailableLabel = "Available (MemAvailable)"
const val SystemFreeLabel = "Free (MemFree)"

/** Bytes as megabytes (10⁶, as the bug report's sizes are): "309 MB", or "7.0 MB" under 10 MB. */
fun formatMb(bytes: Double): String {
    val mb = bytes / 1_000_000.0
    return if (mb >= 10) "${mb.roundToLong()} MB" else String.format(Locale.ROOT, "%.1f MB", mb)
}

/**
 * The Memory tab's facts, or null when the trace has none of them: no process memory counters, no meminfo, no kills
 * and no GC events. Kills come from the stdlib's `android.memory.lmk` (else legacy `mem.lmk` instants), GCs from
 * `android.garbage_collection` (else ART's top-level "… GC" slices, with what they freed unknown). Only numbers are
 * formatted into the SQL.
 */
suspend fun memoryFacts(q: suspend (String) -> QueryRows): MemoryFacts? {
    val bounds = rows(q, "SELECT start_ts, end_ts FROM trace_bounds").firstOrNull()
    val range = (bounds?.long(0) ?: 0L)..(bounds?.long(1) ?: 0L)

    val rss = rssSeries(q)
    val system = systemFree(q)
    val lmkRows = firstOf(q, lmkQueries)
    val lmks = lmkRows.take(LmksLimit).mapNotNull { r ->
        val ts = r.long(0) ?: return@mapNotNull null
        val pid = r.long(2)
        Lmk(ts, r.long(1), pid, named(r.string(3), pid), r.long(4), r.string(5)?.takeIf { it.isNotBlank() })
    }
    val gcRows = firstOf(q, gcQueries)
    val gcs = gcRows.take(GcsLimit).mapNotNull { r ->
        val ts = r.long(0) ?: return@mapNotNull null
        val pid = r.long(3)
        GcEvent(ts, r.long(1) ?: 0L, r.long(2), pid, named(r.string(4), pid), r.string(5), r.double(6), r.long(7))
    }
    val endRows = rows(q, atEndSql)
    val atEnd = endRows.take(AtEndLimit).mapNotNull { r ->
        val upid = r.long(0) ?: return@mapNotNull null
        val pid = r.long(1)
        ProcessMemory(upid, pid, named(r.string(2), pid), r.long(3) ?: 0L, r.long(4), r.long(5), r.long(6), r.long(7))
    }
    if (rss.isEmpty() && system == null && lmks.isEmpty() && gcs.isEmpty() && atEnd.isEmpty()) return null
    return MemoryFacts(
        rss, system, lmks, gcs, atEnd, range,
        lmksCapped = lmkRows.size > LmksLimit, gcsCapped = gcRows.size > GcsLimit, atEndCapped = endRows.size > AtEndLimit,
    )
}

/** ART's top-level GC slices on a thread ("Background concurrent mark compact GC", …), as the GC fallback reads them. */
private const val GcSliceWhere = "s.depth = 0 AND s.name GLOB '*GC'"

/**
 * Whether the trace has ART GC slices, which the Memory tab shows even without memory counters. One query that stops
 * at the first match.
 */
suspend fun hasGcSlices(q: suspend (String) -> QueryRows): Boolean =
    rows(q, "SELECT 1 FROM slice s JOIN thread_track tt ON s.track_id = tt.id WHERE $GcSliceWhere LIMIT 1").isNotEmpty()

/** A process's shown name: as is, or "<unknown> (pid N)" when it has none. */
private fun named(name: String?, pid: Long?): String = name?.takeIf { it.isNotBlank() } ?: unnamed("pid", pid)

/** The [RssSeriesLimit] processes with the highest peak RSS, each its RSS samples oldest first. */
private suspend fun rssSeries(q: suspend (String) -> QueryRows): List<ChartSeries> {
    val top = rows(
        q,
        "SELECT t.upid, p.pid, p.name, max(c.value) AS peak FROM counter c " +
            "JOIN process_counter_track t ON c.track_id = t.id LEFT JOIN process p ON p.upid = t.upid " +
            "WHERE t.name = 'mem.rss' GROUP BY t.upid ORDER BY peak DESC, t.upid LIMIT $RssSeriesLimit",
    ).mapNotNull { r -> r.long(0)?.let { it to named(r.string(2), r.long(1)) } }
    if (top.isEmpty()) return emptyList()
    val points = rows(
        q,
        "SELECT t.upid, c.ts, c.value FROM counter c JOIN process_counter_track t ON c.track_id = t.id " +
            "WHERE t.name = 'mem.rss' AND t.upid IN (${top.joinToString(",") { it.first.toString() }}) ORDER BY t.upid, c.ts",
    ).groupBy({ it.long(0) }, { r -> (r.long(1) ?: 0L) to (r.double(2) ?: 0.0) })
    return top.map { (upid, label) -> ChartSeries(label, thin(points[upid].orEmpty())) }
}

/** meminfo's MemAvailable over time, else MemFree, else null. */
private suspend fun systemFree(q: suspend (String) -> QueryRows): ChartSeries? {
    val byName = rows(
        q,
        "SELECT t.name, c.ts, c.value FROM counter c JOIN counter_track t ON c.track_id = t.id " +
            "WHERE t.name IN ('MemAvailable', 'MemFree') ORDER BY c.ts",
    ).groupBy({ it.string(0) }, { r -> (r.long(1) ?: 0L) to (r.double(2) ?: 0.0) })
    byName["MemAvailable"]?.let { return ChartSeries(SystemAvailableLabel, thin(it)) }
    byName["MemFree"]?.let { return ChartSeries(SystemFreeLabel, thin(it)) }
    return null
}

/** At most [ChartPointsLimit] of [points]: every nth, and always the last. */
internal fun thin(points: List<Pair<Long, Double>>): List<Pair<Long, Double>> {
    if (points.size <= ChartPointsLimit) return points
    val step = (points.size + ChartPointsLimit - 2) / (ChartPointsLimit - 1)
    return points.filterIndexed { i, _ -> i % step == 0 || i == points.lastIndex }
}

private val lmkQueries = listOf(
    "INCLUDE PERFETTO MODULE android.memory.lmk;\n" +
        "SELECT l.ts, l.upid, l.pid, l.process_name, l.oom_score_adj, l.kill_reason FROM android_lmk_events l " +
        "ORDER BY l.ts LIMIT ${LmksLimit + 1}",
    "SELECT i.ts, pt.upid, p.pid, p.name, NULL, NULL FROM instant i " +
        "LEFT JOIN process_track pt ON i.track_id = pt.id LEFT JOIN process p ON p.upid = pt.upid " +
        "WHERE i.name = 'mem.lmk' ORDER BY i.ts LIMIT ${LmksLimit + 1}",
)

/**
 * The time thread [utid] spent in pause slices (named "…Pause", such as ART's MarkingPause and CompactionPause) that
 * start inside [ts, ts + dur); a pause inside another pause counts once.
 */
private fun pausedSql(utid: String, ts: String, dur: String) =
    "(SELECT sum(ps.dur) FROM slice ps JOIN thread_track pt ON ps.track_id = pt.id " +
        "WHERE pt.utid = $utid AND ps.name GLOB '*Pause' AND ps.ts >= $ts AND ps.ts < $ts + $dur " +
        "AND NOT EXISTS (SELECT 1 FROM slice pa WHERE pa.id = ps.parent_id AND pa.name GLOB '*Pause'))"

/** The stdlib's GC events, then ART's GC slices; each first with its paused time, then (no slices to read) without. */
private val gcQueries: List<String> = run {
    val module = { paused: String ->
        "INCLUDE PERFETTO MODULE android.garbage_collection;\n" +
            "SELECT g.gc_ts, g.gc_dur, g.upid, g.pid, g.process_name, g.gc_type, g.reclaimed_mb, $paused " +
            "FROM android_garbage_collection_events g ORDER BY g.gc_ts LIMIT ${GcsLimit + 1}"
    }
    val slices = { paused: String ->
        "SELECT s.ts, s.dur, t.upid, p.pid, p.name, s.name, NULL, $paused FROM slice s " +
            "JOIN thread_track tt ON s.track_id = tt.id LEFT JOIN thread t ON t.utid = tt.utid " +
            "LEFT JOIN process p ON p.upid = t.upid WHERE $GcSliceWhere ORDER BY s.ts LIMIT ${GcsLimit + 1}"
    }
    listOf(
        module(pausedSql("g.utid", "g.gc_ts", "g.gc_dur")), module("NULL"),
        slices(pausedSql("tt.utid", "s.ts", "s.dur")), slices("NULL"),
    )
}

/** Each process's last value of each memory counter, one row per process with an RSS, biggest RSS first. */
private val atEndSql =
    "SELECT t.upid, p.pid, p.name, " +
        "max(CASE WHEN t.name = 'mem.rss' THEN l.value END) AS rss, " +
        "max(CASE WHEN t.name = 'mem.rss.anon' THEN l.value END), " +
        "max(CASE WHEN t.name = 'mem.rss.file' THEN l.value END), " +
        "max(CASE WHEN t.name = 'mem.swap' THEN l.value END), " +
        "max(CASE WHEN t.name = 'oom_score_adj' THEN l.value END) " +
        "FROM (SELECT track_id, value FROM (SELECT track_id, value, " +
        "row_number() OVER (PARTITION BY track_id ORDER BY ts DESC) AS rn FROM counter WHERE track_id IN " +
        "(SELECT id FROM process_counter_track WHERE name IN ('mem.rss', 'mem.rss.anon', 'mem.rss.file', 'mem.swap', 'oom_score_adj'))) " +
        "WHERE rn = 1) l JOIN process_counter_track t ON l.track_id = t.id LEFT JOIN process p ON p.upid = t.upid " +
        "GROUP BY t.upid HAVING rss IS NOT NULL ORDER BY rss DESC, t.upid LIMIT ${AtEndLimit + 1}"

/** The rows of the first of [sqls] that runs (a missing module or table is a [QueryException]); none, empty. */
private suspend fun firstOf(q: suspend (String) -> QueryRows, sqls: List<String>): List<List<Any?>> {
    for (sql in sqls) {
        try {
            return q(sql).rows
        } catch (_: QueryException) {
        }
    }
    return emptyList()
}

private suspend fun rows(q: suspend (String) -> QueryRows, sql: String): List<List<Any?>> = try {
    q(sql).rows
} catch (_: QueryException) {
    emptyList()
}
