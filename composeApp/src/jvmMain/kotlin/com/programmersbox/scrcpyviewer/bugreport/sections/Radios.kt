package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.ReportHeader
import com.programmersbox.scrcpyviewer.bugreport.Section

/**
 * Wi-Fi at report time from `mWifiInfo`. [ssid], [bssid], [mac] and [ip] are private: the screen shows them only
 * after the window's "Show private details" switch is turned on. [standard] reads "Wi-Fi 5"; [rssi] is dBm; speeds are Mbps; [state]
 * is the supplicant state as written (COMPLETED is connected), or "Off" when Wi-Fi is disabled. Null is not reported.
 */
data class WifiInfo(
    val ssid: String?,
    val bssid: String?,
    val mac: String?,
    val ip: String?,
    val rssi: Int?,
    val standard: String?,
    val linkMbps: Int?,
    val txMbps: Int?,
    val rxMbps: Int?,
    val state: String?,
)

/**
 * Cellular at report time: [voiceState] and [dataState] are ServiceState names (IN_SERVICE, OUT_OF_SERVICE,
 * EMERGENCY_ONLY, POWER_OFF); [type] the signal's technology ("LTE", "5G"); [rsrp] and [rssi] in dBm and [level]
 * (0–4 bars), each null when the modem didn't report it.
 */
data class CellInfo(
    val carrier: String?,
    val voiceState: String?,
    val dataState: String?,
    val type: String?,
    val rsrp: Int?,
    val rssi: Int?,
    val level: Int?,
)

/**
 * Bluetooth at report time: on or off, the phone's Bluetooth name and its paired devices' names (never addresses). The
 * names are private: the screen shows them only after the window's "Show private details" switch is turned on.
 */
data class BluetoothInfo(val on: Boolean?, val name: String?, val bonded: List<String>)

/** The Radios section: each radio null when the report has nothing on it. */
data class RadiosData(val wifi: WifiInfo?, val cell: CellInfo?, val bluetooth: BluetoothInfo?)

/** How a Wi-Fi [rssi] (dBm) reads: ≥ −55 excellent, ≥ −67 good, ≥ −80 fair, else poor. */
fun signalLabel(rssi: Int): String = when {
    rssi >= -55 -> "excellent"
    rssi >= -67 -> "good"
    rssi >= -80 -> "fair"
    else -> "poor"
}

/**
 * The report's radios from `dumpsys wifi`, the cellular sources in turn and `bluetooth_manager`; a service dumped at
 * several priorities is read from the last block that has it (the later snapshot). Cellular comes from the first of:
 * `telephony.registry` (`mServiceState=`, `mSignalStrength=`), `phone` (same lines), the phone process's
 * ServiceStateTracker in `APP SERVICES PLATFORM` (`mSS=`, `mSignalStrength=`; Samsung Android 16 has no registry dump),
 * then `activity`'s `Service states:` list (state only). The carrier falls back to [header]'s `Network:` line. Null
 * when the report has none of them.
 */
fun readRadios(file: BugReportFile, header: ReportHeader): RadiosData? {
    val wifi = file.dumpsysAll("wifi").map { wifiIn(file, it) }.lastOrNull { it != null }
    val cellSources = sequenceOf(
        { file.dumpsysAll("telephony.registry").map { cellIn(file, it, RegistryShape) }.lastOrNull { it != null } },
        { file.dumpsysAll("phone").map { cellIn(file, it, RegistryShape) }.lastOrNull { it != null } },
        { file.section("APP SERVICES PLATFORM")?.let { cellIn(file, it, TrackerShape) } },
        { file.dumpsysAll("activity").map { cellIn(file, it, ActivityShape) }.lastOrNull { it != null } },
    )
    val cell = cellSources.firstNotNullOfOrNull { it() }
        .let { c ->
            val carrier = c?.carrier ?: header.network
            when {
                c != null -> c.copy(carrier = carrier)
                carrier != null -> CellInfo(carrier, null, null, null, null, null, null)
                else -> null
            }
        }
    val bluetooth = file.dumpsysAll("bluetooth_manager").map { bluetoothIn(file, it) }.lastOrNull { it != null }
    if (wifi == null && cell == null && bluetooth == null) return null
    return RadiosData(wifi, cell, bluetooth)
}

