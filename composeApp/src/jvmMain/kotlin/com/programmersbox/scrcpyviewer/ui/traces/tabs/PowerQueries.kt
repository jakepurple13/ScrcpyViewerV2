package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryException
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.double
import com.programmersbox.scrcpyviewer.bugreport.trace.long
import com.programmersbox.scrcpyviewer.bugreport.trace.string
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.ChartSeries
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * What the Power tab shows: the battery's [level] (percent) and [current] (mA) over time, null when the trace lacks
 * that counter; the energy each power rail used over the trace ([rails], biggest first; empty on phones without
 * rails); and the wakelocks held ([wakelocks], grouped by tag and owner, longest held first, at most
 * [WakelocksLimit], which [wakelocksCapped] says). [rangeNs] is the trace's bounds, the charts' time axis.
 */
data class PowerFacts(
    val level: ChartSeries?,
    val current: ChartSeries?,
    val rails: List<RailEnergy>,
    val wakelocks: List<Wakelock>,
    val rangeNs: LongRange = 0L..0L,
    val wakelocksCapped: Boolean = false,
)

/**
 * A power rail ([trackId], its counter track): its [name] (the rail's friendly name), the [subsystem] it belongs to
 * when the trace says, and the energy it used over the trace ([energyUj], µJ: its last energy counter value minus its
 * first) over [spanNs] (its first sample to its last).
 */
data class RailEnergy(val trackId: Long, val name: String, val subsystem: String?, val energyUj: Double, val spanNs: Long) {
    /** The rail's average power over its span in mW; null without a span (one sample). */
    val averageMw: Double? get() = if (spanNs > 0) energyUj / spanNs * 1_000_000.0 else null
}

/**
 * A wakelock [tag] held by [owner] (the uid's package or process, else "uid N"; [KernelOwner] for the kernel's): held
 * [count] times for [totalNs] in all, first at [firstNs].
 */
data class Wakelock(val tag: String, val owner: String, val uid: Long?, val count: Int, val totalNs: Long, val firstNs: Long)

/** The most rows of the wakelocks table. */
const val WakelocksLimit = 500

/** The battery charts' legend labels. */
const val BatteryLevelLabel = "Level (%)"
const val BatteryCurrentLabel = "Current (mA)"

/** µJ as mJ, or as mWh from 1 mWh (3,600 mJ) up: "0.5 mJ", "42 mJ", "3,599 mJ", "1.00 mWh". */
fun formatEnergy(uj: Double): String {
    val mj = uj / 1_000.0
    return when {
        mj >= 3_600 -> String.format(Locale.ROOT, "%.2f mWh", mj / 3_600)
        mj >= 10 -> String.format(Locale.ROOT, "%,d mJ", mj.roundToLong())
        else -> String.format(Locale.ROOT, "%.1f mJ", mj)
    }
}

/** mW as "4.2 mW", "380 mW", or "1.25 W" from 1 W up. */
fun formatPower(mw: Double): String = when {
    mw >= 1_000 -> String.format(Locale.ROOT, "%.2f W", mw / 1_000)
    mw >= 10 -> "${mw.roundToLong()} mW"
    else -> String.format(Locale.ROOT, "%.1f mW", mw)
}

/** mA as "-350 mA", or "0.8 mA" under 10 mA either way. */
fun formatCurrent(ma: Double): String =
    if (abs(ma) >= 10) "${ma.roundToLong()} mA" else String.format(Locale.ROOT, "%.1f mA", ma)

/** A battery level: "80%". */
fun formatPercent(pct: Double): String = "${pct.roundToLong()}%"

/**
 * The Power tab's facts, or null when the trace has none of them: no battery counters, no power rails and no
 * wakelocks. Rails come from the stdlib's `android.power_rails` (else `power.rails.*` counter tracks, without
 * subsystems), wakelocks from `android.app_wakelocks` (else kernel "Wakelock(…)" slices). Only numbers are formatted into the
 * SQL.
 */
suspend fun powerFacts(q: suspend (String) -> QueryRows): PowerFacts? {
    val bounds = rows(q, "SELECT start_ts, end_ts FROM trace_bounds").firstOrNull()
    val range = (bounds?.long(0) ?: 0L)..(bounds?.long(1) ?: 0L)

    val battery = rows(
        q,
        "SELECT t.name, c.ts, c.value FROM counter c JOIN counter_track t ON c.track_id = t.id " +
            "WHERE t.name IN ('batt.capacity_pct', 'batt.current_ua') ORDER BY c.ts",
    ).groupBy({ it.string(0) }, { r -> (r.long(1) ?: 0L) to (r.double(2) ?: 0.0) })
    val level = battery["batt.capacity_pct"]?.let { ChartSeries(BatteryLevelLabel, thin(it)) }
    val current = battery["batt.current_ua"]?.let { pts -> ChartSeries(BatteryCurrentLabel, thin(pts.map { (t, ua) -> t to ua / 1_000.0 })) }

    val rails = firstNonEmpty(q, railQueries).mapNotNull { r ->
        val id = r.long(0) ?: return@mapNotNull null
        RailEnergy(id, r.string(1)?.takeIf { it.isNotBlank() } ?: "rail $id", r.string(2)?.takeIf { it.isNotBlank() },
            (r.double(3) ?: 0.0).coerceAtLeast(0.0), r.long(4) ?: 0L)
    }.sortedWith(compareByDescending<RailEnergy> { it.energyUj }.thenBy { it.name })

    val lockRows = firstNonEmpty(q, wakelockQueries)
    val wakelocks = lockRows.take(WakelocksLimit).mapNotNull { r ->
        val tag = r.string(0) ?: return@mapNotNull null
        val uid = r.long(1)
        val owner = r.string(5)?.takeIf { it.isNotBlank() }
            ?: uid?.let { "uid $it" }
            ?: unnamed("pid", r.long(6))
        Wakelock(tag, owner, uid, (r.long(2) ?: 0L).toInt(), r.long(3) ?: 0L, r.long(4) ?: 0L)
    }
    if (level == null && current == null && rails.isEmpty() && wakelocks.isEmpty()) return null
    return PowerFacts(level, current, rails, wakelocks, range, wakelocksCapped = lockRows.size > WakelocksLimit)
}

