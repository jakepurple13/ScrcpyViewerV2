package com.programmersbox.scrcpyviewer.bugreport.trace

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import perfetto.protos.QueryArgs
import perfetto.protos.QueryResult
import perfetto.protos.QueryResult.CellsBatch
import perfetto.protos.QueryResult.CellsBatch.CellType
import perfetto.protos.StatusResult
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Runs [TraceProcessorSession] against a stand-in process ([FakeTraceProcessorMain], a JVM that prints to stderr and
 * sleeps) and a stand-in `/status` + `/query` server on a plain [ServerSocket].
 */
class TraceProcessorSessionTest {
    private val sessions = mutableListOf<TraceProcessorSession>()
    private val server = FakeRpcServer()

    @AfterTest
    fun tearDown() {
        sessions.forEach { it.close() }
        server.close()
    }

    private fun fakeCommand(vararg args: String): (Int) -> List<String> = {
        listOf(
            ProcessHandle.current().info().command().get(),
            "-cp", System.getProperty("java.class.path"),
            FakeTraceProcessorMain::class.java.name,
        ) + args
    }

    private fun start(command: (Int) -> List<String>, progress: MutableList<String> = mutableListOf(), timeout: Int = 30) =
        runBlocking {
            withTimeout(60.seconds) {
                TraceProcessorSession.start(
                    command = command,
                    onProgress = { synchronized(progress) { progress += it } },
                    readyTimeout = timeout.seconds,
                    pickPort = { server.port },
                ).also { sessions += it }
            }
        }

    private fun pidFrom(progress: List<String>, key: String = "pid"): Long =
        synchronized(progress) { progress.first { it.startsWith("$key=") }.substringAfter('=').toLong() }

    @Test
    fun startPollsStatusUntilTheTraceIsLoaded() {
        val calls = AtomicInteger()
        val progress = mutableListOf<String>()
        server.status = {
            val printed = synchronized(progress) { "Loading trace" in progress }
            if (calls.incrementAndGet() < 4 || !printed) StatusResult()
            else StatusResult(loaded_trace_name = "t.pftrace", human_readable_version = "v59.1")
        }
        val session = start(fakeCommand("Loading trace"), progress)
        assertTrue(calls.get() >= 4)
        assertEquals("v59.1", session.version)
        assertContains(synchronized(progress) { progress.toList() }, "Loading trace")
    }

    @Test
    fun startGivesUpWhenTheTraceNeverLoadsAndKillsTheProcess() {
        server.status = { StatusResult() }
        val progress = mutableListOf<String>()
        val e = assertFailsWith<TraceProcessorStartException> { start(fakeCommand(), progress, timeout = 2) }
        assertContains(e.message.orEmpty(), "didn't load")
        val pid = pidFrom(progress)
        assertFalse(ProcessHandle.of(pid).map { it.isAlive }.orElse(false), "process outlived the failed start")
    }

    @Test
    fun exitBeforeReadyReportsTheStderrTail() {
        server.status = { StatusResult() }
        val e = assertFailsWith<TraceProcessorStartException> {
            start(fakeCommand("Error: failed to parse trace: bad magic", "--exit"))
        }
        assertContains(e.message.orEmpty(), "failed to parse trace: bad magic")
        assertContains(e.message.orEmpty(), "exit code 3")
    }

