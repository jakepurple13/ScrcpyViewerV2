package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.Device
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The hardware serial a device linked by code is stored under until adb reports its real one ([RemoteSerials]). */
fun codeSerial(id: PeerId): String = "code:" + id.hex.take(16)

sealed interface CodeLinkOutcome {
    data class Linked(val record: RemoteDeviceRecord) : CodeLinkOutcome
    data class Failed(val message: String) : CodeLinkOutcome
}

/** Links a device by the code it shows; [RemoteCodeLink] in the app, a fake in tests. */
fun interface CodeLinking {
    /** [onMatchCode] gets the 4 digits the device shows too, once it has checked the code. */
    suspend fun link(code: PairingCode, onMatchCode: (String) -> Unit): CodeLinkOutcome
}

/**
 * Links a device that shows a 6-digit code (spec 5.4) over the bridge's own endpoint, whose id the device then trusts,
 * and stores it. The bridge then dials it and the connector runs `adb connect`, which raises "Allow debugging?" on
 * the device.
 */
class RemoteCodeLink(
    private val transport: RemoteTransport,
    private val bridge: RemoteBridge,
    private val store: RemoteDeviceStore,
    private val computerName: () -> String,
    private val approvalTimeout: Duration = 2.minutes,
) : CodeLinking {
    override suspend fun link(code: PairingCode, onMatchCode: (String) -> Unit): CodeLinkOutcome {
        val desktop = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Computer, Edition.Desktop, computerName())
        val result = try {
            linkByCode(transport, bridge.endpoint(), code, desktop, approvalTimeout = approvalTimeout, onMatchCode = onMatchCode)
        } catch (e: java.io.IOException) {
            return CodeLinkOutcome.Failed("Couldn't link: ${e.message ?: "no connection"}")
        }
        return when (result) {
            is LinkResult.Linked -> CodeLinkOutcome.Linked(store.add(result.deviceId, result.device, codeSerial(result.deviceId)))
            LinkResult.WrongCodeOrGone ->
                CodeLinkOutcome.Failed("No device is showing that code. Check the digits, or get a new code on the device.")
            LinkResult.Declined -> CodeLinkOutcome.Failed("The device didn't allow this computer.")
            is LinkResult.Failed ->
                if (result.reason == "no answer from the device") CodeLinkOutcome.Failed("No answer from the device. Try again with a new code.")
                else CodeLinkOutcome.Failed("Couldn't link: ${result.reason}")
        }
    }
}

/**
 * Teaches the store each remote device's real hardware serial once adb reports it (`ro.serialno` in [Device.info]),
 * replacing a code-linked device's placeholder, so its rows merge with its USB and Wi-Fi ones.
 */
class RemoteSerials(store: RemoteDeviceStore, devices: StateFlow<List<Device>>, scope: CoroutineScope) {
    init {
        scope.launch {
            devices.collect { list ->
                list.forEach { d ->
                    val remote = d.remote ?: return@forEach
                    val serial = d.info?.serialNo?.takeIf { it.isNotBlank() } ?: return@forEach
                    if (remote.hardwareSerial != serial) store.learnSerial(remote.peer, serial)
                }
            }
        }
    }
}