// ---- Wi-Fi ----

private val wifiOff = Regex("^Wi-Fi is disabled")
private val ssidField = Regex("^SSID: (\"(?:[^\"\\\\]|\\\\.)*\"|[^,]*)")

// Android's placeholder address for "not known".
private const val NoAddress = "02:00:00:00:00:00"

/** Field [key] of a `mWifiInfo` line (after `mWifiInfo `): the text up to the next comma. */
private fun String.field(key: String): String? =
    Regex("(?:^|, )${Regex.escape(key)}: ([^,]*)").find(this)?.groupValues?.get(1)?.trim()

private fun String.mbps(key: String): Int? = field(key)?.removeSuffix("Mbps")?.trim()?.toIntOrNull()?.takeIf { it > 0 }

/** The `mWifiInfo` line in [s], or "Off" when the block says Wi-Fi is disabled; null when it has neither. */
private fun wifiIn(file: BugReportFile, s: Section): WifiInfo? = file.useLines(s) { lines ->
    var off = false
    for (line in lines) {
        if (wifiOff.containsMatchIn(line)) off = true
        val at = line.indexOf("mWifiInfo SSID: ")
        if (at < 0) continue
        val info = line.substring(at + "mWifiInfo ".length)
        val ssid = ssidField.find(info)?.groupValues?.get(1)?.trim()
            ?.let { if (it.length >= 2 && it.startsWith('"') && it.endsWith('"')) it.substring(1, it.length - 1) else it }
            ?.takeUnless { it.isEmpty() || it == "<unknown ssid>" }
        fun address(key: String) = info.field(key)
            ?.takeUnless { it.isEmpty() || it == "<none>" || it == "null" || it == NoAddress }
        return@useLines WifiInfo(
            ssid = ssid,
            bssid = address("BSSID"),
            mac = address("MAC"),
            ip = info.field("IP")?.removePrefix("/")?.takeUnless { it.isEmpty() || it == "<none>" || it == "0.0.0.0" },
            // -127 is WifiInfo's "no reading".
            rssi = info.field("RSSI")?.toIntOrNull()?.takeIf { it in -126..-1 },
            standard = info.field("Wi-Fi standard")?.let(::wifiStandard),
            linkMbps = info.mbps("Link speed"),
            txMbps = info.mbps("Tx Link speed"),
            rxMbps = info.mbps("Rx Link speed"),
            state = if (off) "Off" else info.field("Supplicant state")?.takeIf { it.isNotEmpty() },
        )
    }
    if (off) WifiInfo(null, null, null, null, null, null, null, null, null, "Off") else null
}

/**
 * A `Wi-Fi standard:` value as people know it: Android 12 writes ScanResult's number (4 11n, 5 11ac, 6 11ax, 7 11ad,
 * 8 11be), later versions the name. Null for unknown.
 */
internal fun wifiStandard(value: String): String? = when (value.trim().lowercase()) {
    "4", "11n" -> "Wi-Fi 4"
    "5", "11ac" -> "Wi-Fi 5"
    "6", "11ax" -> "Wi-Fi 6"
    "8", "11be" -> "Wi-Fi 7"
    "7", "11ad" -> "802.11ad"
    "1", "legacy" -> "Legacy"
    else -> null
}

// ---- Cellular ----

