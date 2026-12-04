package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.WirelessAdb
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The three steps of setting up remote access (spec 5.3), in order. */
enum class SetupStep { RemoteDebugging, Linking, Testing }

/** Where a setup is: a step running, a step that failed and why, or done. */
sealed interface SetupProgress {
    /** [step] is running; [wireless] when the setup runs over Wireless Debugging instead of the cable. */
    data class Running(val step: SetupStep, val wireless: Boolean) : SetupProgress
    /** [step] failed for [message]; [wireless] as in [Running], so the step lines stay worded the same. */
    data class Failed(val step: SetupStep, val message: String, val wireless: Boolean = false) : SetupProgress
    data class Done(val record: RemoteDeviceRecord) : SetupProgress
}

private const val ADB_TIMEOUT_MS = 15_000L
private val Wlan = Regex("""inet (\d{1,3}(?:\.\d{1,3}){3})/""")

/**
 * Sets up remote access on a plugged-in device or one on Wireless Debugging (spec 5.3).
 * 1. Turning on wireless debugging: `adb tcpip 5555` (adbd restarts listening on every interface), after granting the
 *    companion WRITE_SECURE_SETTINGS on API 30+ (spec 5.6 uses it later). Over Wireless Debugging the restart drops
 *    the connection, so the desktop reconnects to the device's Wi-Fi address on port 5555 (its key is already
 *    trusted).
 * 2. Linking over the setup socket ([RemoteSetupClient.link]) once the device is back.
 * 3. Testing the connection: the bridge's link comes up, adb lists `127.0.0.1:<port>`, and `shell echo ok` answers.
 */
class RemoteSetupFlow(
    private val adb: AdbClient,
    private val wireless: WirelessAdb,
    private val setup: RemoteSetupClient,
    private val status: StateFlow<Map<PeerId, BridgeStatus>>,
    private val devices: StateFlow<List<Device>>,
    private val backTimeout: Duration = 20.seconds,
    private val testTimeout: Duration = 60.seconds,
    /** How long adbd takes to drop its connections after `tcpip`. */
    private val settle: Duration = 1.seconds,
) {
    /**
     * Runs the steps on [device]. Every failure, an unexpected error included, ends in [SetupProgress.Failed] at the
     * step it hit, so no step spins for good.
     */
    fun run(device: Device): Flow<SetupProgress> = flow {
        var at = SetupStep.RemoteDebugging
        try {
            steps(device).collect { p ->
                if (p is SetupProgress.Running) at = p.step
                emit(p)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(SetupProgress.Failed(at, "Setup stopped: ${e.message ?: e::class.simpleName}", device.isTcp))
        }
    }

    private fun steps(device: Device): Flow<SetupProgress> = flow {
        val name = device.info?.model ?: device.model ?: device.serial
        val overWifi = device.isTcp
        emit(SetupProgress.Running(SetupStep.RemoteDebugging, overWifi))
        val ip = if (overWifi) {
            wifiAddress(device.serial) ?: return@flow emit(
                SetupProgress.Failed(SetupStep.RemoteDebugging, "Couldn't find this device's Wi-Fi address. Connect it to Wi-Fi, then try again.", overWifi),
            )
        } else null
        if ((device.info?.sdk ?: 0) >= 30) {
            runCatching {
                adb.execWithTimeout(ADB_TIMEOUT_MS, "-s", device.serial, "shell", "pm grant $COMPANION_PACKAGE android.permission.WRITE_SECURE_SETTINGS")
            }
        }
        // An entry already on ip:5555 (turning remote access on again) stays listed while adbd restarts: wait for a new one.
        val stale = ip?.let { address -> devices.value.firstOrNull { it.serial == "$address:5555" }?.transportId }
        val tcpip = adb.execWithTimeout(ADB_TIMEOUT_MS, "-s", device.serial, "tcpip", "5555")
        if (tcpip == null || tcpip.exitCode != 0) {
            val why = tcpip?.let { it.stderr.ifBlank { it.stdout }.trim() } ?: "adb didn't answer"
            return@flow emit(SetupProgress.Failed(SetupStep.RemoteDebugging, "Couldn't turn on remote debugging on $name: $why", overWifi))
        }
        delay(settle)
        val back = withTimeoutOrNull(backTimeout) { if (ip != null) reconnect("$ip:5555", stale) else cableBack(device) }
            ?: return@flow emit(
                SetupProgress.Failed(
                    SetupStep.RemoteDebugging,
                    if (overWifi) "$name didn't come back on Wi-Fi. Check it's on the same network, then try again."
                    else "$name didn't come back. Plug it in again, then try again.",
                    overWifi,
                ),
            )

        emit(SetupProgress.Running(SetupStep.Linking, overWifi))
        // adb lists the entry before its info loads; the device is the same one, so its info (hardware serial) carries.
        val record = when (val linked = setup.link(if (back.info == null) back.copy(info = device.info) else back)) {
            is SetupResult.Linked -> linked.record
            is SetupResult.Failed -> return@flow emit(SetupProgress.Failed(SetupStep.Linking, linked.message, overWifi))
        }

        emit(SetupProgress.Running(SetupStep.Testing, overWifi))
        val ok = withTimeoutOrNull(testTimeout) { test(record) } == true
        if (!ok) {
            val reason = (status.value[record.id] as? BridgeStatus.Down)?.reason
                ?: "Couldn't reach $name over the internet. Check it has a connection, then try again."
            return@flow emit(SetupProgress.Failed(SetupStep.Testing, reason, overWifi))
        }
        emit(SetupProgress.Done(record))
    }

    private suspend fun wifiAddress(serial: String): String? {
        val r = runCatching { adb.execWithTimeout(ADB_TIMEOUT_MS, "-s", serial, "shell", "ip -f inet addr show wlan0") }.getOrNull()
        if (r == null || r.exitCode != 0) return null
        return Wlan.find(r.stdout)?.groupValues?.get(1)
    }

    /** The cable entry once adbd is back: the same serial as a new transport (the old one may still be listed). */
    private suspend fun cableBack(usb: Device): Device {
        fun back(d: Device) = d.serial == usb.serial && d.state == DeviceState.Device &&
            (usb.transportId == null || d.transportId != usb.transportId)
        return devices.first { list -> list.any(::back) }.first(::back)
    }

    /**
     * `adb connect` to [address] each second until adb lists it ready (adbd takes a moment to listen); never the entry
     * with transport [stale], which is the one from before the restart.
     */
    private suspend fun reconnect(address: String, stale: Long?): Device {
        fun ready(d: Device) = d.serial == address && d.state == DeviceState.Device && (stale == null || d.transportId != stale)
        while (true) {
            devices.value.firstOrNull(::ready)?.let { return it }
            runCatching { wireless.connect(address) }
            val listed = withTimeoutOrNull(1.seconds) { devices.first { list -> list.any(::ready) } }
            listed?.firstOrNull(::ready)?.let { return it }
        }
    }

    private suspend fun test(record: RemoteDeviceRecord): Boolean {
        status.first { it[record.id] is BridgeStatus.Up }
        devices.first { list -> list.any { it.serial == record.adbSerial && it.state == DeviceState.Device } }
        while (true) {
            val r = runCatching { adb.execWithTimeout(ADB_TIMEOUT_MS, "-s", record.adbSerial, "shell", "echo ok") }.getOrNull()
            if (r?.stdout?.trim() == "ok") return true
            delay(500.milliseconds)
        }
    }
}
