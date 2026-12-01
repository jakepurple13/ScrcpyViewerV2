package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

data class ThermalSensor(val name: String, val celsius: Double, val throttleAt: Double?)

/** How close a sensor is to throttling. */
enum class HeatLevel { Ok, Near, Over }

private const val NearMargin = 5.0
private const val NearWithoutThrottle = 45.0
private const val TrackWithoutThrottle = 60.0
private const val ThrottleTrackShare = 0.85

/** [throttleAt] when it is a real throttle point; null for none, and for 0 or below (what some HALs report for none). */
private fun throttlePoint(throttleAt: Double?): Double? = throttleAt?.takeIf { it > 0.0 }

/** Over at or past [throttleAt], Near within 5 °C of it. Without a throttle point: Near from 45 °C, never Over. */
fun heatLevel(celsius: Double, throttleAt: Double?): HeatLevel {
    val at = throttlePoint(throttleAt)
    return when {
        at == null -> if (celsius >= NearWithoutThrottle) HeatLevel.Near else HeatLevel.Ok
        celsius >= at -> HeatLevel.Over
        celsius >= at - NearMargin -> HeatLevel.Near
        else -> HeatLevel.Ok
    }
}

/** How full a sensor's bar is, 0 to 1: the throttle point sits at 85% of the track; without one the track is 60 °C. */
fun heatFill(celsius: Double, throttleAt: Double?): Float {
    val at = throttlePoint(throttleAt)
    val f = if (at != null) celsius / at * ThrottleTrackShare else celsius / TrackWithoutThrottle
    return f.toFloat().coerceIn(0f, 1f)
}

/** Where the throttle tick sits on the track, or null when the sensor has no throttle point. */
fun heatTickAt(throttleAt: Double?): Float? = if (throttlePoint(throttleAt) != null) ThrottleTrackShare.toFloat() else null

data class HeatData(val status: String, val sensors: List<ThermalSensor>, val history: List<String>)

private val statusNames = listOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown")
private val statusLine = Regex("^\\s*Thermal Status:\\s*(\\d+)")
private val tempLine = Regex("Temperature\\{mValue=(-?[\\d.]+),.*?mName=([^,}]+)")
private val thresholdLine = Regex("mName=([^,}]+).*?HotThrottlingThresholds=\\[([^\\]]*)]")

/** Thermal state from `dumpsys thermalservice`. Null without the section. */
fun readHeat(file: BugReportFile): HeatData? {
    val section = file.dumpsys("thermalservice") ?: return null
    var status = "none"
    val temps = mutableListOf<Pair<String, Double>>()
    val thresholds = mutableMapOf<String, Double>()
    val history = mutableListOf<String>()
    file.useLines(section) { lines ->
        var block = ""
        for (line in lines) {
            val t = line.trim()
            val st = statusLine.find(line)
            if (st != null) {
                status = statusNames.getOrNull(st.groupValues[1].toIntOrNull() ?: -1) ?: status
                continue
            }
            val th = thresholdLine.find(line)
            if (th != null) {
                th.groupValues[2].split(",").mapNotNull { it.trim().toDoubleOrNull() }
                    .firstOrNull { it.isFinite() }?.let { thresholds.putIfAbsent(th.groupValues[1].trim(), it) }
                continue
            }
            if (t.endsWith(":")) block = t
            if (block.startsWith("Current temperatures from HAL")) {
                tempLine.find(line)?.let { m ->
                    m.groupValues[1].toDoubleOrNull()?.let { temps += m.groupValues[2].trim() to it }
                }
            } else if (block.startsWith("Current cooling devices") && t.isNotEmpty() && !t.endsWith(":")) {
                history += t
            }
        }
    }
    return HeatData(status, temps.map { (n, c) -> ThermalSensor(n, c, thresholds[n]) }, history)
}
