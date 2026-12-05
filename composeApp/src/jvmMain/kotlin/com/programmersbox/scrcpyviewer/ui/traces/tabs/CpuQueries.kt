package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.firstRows
import com.programmersbox.scrcpyviewer.bugreport.trace.long
import com.programmersbox.scrcpyviewer.bugreport.trace.rowsOrEmpty
import com.programmersbox.scrcpyviewer.bugreport.trace.string
import com.programmersbox.scrcpyviewer.bugreport.trace.traceRange
import java.util.Locale

/**
 * What the CPU tab shows: each CPU's use ([perCore]), CPU time by process ([byProcess], most first, at most
 * [ProcessesLimit]), each cluster's time at each frequency ([freqResidency]) and the busiest threads ([topThreads], at
 * most [TopThreadsLimit]). [spanNs] is the trace's length, which the use is a share of. [processesCapped] and
 * [threadsCapped] say a table stopped at its limit. A trace with cpufreq but no scheduling has only [freqResidency].
 */
data class CpuFacts(
    val perCore: List<CoreUse>,
    val byProcess: List<ProcessCpu>,
    val freqResidency: List<ClusterFreqs>,
    val topThreads: List<ThreadCpu>,
    val spanNs: Long = 0L,
    val processesCapped: Boolean = false,
    val threadsCapped: Boolean = false,
)

/** CPU [cpu] ran threads other than the idle task for [busyNs] of the trace's [spanNs]. */
data class CoreUse(val cpu: Int, val busyNs: Long, val spanNs: Long) {
    /** The busy share of the span, 0 to 1. */
    val fraction: Float get() = if (spanNs <= 0) 0f else (busyNs.toDouble() / spanNs).toFloat().coerceIn(0f, 1f)
}

/** A process (keyed by [upid]; pids are reused) and the CPU time its threads ran. [name] is shown as is. */
data class ProcessCpu(val upid: Long, val pid: Long?, val name: String, val cpuNs: Long)

/**
 * A thread (keyed by [utid]): how long it ran ([runningNs]) and waited to run ([runnableNs], states R and R+; null
 * when the trace has no thread states). [process] is its process's shown name, null when it has none.
 */
data class ThreadCpu(val utid: Long, val tid: Long?, val name: String, val process: String?, val runningNs: Long, val runnableNs: Long?)

/** [ns] spent at [khz]. */
data class FreqTime(val khz: Long, val ns: Long)

/**
 * The CPUs ([cpus], lowest first) that share one frequency table, and the time they spent at each frequency
 * ([freqs], lowest first; the CPUs' average, so a cluster's times add up to about the trace's length).
 */
data class ClusterFreqs(val cpus: List<Int>, val freqs: List<FreqTime>) {
    val label: String get() = clusterLabel(cpus)
}

/** The most processes the by-process table lists. */
const val ProcessesLimit = 500

/** The most threads the top-threads table lists. */
const val TopThreadsLimit = 200

/** "CPU 0–3" for a run of CPUs, "CPU 4" for one, "CPU 0, 2, 5" otherwise. */
fun clusterLabel(cpus: List<Int>): String = when {
    cpus.size == 1 -> "CPU ${cpus.single()}"
    cpus.zipWithNext().all { (a, b) -> b == a + 1 } -> "CPU ${cpus.first()}–${cpus.last()}"
    else -> "CPU ${cpus.joinToString(", ")}"
}

/** A share, 0 to 1, as "12.3 %". */
fun formatShare(share: Double): String = String.format(Locale.ROOT, "%.1f %%", share * 100)

/** A frequency in kHz (as cpufreq counts) as "1800 MHz". */
fun formatFreq(khz: Long): String = "${khz / 1000} MHz"

/** A process or thread with no name: "<unknown> (pid N)". */
internal fun unnamed(kind: String, id: Long?): String = if (id == null) "<unknown>" else "<unknown> ($kind $id)"

/** [name], or [unnamed] for a blank or missing one. */
internal fun named(name: String?, kind: String, id: Long?): String = name?.takeIf { it.isNotBlank() } ?: unnamed(kind, id)

