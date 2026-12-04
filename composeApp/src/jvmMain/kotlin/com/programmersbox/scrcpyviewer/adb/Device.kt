package com.programmersbox.scrcpyviewer.adb

import com.programmersbox.scrcpyviewer.remote.DeviceKind
import com.programmersbox.scrcpyviewer.remote.LinkPath
import com.programmersbox.scrcpyviewer.remote.Parked
import com.programmersbox.scrcpyviewer.remote.PeerId

enum class DeviceState { Device, Unauthorized, Offline, Other }

/** [serialNo] is `ro.serialno`: the hardware serial, the same over USB and Wi-Fi. */
data class DeviceInfo(val model: String, val androidVersion: String, val sdk: Int, val serialNo: String? = null)

data class Device(
    val serial: String,
    val state: DeviceState,
    val rawState: String,
    val model: String?,
    val product: String?,
    val transportId: Long?,
    val isTcp: Boolean,
    val info: DeviceInfo? = null,
    /** Set when this entry is a linked device reached through remote access (`127.0.0.1:<port>`). */
    val remote: RemoteInfo? = null,
)

/** Prefix of a remote link's options key: its options are kept apart from the phone's USB and Wi-Fi ones. */
const val REMOTE_OPTIONS_PREFIX = "remote:"

/**
 * What the desktop knows about a linked device reached through remote access: [enabled] is whether remote access is
 * on for it, [reachable] whether its link is up now, [lastSeen] when the link last came up or went down, and
 * [busyWith] the computer holding its session when the device refused this one.
 */
data class RemoteInfo(
    val peer: PeerId,
    val name: String,
    val hardwareSerial: String,
    val kind: DeviceKind,
    val enabled: Boolean,
    val reachable: Boolean,
    val lastSeen: Long?,
    val path: LinkPath?,
    val busyWith: String? = null,
    /** False when the link is up but the device said remote debugging (adb network mode) is off on it. */
    val adbReady: Boolean = true,
    /** Set while the app does not dial the device: why it was disconnected and when. */
    val parked: Parked? = null,
)

/** True for an adb-over-TCP entry on the local network; a remote link is TCP too, but not Wi-Fi. */
val Device.isWifi: Boolean get() = isTcp && remote == null

/**
 * The key device options are stored under: `remote:<hardware serial>` for a remote link; the hardware serial for a
 * Wi-Fi device once it is known, so a phone switched from USB to Wi-Fi keeps its options; otherwise the adb serial.
 */
fun Device.optionsKey(): String =
    remote?.let { REMOTE_OPTIONS_PREFIX + it.hardwareSerial }
        ?: info?.serialNo?.takeIf { isTcp && it.isNotBlank() } ?: serial

/** The phone this entry belongs to, the same for its USB, Wi-Fi and remote links: the hardware serial when known. */
fun Device.phoneKey(): String = remote?.hardwareSerial ?: optionsKey()
