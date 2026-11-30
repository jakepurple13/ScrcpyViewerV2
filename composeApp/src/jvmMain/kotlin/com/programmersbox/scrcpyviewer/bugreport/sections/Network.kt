package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

data class NetworkData(
    val current: String?,
    val privateDns: String?,
    val events: List<Pair<String, String>>,
    val dataUse: List<Pair<String, Long>>,
)

private val activeNet = Regex("^\\s*Active default network:\\s*(\\d+)")
private val agentLine = Regex("^NetworkAgentInfo\\{network\\{(\\d+)}.*")
private val typeRe = Regex("type: (\\w+)|transports: (\\w+)")
private val extraRe = Regex("extra: \"?([^\",\\]]+)\"?")
private val dnsRe = Regex("^\\s*Private DNS mode:\\s*(\\S+)")
private val eventRe =
    Regex("^\\s*(\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?|\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)\\s+-?\\s*(\\S.*)")
private val uidRe = Regex("\\buid=(\\d+)")
private val bytesRe = Regex("\\b[rt]b=(\\d+)")

private fun transportName(raw: String): String = when (raw.uppercase()) {
    "WIFI" -> "Wi-Fi"
    "MOBILE", "CELLULAR" -> "Mobile"
    "ETHERNET" -> "Ethernet"
    "BLUETOOTH" -> "Bluetooth"
    "VPN" -> "VPN"
    else -> raw
}

/** Network state from `dumpsys connectivity` and `dumpsys netstats`; best effort. Null without connectivity. */
fun readNetwork(file: BugReportFile): NetworkData? {
    val section = file.dumpsys("connectivity") ?: return null
    var activeId: String? = null
    var current: String? = null
    var dns: String? = null
    val events = mutableListOf<Pair<String, String>>()
    file.useLines(section) { lines ->
        for (line in lines) {
            if (activeId == null) activeNet.find(line)?.let { activeId = it.groupValues[1] }
            if (current == null && activeId != null) agentLine.find(line.trim())?.let { m ->
                if (m.groupValues[1] == activeId) {
                    val transport = typeRe.find(line)?.let { r -> r.groupValues[1].ifEmpty { r.groupValues[2] } }
                    val name = extraRe.find(line)?.groupValues?.get(1)?.trim()
                        ?.takeIf { it.isNotEmpty() && it != "null" }
                    current = listOfNotNull(transport?.let(::transportName), name).joinToString(" ").ifEmpty { null }
                }
            }
            if (dns == null) dnsRe.find(line)?.let { dns = it.groupValues[1] }
            eventRe.find(line)?.let { events += it.groupValues[1] to it.groupValues[2].trim() }
        }
    }

    val perUid = linkedMapOf<String, Long>()
    file.dumpsys("netstats")?.let { net ->
        file.useLines(net) { lines ->
            var uid: String? = null
            for (line in lines) {
                uidRe.find(line)?.let { uid = it.groupValues[1] }
                val u = uid ?: continue
                if (line.contains("st=")) {
                    val sum = bytesRe.findAll(line).sumOf { it.groupValues[1].toLongOrNull() ?: 0L }
                    perUid[u] = (perUid[u] ?: 0L) + sum
                }
            }
        }
    }
    val use = perUid.filterValues { it > 0 }.map { "uid ${it.key}" to it.value }
        .sortedByDescending { it.second }.take(20)
    return NetworkData(current, dns, events, use)
}