/**
 * The CPU tab's facts, or null when the trace has neither scheduling (`sched`) nor cpufreq counters. Times are
 * clipped to the trace's bounds, and a slice still running at the end (dur -1) runs to the end. Only numbers are
 * formatted into the SQL.
 */
suspend fun cpuFacts(q: suspend (String) -> QueryRows): CpuFacts? {
    val range = traceRange(q)
    val start = range.first
    val end = range.last
    val span = (end - start).coerceAtLeast(0L)

    // The part of [ts, ts + dur) inside the trace.
    fun clipped(ts: String, dur: String) =
        "max(0, min(CASE WHEN $dur < 0 THEN $end ELSE $ts + $dur END, $end) - max($ts, $start))"
    val schedTime = clipped("s.ts", "s.dur")

    val perCore = rowsOrEmpty(
        q,
        "SELECT s.cpu, sum(CASE WHEN s.utid != 0 THEN $schedTime ELSE 0 END) FROM sched s GROUP BY s.cpu ORDER BY s.cpu",
    ).mapNotNull { r -> r.long(0)?.let { CoreUse(it.toInt(), r.long(1) ?: 0L, span) } }

    val processRows = if (perCore.isEmpty()) emptyList() else rowsOrEmpty(
        q,
        "SELECT p.upid, p.pid, p.name, sum($schedTime) AS cpu_ns FROM sched s " +
            "JOIN thread t ON s.utid = t.utid JOIN process p ON t.upid = p.upid " +
            "WHERE s.utid != 0 GROUP BY p.upid ORDER BY cpu_ns DESC, p.upid LIMIT ${ProcessesLimit + 1}",
    )
    val byProcess = processRows.take(ProcessesLimit).mapNotNull { r ->
        val upid = r.long(0) ?: return@mapNotNull null
        val pid = r.long(1)
        ProcessCpu(upid, pid, named(r.string(2), "pid", pid), r.long(3) ?: 0L)
    }

    val threadRows = if (perCore.isEmpty()) emptyList() else rowsOrEmpty(
        q,
        "SELECT t.utid, t.tid, t.name, p.upid, p.pid, p.name, sum($schedTime) AS running FROM sched s " +
            "JOIN thread t ON s.utid = t.utid LEFT JOIN process p ON t.upid = p.upid " +
            "WHERE s.utid != 0 GROUP BY t.utid ORDER BY running DESC, t.utid LIMIT ${TopThreadsLimit + 1}",
    )
    val shownThreads = threadRows.take(TopThreadsLimit).filter { it.long(0) != null }
    val runnable = runnableTimes(q, shownThreads.map { it.long(0)!! }, ::clipped)
    val topThreads = shownThreads.map { r ->
        val utid = r.long(0)!!
        val tid = r.long(1)
        val process = if (r.long(3) == null) null else named(r.string(5), "pid", r.long(4))
        ThreadCpu(
            utid, tid, named(r.string(2), "tid", tid), process, r.long(6) ?: 0L,
            runnable?.let { it[utid] ?: 0L },
        )
    }

    val freqs = freqResidency(q, ::clipped)
    if (perCore.isEmpty() && freqs.isEmpty()) return null
    return CpuFacts(
        perCore, byProcess, freqs, topThreads, span,
        processesCapped = processRows.size > ProcessesLimit, threadsCapped = threadRows.size > TopThreadsLimit,
    )
}

/**
 * How long each of [utids] waited to run (thread states R and R+), or null when the trace has no thread states (the
 * table is missing or empty), so the column says it doesn't know rather than 0.
 */
private suspend fun runnableTimes(
    q: suspend (String) -> QueryRows,
    utids: List<Long>,
    clipped: (String, String) -> String,
): Map<Long, Long>? {
    if (utids.isEmpty()) return emptyMap()
    val any = rowsOrEmpty(q, "SELECT 1 FROM thread_state LIMIT 1").isNotEmpty()
    if (!any) return null
    return rowsOrEmpty(
        q,
        "SELECT st.utid, sum(${clipped("st.ts", "st.dur")}) FROM thread_state st " +
            "WHERE st.state IN ('R', 'R+') AND st.utid IN (${utids.joinToString(",")}) GROUP BY st.utid",
    ).mapNotNull { r -> r.long(0)?.let { it to (r.long(1) ?: 0L) } }.toMap()
}

