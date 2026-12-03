package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.InputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * End to end on a real device or emulator with the companion installed, adb in network mode (`adb tcpip 5555`) and
 * the companion's RemoteAccessService startable by adb. Skipped unless `REMOTE_PROBE_SERIAL` names the device:
 * links over the setup socket, dials the device through iroh (public relays), and checks adbd answers a CNXN.
 */
class LiveCompanionProbeTest {
    private val serial: String? = System.getenv("REMOTE_PROBE_SERIAL")
    private val adb: String = System.getenv("ADB") ?: "adb"

    private fun adb(vararg args: String): String {
        val p = ProcessBuilder(listOf(adb, "-s", serial!!) + args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "adb ${args.joinToString(" ")} failed: $out" }
        return out.trim()
    }

    /** Retries for up to 10 s: right after START the companion's process may still be starting (no socket yet). */
    private fun setup(port: Int, m: LocalSetup): LocalSetup? {
        val end = System.currentTimeMillis() + 10_000
        while (true) {
            val answer = runCatching {
                Socket("127.0.0.1", port).use { s ->
                    writeLocalSetup(s.getOutputStream(), m)
                    readLocalSetup(s.getInputStream())
                }
            }.getOrNull()
            if (answer != null || System.currentTimeMillis() > end) return answer
            Thread.sleep(250)
        }
    }

    private fun InputStream.readFully(n: Int): ByteArray {
        val out = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = read(out, off, n - off)
            check(r >= 0) { "EOF after $off of $n bytes" }
            off += r
        }
        return out
    }

    /** An adb CNXN message: version 0x01000001, maxdata 256 KiB, payload "host::\0". */
    private fun cnxn(): ByteArray {
        val payload = "host::\u0000".toByteArray()
        val cmd = 0x4e584e43 // "CNXN" little-endian
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cmd).putInt(0x01000001).putInt(256 * 1024).putInt(payload.size)
            .putInt(payload.sumOf { it.toInt() and 0xff }).putInt(cmd.inv())
        return header.array() + payload
    }

    @Test fun linksAndReachesAdbd(): Unit = runBlocking {
        assumeTrue(serial != null, "set REMOTE_PROBE_SERIAL to run")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val transport = IrohTransport()
        val desktopIdentity = SecretIdentity.generate()
        val endpoint = transport.bind(desktopIdentity, RelayConfig.Public, ALPN_REMOTE)
        // What the desktop will do: start the service with a fresh nonce only the real companion can receive.
        val nonce = java.util.UUID.randomUUID().toString()
        adb(
            "shell", "am", "start-foreground-service",
            "-n", "com.programmersbox.scrcpyviewer.capture/.remote.RemoteAccessService",
            "-a", "com.programmersbox.scrcpyviewer.capture.remote.START", "--es", EXTRA_SETUP_NONCE, nonce,
        )
        Thread.sleep(1_000)
        val port = adb("forward", "tcp:0", "localabstract:$REMOTE_SETUP_SOCKET").toInt()
        try {
            val desk = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Computer, Edition.Desktop, "Probe")
            val linked = assertIs<LocalSetup.UsbLinked>(withContext(Dispatchers.IO) { setup(port, LocalSetup.UsbLink(desk, endpoint.id)) })
            assertEquals(Edition.Phone, linked.device.edition)
            assertEquals(nonce, linked.nonce, "answered by the companion that got the START intent")

            // The device binds when it's linked; its address reaches discovery a few seconds later.
            val started = System.currentTimeMillis()
            val link = withTimeout(60.seconds) {
                var attempt: RemoteLink? = null
                while (attempt == null) {
                    attempt = runCatching { endpoint.connect(linked.deviceId) }
                        .onFailure { println("probe: dial failed (${it.cause ?: it}), retrying") }.getOrNull()
                    if (attempt == null) kotlinx.coroutines.delay(2_000)
                }
                attempt
            }
            println("probe: linked after ${System.currentTimeMillis() - started} ms")
            val control = link.openControl(scope)
            val hello = assertIs<RemoteControl.Hello>(withTimeout(30.seconds) { control.messages.first() })
            assertEquals(linked.device, hello)

            val stream = link.openStream()
            val reply = withContext(Dispatchers.IO) {
                stream.output.write(cnxn())
                stream.output.flush()
                withTimeout(30.seconds) { String(stream.input.readFully(4)) }
            }
            assertTrue(reply == "CNXN" || reply == "AUTH", "adbd answered $reply")
            println("probe: device ${linked.deviceId.short()} path=${link.path.value} adbd=$reply")
            stream.close()
            control.close()
            assertEquals(LocalSetup.Done(true), withContext(Dispatchers.IO) { setup(port, LocalSetup.Forget(endpoint.id)) })
        } finally {
            runCatching { adb("forward", "--remove", "tcp:$port") }
            endpoint.close()
            scope.cancel()
        }
    }
}
