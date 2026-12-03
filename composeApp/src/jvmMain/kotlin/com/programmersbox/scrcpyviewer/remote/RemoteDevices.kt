package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** What the Devices screen asks of remote access: which phones are linked, setting one up, turning it off. */
interface RemoteDevices {
    /** Linked devices by hardware serial: true while remote access is on for them. */
    val linked: StateFlow<Map<String, Boolean>>

    /** Sets up remote access on [usb], a phone on its cable; the snackbar text. */
    suspend fun setUp(usb: Device): String

    /**
     * Turns remote access off for the phone with [hardwareSerial]: over its cable when [usb] is given, else over its
     * remote link. The snackbar text.
     */
    suspend fun turnOff(hardwareSerial: String, usb: Device?): String

    /** No remote access (tests). */
    object None : RemoteDevices {
        override val linked: StateFlow<Map<String, Boolean>> = MutableStateFlow(emptyMap())
        override suspend fun setUp(usb: Device): String = "Remote access isn't available."
        override suspend fun turnOff(hardwareSerial: String, usb: Device?): String = "Remote access isn't available."
    }
}

/**
 * [RemoteDevices] for the app. Setting up runs `adb tcpip 5555` (adbd then listens on every interface until the
 * phone restarts, spec 4), waits for the cable entry to come back, and links over the setup socket. Sub-PR 4's
 * companion card replaces the right-click entry point with the three-step setup.
 */
class RemoteAccess(
    private val adb: AdbClient,
    private val store: RemoteDeviceStore,
    private val setup: RemoteSetupClient,
    private val bridge: RemoteBridge,
    private val devices: StateFlow<List<Device>>,
    scope: CoroutineScope,
) : RemoteDevices {
    override val linked: StateFlow<Map<String, Boolean>> = store.devices
        .map { list -> list.associate { it.hardwareSerial to it.enabled } }
        .stateIn(scope, SharingStarted.Eagerly, store.devices.value.associate { it.hardwareSerial to it.enabled })

    override suspend fun setUp(usb: Device): String {
        val name = usb.info?.model ?: usb.model ?: usb.serial
        val tcpip = adb.execWithTimeout(15_000, "-s", usb.serial, "tcpip", "5555")
        if (tcpip == null || tcpip.exitCode != 0) {
            return "Couldn't turn on remote debugging on $name: ${tcpip?.let { it.stderr.ifBlank { it.stdout }.trim() } ?: "adb didn't answer"}"
        }
        // adbd restarts in network mode: the cable entry drops and comes back as a new transport. Until it does, the
        // old entry may still be listed, and adb commands against it fail.
        delay(1_000)
        fun back(d: Device) = d.serial == usb.serial && d.state == DeviceState.Device &&
            (usb.transportId == null || d.transportId != usb.transportId)
        val back = withTimeoutOrNull(20.seconds) {
            devices.first { list -> list.any(::back) }.first(::back)
        } ?: return "$name didn't come back on its cable. Plug it in again, then try again."
        return when (val result = setup.link(back)) {
            is SetupResult.Linked -> "Remote access is on for $name."
            is SetupResult.Failed -> result.message
        }
    }

    override suspend fun turnOff(hardwareSerial: String, usb: Device?): String {
        val record = store.devices.value.firstOrNull { it.hardwareSerial == hardwareSerial }
            ?: return "This phone isn't linked for remote access."
        val told = if (usb != null) setup.disable(usb) else bridge.sendDisable(record.id)
        store.setEnabled(record.id, false)
        return if (told) "Remote access is off for ${record.name}."
        else "Remote access is off here. ${record.name} couldn't be told; it turns off when you plug it in or turn it off on the phone."
    }
}