private val phoneId = Regex("^\\s*Phone Id=(\\d+)")
private val serviceStateLine = Regex("^\\s*mServiceState=")
private val signalLine = Regex("^\\s*mSignalStrength=")
private val voiceReg = Regex("mVoiceRegState=-?\\d+\\((\\w+)\\)")
private val dataReg = Regex("mDataRegState=-?\\d+\\((\\w+)\\)")
private val operatorLong = Regex("mOperatorAlphaLong=([^,}]*)")
private val dataTech = Regex("getRilDataRadioTechnology=-?\\d+\\(([^)]*)\\)")
private val strength = Regex("CellSignalStrength(Lte|Nr|Gsm|Wcdma):\\s*\\{?([^,{}]*)")
private val primary = Regex("primary=CellSignalStrength(\\w+)")
private val number = Regex("(\\w+)\\s*=\\s*(-?\\d+)")

// The phone process's dump (APP SERVICES PLATFORM): each phone is a `GsmCdmaPhone extends:` part (Samsung's
// `SemGsmCdmaPhone extends:` wrapper is not a new phone); `mNewSS=` and `mLastSignalStrength=` are not current.
private val trackerPhone = Regex("^\\s*GsmCdmaPhone extends:")
private val trackerState = Regex("^\\s*mSS=")

// `activity`'s `Service states:` list, one `<subId>={…}` line per phone, with no signal.
private val activityState = Regex("^\\s*\\d+=\\{mVoiceRegState=")

/**
 * Where one cellular source keeps its lines: [phoneStart] begins a phone's part, [state] and [signal] are its current
 * service state and signal strength lines; with [statePerPhone] each state line is a phone of its own.
 */
private class CellShape(val phoneStart: Regex?, val state: Regex, val signal: Regex?, val statePerPhone: Boolean = false)

private val RegistryShape = CellShape(phoneId, serviceStateLine, signalLine)
private val TrackerShape = CellShape(trackerPhone, trackerState, signalLine)
private val ActivityShape = CellShape(null, activityState, null, statePerPhone = true)

private class Phone(var state: String? = null, var signal: String? = null)

/**
 * The cellular state in [s], read the [shape] way: each phone's first state and signal lines (never history lines);
 * the first phone in service, else the first with a state, else the first with a signal. Null when the block has none.
 */
private fun cellIn(file: BugReportFile, s: Section, shape: CellShape): CellInfo? = file.useLines(s) { lines ->
    val phones = mutableListOf<Phone>()
    fun current() = phones.lastOrNull() ?: Phone().also { phones += it }
    for (line in lines) {
        when {
            shape.phoneStart?.containsMatchIn(line) == true -> phones += Phone()
            shape.state.containsMatchIn(line) ->
                if (shape.statePerPhone) phones += Phone(state = line)
                else current().let { if (it.state == null) it.state = line }
            shape.signal?.containsMatchIn(line) == true -> current().let { if (it.signal == null) it.signal = line }
        }
    }
    val withData = phones.filter { it.state != null || it.signal != null }
    val phone = withData.firstOrNull { p -> p.state?.let { "IN_SERVICE" in it } == true }
        ?: withData.firstOrNull { it.state != null }
        ?: withData.firstOrNull()
    phone?.let(::cellOf)
}

private fun cellOf(p: Phone): CellInfo {
    val state = p.state.orEmpty()
    val signal = p.signal?.let(::signalOf)
    return CellInfo(
        carrier = operatorLong.find(state)?.groupValues?.get(1)?.trim()?.takeUnless { it.isEmpty() || it == "null" },
        voiceState = voiceReg.find(state)?.groupValues?.get(1),
        dataState = dataReg.find(state)?.groupValues?.get(1),
        type = signal?.type ?: dataTech.find(state)?.groupValues?.get(1)?.let(::techName),
        rsrp = signal?.rsrp,
        rssi = signal?.rssi,
        level = signal?.level,
    )
}

private class Signal(val type: String, val rsrp: Int?, val rssi: Int?, val level: Int?)

/** A dBm reading, or null for the int sentinels and other out-of-range values. */
private fun Int.dbm(): Int? = takeIf { it in -200..-1 }

