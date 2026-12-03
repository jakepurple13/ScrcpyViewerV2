package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.isWifi
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.optionsKey

/**
 * One phone on the Devices screen: its USB adb entry, its Wi-Fi adb entry, or both. The two are one phone when they
 * share [optionsKey] (a Wi-Fi entry's is its `ro.serialno` once its info has loaded), so they also share options.
 */
internal data class LinkedDevice(val usb: Device?, val wifi: Device?) {
    init {
        require(usb != null || wifi != null) { "A linked device needs at least one link" }
    }

    /** True when the phone is connected by USB and over Wi-Fi. */
    val both: Boolean get() = usb != null && wifi != null

    /**
     * The link the row selects, double-click mirrors and Mirror uses: USB when ready, else Wi-Fi when ready, else
     * whichever is there (USB first).
     */
    val primary: Device
        get() = usb?.takeIf { it.state == DeviceState.Device }
            ?: wifi?.takeIf { it.state == DeviceState.Device }
            ?: usb
            ?: wifi!!

    /** The row's identity: the same while the cable comes and goes. */
    val key: String get() = usb?.optionsKey() ?: wifi!!.optionsKey()

    /** The adb serials of this phone, USB first. */
    val serials: List<String> get() = listOfNotNull(usb?.serial, wifi?.serial)

    fun has(serial: String?): Boolean = serial != null && (usb?.serial == serial || wifi?.serial == serial)
}

/**
 * One [LinkedDevice] per phone, in the order of each phone's first adb entry. A USB entry (never an emulator) pairs
 * with the first Wi-Fi entry of the same [optionsKey]; every other entry stands alone.
 */
internal fun linkDevices(devices: List<Device>): List<LinkedDevice> {
    val pairs = HashMap<String, Pair<Device, Device>>() // by USB serial: the USB entry and its Wi-Fi partner
    val partnered = HashSet<String>() // Wi-Fi serials already joined to a USB entry
    devices.filter { !it.isTcp && !isEmulatorSerial(it.serial) }.forEach { usb ->
        val wifi = devices.firstOrNull { it.isWifi && it.serial !in partnered && it.optionsKey() == usb.optionsKey() }
        if (wifi != null) {
            partnered += wifi.serial
            pairs[usb.serial] = usb to wifi
        }
    }
    val emitted = HashSet<String>()
    return buildList {
        devices.forEach { device ->
            if (device.serial in emitted) return@forEach
            val pair = pairs[device.serial] ?: pairs.values.firstOrNull { it.second.serial == device.serial }
            if (pair != null) {
                emitted += pair.first.serial
                emitted += pair.second.serial
                add(LinkedDevice(pair.first, pair.second))
            } else {
                emitted += device.serial
                add(if (device.isTcp) LinkedDevice(null, device) else LinkedDevice(device, null))
            }
        }
    }
}

/** The phone that [serial] belongs to, or null when adb does not list it. */
internal fun linkOf(serial: String?, devices: List<Device>): LinkedDevice? =
    serial?.let { s -> linkDevices(devices).firstOrNull { it.has(s) } }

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