    @Test
    fun missingBinaryFailsBeforeStarting() {
        val dir = Files.createTempDirectory("tp-missing")
        try {
            val e = assertFailsWith<TraceProcessorStartException> {
                runBlocking { TraceProcessorSession.start(dir.resolve("trace_processor_shell"), dir.resolve("t.pftrace")) }
            }
            assertContains(e.message.orEmpty(), "trace_processor_shell")
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun queryPostsQueryArgsAndDecodesTheChunkedReply() {
        server.status = { StatusResult(loaded_trace_name = "t") }
        val sqls = Collections.synchronizedList(mutableListOf<String?>())
        server.query = { args ->
            sqls += args.sql_query
            QueryResult(
                column_names = listOf("name", "dur"),
                batch = listOf(
                    CellsBatch(
                        cells = listOf(CellType.CELL_STRING, CellType.CELL_VARINT, CellType.CELL_STRING, CellType.CELL_NULL),
                        varint_cells = listOf(16_000_000L),
                        string_cells = "doFrame\u0000binder\u0000",
                        is_last_batch = true,
                    ),
                ),
            )
        }
        val session = start(fakeCommand())
        val rows = runBlocking { session.query("SELECT name, dur FROM slice") }
        assertEquals(listOf("SELECT name, dur FROM slice"), sqls.toList())
        assertEquals(listOf("name", "dur"), rows.columns)
        assertEquals(listOf(listOf<Any?>("doFrame", 16_000_000L), listOf<Any?>("binder", null)), rows.rows)
    }

    @Test
    fun queryErrorThrowsQueryException() {
        server.status = { StatusResult(loaded_trace_name = "t") }
        server.query = { QueryResult(error = "no such table: slices", batch = listOf(CellsBatch(is_last_batch = true))) }
        val session = start(fakeCommand())
        val e = assertFailsWith<QueryException> { runBlocking { session.query("SELECT * FROM slices") } }
        assertEquals("no such table: slices", e.message)
    }

    @Test
    fun closeKillsTheProcessAndItsChildren() {
        val progress = mutableListOf<String>()
        // Progress lines stop once the trace is loaded, so report it loaded only after the child printed its pid.
        server.status = {
            val childStarted = synchronized(progress) { progress.any { it.startsWith("child=") } }
            StatusResult(loaded_trace_name = if (childStarted) "t" else null)
        }
        val session = start(fakeCommand("--child"), progress)
        val pid = pidFrom(progress)
        val child = pidFrom(progress, "child")
        assertTrue(ProcessHandle.of(child).isPresent)
        session.close()
        session.close() // A second close is a no-op.
        assertFalse(ProcessHandle.of(pid).map { it.isAlive }.orElse(false), "process still running")
        assertFalse(ProcessHandle.of(child).map { it.isAlive }.orElse(false), "child process still running")
        assertFailsWith<IllegalStateException> { runBlocking { session.query("SELECT 1") } }
    }

    @Test
    fun serverCommandBindsLoopbackOnTheGivenPort() {
        val command = serverCommand(Path.of("tp"), Path.of("t.pftrace"), 41234)
        assertEquals(listOf("tp", "server", "http", "--ip-address", "127.0.0.1", "--port", "41234", "t.pftrace"), command)
    }

    @Test
    fun freePortNeverPicksThePerfettoUiPort() {
        val offered = ArrayDeque(listOf(9001, 9001, 45000))
        assertEquals(45000, freeLoopbackPort { offered.removeFirst() })
    }
}

/** Stand-in for trace_processor_shell: prints its args to stderr, then sleeps (or exits with 3 on `--exit`). */
object FakeTraceProcessorMain {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.firstOrNull() == "--sleep") {
            System.err.println("child=${ProcessHandle.current().pid()}")
            Thread.sleep(600_000)
            return
        }
        System.err.println("pid=${ProcessHandle.current().pid()}")
        args.filterNot { it.startsWith("--") }.forEach(System.err::println)
        System.err.flush()
        if ("--exit" in args) kotlin.system.exitProcess(3)
        if ("--child" in args) {
            ProcessBuilder(
                ProcessHandle.current().info().command().get(),
                "-cp", System.getProperty("java.class.path"),
                FakeTraceProcessorMain::class.java.name, "--sleep",
            ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        }
        Thread.sleep(600_000)
    }
}

/** A loopback HTTP/1.1 server answering `GET /status` and `POST /query` (chunked, cut into small pieces). */
private class FakeRpcServer : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val port: Int get() = socket.localPort

    @Volatile var status: () -> StatusResult = { StatusResult() }
    @Volatile var query: (QueryArgs) -> QueryResult = { QueryResult(batch = listOf(CellsBatch(is_last_batch = true))) }

    private val acceptor = thread(isDaemon = true, name = "fake-trace-processor") {
        while (!socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            thread(isDaemon = true) { client.use(::serve) }
        }
    }

    private fun serve(client: Socket) {
        val input = client.getInputStream().buffered()
        val output = client.getOutputStream()
        while (true) {
            val requestLine = input.readLine() ?: return
            val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }
                .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
            val body = input.readNBytes(headers["content-length"]?.toInt() ?: 0)
            val path = requestLine.split(' ')[1]
            when (path) {
                "/status" -> {
                    val bytes = status().encode()
                    output.write("HTTP/1.1 200 OK\r\nContent-Type: application/x-protobuf\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray())
                    output.write(bytes)
                }
                "/query" -> {
                    output.write("HTTP/1.1 200 OK\r\nContent-Type: application/x-protobuf\r\nTransfer-Encoding: chunked\r\n\r\n".toByteArray())
                    query(QueryArgs.ADAPTER.decode(body)).encode().asList().chunked(7).forEach { piece ->
                        output.write("${Integer.toHexString(piece.size)}\r\n".toByteArray())
                        output.write(piece.toByteArray())
                        output.write("\r\n".toByteArray())
                    }
                    output.write("0\r\n\r\n".toByteArray())
                }
                else -> output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
            }
            output.flush()
        }
    }

    private fun java.io.InputStream.readLine(): String? {
        val line = StringBuilder()
        while (true) {
            val b = read()
            if (b == -1) return if (line.isEmpty()) null else line.toString()
            if (b == '\n'.code) return line.toString().trimEnd('\r')
            line.append(b.toChar())
        }
    }

    override fun close() {
        socket.close()
        acceptor.join(1_000)
    }
}