/** The reported signal in an `mSignalStrength` line: the primary technology's if it has a reading, else the first. */
private fun signalOf(line: String): Signal? {
    val all = strength.findAll(line).mapNotNull { m ->
        val values = number.findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2].toIntOrNull() }
        val kind = m.groupValues[1]
        val rsrp = when (kind) {
            "Lte" -> values["rsrp"]
            "Nr" -> values["ssRsrp"]?.dbm() ?: values["csiRsrp"]
            "Wcdma" -> values["rscp"]
            else -> null
        }?.dbm()
        val rssi = if (kind == "Lte" || kind == "Gsm") values["rssi"]?.dbm() else null
        if (rsrp == null && rssi == null) return@mapNotNull null
        val level = (values["level"] ?: values["mLevel"])?.takeIf { it in 0..4 }
        kind to Signal(techName(kind.uppercase()) ?: kind, rsrp, rssi, level)
    }.toList()
    val first = primary.find(line)?.groupValues?.get(1)
    return all.firstOrNull { it.first == first }?.second ?: all.firstOrNull()?.second
}

/** A radio technology's name for people: NR is "5G"; Unknown is null. */
private fun techName(raw: String): String? = when (raw.uppercase()) {
    "", "UNKNOWN" -> null
    "NR" -> "5G"
    "LTE", "LTE_CA" -> "LTE"
    "WCDMA", "UMTS", "HSPA", "HSPAP", "HSDPA", "HSUPA" -> "3G"
    "GSM", "EDGE", "GPRS" -> "2G"
    else -> raw
}

// ---- Bluetooth ----

private val enabledLine = Regex("^\\s*enabled: (true|false)\\s*$")
private val stateLine = Regex("^\\s*state: (\\w+)\\s*$")
private val nameLine = Regex("^\\s*name: (.+?)\\s*$")
private val bondedHeader = Regex("^(\\s*)Bonded devices:?(?:\\s*\\d+)?\\s*$")
private val macLike = Regex("[0-9A-Fa-fX*]{2}(?::[0-9A-Fa-fX*]{2}){5}")

/** The Bluetooth status in [s] and its bonded devices' names; null when the block has no status. */
private fun bluetoothIn(file: BugReportFile, s: Section): BluetoothInfo? = file.useLines(s) { lines ->
    var enabled: Boolean? = null
    var state: Boolean? = null
    var name: String? = null
    val bonded = mutableListOf<String>()
    var bondedIndent = -1
    for (line in lines) {
        if (bondedIndent >= 0) {
            val indent = line.indexOfFirst { !it.isWhitespace() }
            if (line.isBlank() || indent <= bondedIndent) {
                bondedIndent = -1
            } else {
                deviceName(line)?.let { bonded += it }
                continue
            }
        }
        bondedHeader.find(line)?.let { bondedIndent = it.groupValues[1].length; continue }
        if (enabled == null) enabledLine.find(line)?.let { enabled = it.groupValues[1] == "true" }
        if (state == null) stateLine.find(line)?.let { m ->
            state = when (m.groupValues[1]) {
                "ON" -> true
                "OFF" -> false
                else -> null
            }
        }
        if (name == null) nameLine.find(line)?.let { name = it.groupValues[1] }
    }
    if (enabled == null && state == null && name == null && bonded.isEmpty()) null
    else BluetoothInfo(enabled ?: state, name, bonded.distinct())
}

// A bonded device line's lead: addresses (each with an optional `(Public )` kind and `=>`) and `[…]` tags, in any
// order. What follows is the name, which may hold brackets of its own.
private val bondedLead = Regex(
    "^\\s*(?:[0-9A-Fa-fX*]{2}(?::[0-9A-Fa-fX*]{2}){5}(?:\\([^)]*\\))?\\s*(?:=>\\s*)?|\\[[^\\]]*]\\s*)*",
)

/** A bonded device line's name: the text after its leading addresses and `[…]` tags; never an address. */
private fun deviceName(line: String): String? =
    line.replaceFirst(bondedLead, "").replace(macLike, "").trim().takeIf { it.isNotEmpty() }
