package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.optionsKey

/** The selected phone's row key (see [LinkedDevice.key]), or null with nothing selected. */
internal fun selectedPhoneKey(state: DevicesUiState): String? =
    linkOf(state.selectedSerial, state.devices)?.key ?: state.selectedSerial

/**
 * True when the phone last shown in the detail pane ([serial], options key [key]) has no link left in [devices]:
 * pulling its cable while it is on Wi-Fi does not count.
 */
internal fun phoneGone(serial: String, key: String?, devices: List<Device>): Boolean =
    devices.none { it.serial == serial || (key != null && it.optionsKey() == key) }

/** A Wi-Fi link's address for badges and facts: its IP, or "Wi-Fi" for an mDNS serial. */
internal fun wifiLabel(device: Device): String = wifiHost(device.serial) ?: "Wi-Fi"

/** The detail pane's identity for a phone: [key], kept while the phone keeps any of [serials]. */
internal data class PhoneKey(val key: String, val serials: Set<String>)

/**
 * The detail pane's key for [link], given the one before ([previous]). The phone's own key changes when a Wi-Fi
 * phone's info loads (address to serial number); while [link] shares a serial with [previous] it is the same phone, so
 * [previous]'s key stays and its content does not swap.
 */
internal fun stablePhoneKey(previous: PhoneKey?, link: LinkedDevice?): PhoneKey? {
    if (link == null) return null
    val serials = link.serials.toSet()
    val same = previous != null && previous.serials.any { it in serials }
    return PhoneKey(if (same) previous!!.key else link.key, serials)
}