/**
 * Whether the trace has any power data (battery counters, power rails or wakelocks), which lights the Power tab.
 * One-row checks, each stopping at its first match.
 */
suspend fun hasPowerData(q: suspend (String) -> QueryRows): Boolean = listOf(
    "SELECT 1 FROM counter_track WHERE name IN ('batt.capacity_pct', 'batt.current_ua') LIMIT 1",
    "SELECT 1 FROM counter_track WHERE type = 'power_rails' OR name GLOB 'power.rails.*' LIMIT 1",
    "INCLUDE PERFETTO MODULE android.app_wakelocks;\nSELECT 1 FROM android_app_wakelocks LIMIT 1",
    "SELECT 1 FROM slice s WHERE $WakelockSliceWhere LIMIT 1",
).any { rows(q, it).isNotEmpty() }

/** A rail's energy over the trace (its last counter value minus its first) and span, for the track id in [track]. */
private fun railEnergySql(track: String) =
    "(SELECT c.value FROM counter c WHERE c.track_id = $track ORDER BY c.ts DESC LIMIT 1) - " +
        "(SELECT c.value FROM counter c WHERE c.track_id = $track ORDER BY c.ts LIMIT 1), " +
        "(SELECT max(c.ts) - min(c.ts) FROM counter c WHERE c.track_id = $track)"

/** The stdlib's rails (with their subsystems), then the raw `power.rails.*` counter tracks, named without the prefix. */
private val railQueries = listOf(
    "INCLUDE PERFETTO MODULE android.power_rails;\n" +
        "SELECT m.track_id, coalesce(m.friendly_name, m.power_rail_name), m.subsystem_name, ${railEnergySql("m.track_id")} " +
        "FROM android_power_rails_metadata m",
    "SELECT t.id, CASE WHEN t.name GLOB 'power.rails.*' THEN substr(t.name, 13) ELSE t.name END, NULL, ${railEnergySql("t.id")} " +
        "FROM counter_track t WHERE t.type = 'power_rails' OR t.name GLOB 'power.rails.*'",
)

/**
 * A kernel wakelock slice: the processor names each one held "Wakelock(<tag>)", from the kernel's
 * power/wakeup_source_activate and _deactivate events. App sections named "WakeLock" (GMS has them) are not wakelocks.
 */
private const val WakelockSliceWhere = "s.name GLOB 'Wakelock(*)'"

/**
 * Wakelocks grouped by tag and owner, longest total first: the stdlib's app wakelocks (owner by the uid's package,
 * else a process with that uid), then kernel wakelock slices (owner [KernelOwner]; one still held at the end counts
 * to the trace's end). Columns: tag, uid, count, total, first, owner name, owner pid.
 */
private val wakelockQueries = listOf(
    "INCLUDE PERFETTO MODULE android.app_wakelocks;\n" +
        "SELECT w.name, w.uid, count(*), sum(w.dur) AS total, min(w.ts), " +
        "coalesce((SELECT pl.package_name FROM package_list pl WHERE pl.uid = w.uid % 100000 ORDER BY pl.package_name LIMIT 1), " +
        "(SELECT p.name FROM process p WHERE p.uid = w.uid AND p.name IS NOT NULL ORDER BY p.upid LIMIT 1)), NULL " +
        "FROM android_app_wakelocks w GROUP BY w.name, w.uid ORDER BY total DESC, w.name LIMIT ${WakelocksLimit + 1}",
    // "Wakelock(" is 9 characters: the tag is what follows, without the closing parenthesis.
    "SELECT substr(s.name, 10, length(s.name) - 10) AS tag, NULL, count(*), " +
        "sum(CASE WHEN s.dur < 0 THEN (SELECT end_ts FROM trace_bounds) - s.ts ELSE s.dur END) AS total, min(s.ts), " +
        "'$KernelOwner', NULL FROM slice s WHERE $WakelockSliceWhere GROUP BY tag ORDER BY total DESC, tag LIMIT ${WakelocksLimit + 1}",
)

/** A kernel wakelock's owner in the table. */
const val KernelOwner = "kernel"

/** The rows of the first of [sqls] that runs and has rows (a missing module or table is a [QueryException]); none, empty. */
private suspend fun firstNonEmpty(q: suspend (String) -> QueryRows, sqls: List<String>): List<List<Any?>> {
    for (sql in sqls) {
        val found = rows(q, sql)
        if (found.isNotEmpty()) return found
    }
    return emptyList()
}

private suspend fun rows(q: suspend (String) -> QueryRows, sql: String): List<List<Any?>> = try {
    q(sql).rows
} catch (_: QueryException) {
    emptyList()
}
