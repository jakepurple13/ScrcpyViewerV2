package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.Section

/** What the phone was plugged into when the report was taken; [None] is on battery. */
enum class Charger { None, Ac, Usb, Wireless, Dock }

/** A kernel wake source: how many times it woke the CPU and, when the table has it, how long it was held. */
data class WakeSource(val name: String, val wakeups: Long, val activeMillis: Long?)

/**
 * Power state at report time. Battery facts come from `dumpsys battery` (a null is a value the report lacks or a
 * sentinel such as Samsung's 0 max charging current); [awake] is `mWakefulness` (Awake, Asleep, Dozing, Dreaming);
 * [deepIdle] and [lightIdle] are deviceidle's raw `mState` and `mLightState` (ACTIVE, IDLE, …); [deepEnabled] and
 * [lightEnabled] its `mDeepEnabled` and `mLightEnabled` (false when that Doze mode is turned off, null when not
 * reported); [wakeSources] the top 8 kernel wake sources by wakeups, empty without that table. Each fact is from the
 * latest snapshot that has it.
 */
data class PowerData(
    val charger: Charger?,
    val maxCurrentMa: Int?,
    val maxVoltageMv: Int?,
    val voltageMv: Int?,
    val health: String?,
    val technology: String?,
    val tempC: Double?,
    val level: Int?,
    val awake: String?,
    val deepIdle: String?,
    val lightIdle: String?,
    val wakeLocksHeld: Int?,
    val jobs: Int?,
    val wakeSources: List<WakeSource>,
    val deepEnabled: Boolean? = null,
    val lightEnabled: Boolean? = null,
)

/** How many wake sources the section keeps. */
private const val TopWakeSources = 8

// `  USB powered: true`, `  voltage: 4413`; Samsung's ` Time when the latest updated value …: 0` lines are ignored.
private val batteryLine = Regex("^\\s*([A-Za-z][A-Za-z ]*?):\\s*(.*?)\\s*$")
private val wakefulness = Regex("^\\s*mWakefulness=(\\w+)")
private val wakeLocks = Regex("^Wake Locks: size=(\\d+)")
private val idleStates = Regex("^\\s*mState=([A-Z_]+)\\s+mLightState=([A-Z_]+)")
private val idleEnabled = Regex("^\\s*mLightEnabled=(true|false)\\s+mDeepEnabled=(true|false)")
private val registered = Regex("^Registered (\\d+) jobs?:")
private val jobLine = Regex("^(\\s*)JOB ")

// Runs of tabs: a row with an empty cell collapses and no longer fits the header, so it is skipped. The tables in
// real reports are full.
private val cells = Regex("\\t+")

private val healthNames = mapOf(
    1 to "Unknown", 2 to "Good", 3 to "Overheat", 4 to "Dead", 5 to "Over voltage", 6 to "Failure", 7 to "Cold",
)

private val wakefulnessNames = mapOf("0" to "Asleep", "1" to "Awake", "2" to "Dreaming", "3" to "Dozing")

/**
 * The report's Power & Doze section from `dumpsys battery`, `dumpsys power`, `dumpsys deviceidle`, `dumpsys
 * jobscheduler` and the `KERNEL WAKE SOURCES` table. A service dumped at several priorities gives each fact from the
 * last block that has it (CRITICAL comes first, so the last is the later snapshot: "now"). Null when the report has
 * none of them; a missing source leaves its facts null.
 */
fun readPower(file: BugReportFile): PowerData? {
    val battery = file.dumpsysAll("battery").map { keyValues(file, it) }.lastOrNull { it.isNotEmpty() }.orEmpty()
    val power = file.dumpsysAll("power").map { powerFacts(file, it) }
    val idleBlocks = file.dumpsysAll("deviceidle").map { idleFacts(file, it) }
    val idle = idleBlocks.lastNotNull { it.first }
    val enabled = idleBlocks.lastNotNull { it.second }
    val jobs = file.dumpsysAll("jobscheduler").lastNotNull { jobCount(file, it) }
    val wake = file.section("KERNEL WAKE SOURCES")?.let { wakeSources(file, it) }.orEmpty()

    val awake = power.lastNotNull { it.first }
    val locks = power.lastNotNull { it.second }
    val nothing = battery.isEmpty() && awake == null && locks == null && idle == null && enabled == null &&
        jobs == null
    if (nothing && wake.isEmpty()) return null

    fun int(key: String) = battery[key]?.toIntOrNull()

    // µA or µV to milli; 0 (Samsung) and the int sentinels mean "not reported".
    fun milli(key: String) = int(key)?.takeIf { it in 1 until Int.MAX_VALUE }?.let { it / 1000 }?.takeIf { it > 0 }
    val chargerKeys = listOf(
        "AC powered" to Charger.Ac, "USB powered" to Charger.Usb,
        "Wireless powered" to Charger.Wireless, "Dock powered" to Charger.Dock,
    )
    val charger = if (chargerKeys.none { it.first in battery }) {
        null
    } else {
        chargerKeys.firstOrNull { battery[it.first] == "true" }?.second ?: Charger.None
    }
    return PowerData(
        charger = charger,
        maxCurrentMa = milli("Max charging current"),
        maxVoltageMv = milli("Max charging voltage"),
        voltageMv = int("voltage")?.takeIf { it in 1..100_000 },
        health = int("health")?.let(healthNames::get),
        technology = battery["technology"]?.takeIf { it.isNotBlank() },
        // Tenths of a degree; anything past ±200 °C is a sentinel.
        tempC = int("temperature")?.takeIf { it in -2000..2000 }?.let { it / 10.0 },
        level = int("level")?.takeIf { it in 0..100 },
        awake = awake,
        deepIdle = idle?.groupValues?.get(1),
        lightIdle = idle?.groupValues?.get(2),
        wakeLocksHeld = locks,
        jobs = jobs,
        wakeSources = wake,
        deepEnabled = enabled?.groupValues?.get(2)?.toBooleanStrict(),
        lightEnabled = enabled?.groupValues?.get(1)?.toBooleanStrict(),
    )
}

