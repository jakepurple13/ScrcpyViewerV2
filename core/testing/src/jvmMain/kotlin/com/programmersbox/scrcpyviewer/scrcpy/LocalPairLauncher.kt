package com.programmersbox.scrcpyviewer.scrcpy

import com.programmersbox.scrcpyviewer.options.OptionValues
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Returns connected loopback socket pairs; the test drives the device ends. */
class LocalPairLauncher(
    private val video: Boolean = true,
    private val audio: Boolean = false,
    private val control: Boolean = true,
    /** Runs at the start of [ServerConnection.cleanup]. */
    private val onCleanup: () -> Unit = {},
) : ConnectionStarter {
    val device = CompletableDeferred<DeviceEnds>()
    @Volatile var cleanups = 0

    override suspend fun start(serial: String, values: OptionValues): ServerConnection = withContext(Dispatchers.IO) {
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { ss ->
            fun pair(enabled: Boolean): Pair<Socket?, Socket?> {
                if (!enabled) return null to null
                val host = Socket(InetAddress.getLoopbackAddress(), ss.localPort)
                return host to ss.accept()
            }
            val (v, dv) = pair(video)
            val (a, da) = pair(audio)
            val (c, dc) = pair(control)
            device.complete(DeviceEnds(dv, da, dc))
            ServerConnection(v, a, c, DeviceMeta("Fake"), FakeProcess()) {
                onCleanup()
                cleanups++
                listOfNotNull(v, a, c).forEach { it.close() }
            }
        }
    }
}
