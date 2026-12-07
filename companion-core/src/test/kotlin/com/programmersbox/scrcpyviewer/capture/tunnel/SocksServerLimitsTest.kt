package com.programmersbox.scrcpyviewer.capture.tunnel

import java.io.DataOutputStream
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SocksServerLimitsTest {
    private val release = CountDownLatch(1)
    private val inFlow = Semaphore(0)
    private val servers = mutableListOf<SocksServer>()

    private fun server(maxFlows: Int, timeoutMs: Int = 10_000) = SocksServer(
        password = "pw",
        onFlow = { _, s, _ ->
            inFlow.release()
            release.await(10, TimeUnit.SECONDS)
            writeSocksReply(s.getOutputStream(), SOCKS_SUCCEEDED)
        },
        log = {},
        maxFlows = maxFlows,
        handshakeTimeoutMs = timeoutMs,
    ).also {
        it.start()
        servers += it
    }

    @AfterTest
    fun close() {
        release.countDown()
        servers.forEach {
            it.stopAccepting()
            it.closeAll()
        }
    }

    private fun hello(port: Int): Socket {
        val s = Socket("127.0.0.1", port)
        s.soTimeout = 5_000
        val d = DataOutputStream(s.getOutputStream())
        val user = "tcp|198.18.0.1|1|1.2.3.4|80"
        d.write(byteArrayOf(5, 1, 2, 1))
        d.writeByte(user.length)
        d.write(user.toByteArray())
        d.writeByte(2)
        d.write("pw".toByteArray())
        d.write(byteArrayOf(5, 1, 0, 1, 1, 2, 3, 4))
        d.writeShort(80)
        return s
    }

    @Test
    fun `the flow past the bound is refused and a closed flow frees its permit`() {
        val srv = server(maxFlows = 2)
        val a = hello(srv.port)
        val b = hello(srv.port)
        assertTrue(inFlow.tryAcquire(2, 5, TimeUnit.SECONDS))
        val c = hello(srv.port)
        assertEquals(listOf<Byte>(5, 0xFF.toByte()), c.getInputStream().readBytes().toList())
        release.countDown()
        // Both flows reply and end; their sockets close and the permits come back.
        a.getInputStream().readBytes()
        b.getInputStream().readBytes()
        val d = hello(srv.port)
        assertTrue(inFlow.tryAcquire(1, 5, TimeUnit.SECONDS))
        listOf(a, b, c, d).forEach { it.close() }
    }

    @Test
    fun `a silent client is closed after the handshake timeout and frees its permit`() {
        val srv = server(maxFlows = 1, timeoutMs = 200)
        val silent = Socket("127.0.0.1", srv.port)
        silent.soTimeout = 5_000
        val t0 = System.nanoTime()
        assertEquals(-1, silent.getInputStream().read())
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 3_000)
        // The server frees the silent client's permit just after closing it, so a client that comes in between is
        // refused: retry until one is let in, for up to 3 s.
        val deadline = System.nanoTime() + 3_000_000_000
        var ok = hello(srv.port)
        while (!inFlow.tryAcquire(1, 200, TimeUnit.MILLISECONDS)) {
            ok.close()
            assertTrue(System.nanoTime() < deadline, "the silent client's permit never came back")
            ok = hello(srv.port)
        }
        silent.close()
        ok.close()
    }
}
