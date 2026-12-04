package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.isWifi
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.optionsKey
import com.programmersbox.scrcpyviewer.adb.phoneKey

/**
 * One phone on the Devices screen: its USB adb entry, its Wi-Fi adb entry, its remote-access entry, or any of them
 * together. USB and Wi-Fi are one phone when they share [optionsKey] (a Wi-Fi entry's is its `ro.serialno` once its
 * info has loaded), so they also share options; a remote entry joins by [phoneKey] (the hardware serial stored when it
 * was linked) and keeps its own options.
 */
internal data class LinkedDevice(val usb: Device?, val wifi: Device?, val remote: Device? = null) {
    init {
        require(usb != null || wifi != null || remote != null) { "A linked device needs at least one link" }
    }

    /** True when the phone is connected by USB and over Wi-Fi. */
    val both: Boolean get() = usb != null && wifi != null

    /** The phone's links in the order Mirror tries them: USB, Wi-Fi, then Remote. */
    val links: List<Device> get() = listOfNotNull(usb, wifi, remote)

    /** True with two links or more: Mirror splits and the row shows a badge per link. */
    val multi: Boolean get() = links.size >= 2

    /**
     * The link the row selects, double-click mirrors and Mirror uses: the first ready one of USB, Wi-Fi and Remote,
     * else whichever is there (in that order).
     */
    val primary: Device get() = links.firstOrNull { it.state == DeviceState.Device } ?: links.first()

    /** A linked device reached only through remote access whose link is down: its row is greyed and sorts last. */
    val unreachable: Boolean get() = usb == null && wifi == null && remote?.remote?.reachable == false

    /** The row's identity: the same while the cable comes and goes. */
    val key: String get() = usb?.optionsKey() ?: wifi?.optionsKey() ?: remote!!.phoneKey()

    /** The phone's hardware serial, as remote access stores it: the remote link's, else `ro.serialno`, else [key]. */
    val hardwareSerial: String
        get() = remote?.remote?.hardwareSerial ?: usb?.info?.serialNo ?: wifi?.info?.serialNo ?: key

    /** The adb serials of this phone, USB first. */
    val serials: List<String> get() = links.map { it.serial }

    fun has(serial: String?): Boolean = serial != null && links.any { it.serial == serial }
}

/**
 * One [LinkedDevice] per phone, in the order of each phone's first adb entry; remote devices that can't be reached
 * now come last. A USB entry (never an emulator) pairs with the first Wi-Fi entry of the same [optionsKey]. A remote
 * entry joins the phone of the same [phoneKey] while its link is up; while it is down it is left out of that phone's
 * row (the badge slides away), and a remote-only phone keeps its row, greyed. Every other entry stands alone.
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
    val remotes = devices.filter { it.remote != null }
    val local = devices.filter { it.remote == null }
    val emitted = HashSet<String>()
    val rows = buildList {
        local.forEach { device ->
            if (device.serial in emitted) return@forEach
            val pair = pairs[device.serial] ?: pairs.values.firstOrNull { it.second.serial == device.serial }
            val (usb, wifi) = when {
                pair != null -> pair.first to pair.second
                device.isTcp -> null to device
                else -> device to null
            }
            usb?.let { emitted += it.serial }
            wifi?.let { emitted += it.serial }
            val phone = (usb ?: wifi)!!.phoneKey()
            val remote = remotes.firstOrNull { it.serial !in emitted && it.phoneKey() == phone && !isEmulatorSerial(device.serial) }
            // A remote link that is down is not shown on a phone that has another link.
            remote?.let { emitted += it.serial }
            add(LinkedDevice(usb, wifi, remote?.takeIf { it.remote?.reachable == true }))
        }
        remotes.filter { it.serial !in emitted }.forEach { add(LinkedDevice(null, null, it)) }
    }
    // Keep adb's order, but put remote devices that can't be reached now after the rest (a stable sort).
    return rows.sortedBy { it.unreachable }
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
