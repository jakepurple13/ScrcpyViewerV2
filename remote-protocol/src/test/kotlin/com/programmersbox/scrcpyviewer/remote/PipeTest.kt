package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PipeTest {
    private val transport = InMemoryTransport()

    /** A connected loopback socket pair: first is "the app", second is the end that gets piped. */
    private fun socketPair(): Pair<Socket, Socket> {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val client = Socket(InetAddress.getLoopbackAddress(), server.localPort)
            return client to server.accept()
        }
    }

    private suspend fun linkedPair(): Pair<RemoteLink, RemoteLink> = coroutineScope {
        val a = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        val b = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        val incoming = async { b.incoming().first() }
        a.connect(b.id) to incoming.await()
    }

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

    @Test fun bytesFlowBothWays() = runTest(timeout = 30.seconds) {
        val (linkA, linkB) = linkedPair()
        val (app, piped) = socketPair()
        val streamA = linkA.openStream()
        val streamB = linkB.acceptStream()!!
        val pipeJob = launch { pipe(streamB, piped) }
        val toApp = Random.nextBytes(10 * 1024 * 1024)
        val toRemote = Random.nextBytes(10 * 1024 * 1024)
        withContext(Dispatchers.IO) {
            val w1 = launch { streamA.output.write(toApp); streamA.output.close() }
            val w2 = launch { app.getOutputStream().write(toRemote); app.shutdownOutput() }
            val gotApp = async { app.getInputStream().readFully(toApp.size) }
            val gotRemote = async { streamA.input.readFully(toRemote.size) }
            assertContentEquals(toApp, gotApp.await())
            assertContentEquals(toRemote, gotRemote.await())
            w1.join(); w2.join()
            assertEquals(-1, app.getInputStream().read())
            assertEquals(-1, streamA.input.read())
        }
        pipeJob.join()
        app.close()
    }

    @Test fun closingSocketClosesStream() = runTest(timeout = 30.seconds) {
        val (linkA, linkB) = linkedPair()
        val (app, piped) = socketPair()
        val streamA = linkA.openStream()
        val streamB = linkB.acceptStream()!!
        val pipeJob = launch { pipe(streamB, piped) }
        withContext(Dispatchers.IO) {
            val writer = launch { runCatching { while (true) streamA.output.write(ByteArray(64 * 1024)) } }
            app.getInputStream().readFully(256 * 1024)
            app.close()
            while (streamA.input.read() >= 0) Unit
            writer.join()
        }
        pipeJob.join()
    }

    @Test fun closingLinkClosesSocket() = runTest(timeout = 30.seconds) {
        val (linkA, linkB) = linkedPair()
        val (app, piped) = socketPair()
        val streamA = linkA.openStream()
        val streamB = linkB.acceptStream()!!
        val pipeJob = launch { pipe(streamB, piped) }
        withContext(Dispatchers.IO) {
            val writer = launch { runCatching { while (true) streamA.output.write(ByteArray(64 * 1024)) } }
            app.getInputStream().readFully(256 * 1024)
            linkA.close()
            while (app.getInputStream().read(ByteArray(65536)) >= 0) Unit
            writer.join()
        }
        pipeJob.join()
        app.close()
        assertTrue(coroutineContext.job.children.none { it.isActive })
    }

    @Test fun connectToUnknownPeerFails() = runTest(timeout = 10.seconds) {
        val a = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        assertFailsWith<IOException> { a.connect(PeerId("0".repeat(64))) }
    }

    @Test fun connectWithOtherAlpnFails() = runTest(timeout = 10.seconds) {
        val a = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        val b = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_PAIR)
        assertFailsWith<IOException> { a.connect(b.id) }
    }

    @Test fun closeReasonReachesBothSides() = runTest(timeout = 10.seconds) {
        val (linkA, linkB) = linkedPair()
        linkA.close("heartbeat timeout")
        assertEquals("heartbeat timeout", linkA.awaitClosed())
        assertEquals("closed by peer: heartbeat timeout", linkB.awaitClosed())
        assertEquals(null, linkB.acceptStream())
    }

    @Test fun peerIdOfMatchesBoundId() = runTest {
        val id = SecretIdentity.generate()
        assertEquals(transport.peerIdOf(id), transport.bind(id, RelayConfig.Public, ALPN_REMOTE).id)
    }
}
