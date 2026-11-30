package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.Section

data class NetworkData(
    val current: String?,
    val privateDns: String?,
    /** Oldest first. */
    val events: List<Pair<String, String>>,
    val dataUse: List<Pair<String, Long>>,
)

private val activeNet = Regex("^\\s*Active default network:\\s*(\\d+)")
private val agentLine = Regex("^NetworkAgentInfo\\{\\s*network\\{(\\d+)}.*")
// `nc{[ Transports: WIFI …` (Android 10+), else the NetworkInfo type: `ni{WIFI CONNECTED …` or `ni{[type: WIFI[], …`.
private val transportsRe = Regex("\\bTransports: (\\w+)")
private val niTypeRe = Regex("\\bni\\{\\[?(?:type: )?(\\w+)")
private val extraRe = Regex("extra: \"?([^\",\\]}]*)\"?")
private val ssidRe = Regex("\\bSSID: \"([^\"]+)\"")
private val dnsRe = Regex("^\\s*Private DNS mode:\\s*(\\S+)")
private val eventRe =
    Regex("^\\s*(\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(?:\\.\\d+)?|\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?|\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)\\s+-?\\s*(\\S.*)")
private val isoStamp = Regex("^\\d{4}-(\\d\\d-\\d\\d)T(\\d\\d:\\d\\d:\\d\\d)(?:\\.(\\d{1,3})\\d*)?$")
private val uidRe = Regex("\\buid=(-?\\d+)")
private val tagRe = Regex("\\btag=(0x[0-9a-fA-F]+)")
private val bytesRe = Regex("\\b[rt]b=(\\d+)")

private fun transportName(raw: String): String = when (raw.uppercase()) {
    "WIFI" -> "Wi-Fi"
    "MOBILE", "CELLULAR" -> "Mobile"
    "ETHERNET" -> "Ethernet"
    "BLUETOOTH" -> "Bluetooth"
    "VPN" -> "VPN"
    else -> raw
}

/** `2026-11-30T14:03:59.240445` to `11-30 14:03:59.240`, like the other event times; other forms stay. */
private fun eventTime(raw: String): String = isoStamp.matchEntire(raw)?.let { m ->
    "${m.groupValues[1]} ${m.groupValues[2]}" + m.groupValues[3].let { if (it.isEmpty()) "" else ".$it" }
} ?: raw

/**
 * Network state from `dumpsys connectivity` (Private DNS from `dumpsys dnsresolver` when connectivity has none) and
 * data use per app from the uid stats of `CHECKIN NETSTATS` or `dumpsys netstats`, uids named by [names]. Events are
 * the "Events" block's lines, oldest first. Best effort. Null without connectivity.
 */
fun readNetwork(file: BugReportFile, names: UidNames = UidNames.Empty): NetworkData? {
    val section = file.dumpsys("connectivity") ?: return null
    var activeId: String? = null
    var current: String? = null
    var dns: String? = null
    val events = mutableListOf<Pair<String, String>>()
    file.useLines(section) { lines ->
        var inEvents = false
        var newestFirst = false
        val block = mutableListOf<Pair<String, String>>()
        fun endEvents() {
            events += if (newestFirst) block.asReversed() else block
            block.clear()
            inEvents = false
        }
        for (line in lines) {
            val t = line.trim()
            if (activeId == null) activeNet.find(line)?.let { activeId = it.groupValues[1] }
            if (current == null && activeId != null) agentLine.find(t)?.let { m ->
                if (m.groupValues[1] == activeId) current = describeNetwork(line)
            }
            if (dns == null) dnsRe.find(line)?.let { dns = it.groupValues[1].lowercase() }
            if (t.startsWith("Events") && t.endsWith(":")) {
                if (inEvents) endEvents()
                inEvents = true
                newestFirst = "most recent first" in t
                continue
            }
            if (!inEvents) continue
            val e = eventRe.find(line)
            if (e != null) block += eventTime(e.groupValues[1]) to e.groupValues[2].trim() else endEvents()
        }
        if (inEvents) endEvents()
    }
    if (dns == null) file.dumpsys("dnsresolver")?.let { r ->
        file.useLines(r) { lines -> lines.firstNotNullOfOrNull { dnsRe.find(it) }?.let { dns = it.groupValues[1].lowercase() } }
    }

    // The checkin dump is the one run with --uid; plain netstats may hold no uid rows at all.
    val perUid = listOfNotNull(file.section("CHECKIN NETSTATS"), file.dumpsys("netstats"))
        .asSequence().map { bytesPerUid(file, it) }.firstOrNull { it.isNotEmpty() }.orEmpty()
    val use = perUid.filterValues { it > 0 }.entries.sortedByDescending { it.value }.take(20)
        .map { (uid, bytes) -> names.name(uid.toString()).let { if (it == uid.toString()) "uid $uid" else it } to bytes }
    return NetworkData(current, dns, events, use)
}

/** "Wi-Fi Home", "Mobile" …: the transport, then the network's name when the line has one. */
private fun describeNetwork(line: String): String? {
    val transport = (transportsRe.find(line) ?: niTypeRe.find(line))?.groupValues?.get(1)
    val name = extraRe.find(line)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        ?: ssidRe.find(line)?.groupValues?.get(1)?.takeIf { it != "<unknown ssid>" }
    return listOfNotNull(transport?.let(::transportName), name).joinToString(" ").ifEmpty { null }
}

/** Received plus sent bytes per uid over the untagged rows (tagged rows repeat them; uid -1 is the device total). */
private fun bytesPerUid(file: BugReportFile, section: Section): Map<Int, Long> {
    val perUid = HashMap<Int, Long>()
    file.useLines(section) { lines ->
        var uid: Int? = null
        for (line in lines) {
            if ("ident=" in line) {
                val u = uidRe.find(line)?.groupValues?.get(1)?.toIntOrNull()
                val tag = tagRe.find(line)?.groupValues?.get(1)
                uid = u?.takeIf { it >= 0 && (tag == null || tag == "0x0") }
                continue
            }
            val u = uid ?: continue
            if ("st=" in line) {
                val sum = bytesRe.findAll(line).sumOf { it.groupValues[1].toLongOrNull() ?: 0L }
                perUid[u] = (perUid[u] ?: 0L) + sum
            }
        }
    }
    return perUid
}
