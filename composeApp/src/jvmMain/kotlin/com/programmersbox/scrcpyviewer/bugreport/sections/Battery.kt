package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class BatteryLevelPoint(val atMillis: Long, val level: Int, val charging: Boolean)

data class BatteryUse(val name: String, val percent: Double)

data class BatteryData(
    val history: List<BatteryLevelPoint>,
    val unpluggedAtMillis: Long?,
    val use: List<BatteryUse>,
    /** The highest `temp=` in the history, in degrees; null when the history has none. */
    val maxTempC: Double? = null,
    /**
     * How long the screen was on (between the unplug and the replug, when those are known); null when the history has
     * no screen lines.
     */
    val screenOnMillis: Long? = null,
    /** The first time charging started again after [unpluggedAtMillis]; null when it stayed on battery. */
    val repluggedAtMillis: Long? = null,
)

/** The four tiles above the battery chart; a null is a value the report can't give. */
data class BatterySummary(
    val onBatteryMillis: Long?,
    val drainPerHour: Double?,
    val maxTempC: Double?,
    val screenOnMillis: Long?,
)

private const val MinDrainMillis = 15 * 60_000L

/**
 * The tiles' values. Time on battery runs from the unplug to the replug, else to [takenAtMillis], else to the last
 * history reading (a report taken over USB is usually taken while charging). Drain is the percent lost over that time,
 * from the readings on battery in it; null under 15 minutes, without two such readings, or when the level rose.
 */
fun batterySummary(data: BatteryData, takenAtMillis: Long?): BatterySummary {
    val unplugged = data.unpluggedAtMillis
    val end = data.repluggedAtMillis ?: takenAtMillis ?: data.history.lastOrNull()?.atMillis
    val onBattery = if (unplugged != null && end != null) (end - unplugged).coerceAtLeast(0) else null
    val after = if (unplugged != null && end != null) {
        data.history.filter { !it.charging && it.atMillis >= unplugged && it.atMillis <= end }
    } else {
        emptyList()
    }
    val drop = if (after.size >= 2) after.first().level - after.last().level else null
    val drain = if (onBattery != null && onBattery >= MinDrainMillis && drop != null && drop >= 0) {
        drop / (onBattery / 3_600_000.0)
    } else {
        null
    }
    return BatterySummary(onBattery, drain, data.maxTempC, data.screenOnMillis)
}

// Before Android 14: `+1h2m3s456ms (2) 097 …`, offsets from the last RESET:TIME (or "0").
private val historyLine = Regex("^\\s*(\\+?\\S+)\\s+\\(\\d+\\)\\s+(.*)$")
// Android 14+: `11-30 07:15:00.000 097 84a80040 …`, wall-clock time without the year.
private val stampedLine = Regex("^\\s*(\\d\\d)-(\\d\\d) (\\d\\d):(\\d\\d):(\\d\\d)\\.(\\d{3}) (.*)$")
private val resetTime = Regex("RESET:TIME:\\s*(\\d{4}-\\d\\d-\\d\\d-\\d\\d-\\d\\d-\\d\\d)")
private val resetFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss")
private val levelToken = Regex("^\\d{1,3}$")
private val whitespace = Regex("\\s+")
// `Uid u0a216: 150.0 ( … )` before Android 12, `UID u0a216: 150.0 fg: …` since.
private val uidPower = Regex("^\\s*(?:Uid|UID)\\s+(\\S+?):\\s*([\\d.]+)")

/**
 * Battery level history, unplug time and per-uid use from `dumpsys batterystats`, uids named by [names]. The history
 * keeps one point per change of level or charging, plus the last line. Null without that section.
 */
