package com.programmersbox.scrcpyviewer.agent.tools

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.info.ChargeStatus
import com.programmersbox.scrcpyviewer.info.DeviceInfoParsers
import com.programmersbox.scrcpyviewer.info.PowerSource
import kotlinx.serialization.Serializable

/** What `device_state` reports. [network] is wifi, mobile, ethernet, vpn or none; a value the phone didn't give is null. */
@Serializable
data class DeviceStateDto(
    val battery: Int?,
    val charging: Boolean?,
    val network: String?,
    val locale: String?,
    val darkMode: Boolean?,
    val fontScale: Float?,
    val animationScales: List<Float?>,
    val screen: String?,
    val density: Int?,
    val android: String?,
    val sdk: Int?,
)

private val SECTION = Regex("""^--- (\S+)\s*$""")
private val NETWORK_ID = Regex("""Active default network:\s*(\S+)""")
private val SIZE = Regex("""(\d+)x(\d+)""")
private val DENSITY = Regex("""(\d+)""")

private fun sections(out: String): Map<String, String> {
    val result = linkedMapOf<String, StringBuilder>()
    var current: StringBuilder? = null
    for (line in out.replace("\r", "").lines()) {
        val name = SECTION.find(line)?.groupValues?.get(1)
        if (name != null) current = result.getOrPut(name) { StringBuilder() } else current?.appendLine(line)
    }
    return result.mapValues { it.value.toString().trim() }
}

/** A setting's value: null for blank or the word "null" (an unset setting). */
private fun value(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

/** The line `<label> ...: <value>` of `wm size` or `wm density`; the override beats the physical value. */
private fun wmValue(text: String?, kind: String): String? {
    val lines = text.orEmpty().lines()
    return (lines.firstOrNull { it.startsWith("Override $kind:") } ?: lines.firstOrNull { it.startsWith("Physical $kind:") })
        ?.substringAfter(':')?.trim()
}

/** The screen size `wm size` prints, the override before the physical size; null when it shows neither. */
fun parseWmSize(out: String): IntSize? {
    val m = wmValue(out.replace("\r", ""), "size")?.let(SIZE::find) ?: return null
    return IntSize(m.groupValues[1].toInt(), m.groupValues[2].toInt())
}

private fun networkKind(text: String?): String? {
    val body = text.orEmpty()
    val id = NETWORK_ID.find(body)?.groupValues?.get(1) ?: return null
    if (id == "none" || id == "null") return "none"
    val agent = body.lines().firstOrNull { "network{$id}" in it && "ni{" in it } ?: return null
    val type = agent.substringAfter("ni{").uppercase()
    return when {
        type.startsWith("WIFI") || "[TYPE: WIFI" in type -> "wifi"
        type.startsWith("MOBILE") || "[TYPE: MOBILE" in type -> "mobile"
        type.startsWith("ETHERNET") || "[TYPE: ETHERNET" in type -> "ethernet"
        type.startsWith("VPN") || "[TYPE: VPN" in type -> "vpn"
        else -> null
    }
}

/** Reads the joined `device_state` shell output, one `--- <key>` section per command. Never throws. */
fun parseDeviceState(out: String): DeviceStateDto {
    val s = sections(out)
    val battery = s["battery"]?.let(DeviceInfoParsers::battery)
    val release = value(s["release"])
    return DeviceStateDto(
        battery = battery?.level,
        charging = battery?.let {
            when (it.status) {
                ChargeStatus.Charging -> true
                ChargeStatus.Full -> it.power != PowerSource.None
                ChargeStatus.Discharging, ChargeStatus.NotCharging -> false
                ChargeStatus.Unknown -> null
            }
        },
        network = networkKind(s["network"]),
        locale = value(s["locale"]) ?: value(s["product_locale"]),
        darkMode = when (value(s["night"])?.substringAfter(':')?.trim()) {
            "yes" -> true
            "no" -> false
            else -> null
        },
        fontScale = value(s["font_scale"])?.toFloatOrNull(),
        animationScales = listOf("window_anim", "transition_anim", "animator").map { value(s[it])?.toFloatOrNull() },
        screen = wmValue(s["wm_size"], "size")?.let { SIZE.find(it)?.value },
        density = wmValue(s["wm_density"], "density")?.let { DENSITY.find(it)?.value?.toIntOrNull() },
        android = release,
        sdk = value(s["sdk"])?.toIntOrNull(),
    )
}
