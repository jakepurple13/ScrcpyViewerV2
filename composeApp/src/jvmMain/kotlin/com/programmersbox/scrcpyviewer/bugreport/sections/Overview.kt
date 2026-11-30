package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

data class Overview(
    val deviceName: String,
    val model: String?,
    val software: String?,
    val build: String?,
    val securityPatch: String?,
    val uptime: String?,
    val batteryLevel: Int?,
    val batteryTempC: Double?,
    val sdk: Int?,
)

private val levelRe = Regex("^\\s*level:\\s*(-?\\d+)")
private val tempRe = Regex("^\\s*temperature:\\s*(-?\\d+)")

/** Summarises the device from [props] (getprop), the report header and `dumpsys battery`. */
fun readOverview(file: BugReportFile, props: Map<String, String>): Overview {
    val release = props["ro.build.version.release"]?.takeIf { it.isNotBlank() }
    val oneUi = props["ro.build.version.oneui"]?.let(::formatOneUi)
    val software = when {
        release == null -> oneUi?.let { "One UI $it" }
        oneUi != null -> "Android $release · One UI $oneUi"
        else -> "Android $release"
    }
    var level: Int? = null
    var temp: Double? = null
    file.dumpsys("battery")?.let { section ->
        file.useLines(section) { lines ->
            for (line in lines) {
                if (level == null) levelRe.find(line)?.let { level = it.groupValues[1].toIntOrNull() }
                if (temp == null) tempRe.find(line)?.let { temp = it.groupValues[1].toIntOrNull()?.div(10.0) }
                if (level != null && temp != null) break
            }
        }
    }
    return Overview(
        deviceName = props["ro.product.marketname"]?.takeIf { it.isNotBlank() }
            ?: props["ro.product.model"]?.takeIf { it.isNotBlank() }
            ?: "Android device",
        model = props["ro.product.model"],
        software = software,
        build = file.header.build ?: props["ro.build.display.id"],
        securityPatch = props["ro.build.version.security_patch"],
        uptime = file.header.uptime,
        batteryLevel = level,
        batteryTempC = temp,
        sdk = props["ro.build.version.sdk"]?.toIntOrNull(),
    )
}

/** One UI version code 60100 means 6.1 (major*10000 + minor*100 + patch); null when it does not parse. */
private fun formatOneUi(code: String): String? {
    val n = code.toIntOrNull() ?: return null
    return "${n / 10000}.${n / 100 % 100}"
}
