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
    val fingerprint: String? = null,
    val kernel: String? = null,
    val baseband: String? = null,
    val bootloader: String? = null,
    val carrier: String? = null,
    /** "Green · locked": the verified boot state and the bootloader lock, either alone when the other is missing. */
    val verifiedBoot: String? = null,
    val bootReason: String? = null,
    /** "720 × 1560 · 60 Hz": the first display's size and its highest refresh rate. */
    val display: String? = null,
    /** "mt6761 · 8 cores": the hardware name and the core count, either alone when the other is missing. */
    val chip: String? = null,
)

private val levelRe = Regex("^\\s*level:\\s*(-?\\d+)")
private val tempRe = Regex("^\\s*temperature:\\s*(-?\\d+)")

/**
 * Summarises the device from [props] (getprop), the report header and `dumpsys battery`. Boot facts come from the
 * header's command line or bootconfig, else the `ro.boot.*` props; the display from `dumpsys display` (as Graphics
 * reads it) and the core count as CPU reads it.
 */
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
        fingerprint = file.header.fingerprint ?: props.value("ro.build.fingerprint"),
        kernel = file.header.kernel,
        baseband = file.header.radio,
        bootloader = file.header.bootloader,
        carrier = file.header.network,
        verifiedBoot = verifiedBoot(file.header.boot, props),
        bootReason = file.header.boot.value("androidboot.bootreason")
            ?: props.value("ro.boot.bootreason") ?: props.value("sys.boot.reason"),
        display = readDisplays(file).firstOrNull()?.let { d ->
            "${d.width} × ${d.height}" + (d.refreshRates.maxOrNull()?.let { " · ${formatHz(it)} Hz" } ?: "")
        },
        chip = chip(file, props),
    )
}

private fun Map<String, String>.value(key: String): String? = get(key)?.trim()?.takeIf { it.isNotEmpty() }

private fun verifiedBoot(boot: Map<String, String>, props: Map<String, String>): String? {
    val state = (boot.value("androidboot.verifiedbootstate") ?: props.value("ro.boot.verifiedbootstate"))
        ?.replaceFirstChar { it.uppercase() }
    val lock = boot.value("androidboot.vbmeta.device_state") ?: props.value("ro.boot.vbmeta.device_state")
    return listOfNotNull(state, lock).joinToString(" · ").ifEmpty { null }
}

private fun chip(file: BugReportFile, props: Map<String, String>): String? {
    val hardware = file.header.boot.value("androidboot.hardware") ?: props.value("ro.boot.hardware")
    val cores = readCoreCount(file, props)?.let { if (it == 1) "1 core" else "$it cores" }
    return listOfNotNull(hardware, cores).joinToString(" · ").ifEmpty { null }
}

/** One UI version code 60100 means 6.1 (major*10000 + minor*100 + patch); null when it does not parse. */
private fun formatOneUi(code: String): String? {
    val n = code.toIntOrNull() ?: return null
    return "${n / 10000}.${n / 100 % 100}"
}
