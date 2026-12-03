package com.programmersbox.scrcpyviewer.bugreport.trace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import perfetto.protos.QueryArgs
import perfetto.protos.StatusResult
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.io.path.isRegularFile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.toJavaDuration

/** trace_processor_shell didn't start, exited, or didn't load the trace in time. The message ends with its stderr tail. */
class TraceProcessorStartException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The Open in Perfetto UI handoff ([com.programmersbox.scrcpyviewer.bugreport.PerfettoUiServer]) owns this port. */
private const val PERFETTO_UI_PORT = 9001

/**
 * One trace_processor_shell process serving one trace over HTTP on 127.0.0.1 and a free port (never
 * [PERFETTO_UI_PORT]). Start it with [start], run SQL with [query], and [close] it when the trace is closed: close kills
 * the process and anything it started. A JVM shutdown hook kills every session still open when the app quits.
 *
 * Endpoints (Perfetto v59.1, https://github.com/google/perfetto/blob/v59.1/src/trace_processor/rpc/httpd.cc):
 * `GET /status` answers a `StatusResult`, `POST /query` takes a `QueryArgs` and streams `QueryResult`s
 * ([decodeQueryResult]). The server handles one request at a time; parallel queries wait for each other.
 */
class TraceProcessorSession private constructor(
    private val process: Process,
    private val baseUri: URI,
    private val stderr: StderrTail,
) : AutoCloseable {
    /** The processor's version, such as "v59.1", once the trace has loaded. */
    var version: String? = null
        private set

    @Volatile
    private var closed = false

    internal val pid: Long get() = process.pid()

    /**
     * Runs [sql] and returns all its rows. A SQL error throws [QueryException]; a processor that stopped throws
     * [IOException] with its stderr tail. Cancelling the coroutine aborts the HTTP exchange; the processor still
     * finishes the statement it was running.
     */
    suspend fun query(sql: String): QueryRows {
        check(!closed) { "trace processor session is closed" }
        val request = HttpRequest.newBuilder(baseUri.resolve("/query"))
            .header("Content-Type", "application/x-protobuf")
            .POST(HttpRequest.BodyPublishers.ofByteArray(QueryArgs(sql_query = sql).encode()))
            .build()
        val response = try {
            http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).await()
        } catch (e: IOException) {
            throw stoppedError() ?: e
        }
        if (response.statusCode() != 200) throw IOException("trace processor answered HTTP ${response.statusCode()}")
        return withContext(Dispatchers.Default) { decodeQueryResult(sequenceOf(response.body())) }
    }

    /** Kills the process and its descendants: a polite stop first, then a forced one after at most 3 seconds. Blocks. */
    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        live.remove(this)
        killTrees(listOf(process))
    }

    /** Polls `/status` until it names a loaded trace. The shell loads the trace before it starts listening. */
    private suspend fun awaitLoaded(timeout: Duration) {
        val deadline = TimeSource.Monotonic.markNow() + timeout
        while (true) {
            stoppedError()?.let { throw TraceProcessorStartException(it.message.orEmpty(), it) }
            val status = status()
            if (status != null && !status.loaded_trace_name.isNullOrEmpty()) {
                version = status.human_readable_version ?: status.version_code
                stderr.loaded()
                return
            }
            if (deadline.hasPassedNow()) {
                throw TraceProcessorStartException("trace processor didn't load the trace within $timeout${stderr.describe()}")
            }
            delay(100)
        }
    }

    private suspend fun status(): StatusResult? {
        val request = HttpRequest.newBuilder(baseUri.resolve("/status")).timeout(STATUS_TIMEOUT).GET().build()
        return try {
            val response = http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).await()
            if (response.statusCode() == 200) StatusResult.ADAPTER.decode(response.body()) else null
        } catch (_: IOException) {
            null // Not listening yet.
        }
    }

    private fun stoppedError(): IOException? {
        if (process.isAlive) return null
        stderr.awaitEnd()
        return IOException("trace processor stopped (exit code ${process.exitValue()})${stderr.describe()}")
    }

    companion object {
        private val STATUS_TIMEOUT = 2.seconds.toJavaDuration()
        private val http: HttpClient by lazy {
            HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(STATUS_TIMEOUT)
                .proxy(HttpClient.Builder.NO_PROXY)
                .build()
        }
        private val live = ConcurrentHashMap.newKeySet<TraceProcessorSession>()
        private val shutdownHook by lazy {
            Runtime.getRuntime().addShutdownHook(
                thread(start = false, name = "trace-processor-shutdown") { killTrees(live.map { it.process }) },
            )
        }

        /**
         * Starts trace_processor_shell [binary] on [trace] and waits until it has loaded the trace (60 s at most).
         * [onProgress] gets the processor's stderr lines while it loads, on a background thread. Throws
         * [TraceProcessorStartException] when the binary is missing, the process exits, or the trace doesn't load
         * in time; the process is killed first.
         */
        suspend fun start(binary: Path, trace: Path, onProgress: (String) -> Unit = {}): TraceProcessorSession {
            // The tool manager only checks the file when the app starts; it may have been deleted since.
            if (!binary.isRegularFile()) throw TraceProcessorStartException("trace processor is missing: $binary")
            if (!trace.isRegularFile()) throw TraceProcessorStartException("trace file is missing: $trace")
            return start({ port -> serverCommand(binary, trace, port) }, onProgress)
        }

        internal suspend fun start(
            command: (port: Int) -> List<String>,
            onProgress: (String) -> Unit,
            readyTimeout: Duration = 60.seconds,
            pickPort: () -> Int = { freeLoopbackPort() },
        ): TraceProcessorSession = withContext(Dispatchers.IO) {
            shutdownHook
            val port = pickPort()
            val process = try {
                ProcessBuilder(command(port)).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            } catch (e: IOException) {
                throw TraceProcessorStartException("couldn't start the trace processor: ${e.message}", e)
            }
            val stderr = StderrTail(process, onProgress)
            val session = TraceProcessorSession(process, URI("http://127.0.0.1:$port"), stderr)
            live += session
            try {
                session.awaitLoaded(readyTimeout)
            } catch (t: Throwable) {
                session.close()
                throw t
            }
            session
        }

        /** Destroys every process and its descendants, waits up to 3 seconds for them to exit, then forces the rest. */
        private fun killTrees(processes: List<Process>) {
            // Descendants are read before the parent dies: an orphan is no longer listed under it.
            val handles = processes.flatMap { p -> p.descendants().toList() + p.toHandle() }
            handles.forEach { it.destroy() }
            try {
                CompletableFuture.allOf(*handles.map { it.onExit() }.toTypedArray()).get(3, TimeUnit.SECONDS)
            } catch (_: TimeoutException) {
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            handles.filter { it.isAlive }.forEach { it.destroyForcibly() }
        }
    }
}

