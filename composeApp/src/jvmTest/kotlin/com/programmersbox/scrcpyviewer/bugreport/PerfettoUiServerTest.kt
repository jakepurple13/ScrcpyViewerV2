package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
    private suspend fun request(port: Int, method: String, path: String, extra: String = ""): Response =
        withContext(Dispatchers.IO) {
            Socket().use { socket ->
                socket.soTimeout = 5_000
                socket.connect(InetSocketAddress("127.0.0.1", port), 5_000)
                val head = "$method $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
                    "Origin: https://ui.perfetto.dev\r\n$extra\r\n"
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
        repeat(STRESS) {
            withTimeout(3_000) {
                val port = freePort()
                val ready = CompletableDeferred<String>()
                val job = async(Dispatchers.IO) {
                    PerfettoUiServer(port, timeoutMillis = 15_000).serveOnce(trace()) { ready.complete(it) }
                }
                ready.await()
                job.cancel()
                job.join()
                assertTrue(job.isCancelled)
                ServerSocket(port, 50, InetAddress.getByName("127.0.0.1")).close()
            }
        }
    }

    private companion object {
        const val STRESS = 200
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
}
