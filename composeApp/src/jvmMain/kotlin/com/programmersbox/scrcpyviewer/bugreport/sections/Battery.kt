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
)

private val historyLine = Regex("^\\s*(\\+?\\S+)\\s+\\(\\d+\\)\\s+(.*)$")
private val resetTime = Regex("RESET:TIME:\\s*(\\d{4}-\\d\\d-\\d\\d-\\d\\d-\\d\\d-\\d\\d)")
private val resetFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss")
private val levelToken = Regex("^\\d{1,3}$")
private val whitespace = Regex("\\s+")
private val uidPower = Regex("^\\s*Uid\\s+(\\S+?):\\s*([\\d.]+)")

/** Battery level history, unplug time and per-uid use from `dumpsys batterystats`. Null without that section. */
fun readBattery(file: BugReportFile): BatteryData? {
    val section = file.dumpsys("batterystats") ?: return null
    val zone = ZoneId.systemDefault()
    var base = file.header.takenAt?.atZone(zone)?.toInstant()?.toEpochMilli() ?: 0L
    val history = mutableListOf<BatteryLevelPoint>()
    var charging = false
    var unplugged: Long? = null
    val use = mutableListOf<BatteryUse>()

    file.useLines(section) { lines ->
        var inUse = false
        for (line in lines) {
            if (inUse) {
                if (line.isBlank()) {
                    inUse = false
                } else {
                    uidPower.find(line)?.let { m ->
                        m.groupValues[2].toDoubleOrNull()?.let { use += BatteryUse(m.groupValues[1], it) }
                    }
                }
                continue
            }
            if (line.trim().startsWith("Estimated power use")) {
                inUse = true
                continue
            }
            val h = historyLine.find(line) ?: continue
            val rest = h.groupValues[2]
            resetTime.find(rest)?.let {
                runCatching { LocalDateTime.parse(it.groupValues[1], resetFormat) }.getOrNull()?.let { t ->
                    base = t.atZone(zone).toInstant().toEpochMilli()
                }
            }
            val offset = if (h.groupValues[1] == "0") 0L else parseDurationMillis(h.groupValues[1]) ?: continue
            val at = base + offset
            val tokens = rest.trim().split(whitespace)
            val wasCharging = charging
            for (t in tokens) {
                when (t.substringBefore('=')) {
                    "status" -> when (t.substringAfter('=')) {
                        "charging", "full" -> charging = true
                        "discharging", "not-charging" -> charging = false
                    }
                    "plug" -> charging = t.substringAfter('=') != "none"
                }
            }
            if (wasCharging && !charging) unplugged = at
            tokens.firstOrNull()?.takeIf { levelToken.matches(it) }?.toIntOrNull()?.let {
                history += BatteryLevelPoint(at, it, charging)
            }
        }
    }

    val total = use.sumOf { it.percent }
    val percents = if (total > 0) use.map { BatteryUse(it.name, it.percent / total * 100) } else emptyList()
    return BatteryData(history, unplugged, percents.sortedByDescending { it.percent })
}