/** The last non-null [pick] over the list: the latest snapshot's value. */
private inline fun <T, R : Any> List<T>.lastNotNull(pick: (T) -> R?): R? {
    for (i in indices.reversed()) pick(this[i])?.let { return it }
    return null
}

/** [s]'s `mState`/`mLightState` line and `mLightEnabled`/`mDeepEnabled` line, each null when the block lacks it. */
private fun idleFacts(file: BugReportFile, s: Section): Pair<MatchResult?, MatchResult?> = file.useLines(s) { lines ->
    var states: MatchResult? = null
    var enabled: MatchResult? = null
    for (line in lines) {
        if (states == null) states = idleStates.find(line)
        if (enabled == null) enabled = idleEnabled.find(line)
        if (states != null && enabled != null) break
    }
    states to enabled
}

/** The `key: value` lines in [s], each key's first value. */
private fun keyValues(file: BugReportFile, s: Section): Map<String, String> = file.useLines(s) { lines ->
    val out = LinkedHashMap<String, String>()
    for (line in lines) {
        val m = batteryLine.find(line) ?: continue
        out.putIfAbsent(m.groupValues[1], m.groupValues[2])
    }
    out
}

/** [s]'s wakefulness (named) and wake lock count, each null when the block lacks it. */
private fun powerFacts(file: BugReportFile, s: Section): Pair<String?, Int?> = file.useLines(s) { lines ->
    var awake: String? = null
    var locks: Int? = null
    for (line in lines) {
        if (awake == null) {
            wakefulness.find(line)?.let { m -> awake = m.groupValues[1].let { wakefulnessNames[it] ?: it } }
        }
        if (locks == null) wakeLocks.find(line)?.let { locks = it.groupValues[1].toInt() }
        if (awake != null && locks != null) break
    }
    awake to locks
}

/**
 * The registered jobs in [s]: the `JOB …` lines (`JOB #…` and namespaced `JOB ns:…`) at the first one's indent under
 * `Registered N jobs:`, up to the next unindented heading; N when no job line follows a non-zero N. Without that
 * heading, the job lines at the shallowest indent (two spaces or fewer). Null when the block has no jobs list.
 */
private fun jobCount(file: BugReportFile, s: Section): Int? = file.useLines(s) { lines ->
    var header: Int? = null
    var indent: Int? = null
    var counted = 0
    var looseIndent = Int.MAX_VALUE
    var loose = 0
    for (line in lines) {
        val r = registered.find(line)
        if (header == null && r != null) {
            header = r.groupValues[1].toInt()
            continue
        }
        val j = jobLine.find(line)
        if (header == null) {
            // No heading yet: keep the shallowest job lines in case the block has none.
            val d = j?.groupValues?.get(1)?.length ?: continue
            if (d > 2) continue
            if (d < looseIndent) {
                looseIndent = d
                loose = 0
            }
            if (d == looseIndent) loose++
            continue
        }
        if (j != null) {
            val d = j.groupValues[1].length
            if (indent == null) indent = d
            if (d == indent) counted++
            continue
        }
        // An unindented heading after the list ends it.
        if (line.isNotEmpty() && !line[0].isWhitespace()) break
    }
    when {
        header != null -> if (counted == 0) header else counted
        loose > 0 -> loose
        else -> null
    }
}

/**
 * The [TopWakeSources] wake sources with the most wakeups in the tab-separated table [s], whose first row names the
 * columns (`name`, `wakeup_count`, `total_time` when present). Rows without wakeups, or that don't fit the header,
 * are left out.
 */
private fun wakeSources(file: BugReportFile, s: Section): List<WakeSource> = file.useLines(s) { lines ->
    var nameAt = -1
    var wakeAt = -1
    var timeAt = -1
    var width = 0
    val out = mutableListOf<WakeSource>()
    for (line in lines) {
        if (line.isBlank() || line.startsWith("------")) continue
        val row = line.split(cells).map { it.trim() }
        if (wakeAt < 0) {
            if ("name" in row && "wakeup_count" in row) {
                nameAt = row.indexOf("name")
                wakeAt = row.indexOf("wakeup_count")
                timeAt = row.indexOf("total_time")
                width = row.size
            }
            continue
        }
        if (row.size != width) continue
        val name = row[nameAt].ifEmpty { null } ?: continue
        val wakeups = row[wakeAt].toLongOrNull()?.takeIf { it > 0 } ?: continue
        out += WakeSource(name, wakeups, if (timeAt >= 0) row[timeAt].toLongOrNull() else null)
    }
    out.sortedByDescending { it.wakeups }.take(TopWakeSources)
}
