package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real iroh endpoints on loopback with the minimal preset: no relays, no discovery, no internet. */
class IrohTransportTest {
    private val transport = IrohTransport(offline = true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val endpoints = mutableListOf<RemoteEndpoint>()

    @AfterTest fun tearDown() {
        endpoints.forEach { runCatching { it.close() } }
        scope.cancel()
    }

    private suspend fun bind(alpn: String = ALPN_REMOTE) =
        transport.bind(SecretIdentity.generate(), RelayConfig.Public, alpn).also { endpoints += it }

    private fun InputStream.readFully(n: Int): ByteArray {
        val out = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = read(out, off, n - off)
            if (r < 0) error("EOF after $off of $n bytes")
            off += r
        }
        return out
    }

    @Test fun peerIdMatchesBoundId(): Unit = runBlocking {
        val id = SecretIdentity.generate()
        val ep = transport.bind(id, RelayConfig.Public, ALPN_REMOTE).also { endpoints += it }
        assertEquals(transport.peerIdOf(id), ep.id)
    }

    @Test fun streamsBytesOverLoopback(): Unit = runBlocking {
        withTimeout(60_000) {
            val a = bind()
            val b = bind()
            val incoming = scope.async { b.incoming().first() }
            val linkA = a.connect(b.id, b.addressHints())
            val linkB = incoming.await()
            assertEquals(a.id, linkB.peer)
            val up = Random.nextBytes(1024 * 1024)
            val down = Random.nextBytes(1024 * 1024)
            val streamA = linkA.openStream()
            withContext(Dispatchers.IO) {
                val writer = launch { streamA.output.write(up); streamA.output.close() }
                val streamB = linkB.acceptStream()!!
                val echoBack = launch { streamB.output.write(down); streamB.output.close() }
                assertContentEquals(up, streamB.input.readFully(up.size))
                assertEquals(-1, streamB.input.read())
                assertContentEquals(down, streamA.input.readFully(down.size))
                assertEquals(-1, streamA.input.read())
                writer.join(); echoBack.join()
            }
        }
    }

    @Test fun wrongAlpnIsRefused(): Unit = runBlocking {
        withTimeout(60_000) {
            val a = bind(ALPN_REMOTE)
            val b = bind(ALPN_PAIR)
            scope.launch { b.incoming().collect { } }
            assertFailsWith<IOException> { a.connect(b.id, b.addressHints()) }
        }
    }

    @Test fun closeEndsAcceptStream(): Unit = runBlocking {
        withTimeout(60_000) {
            val a = bind()
            val b = bind()
            val incoming = scope.async { b.incoming().first() }
            val linkA = a.connect(b.id, b.addressHints())
            val linkB = incoming.await()
            linkA.close("bye")
            assertNull(withTimeout(5_000) { linkB.acceptStream() })
            assertEquals("bye", linkA.awaitClosed())
        }
    }

    @Test fun closeUnblocksAPendingRead(): Unit = runBlocking {
        withTimeout(60_000) {
            val a = bind()
            val b = bind()
            val incoming = scope.async { b.incoming().first() }
            val linkA = a.connect(b.id, b.addressHints())
            val linkB = incoming.await()
            val streamA = linkA.openStream()
            withContext(Dispatchers.IO) {
                streamA.output.write(1)
                val streamB = linkB.acceptStream()!!
                assertEquals(1, streamB.input.read())
                val reader = async { runCatching { streamB.input.read() } }
                kotlinx.coroutines.delay(300) // the read is now parked inside iroh
                withTimeout(5_000) { streamB.close() }
                val result = withTimeout(5_000) { reader.await() }
                assertTrue(result.isFailure || result.getOrNull() == -1, "read ended: $result")
            }
        }
    }

    @Test fun closingTheLinkMidTransferEndsTheFarPipe(): Unit = runBlocking {
        withTimeout(60_000) {
            val a = bind()
            val b = bind()
            val incoming = scope.async { b.incoming().first() }
            val linkA = a.connect(b.id, b.addressHints())
            val linkB = incoming.await()
            java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { server ->
                val app = java.net.Socket(java.net.InetAddress.getLoopbackAddress(), server.localPort)
                val piped = server.accept()
                val streamA = linkA.openStream()
                withContext(Dispatchers.IO) {
                    streamA.output.write("hello".toByteArray())
                    val streamB = linkB.acceptStream()!!
                    val pipeJob = launch { pipe(streamB, piped) }
                    assertEquals("hello", String(app.getInputStream().readFully(5)))
                    linkA.close("gone") // mid-transfer: neither direction finished
                    withTimeout(5_000) { pipeJob.join() }
                    assertEquals(-1, app.getInputStream().read(), "the app's socket closed too")
                    app.close()
                }
            }
        }
    }

    @Test fun controlChannelRunsOverIroh(): Unit = runBlocking {
        withTimeout(60_000) {
            val a = bind()
            val b = bind()
            val incoming = scope.async { b.incoming().first() }
            val linkA = a.connect(b.id, b.addressHints())
            val linkB = incoming.await()
            val ctlA = linkA.openControl(scope, pingEvery = 1.seconds)
            val ctlB = withTimeout(5_000) { linkB.acceptControl(scope, pingEvery = 1.seconds) }!!
            ctlA.send(RemoteControl.Busy("Studio MacBook"))
            assertEquals(RemoteControl.Busy("Studio MacBook"), withTimeout(5_000) { ctlB.messages.first() })
            // Three ping intervals: the heartbeat holds the link up. 1 s, not less: a slow CI runner (Windows) can take
            // longer than two 200 ms intervals to read a ping through iroh, which a heartbeat rightly calls dead.
            kotlinx.coroutines.delay(3_000)
            assertTrue(ctlA.alive.value && ctlB.alive.value)
            ctlA.close()
            withTimeout(5_000) { while (ctlB.alive.value) kotlinx.coroutines.delay(10) }
        }
    }

    @Test fun pipesASocket(): Unit = runBlocking {
        withTimeout(60_000) {
            val a = bind()
            val b = bind()
            val incoming = scope.async { b.incoming().first() }
            val linkA = a.connect(b.id, b.addressHints())
            val linkB = incoming.await()
            java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { server ->
                val app = java.net.Socket(java.net.InetAddress.getLoopbackAddress(), server.localPort)
                val piped = server.accept()
                val streamA = linkA.openStream()
                withContext(Dispatchers.IO) {
                    streamA.output.write("hello".toByteArray()) // QUIC shows a stream to the peer once it has data
                    val streamB = linkB.acceptStream()!!
                    val pipeJob = launch { pipe(streamB, piped) }
                    assertEquals("hello", String(app.getInputStream().readFully(5)))
                    app.getOutputStream().write("world".toByteArray())
                    assertEquals("world", String(streamA.input.readFully(5)))
                    app.close()
                    assertEquals(-1, streamA.input.read())
                    streamA.output.close() // the far end finishes too, so both directions end
                    pipeJob.join()
                }
            }
        }
    }
}