/**
 * Each cluster's time at each frequency. Each value holds until the CPU's next change, the last one until the trace's
 * end. From the stdlib's `linux.cpu.frequency` module, or the raw cpufreq counters when the processor lacks it. The
 * clusters are the trace's own (`cpu.cluster_id`) when it recorded CPU info or has more than one; otherwise CPUs whose
 * sets of frequencies seen are the same form one cluster. A cluster's times are its CPUs' average.
 */
private suspend fun freqResidency(q: suspend (String) -> QueryRows, clipped: (String, String) -> String): List<ClusterFreqs> {
    val time = clipped("f.ts", "f.dur")
    val module = "INCLUDE PERFETTO MODULE linux.cpu.frequency;\n" +
        "SELECT f.cpu, f.freq, sum($time) FROM cpu_frequency_counters f GROUP BY f.cpu, f.freq"
    // The last value has no next change: a dur of -1, which runs to the trace's end.
    val raw = "SELECT f.cpu, f.freq, sum($time) FROM (" +
        "SELECT t.cpu AS cpu, CAST(c.value AS INT) AS freq, c.ts AS ts, " +
        "coalesce(LEAD(c.ts) OVER (PARTITION BY c.track_id ORDER BY c.ts) - c.ts, -1) AS dur " +
        "FROM counter c JOIN cpu_counter_track t ON c.track_id = t.id WHERE t.name = 'cpufreq') f " +
        "GROUP BY f.cpu, f.freq"
    val found = firstRows(q, listOf(module, raw), skipEmpty = false)
    val byCpu = mutableMapOf<Int, MutableMap<Long, Long>>()
    for (r in found) {
        val cpu = r.long(0)?.toInt() ?: continue
        val khz = r.long(1) ?: continue
        byCpu.getOrPut(cpu) { mutableMapOf() }.merge(khz, r.long(2) ?: 0L, Long::plus)
    }
    val (clusterOf, recorded) = clusterIds(q)
    val trusted = recorded || clusterOf.values.toSet().size > 1
    val groups: Collection<List<Int>> = if (trusted && clusterOf.isNotEmpty() && byCpu.keys.all { it in clusterOf }) {
        byCpu.keys.groupBy { clusterOf.getValue(it) }.values
    } else {
        byCpu.entries.groupBy({ it.value.keys.toSortedSet().toList() }, { it.key }).values
    }
    return groups
        .map { cpus ->
            val sorted = cpus.sorted()
            val table = sorted.flatMap { byCpu.getValue(it).keys }.toSortedSet()
            val freqs = table.map { khz -> FreqTime(khz, sorted.sumOf { byCpu.getValue(it)[khz] ?: 0L } / sorted.size) }
            ClusterFreqs(sorted, freqs.filter { it.ns > 0 })
        }
        .sortedBy { it.cpus.first() }
}

/**
 * Each CPU's cluster from the trace's `cpu` table, which the processor fills from the recorded CPU info (CPUs that
 * share a frequency table), and whether that info was recorded (a CPU has its `processor`). Empty when the table or
 * column is missing. A trace without CPU info has every CPU in cluster 0, so there one distinct id means "not known"
 * and the caller groups by the frequencies seen instead; with CPU info, one id is one real cluster.
 */
private suspend fun clusterIds(q: suspend (String) -> QueryRows): Pair<Map<Int, Long>, Boolean> {
    val rows = rowsOrEmpty(q, "SELECT c.cpu, c.cluster_id, c.processor FROM cpu c WHERE c.cpu IS NOT NULL AND c.cluster_id IS NOT NULL")
    val clusters = rows.mapNotNull { r ->
        val cpu = r.long(0)?.toInt() ?: return@mapNotNull null
        val cluster = r.long(1) ?: return@mapNotNull null
        cpu to cluster
    }.toMap()
    return clusters to rows.any { !it.string(2).isNullOrEmpty() }
}

