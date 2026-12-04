package com.programmersbox.scrcpyviewer.remote

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** The relay check against a local server: GET <url>/ping, 200 means a relay answers. */
class RelayCheckTest {
    private val hits = AtomicInteger()
    private val paths = mutableListOf<String>()
    private var server: HttpServer? = null

    /** A server whose /ping answers [status] after [delayMs]; returns its base URL. */
    private fun serve(status: Int, delayMs: Long = 0): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.executor = Executors.newCachedThreadPool()
        s.createContext("/") { ex ->
            hits.incrementAndGet()
            synchronized(paths) { paths += ex.requestURI.path }
            if (delayMs > 0) Thread.sleep(delayMs)
            ex.sendResponseHeaders(status, -1)
            ex.close()
        }
        s.start()
        server = s
        return "http://127.0.0.1:${s.address.port}"
    }

    @AfterTest
    fun stop() {
        server?.stop(0)
    }

    @Test
    fun ping200Ok(): Unit = runBlocking {
        val base = serve(200)
        assertEquals(RelayCheckResult.Ok, RelayCheck().ping("$base/"))
        assertEquals(listOf("/ping"), paths, "one GET to /ping, the trailing slash dropped")
    }

    @Test
    fun pingNot200Fails(): Unit = runBlocking {
        val base = serve(404)
        assertIs<RelayCheckResult.Unreachable>(RelayCheck().ping(base))
    }

    @Test
    fun timeoutFails(): Unit = runBlocking {
        val base = serve(200, delayMs = 2_000)
        val started = System.nanoTime()
        assertIs<RelayCheckResult.Unreachable>(RelayCheck(timeout = 300.milliseconds).ping(base))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_500, "gives up near the timeout")
    }

    @Test
    fun httpRejected(): Unit = runBlocking {
        val base = serve(200)
        assertEquals(RelayCheckResult.NotHttps, RelayCheck().check(base))
        assertEquals(RelayCheckResult.NotHttps, RelayCheck().check("relay.example.com"))
        assertEquals(RelayCheckResult.NotHttps, RelayCheck().check("https://"))
        assertEquals(0, hits.get(), "nothing is sent to a plain http address")
    }

    @Test
    fun nothingListeningFails(): Unit = runBlocking {
        val base = serve(200)
        server?.stop(0)
        server = null
        assertIs<RelayCheckResult.Unreachable>(RelayCheck(timeout = 1_000.milliseconds).ping(base))
    }

    @Test
    fun httpsAddressesAreRecognized() {
        assertTrue(isHttpsRelayUrl("https://relay.example.com"))
        assertTrue(isHttpsRelayUrl("  https://relay.example.com/  "))
        assertFalse(isHttpsRelayUrl("http://relay.example.com"))
        assertFalse(isHttpsRelayUrl("https://"))
        assertFalse(isHttpsRelayUrl("https://relay example.com"))
    }
}
