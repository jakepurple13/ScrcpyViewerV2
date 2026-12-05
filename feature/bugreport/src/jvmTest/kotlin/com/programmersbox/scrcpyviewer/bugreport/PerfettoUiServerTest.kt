package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PerfettoUiServerTest {
    private val dir = createTempDirectory("perfetto-server")
    private val traceBytes = ByteArray(70_000) { (it % 251).toByte() }

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    private fun trace(name: String = "systrace.pftrace"): Path = dir.resolve(name).apply { writeBytes(traceBytes) }

    private fun freePort(): Int = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private class Response(val status: Int, val headers: Map<String, String>, val body: ByteArray)

    /** Sends one raw HTTP/1.1 request and reads the whole response (the server closes after each one). */
    private suspend fun request(
        port: Int,
        method: String,
        path: String,
        extra: String = "",
        host: String = "127.0.0.1:$port",
        origin: String? = "https://ui.perfetto.dev",
    ): Response =
        withContext(Dispatchers.IO) {
            Socket().use { socket ->
                socket.soTimeout = 5_000
                socket.connect(InetSocketAddress("127.0.0.1", port), 5_000)
                val head = "$method $path HTTP/1.1\r\nHost: $host\r\n" +
                    (if (origin != null) "Origin: $origin\r\n" else "") + "$extra\r\n"
                socket.getOutputStream().apply { write(head.toByteArray()); flush() }
                val all = socket.getInputStream().readBytes()
                val split = (0..all.size - 4).first {
                    all[it] == '\r'.code.toByte() && all[it + 1] == '\n'.code.toByte() &&
                        all[it + 2] == '\r'.code.toByte() && all[it + 3] == '\n'.code.toByte()
                }
                val lines = String(all, 0, split, Charsets.ISO_8859_1).split("\r\n")
                val status = lines.first().split(" ")[1].toInt()
                val headers = lines.drop(1).associate { line ->
                    line.substringBefore(":").trim().lowercase() to line.substringAfter(":").trim()
                }
                Response(status, headers, all.copyOfRange(split + 4, all.size))
            }
        }

    private fun assertCors(response: Response) {
        assertEquals("https://ui.perfetto.dev", response.headers["access-control-allow-origin"])
        assertEquals("no-cache", response.headers["cache-control"])
    }

    @Test
    fun getServesBytesWithHeadersThenServed() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val ready = CompletableDeferred<String>()
            val result = async(Dispatchers.IO) {
                PerfettoUiServer(port, timeoutMillis = 10_000).serveOnce(trace()) { ready.complete(it) }
            }
            assertEquals(perfettoUiUrl(port, "systrace.pftrace"), ready.await())
            val response = request(port, "GET", "/systrace.pftrace")
            assertEquals(200, response.status)
            assertCors(response)
            assertEquals("application/octet-stream", response.headers["content-type"])
            assertEquals(traceBytes.size.toString(), response.headers["content-length"])
            assertContentEquals(traceBytes, response.body)
            assertEquals(ServeResult.Served, result.await())
        }
    }

    @Test
    fun otherPathGets404AndLaterGetStillWorks() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val ready = CompletableDeferred<String>()
            val result = async(Dispatchers.IO) {
                PerfettoUiServer(port, timeoutMillis = 10_000).serveOnce(trace()) { ready.complete(it) }
            }
            ready.await()
            val missing = request(port, "GET", "/other")
            assertEquals(404, missing.status)
            assertCors(missing)
            assertTrue(result.isActive, "a wrong path must not stop the server")
            val response = request(port, "GET", "/systrace.pftrace")
            assertEquals(200, response.status)
            assertContentEquals(traceBytes, response.body)
            assertEquals(ServeResult.Served, result.await())
        }
    }

    @Test
    fun optionsPreflightGets204WithCors() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val ready = CompletableDeferred<String>()
            val result = async(Dispatchers.IO) {
                PerfettoUiServer(port, timeoutMillis = 10_000).serveOnce(trace()) { ready.complete(it) }
            }
            ready.await()
            val preflight = request(
                port, "OPTIONS", "/systrace.pftrace",
                "Access-Control-Request-Method: GET\r\nAccess-Control-Request-Private-Network: true\r\n",
            )
            assertEquals(204, preflight.status)
            assertCors(preflight)
            assertEquals("GET", preflight.headers["access-control-allow-methods"])
            assertEquals("*", preflight.headers["access-control-allow-headers"])
            assertEquals("true", preflight.headers["access-control-allow-private-network"])
            assertNull(preflight.headers["content-length"], "a 204 has no Content-Length")
            assertTrue(result.isActive, "a preflight must not stop the server")
            assertEquals(200, request(port, "GET", "/systrace.pftrace").status)
            assertEquals(ServeResult.Served, result.await())
        }
    }

    @Test
    fun noRequestTimesOut() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val result = PerfettoUiServer(port, timeoutMillis = 300).serveOnce(trace()) {}
            assertEquals(ServeResult.TimedOut, result)
            ServerSocket(port, 50, InetAddress.getByName("127.0.0.1")).close()
        }
    }

    @Test
    fun boundPortIsBusy() = runBlocking {
        withTimeout(20_000) {
            ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { taken ->
                var readyCalled = false
                val result = PerfettoUiServer(taken.localPort, timeoutMillis = 2_000)
                    .serveOnce(trace()) { readyCalled = true }
                assertEquals(ServeResult.PortBusy, result)
                assertTrue(!readyCalled, "onReady must not run when the port is busy")
            }
        }
    }

    /** Repeated: cancelling right after onReady once raced the socket closer and kept the port for the full timeout. */
    @Test
    fun cancellingReleasesThePort() = runBlocking {
        val file = trace()
        repeat(STRESS) {
            // Slow CI runners can take seconds to bind and start; a server that ignored the cancel would only stop at its
            // 60 s timeout, so 10 s still catches that while leaving room for a slow runner.
            withTimeout(10_000) {
                // freePort() lets the port go before the server binds it: another process can take it in between.
                // The server then ends with PortBusy and never calls onReady, so waiting on onReady alone would hang.
                var port: Int
                var job: Deferred<ServeResult>
                do {
                    port = freePort()
                    job = start(port, timeoutMillis = 60_000, file = file)
                } while (job.isCompleted && job.await() == ServeResult.PortBusy)
                assertTrue(job.isActive, "listening, not ${job.takeIf { it.isCompleted }?.await()}")
                job.cancel()
                job.join()
                assertTrue(job.isCancelled)
                ServerSocket(port, 50, InetAddress.getByName("127.0.0.1")).close()
            }
        }
    }

    private companion object {
        const val STRESS = 50
    }

    @Test
    fun missingTraceFails() = runBlocking {
        withTimeout(20_000) {
            val result = PerfettoUiServer(freePort(), timeoutMillis = 2_000)
                .serveOnce(dir.resolve("gone.pftrace")) {}
            assertTrue(result is ServeResult.Failed)
        }
    }

    @Test
    fun spacedNameIsEncodedAndServed() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val ready = CompletableDeferred<String>()
            val result = async(Dispatchers.IO) {
                PerfettoUiServer(port, timeoutMillis = 10_000).serveOnce(trace("my trace.pftrace")) { ready.complete(it) }
            }
            ready.await()
            val response = request(port, "GET", "/my%20trace.pftrace")
            assertEquals(200, response.status)
            assertContentEquals(traceBytes, response.body)
            assertEquals(ServeResult.Served, result.await())
        }
    }

    @Test
    fun urlIsExact() {
        assertEquals(
            "https://ui.perfetto.dev/#!/?url=http://127.0.0.1:9001/systrace.pftrace&referrer=scrcpy_vwr",
            perfettoUiUrl(9001, "systrace.pftrace"),
        )
    }

    @Test
    fun urlEncodesSpaces() {
        assertEquals(
            "https://ui.perfetto.dev/#!/?url=http://127.0.0.1:9001/my%20trace%2B1.pftrace&referrer=scrcpy_vwr",
            perfettoUiUrl(9001, "my trace+1.pftrace"),
        )
    }

    /** Starts a server on [port] and returns once it listens or has already ended (port busy). */
    private suspend fun CoroutineScope.start(
        port: Int = freePort(),
        timeoutMillis: Long = 10_000,
        file: Path = trace(),
    ): Deferred<ServeResult> {
        val ready = CompletableDeferred<Unit>()
        val result = async(Dispatchers.IO) {
            PerfettoUiServer(port, timeoutMillis).serveOnce(file) { ready.complete(Unit) }
        }
        result.invokeOnCompletion { ready.complete(Unit) }
        ready.await()
        return result
    }

    /** A request for another host name (DNS rebinding) is refused and doesn't stop the server. */
    @Test
    fun wrongHostGets404ThenTheRealGetIsServed() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val result = start(port)
            for (host in listOf("evil.example:$port", "127.0.0.1", "127.0.0.1:1", "")) {
                assertEquals(404, request(port, "GET", "/systrace.pftrace", host = host).status, "Host \"$host\"")
            }
            assertEquals(404, request(port, "OPTIONS", "/systrace.pftrace", host = "evil.example:$port").status)
            assertTrue(result.isActive, "a wrong host must not stop the server")
            val response = request(port, "GET", "/systrace.pftrace")
            assertEquals(200, response.status)
            assertContentEquals(traceBytes, response.body)
            assertEquals(ServeResult.Served, result.await())
        }
    }

    @Test
    fun localhostHostIsServed() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val result = start(port)
            assertEquals(200, request(port, "GET", "/systrace.pftrace", host = "localhost:$port").status)
            assertEquals(ServeResult.Served, result.await())
        }
    }

    /** A no-cors fetch from any other page can't use up the one serve. */
    @Test
    fun getWithoutPerfettoOriginGets404ThenTheRealGetIsServed() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val result = start(port)
            assertEquals(404, request(port, "GET", "/systrace.pftrace", origin = null).status)
            assertEquals(404, request(port, "GET", "/systrace.pftrace", origin = "https://evil.example").status)
            assertEquals(404, request(port, "GET", "/systrace.pftrace", origin = "null").status)
            assertTrue(result.isActive, "a GET from elsewhere must not stop the server")
            val response = request(port, "GET", "/systrace.pftrace")
            assertEquals(200, response.status)
            assertContentEquals(traceBytes, response.body)
            assertEquals(ServeResult.Served, result.await())
        }
    }

    @Test
    fun partialHeadThenTheRealGetIsServed() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val result = start(port)
            withContext(Dispatchers.IO) {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 5_000)
                    socket.getOutputStream().apply { write("GET /systrace.pftrace HTTP/1.1\r\nHo".toByteArray()); flush() }
                }
            }
            assertTrue(result.isActive, "a dropped half request must not stop the server")
            assertEquals(200, request(port, "GET", "/systrace.pftrace").status)
            assertEquals(ServeResult.Served, result.await())
        }
    }

    /** A client sending one byte at a time can't keep the server past its deadline. */
    @Test
    fun tricklingClientCantOutlastTheDeadline() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            val result = start(port, timeoutMillis = 500)
            val started = System.nanoTime()
            val trickle = launch(Dispatchers.IO) {
                runCatching {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress("127.0.0.1", port), 5_000)
                        val out = socket.getOutputStream()
                        // Never ends the head: a byte every 50 ms for about 10 s.
                        val head = "GET /systrace.pftrace HTTP/1.1\r\nX-Pad: " + "a".repeat(200)
                        for (b in head.toByteArray()) {
                            if (!isActive) break
                            out.write(b.toInt())
                            out.flush()
                            Thread.sleep(50)
                        }
                    }
                }
            }
            assertEquals(ServeResult.TimedOut, result.await())
            val took = (System.nanoTime() - started) / 1_000_000
            assertTrue(took < 3_000, "timed out on time ($took ms)")
            trickle.cancel()
        }
    }

    /** Opening again right after a served open rebinds the same port (Windows needs SO_REUSEADDR for it). */
    @Test
    fun servesTwiceInARowOnTheSamePort() = runBlocking {
        withTimeout(20_000) {
            val port = freePort()
            repeat(2) { round ->
                val result = start(port)
                assertTrue(result.isActive, "round $round: listening, not ${result.takeIf { it.isCompleted }?.await()}")
                assertEquals(200, request(port, "GET", "/systrace.pftrace").status, "round $round")
                assertEquals(ServeResult.Served, result.await(), "round $round")
            }
        }
    }
}
