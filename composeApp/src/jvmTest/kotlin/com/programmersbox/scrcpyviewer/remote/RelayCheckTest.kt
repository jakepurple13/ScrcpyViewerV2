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

/**
 * The relay check against a local server: GET <url>/ping must answer 200, and GET /generate_204 must answer 204 and
 * echo the X-Iroh-Challenge header as X-Iroh-Response, the way iroh-relay's captive-portal handler does.
 */
class RelayCheckTest {
    private val hits = AtomicInteger()
    private val paths = mutableListOf<String>()
    private val challenges = mutableListOf<String>()
    private var server: HttpServer? = null

    /**
     * A server that answers [status] after [delayMs] on every path; returns its base URL. With [relay], /generate_204
     * answers like iroh-relay instead: 204, echoing a valid challenge as `X-Iroh-Response: response <challenge>`.
     */
    private fun serve(status: Int, delayMs: Long = 0, relay: Boolean = false, tailscale: Boolean = false): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.executor = Executors.newCachedThreadPool()
        s.createContext("/") { ex ->
            hits.incrementAndGet()
            synchronized(paths) { paths += ex.requestURI.path }
            if (delayMs > 0) Thread.sleep(delayMs)
            if (tailscale && ex.requestURI.path == "/generate_204") {
                // Deployed relays: only the X-Tailscale pair is echoed, header name in lower case.
                val challenge = ex.requestHeaders.getFirst("X-Tailscale-Challenge")
                if (challenge != null) ex.responseHeaders.add("x-tailscale-response", "response $challenge")
                ex.sendResponseHeaders(204, -1)
            } else if (relay && ex.requestURI.path == "/generate_204") {
                val challenge = ex.requestHeaders.getFirst("X-Iroh-Challenge")
                synchronized(challenges) { challenges += challenge.orEmpty() }
                if (challenge != null) ex.responseHeaders.add("X-Iroh-Response", "response $challenge")
                ex.sendResponseHeaders(204, -1)
            } else {
                ex.sendResponseHeaders(status, -1)
            }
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
    fun realRelayShapeOk(): Unit = runBlocking {
        val base = serve(200, relay = true)
        assertEquals(RelayCheckResult.Ok, RelayCheck().probe("$base/"))
        assertEquals(listOf("/generate_204", "/ping"), paths.sorted(), "one GET each, the trailing slash dropped")
        val challenge = challenges.single()
        assertTrue(challenge.isNotEmpty() && challenge.length < 64, "a challenge iroh-relay accepts")
        assertTrue(challenge.all { it.isLetterOrDigit() || it in "._-" }, "only iroh-relay's challenge characters")
    }

    @Test
    fun tailscaleHeaderRelayOk(): Unit = runBlocking {
        val base = serve(200, tailscale = true)
        assertEquals(RelayCheckResult.Ok, RelayCheck().probe(base))
    }

    @Test
    fun catchAllServerFails(): Unit = runBlocking {
        // 200 on every path, /ping included, but no challenge echo: not a relay.
        val base = serve(200)
        assertIs<RelayCheckResult.Unreachable>(RelayCheck().probe(base))
        assertTrue("/generate_204" in paths, "the captive-portal probe was sent")
    }

    @Test
    fun portal204WithoutEchoFails(): Unit = runBlocking {
        val base = serve(204)
        assertIs<RelayCheckResult.Unreachable>(RelayCheck().probe(base))
    }

    @Test
    fun pingNot200Fails(): Unit = runBlocking {
        val base = serve(404, relay = true)
        assertIs<RelayCheckResult.Unreachable>(RelayCheck().probe(base))
    }

    @Test
    fun portalUrlsForHttpsRelay() {
        assertEquals(
            listOf("http://relay.example.com/generate_204", "https://relay.example.com:8443/generate_204"),
            RelayCheck.portalUrls("https://relay.example.com:8443/some/path/"),
            "iroh's own check: plain http on port 80 at the host's root; then the relay's own https port",
        )
        assertEquals(
            listOf("http://relay.example.com/generate_204", "https://relay.example.com/generate_204"),
            RelayCheck.portalUrls(" https://relay.example.com "),
        )
    }

    @Test
    fun timeoutFails(): Unit = runBlocking {
        val base = serve(200, delayMs = 2_000, relay = true)
        val started = System.nanoTime()
        assertIs<RelayCheckResult.Unreachable>(RelayCheck(timeout = 300.milliseconds).probe(base))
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
        val base = serve(200, relay = true)
        server?.stop(0)
        server = null
        assertIs<RelayCheckResult.Unreachable>(RelayCheck(timeout = 1_000.milliseconds).probe(base))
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
