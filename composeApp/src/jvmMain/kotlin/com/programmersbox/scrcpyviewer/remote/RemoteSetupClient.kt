package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.net.Socket
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How setting up remote access over the cable ended. */
sealed interface SetupResult {
    data class Linked(val record: RemoteDeviceRecord) : SetupResult
    data class Failed(val message: String) : SetupResult
}

private const val SERVICE = "$COMPANION_PACKAGE/.remote.RemoteAccessService"
private const val ACTION_START = "com.programmersbox.scrcpyviewer.capture.remote.START"
private const val ADB_TIMEOUT_MS = 15_000L
private const val SOCKET_TIMEOUT_MS = 10_000
internal const val NO_ANSWER = "The companion app didn't answer. Open it once on the phone, then try again."
internal const val WRONG_NONCE = "Another app answered for the companion. Remote access wasn't set up."

/**
 * Talks to a plugged-in device's companion over its setup socket (spec 5.3 step 2, `LocalSetup`). Each request starts
 * `RemoteAccessService` with a fresh [nonce] (the START intent needs DUMP, which only adb holds), forwards the setup
 * socket, and retries it for [retryFor] while the companion's process starts. A link answer must echo the nonce, so an
 * app squatting on the socket's name can't link itself in the companion's place.
 */
class RemoteSetupClient(
    private val adb: AdbClient,
    private val store: RemoteDeviceStore,
    private val desktopId: PeerId,
    private val computerName: () -> String,
    private val nonce: () -> String = { UUID.randomUUID().toString() },
    private val retryFor: Duration = 10.seconds,
    /** The relay a newly linked device uses (spec: the computer sets it); read at each link. */
    private val relay: () -> RelayConfig = { RelayConfig.Public },
) {
    /** Links this computer to [device] and stores it; the device turns remote access on. */
    suspend fun link(device: Device): SetupResult {
        val hello = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Computer, Edition.Desktop, computerName())
        val expected = nonce()
        val answer = try {
            request(device, expected, LocalSetup.UsbLink(hello, desktopId, relayUrls = relay().toUrls()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return SetupResult.Failed(e.message ?: NO_ANSWER)
        }
        return when (answer) {
            is LocalSetup.UsbLinked ->
                if (answer.nonce != expected) SetupResult.Failed(WRONG_NONCE)
                else SetupResult.Linked(store.add(answer.deviceId, answer.device, device.info?.serialNo ?: device.serial))
            is LocalSetup.Done -> SetupResult.Failed(answer.message.ifBlank { NO_ANSWER })
            else -> SetupResult.Failed(NO_ANSWER)
        }
    }

    /** Turns remote access off on [device]; this computer stays linked. */
    suspend fun disable(device: Device): Boolean {
        val ok = done(device, LocalSetup.Disable)
        if (ok) recordOf(device)?.let { store.setEnabled(it.id, false) }
        return ok
    }

    /** Makes [device] forget this computer, and drops it here. */
    suspend fun forget(device: Device): Boolean {
        val ok = done(device, LocalSetup.Forget(desktopId))
        if (ok) recordOf(device)?.let { store.remove(it.id) }
        return ok
    }

    private fun recordOf(device: Device): RemoteDeviceRecord? {
        val serial = device.info?.serialNo ?: device.serial
        return store.devices.value.firstOrNull { it.hardwareSerial == serial }
    }

    /** Asks [m]; true only when the companion said done and echoed this request's nonce (an old one echoes none). */
    private suspend fun done(device: Device, m: LocalSetup): Boolean = try {
        val expected = nonce()
        (request(device, expected, m) as? LocalSetup.Done)?.let { it.ok && it.nonce == expected } == true
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        false
    }

    /** Starts the service with [nonce], forwards, asks [m] until the companion answers, and removes the forward. */
    private suspend fun request(device: Device, nonce: String, m: LocalSetup): LocalSetup? {
        val serial = device.serial
        adbOk(serial, "shell", "am start-foreground-service -n $SERVICE -a $ACTION_START --es $EXTRA_SETUP_NONCE $nonce")
        if ((device.info?.sdk ?: 0) >= 33) {
            runCatching { adbOk(serial, "shell", "pm grant $COMPANION_PACKAGE android.permission.POST_NOTIFICATIONS") }
        }
        val forward = adbOk(serial, "forward", "tcp:0", "localabstract:$REMOTE_SETUP_SOCKET")
        val port = forward.lines().firstOrNull()?.trim()?.toIntOrNull() ?: throw IOException(NO_ANSWER)
        try {
            val end = System.nanoTime() + retryFor.inWholeNanoseconds
            while (true) {
                // adb accepts the forward before the companion listens, then closes it: no answer yet.
                val answer = runCatching { ask(port, m) }.getOrNull()
                if (answer != null) return answer
                if (System.nanoTime() > end) throw IOException(NO_ANSWER)
                delay(250)
            }
        } finally {
            runCatching { adb.execWithTimeout(ADB_TIMEOUT_MS, "-s", serial, "forward", "--remove", "tcp:$port") }
        }
    }

    private suspend fun ask(port: Int, m: LocalSetup): LocalSetup? = runInterruptible(Dispatchers.IO) {
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = SOCKET_TIMEOUT_MS
            writeLocalSetup(s.getOutputStream(), m)
            readLocalSetup(s.getInputStream())
        }
    }

    private suspend fun adbOk(serial: String, vararg args: String): String {
        val r = adb.execWithTimeout(ADB_TIMEOUT_MS, "-s", serial, *args)
            ?: throw IOException("adb ${args.first()} didn't finish")
        if (r.exitCode != 0) throw IOException("adb ${args.first()} failed: ${r.stderr.ifBlank { r.stdout }.trim()}")
        return r.stdout
    }
}
