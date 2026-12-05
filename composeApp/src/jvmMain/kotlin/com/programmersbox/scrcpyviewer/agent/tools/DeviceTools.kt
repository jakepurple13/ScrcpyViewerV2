package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp

/**
 * One shell call: each command after an `echo '--- <key>'` line. The connectivity lines are cut short so no addresses
 * come back; only the network id and its type are read.
 */
private val STATE_COMMAND = listOf(
    "battery" to "dumpsys battery",
    "night" to "cmd uimode night",
    "font_scale" to "settings get system font_scale",
    "window_anim" to "settings get global window_animation_scale",
    "transition_anim" to "settings get global transition_animation_scale",
    "animator" to "settings get global animator_duration_scale",
    "locale" to "getprop persist.sys.locale",
    "product_locale" to "getprop ro.product.locale",
    "wm_size" to "wm size",
    "wm_density" to "wm density",
    "release" to "getprop ro.build.version.release",
    "sdk" to "getprop ro.build.version.sdk",
    "network" to "dumpsys connectivity | grep -E 'Active default network|NetworkAgentInfo[{]' | cut -c1-110",
).joinToString("; ") { (key, command) -> "echo '--- $key'; $command" }

/** `device_state`: battery, network, language, display and animation settings in one read. */
internal fun AgentToolsImpl.deviceTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "device_state",
        "Reads a phone's state in one call: battery level and charging, network (wifi, mobile, ethernet, vpn, none), " +
            "language, dark mode, font scale, the three animation scales, screen size, density, Android version and SDK. " +
            "A value the phone doesn't give is left out.",
        schema(AgentToolsImpl.SERIAL to serialProp),
        readOnly = true, switch = AgentSwitch.DeviceState,
    ) {
        val serial = phoneSerial()
        val state = parseDeviceState(phone.adb.shell(serial, STATE_COMMAND))
        ok(state, "$serial · ${state.battery?.let { "$it%" } ?: "no battery"}")
    }
}
