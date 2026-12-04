package com.programmersbox.scrcpyviewer.bugreport.trace

import java.time.Instant
import java.util.Locale

/** A kind of data a trace can hold; the Overview shows which ones this trace has. */
enum class DataSource { Scheduling, CpuFrequency, AppTracing, FrameTimeline, Logcat, MemoryCounters, BatteryCounters, PowerRails, JavaHeap, NativeHeap }

/** What the Trace info tab shows. A value the trace doesn't record is null (or 0 for the counts). */
data class TraceInfo(
    val device: String?,
    val build: String?,
    val sdk: Int?,
    val recordedAt: Instant?,
    val durationNs: Long,
    val traceBytes: Long?,
    val bufferUsedPct: Int?,
    val droppedEvents: Long,
    val overruns: Long,
    val ftraceErrors: Long,
    val config: String?,
    val processorVersion: String,
)

enum class StandOutKind { JankyFrames, LongestMainThreadBlock, ColdStart, AppStartup }

/** One headline fact for the Overview: [value] is the big text, [detail] the line under it, [atNs] where to jump to. */
data class StandOut(val kind: StandOutKind, val value: String, val detail: String, val atNs: Long?)

/** An app start of [type] ("cold", "warm" or "hot"): its total time and the named phases it spent that time in, longest first. */
data class StartupPhases(val app: String, val totalNs: Long, val phases: List<Pair<String, Long>>, val type: String = "cold")

/** "48.2 ms" for a duration in nanoseconds. */
internal fun formatMillis(ns: Long): String = String.format(Locale.ROOT, "%.1f ms", ns / 1_000_000.0)

/** "4.210 s" for a time offset in nanoseconds. */
internal fun formatSeconds(ns: Long): String = String.format(Locale.ROOT, "%.3f s", ns / 1_000_000_000.0)

/**
 * What the Overview and Trace info tabs ask of a loaded trace. Every call is a few small queries to the processor;
 * a table the trace doesn't have counts as no data, never as a failure. Only numbers are formatted into the SQL.
 */
class TraceFacts(private val query: suspend (String) -> QueryRows) {

    suspend fun info(version: String): TraceInfo {
        val meta = rowsOrEmpty("SELECT name, str_value, int_value FROM metadata").associate { r ->
            (r.string(0) ?: "") to (r.string(1) ?: r.long(2)?.toString())
        }
        val stats = rowsOrEmpty("SELECT name, value, severity FROM stats WHERE value > 0")
        fun stat(vararg names: String) = stats.filter { it.string(0) in names }.sumOf { it.long(1) ?: 0L }
        val bounds = rowsOrEmpty("SELECT start_ts, end_ts FROM trace_bounds").firstOrNull()
        val start = bounds?.long(0) ?: 0L
        val bufferSize = stat("traced_buf_buffer_size")
        val bufferUsedPct = if (bufferSize > 0) minOf(100L, stat("traced_buf_bytes_written") * 100 / bufferSize).toInt() else null
        val realtime = rowsOrEmpty("SELECT clock_value FROM clock_snapshot WHERE clock_id = 1 ORDER BY snapshot_id LIMIT 1")
            .firstOrNull()?.long(0)?.takeIf { it > 0 }
        return TraceInfo(
            device = meta["android_device_manufacturer"] ?: meta["system_name"],
            build = meta["android_build_fingerprint"],
            sdk = meta["android_sdk_version"]?.toIntOrNull(),
            recordedAt = realtime?.let { Instant.ofEpochSecond(it / 1_000_000_000L, it % 1_000_000_000L) },
            durationNs = maxOf(0L, (bounds?.long(1) ?: start) - start),
            traceBytes = meta["trace_size_bytes"]?.toLongOrNull(),
            bufferUsedPct = bufferUsedPct,
            droppedEvents = stat("traced_buf_chunks_discarded", "traced_buf_trace_writer_packet_loss"),
            overruns = stat("ftrace_cpu_overrun_end"),
            ftraceErrors = stats.filter { it.string(0)?.startsWith("ftrace_") == true && it.string(2) == "error" }.sumOf { it.long(1) ?: 0L },
            config = meta["trace_config_pbtxt"],
            processorVersion = version,
        )
    }

    suspend fun sources(): Set<DataSource> = buildSet {
        for ((source, sql) in SOURCE_CHECKS) if (rowsOrEmpty("$sql LIMIT 1").isNotEmpty()) add(source)
    }

    /** The facts worth a headline, only for kinds the trace has data for. */
    suspend fun standOuts(): List<StandOut> = buildList {
        val start = rowsOrEmpty("SELECT start_ts FROM trace_bounds").firstOrNull()?.long(0) ?: 0L
        jankyFrames(start)?.let(::add)
        longestMainThreadBlock(start)?.let(::add)
        startup()?.let {
            val cold = it.type == "cold"
            add(
                StandOut(
                    if (cold) StandOutKind.ColdStart else StandOutKind.AppStartup,
                    formatMillis(it.totalNs),
                    if (cold) it.app else "${it.app} (${it.type} start)",
                    null,
                ),
            )
        }
    }