fun readBattery(file: BugReportFile, names: UidNames = UidNames.Empty): BatteryData? {
    val section = file.dumpsys("batterystats") ?: return null
    val zone = ZoneId.systemDefault()
    val taken = file.header.takenAt
    var base = taken?.atZone(zone)?.toInstant()?.toEpochMilli() ?: 0L
    val history = mutableListOf<BatteryLevelPoint>()
    var last: BatteryLevelPoint? = null
    var charging = false
    var unplugged: Long? = null
    var replugged: Long? = null
    var maxTemp: Double? = null
    var anyScreen = false
    var screenSince: Long? = null
    var lastAt: Long? = null
    val screenStretches = mutableListOf<LongRange>()
    val use = mutableListOf<BatteryUse>()

    // A stamped line has no year: the report's, or the one before when that would put it after the report.
    fun stampedAt(m: MatchResult): Long? {
        val g = m.groupValues.subList(1, 7).map { it.toIntOrNull() ?: return null }
        val year = taken?.year ?: return null
        var t = runCatching { LocalDateTime.of(year, g[0], g[1], g[2], g[3], g[4], g[5] * 1_000_000) }.getOrNull()
            ?: return null
        if (t.isAfter(taken.plusDays(1))) t = t.minusYears(1)
        return t.atZone(zone).toInstant().toEpochMilli()
    }

    file.useLines(section) { lines ->
        var inHistory = false
        var inUse = false
        for (line in lines) {
            if (line.startsWith("Battery History")) {
                inHistory = true
                continue
            }
            // The history block ends at the next unindented line; later blocks repeat stamped lines.
            if (inHistory && line.isNotEmpty() && !line[0].isWhitespace()) inHistory = false
            if (inUse) {
                if (line.isBlank()) {
                    inUse = false
                } else {
                    uidPower.find(line)?.let { m ->
                        m.groupValues[2].toDoubleOrNull()?.let { use += BatteryUse(names.name(m.groupValues[1]), it) }
                    }
                }
                continue
            }
            if (line.trim().startsWith("Estimated power use")) {
                inUse = true
                continue
            }
            if (!inHistory) continue
            val at: Long
            val rest: String
            val stamped = stampedLine.find(line)
            if (stamped != null) {
                at = stampedAt(stamped) ?: continue
                rest = stamped.groupValues[7]
            } else {
                val h = historyLine.find(line) ?: continue
                rest = h.groupValues[2]
                resetTime.find(rest)?.let {
                    runCatching { LocalDateTime.parse(it.groupValues[1], resetFormat) }.getOrNull()?.let { t ->
                        base = t.atZone(zone).toInstant().toEpochMilli()
                    }
                }
                val offset = if (h.groupValues[1] == "0") 0L else parseDurationMillis(h.groupValues[1]) ?: continue
                at = base + offset
            }
            val tokens = rest.trim().split(whitespace)
            val wasCharging = charging
            lastAt = at
            for (t in tokens) {
                when (t) {
                    "+screen" -> {
                        anyScreen = true
                        if (screenSince == null) screenSince = at
                    }
                    "-screen" -> {
                        anyScreen = true
                        screenSince?.let { screenStretches += it..at }
                        screenSince = null
                    }
                }
                if (t.startsWith("temp=")) {
                    // Tenths of a degree: temp=252 is 25.2.
                    t.substringAfter('=').toIntOrNull()?.let { v -> maxTemp = maxOf(maxTemp ?: Double.NEGATIVE_INFINITY, v / 10.0) }
                }
                when (t.substringBefore('=')) {
                    "status" -> when (t.substringAfter('=')) {
                        "charging", "full" -> charging = true
                        "discharging", "not-charging" -> charging = false
                    }
                    "plug" -> charging = t.substringAfter('=') != "none"
                }
            }
            if (wasCharging && !charging) {
                unplugged = at
                replugged = null
            }
            if (!wasCharging && charging && unplugged != null && replugged == null) replugged = at
            tokens.firstOrNull()?.takeIf { levelToken.matches(it) }?.toIntOrNull()?.let { level ->
                val point = BatteryLevelPoint(at, level, charging)
                val prev = history.lastOrNull()
                if (prev == null || prev.level != level || prev.charging != charging) history += point
                last = point
            }
        }
    }
    last?.let { if (history.lastOrNull() != it) history += it }

    val total = use.sumOf { it.percent }
    val percents = if (total > 0) use.map { BatteryUse(it.name, it.percent / total * 100) } else emptyList()
    // A screen still on at the end ran to the last history line. Only time between the unplug and the replug counts
    // when those are known.
    val end = lastAt
    if (end != null) screenSince?.let { screenStretches += it..end }
    val from = unplugged
    val to = replugged
    val screenOn = if (!anyScreen) null else screenStretches.sumOf { r ->
        val a = if (from != null) maxOf(r.first, from) else r.first
        val b = if (to != null) minOf(r.last, to) else r.last
        (b - a).coerceAtLeast(0)
    }
    return BatteryData(history, unplugged, percents.sortedByDescending { it.percent }, maxTemp, screenOn, replugged)
}
