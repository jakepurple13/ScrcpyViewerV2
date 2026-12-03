package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.Device
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the Devices screen asks of remote access: which phones are linked, setting one up, turning it off. */
interface RemoteDevices {
    /** Linked devices by hardware serial: true while remote access is on for them. */
    val linked: StateFlow<Map<String, Boolean>>

    /** Each setup started this run, by the device's hardware serial: kept after it ends, so the card can show it. */
    val progress: StateFlow<Map<String, SetupProgress>>

    /** Sets up remote access on [device] (on its cable or Wireless Debugging); nothing while it is already running. */
    fun start(device: Device)

    /**
     * Turns remote access off for the phone with [hardwareSerial]: over its cable when [usb] is given, else over its
     * remote link. The snackbar text.
     */
    suspend fun turnOff(hardwareSerial: String, usb: Device?): String

    /** No remote access (tests). */
    object None : RemoteDevices {
        override val linked: StateFlow<Map<String, Boolean>> = MutableStateFlow(emptyMap())
        override val progress: StateFlow<Map<String, SetupProgress>> = MutableStateFlow(emptyMap())
        override fun start(device: Device) = Unit
        override suspend fun turnOff(hardwareSerial: String, usb: Device?): String = "Remote access isn't available."
    }
}

/** The key [RemoteDevices.progress] keeps a device's setup under: its hardware serial, as remote access stores it. */
fun Device.setupKey(): String = info?.serialNo ?: serial

/** [RemoteDevices] for the app: setup runs [RemoteSetupFlow] in [scope], so it outlives the screen that started it. */
class RemoteAccess(
    private val store: RemoteDeviceStore,
    private val setup: RemoteSetupClient,
    private val bridge: RemoteBridge,
    private val flow: RemoteSetupFlow,
    private val scope: CoroutineScope,
) : RemoteDevices {
    override val linked: StateFlow<Map<String, Boolean>> = store.devices
        .map { list -> list.associate { it.hardwareSerial to it.enabled } }
        .stateIn(scope, SharingStarted.Eagerly, store.devices.value.associate { it.hardwareSerial to it.enabled })

    private val _progress = MutableStateFlow<Map<String, SetupProgress>>(emptyMap())
    override val progress: StateFlow<Map<String, SetupProgress>> = _progress.asStateFlow()

    override fun start(device: Device) {
        val key = device.setupKey()
        var started = false
        _progress.update {
            if (it[key] is SetupProgress.Running) it
            else {
                started = true
                it + (key to SetupProgress.Running(SetupStep.RemoteDebugging, device.isTcp))
            }
        }
        if (!started) return
        scope.launch { flow.run(device).collect { p -> _progress.update { it + (key to p) } } }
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