/** The command line that serves [trace] on 127.0.0.1:[port] only. */
internal fun serverCommand(binary: Path, trace: Path, port: Int): List<String> =
    listOf(binary.toString(), "server", "http", "--ip-address", "127.0.0.1", "--port", port.toString(), trace.toString())

/** A port free on loopback right now that isn't the Perfetto UI handoff's 9001. [open] binds port 0 and returns it. */
internal fun freeLoopbackPort(
    open: () -> Int = { ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort } },
): Int {
    repeat(20) { open().let { if (it != PERFETTO_UI_PORT) return it } }
    throw IOException("no free loopback port")
}

/**
 * Drains the process's stderr on a daemon thread, keeping its last lines for error messages. Progress output ends
 * lines with `\r` as well as `\n`; both split lines. Lines go to [onProgress] until [loaded].
 */
private class StderrTail(process: Process, onProgress: (String) -> Unit) {
    private val lines = ArrayDeque<String>()

    @Volatile
    private var reporting = true

    private val reader = thread(isDaemon = true, name = "trace-processor-stderr") {
        val line = StringBuilder()
        fun flush() {
            val text = line.toString().trim()
            line.clear()
            if (text.isEmpty()) return
            synchronized(lines) {
                lines.addLast(text)
                if (lines.size > TAIL_LINES) lines.removeFirst()
            }
            if (reporting) runCatching { onProgress(text) }
        }
        try {
            process.errorStream.bufferedReader().use { reader ->
                while (true) {
                    val c = reader.read()
                    if (c == -1) break
                    if (c == '\n'.code || c == '\r'.code) flush() else line.append(c.toChar())
                }
            }
        } catch (_: IOException) {
            // The stream closes when the process is killed.
        }
        flush()
    }

    fun loaded() {
        reporting = false
    }

    /** Waits briefly for the last stderr output of a process that has exited. */
    fun awaitEnd() = reader.join(1_000)

    /** ":" and the last stderr lines, one per line, or "" when there were none. */
    fun describe(): String {
        val tail = synchronized(lines) { lines.toList() }
        return if (tail.isEmpty()) "" else ":\n" + tail.joinToString("\n")
    }

    private companion object {
        const val TAIL_LINES = 20
    }
}
