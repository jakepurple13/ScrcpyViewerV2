package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.path.fileSize
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/** How one [PerfettoUiServer.serveOnce] ended. */
sealed interface ServeResult {
    /** The browser fetched the trace. */
    data object Served : ServeResult

    /** No one fetched the trace in time. */
    data object TimedOut : ServeResult

    /** Something else already listens on the port (another Perfetto tool, an earlier click). */
    data object PortBusy : ServeResult

    data class Failed(val message: String) : ServeResult
}

private const val PerfettoOrigin = "https://ui.perfetto.dev"

/** Per-connection read limit, so a client that never finishes its request can't stall the server. */
private const val ClientReadTimeoutMillis = 10_000

/** Longest request head we read; anything bigger gets dropped. */
private const val MaxHeadBytes = 16 * 1024

/** The Perfetto UI link that makes the browser fetch [fileName] from our server on [port]. */
fun perfettoUiUrl(port: Int, fileName: String): String =
    "$PerfettoOrigin/#!/?url=http://127.0.0.1:$port/${encodeName(fileName)}&referrer=scrcpy_vwr"

private fun encodeName(fileName: String): String =
    URLEncoder.encode(fileName, Charsets.UTF_8).replace("+", "%20")

/**
 * A one-shot local HTTP server for Perfetto UI, like Perfetto's own `open_trace_in_ui`: it serves one
 * trace file once to the user's browser on 127.0.0.1 only. Nothing is uploaded. Port 9001 is the only
 * port ui.perfetto.dev's content security policy lets it fetch from.
 */
class PerfettoUiServer(private val port: Int = 9001, private val timeoutMillis: Long = 60_000) {

    /**
     * Binds 127.0.0.1:[port] ([ServeResult.PortBusy] if taken), calls [onReady] with the Perfetto UI URL
     * to open, serves [trace] once, returns. Preflights and other paths are answered without stopping.
     * Cancellable: cancelling closes the socket and frees the port.
     */
    suspend fun serveOnce(trace: Path, onReady: suspend (url: String) -> Unit): ServeResult =
        withContext(Dispatchers.IO) {
            if (!trace.isRegularFile()) return@withContext ServeResult.Failed("Trace file not found: ${trace.name}")
            val server = ServerSocket()
            try {
                // Lets a second open right after a served one rebind while the last connection sits in TIME_WAIT
                // (Windows needs it set; elsewhere the JDK already does).
                server.reuseAddress = true
                server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 50)
            } catch (_: BindException) {
                server.close()
                return@withContext ServeResult.PortBusy
            } catch (e: IOException) {
                server.close()
                return@withContext ServeResult.Failed(e.message ?: "Couldn't open port $port")
            }
            server.use {
                coroutineScope {
                    val client = AtomicReference<Socket?>(null)
                    // accept() and socket reads don't react to cancellation; closing the sockets does.
                    // UNDISPATCHED arms the finally before accept(): a coroutine cancelled before it
                    // first runs skips its body and would leave the port bound until the timeout.
                    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            server.close()
                            client.get()?.close()
                        }
                    }
                    try {
                        onReady(perfettoUiUrl(port, trace.name))
                        acceptLoop(server, trace, client)
                    } catch (e: IOException) {
                        ensureActive()
                        ServeResult.Failed(e.message ?: "Serving the trace failed")
                    } finally {
                        closer.cancel()
                    }
                }
            }
        }

    private suspend fun acceptLoop(server: ServerSocket, trace: Path, client: AtomicReference<Socket?>): ServeResult =
        coroutineScope {
            val deadline = System.nanoTime() + timeoutMillis * 1_000_000
            val tracePath = "/" + trace.name
            var result: ServeResult? = null
            while (result == null) {
                val left = (deadline - System.nanoTime()) / 1_000_000
                if (left <= 0) {
                    result = ServeResult.TimedOut
                    continue
                }
                server.soTimeout = left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val socket = try {
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    result = ServeResult.TimedOut
                    continue
                } catch (e: IOException) {
                    ensureActive()
                    throw e
                }
                client.set(socket)
                val served = try {
                    // Cancelled between accept() and set(): the closer already ran and missed this socket.
                    if (!isActive) socket.close()
                    ensureActive()
                    socket.use { handle(it, trace, tracePath, deadline) }
                } catch (_: IOException) {
                    // The browser dropped this connection; keep waiting for the next one.
                    ensureActive()
                    false
                } finally {
                    client.set(null)
                }
                if (served) result = ServeResult.Served
            }
            result
        }

    /**
     * Answers one request; true when it sent the whole trace. Only requests addressed to this server by name (Host
     * 127.0.0.1 or localhost with our port, which blocks DNS rebinding) are answered, and the trace only goes to
     * Perfetto UI's own fetch (its Origin), so another page can't use up the one serve.
     */
    private fun handle(socket: Socket, trace: Path, tracePath: String, deadline: Long): Boolean {
        val head = readHead(socket, deadline) ?: return false
        val parts = head.requestLine.split(' ')
        val method = parts.getOrNull(0).orEmpty()
        val path = decodePath(parts.getOrNull(1).orEmpty())
        val out = socket.getOutputStream().buffered()
        val host = head.headers["host"]
        when {
            host != "127.0.0.1:$port" && host != "localhost:$port" -> {
                writeHead(out, "404 Not Found", 0)
                out.flush()
            }
            method == "OPTIONS" -> {
                writeHead(
                    out, "204 No Content", null,
                    "Access-Control-Allow-Methods: GET",
                    "Access-Control-Allow-Headers: *",
                    "Access-Control-Allow-Private-Network: true",
                )
                out.flush()
            }
            method == "GET" && path == tracePath && head.headers["origin"] == PerfettoOrigin -> {
                val size = trace.fileSize()
                writeHead(out, "200 OK", size, "Content-Type: application/octet-stream")
                Files.newInputStream(trace).use { it.copyTo(out) }
                out.flush()
                return true
            }
            else -> {
                writeHead(out, "404 Not Found", 0)
                out.flush()
            }
        }
        return false
    }

    private class Head(val requestLine: String, val headers: Map<String, String>)

    /**
     * Reads the request head up to the blank line, or null if it never came. Each read waits at most
     * [ClientReadTimeoutMillis] and never past [deadline], so a client sending a byte at a time can't outlast it.
     */
    private fun readHead(socket: Socket, deadline: Long): Head? {
        val input: InputStream = socket.getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n") && !head.endsWith("\n\n")) {
            if (head.length >= MaxHeadBytes) return null
            val left = (deadline - System.nanoTime()) / 1_000_000
            if (left <= 0) return null
            socket.soTimeout = left.coerceAtMost(ClientReadTimeoutMillis.toLong()).toInt()
            val b = input.read()
            if (b < 0) return null
            head.append(b.toChar())
        }
        val lines = head.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val headers = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':', "").trim() }
        return Head(lines.firstOrNull().orEmpty(), headers)
    }

    private fun decodePath(target: String): String {
        val raw = target.substringBefore('?').substringBefore('#')
        return try {
            URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            raw
        }
    }

    /** [length] null leaves Content-Length out (a 204 must not have one). */
    private fun writeHead(out: OutputStream, status: String, length: Long?, vararg extra: String) {
        val lines = buildList {
            add("HTTP/1.1 $status")
            add("Access-Control-Allow-Origin: $PerfettoOrigin")
            add("Cache-Control: no-cache")
            if (length != null) add("Content-Length: $length")
            add("Connection: close")
            addAll(extra)
        }
        out.write((lines.joinToString("\r\n") + "\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
    }
}
