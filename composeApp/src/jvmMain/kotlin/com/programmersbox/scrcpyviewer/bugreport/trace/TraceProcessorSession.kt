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
import java.nio.ByteBuffer
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.io.path.isRegularFile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.toJavaDuration

/** trace_processor_shell didn't start, exited, or didn't load the trace in time. The message ends with its stderr tail. */
class TraceProcessorStartException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The Open in Perfetto UI handoff ([com.programmersbox.scrcpyviewer.bugreport.PerfettoUiServer]) owns this port. */
private const val PERFETTO_UI_PORT = 9001

/** Ports tried before giving up when another program takes the chosen port first. */
private const val PORT_ATTEMPTS = 3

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
    private val traceName: String,
    private val maxBodyBytes: Long,
) : TraceQueries {
    /** The processor's version, such as "v59.1", once the trace has loaded. */
    override var version: String? = null
        private set

    @Volatile
    private var closed = false

    internal val pid: Long get() = process.pid()
    internal val port: Int get() = baseUri.port

    /**
     * Runs [sql] and returns all its rows. Throws [QueryException] on a SQL error, on a result over 64 MB or
     * [MAX_QUERY_ROWS] rows (window and aggregate in SQL instead), and when the processor has stopped (with its stderr
     * tail). Cancelling the coroutine aborts the HTTP exchange; the processor still finishes the statement it was
     * running.
     */
    override suspend fun query(sql: String): QueryRows {
        check(!closed) { "trace processor session is closed" }
        stoppedMessage()?.let { throw QueryException(it) }
        val request = HttpRequest.newBuilder(baseUri.resolve("/query"))
            .header("Content-Type", "application/x-protobuf")
            .POST(HttpRequest.BodyPublishers.ofByteArray(QueryArgs(sql_query = sql).encode()))
            .build()
        val response = try {
            http.sendAsync(request) { CappedBody(maxBodyBytes) }.await()
        } catch (e: IOException) {
            throw stoppedMessage()?.let(::QueryException) ?: e
        }
        if (response.statusCode() != 200) throw IOException("trace processor answered HTTP ${response.statusCode()}")
        return withContext(Dispatchers.Default) { decodeQueryResult(response.body()) }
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

    /**
     * Polls `/status` until this process is listening and serves our trace. Returns false when the port turned out to
     * be taken: the shell logged a failed bind (it keeps running then), or another server answers on it.
     */
    private suspend fun awaitLoaded(deadline: TimeMark, timeout: Duration): Boolean {
        while (true) {
            stoppedMessage()?.let { throw TraceProcessorStartException(it) }
            if (stderr.listen == ListenState.BindFailed) return false
            val status = status()
            if (status != null) {
                // The shell only listens once the trace is loaded, so an answer without our trace isn't from it.
                if (!servesOurTrace(status.loaded_trace_name)) return false
                if (stderr.listen == ListenState.Listening) {
                    version = status.human_readable_version ?: status.version_code
                    stderr.loaded()
                    return true
                }
            }
            if (deadline.hasPassedNow()) {
                throw TraceProcessorStartException("trace processor didn't load the trace within $timeout${stderr.describe()}")
            }
            delay(100)
        }
    }

    /** v59.1 reports the trace as the path it was given plus its size: "/path/trace.pftrace (12 MB)". */
    private fun servesOurTrace(name: String?): Boolean =
        name != null && (name == traceName || name.startsWith("$traceName ("))

    private suspend fun status(): StatusResult? {
        val request = HttpRequest.newBuilder(baseUri.resolve("/status")).timeout(STATUS_TIMEOUT).GET().build()
        return try {
            val response = http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).await()
            if (response.statusCode() == 200) StatusResult.ADAPTER.decode(response.body()) else null
        } catch (_: IOException) {
            null // Not listening yet.
        }
    }

    /** Exit code and stderr tail when the process has stopped, else null. */
    private suspend fun stoppedMessage(): String? {
        if (process.isAlive) return null
        withContext(Dispatchers.IO) { stderr.awaitEnd() }
        return "trace processor stopped (exit code ${process.exitValue()})${stderr.describe()}"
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
         * [TraceProcessorStartException] when the binary is missing, the process exits, no free port is found in
         * [PORT_ATTEMPTS] tries, or the trace doesn't load in time; the process is killed first.
         */
        suspend fun start(binary: Path, trace: Path, onProgress: (String) -> Unit = {}): TraceProcessorSession {
            // The tool manager only checks the file when the app starts; it may have been deleted since.
            if (!binary.isRegularFile()) throw TraceProcessorStartException("trace processor is missing: $binary")
            if (!trace.isRegularFile()) throw TraceProcessorStartException("trace file is missing: $trace")
            return start({ port -> serverCommand(binary, trace, port) }, trace.toString(), onProgress)
        }

        /** [traceName] is the trace argument exactly as [command] passes it; `/status` must name it. */
        internal suspend fun start(
            command: (port: Int) -> List<String>,
            traceName: String,
            onProgress: (String) -> Unit,
            readyTimeout: Duration = 60.seconds,
            pickPort: () -> Int = { freeLoopbackPort() },
            maxBodyBytes: Long = MAX_QUERY_BYTES,
        ): TraceProcessorSession = withContext(Dispatchers.IO) {
            shutdownHook
            val deadline = TimeSource.Monotonic.markNow() + readyTimeout
            var lastTail = ""
            repeat(PORT_ATTEMPTS) {
                val port = pickPort()
                val session = launch(command(port), port, traceName, onProgress, maxBodyBytes)
                val ready = try {
                    session.awaitLoaded(deadline, readyTimeout)
                } catch (t: Throwable) {
                    session.close()
                    throw t
                }
                if (ready) return@withContext session
                lastTail = session.stderr.describe()
                session.close()
            }
            throw TraceProcessorStartException("trace processor couldn't get a free port in $PORT_ATTEMPTS tries$lastTail")
        }

        private fun launch(
            command: List<String>,
            port: Int,
            traceName: String,
            onProgress: (String) -> Unit,
            maxBodyBytes: Long,
        ): TraceProcessorSession {
            val process = try {
                ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            } catch (e: IOException) {
                throw TraceProcessorStartException("couldn't start the trace processor: ${e.message}", e)
            }
            try {
                val stderr = StderrTail(process, onProgress)
                return TraceProcessorSession(process, URI("http://127.0.0.1:$port"), stderr, traceName, maxBodyBytes)
                    .also { live += it }
            } catch (t: Throwable) {
                process.destroyForcibly()
                throw t
            }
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

/**
 * Collects a reply body into one array, failing with [QueryException] ([TooLargeMessage]) and cancelling the
 * download once it passes [max] bytes.
 */
private class CappedBody(private val max: Long) : HttpResponse.BodySubscriber<ByteArray> {
    private val body = CompletableFuture<ByteArray>()
    private val parts = ArrayList<ByteArray>()
    private var size = 0L
    private lateinit var subscription: Flow.Subscription

    override fun getBody(): CompletionStage<ByteArray> = body

    override fun onSubscribe(subscription: Flow.Subscription) {
        this.subscription = subscription
        subscription.request(Long.MAX_VALUE)
    }

    override fun onNext(item: List<ByteBuffer>) {
        if (body.isDone) return
        for (buffer in item) {
            size += buffer.remaining()
            if (size > max) {
                subscription.cancel()
                parts.clear()
                body.completeExceptionally(QueryException(TooLargeMessage))
                return
            }
            parts += ByteArray(buffer.remaining()).also(buffer::get)
        }
    }

    override fun onError(throwable: Throwable) {
        body.completeExceptionally(throwable)
    }

    override fun onComplete() {
        if (body.isDone) return
        val joined = ByteArray(size.toInt())
        var at = 0
        parts.forEach { it.copyInto(joined, at); at += it.size }
        parts.clear()
        body.complete(joined)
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