    private suspend fun jankyFrames(start: Long): StandOut? {
        val counts = rowsOrEmpty(
            "SELECT count(*), sum(CASE WHEN jank_type IS NOT NULL AND jank_type != 'None' THEN 1 ELSE 0 END) FROM actual_frame_timeline_slice",
        ).firstOrNull() ?: return null
        val total = counts.long(0) ?: 0L
        if (total == 0L) return null
        val janky = counts.long(1) ?: 0L
        val worst = if (janky == 0L) null else rowsOrEmpty(
            "SELECT ts, dur FROM actual_frame_timeline_slice WHERE jank_type IS NOT NULL AND jank_type != 'None' ORDER BY dur DESC LIMIT 1",
        ).firstOrNull()
        val at = worst?.long(0)
        val detail = if (worst == null || at == null) "no janky frames" else "worst ${formatMillis(worst.long(1) ?: 0L)} at ${formatSeconds(at - start)}"
        return StandOut(StandOutKind.JankyFrames, "$janky of $total", detail, at)
    }

    /**
     * The longest top-level slice on an app process's main thread (the thread whose tid is the pid; app = appid 10000
     * or more). A trace with no app slices falls back to every process, so a system-only trace still has an answer.
     */
    private suspend fun longestMainThreadBlock(start: Long): StandOut? {
        suspend fun longest(appsOnly: Boolean) = rowsOrEmpty(
            """
            SELECT s.ts, s.dur, s.name, p.name
            FROM slice s JOIN thread_track tt ON s.track_id = tt.id
              JOIN thread t USING (utid) JOIN process p USING (upid)
            WHERE t.tid = p.pid AND s.depth = 0 AND s.dur > 0${if (appsOnly) " AND p.android_appid >= 10000" else ""}
            ORDER BY s.dur DESC LIMIT 1
            """.trimIndent(),
        ).firstOrNull()
        val row = longest(appsOnly = true) ?: longest(appsOnly = false) ?: return null
        val ts = row.long(0) ?: return null
        val name = row.string(2) ?: "slice"
        val process = row.string(3)
        val where = if (process.isNullOrEmpty()) "" else " in $process"
        return StandOut(
            StandOutKind.LongestMainThreadBlock,
            formatMillis(row.long(1) ?: 0L),
            "$name$where at ${formatSeconds(ts - start)}",
            ts,
        )
    }

    /** The first cold app start in the trace, else the first of any type; null when the trace has none or the startup module isn't there. */
    suspend fun startup(): StartupPhases? {
        val row = rowsOrEmpty(
            "INCLUDE PERFETTO MODULE android.startup.startups;\n" +
                "SELECT startup_id, package, dur, startup_type FROM android_startups " +
                "ORDER BY (startup_type = 'cold') DESC, ts LIMIT 1",
        ).firstOrNull() ?: return null
        val id = row.long(0) ?: return null
        val phases = rowsOrEmpty(
            "INCLUDE PERFETTO MODULE android.startup.startup_breakdowns;\n" +
                "SELECT reason, sum(dur) AS total FROM android_startup_opinionated_breakdown WHERE startup_id = $id " +
                "GROUP BY reason ORDER BY total DESC",
        ).mapNotNull { r -> r.string(0)?.let { it to (r.long(1) ?: 0L) } }
        return StartupPhases(row.string(1) ?: "", row.long(2) ?: 0L, phases, row.string(3) ?: "cold")
    }

    private suspend fun rowsOrEmpty(sql: String): List<List<Any?>> = try {
        query(sql).rows
    } catch (e: QueryException) {
        emptyList()
    }

    private companion object {
        val SOURCE_CHECKS = listOf(
            DataSource.Scheduling to "SELECT 1 FROM sched_slice",
            DataSource.CpuFrequency to "SELECT 1 FROM cpu_counter_track WHERE name = 'cpufreq'",
            DataSource.AppTracing to "SELECT 1 FROM slice s JOIN thread_track tt ON s.track_id = tt.id",
            DataSource.FrameTimeline to "SELECT 1 FROM actual_frame_timeline_slice",
            DataSource.Logcat to "SELECT 1 FROM android_logs",
            DataSource.MemoryCounters to "SELECT 1 FROM process_counter_track WHERE name LIKE 'mem.rss%'",
            DataSource.BatteryCounters to "SELECT 1 FROM counter_track WHERE name LIKE 'batt.%'",
            DataSource.PowerRails to "SELECT 1 FROM counter_track WHERE name LIKE 'power.rails.%' OR name LIKE 'power.%'",
            DataSource.JavaHeap to "SELECT 1 FROM heap_graph_object",
            DataSource.NativeHeap to "SELECT 1 FROM heap_profile_allocation",
        )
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
