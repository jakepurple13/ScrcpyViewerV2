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
 * Runs [TraceProcessorSession] against a stand-in process ([FakeTraceProcessorMain], a JVM that prints what v59.1
 * prints to stderr and sleeps) and a stand-in `/status` + `/query` server on a plain [ServerSocket].
 */
class TraceProcessorSessionTest {
    private val sessions = mutableListOf<TraceProcessorSession>()
    private val server = FakeRpcServer()

    @AfterTest
    fun tearDown() {
        sessions.forEach { it.close() }
        server.close()
    }

    private fun fakeCommand(vararg args: String, extra: (Int) -> List<String> = { emptyList() }): (Int) -> List<String> = { port ->
        listOf(
            ProcessHandle.current().info().command().get(),
            "-cp", System.getProperty("java.class.path"),
            FakeTraceProcessorMain::class.java.name,
            "--port=$port",
        ) + args + extra(port)
    }

    private fun start(
        command: (Int) -> List<String>,
        progress: MutableList<String> = mutableListOf(),
        timeout: Int = 30,
        maxBodyBytes: Long = MAX_QUERY_BYTES,
        pickPort: () -> Int = { server.port },
    ) = runBlocking {
        withTimeout(60.seconds) {
            TraceProcessorSession.start(
                command = command,
                traceName = TRACE,
                onProgress = { synchronized(progress) { progress += it } },
                readyTimeout = timeout.seconds,
                pickPort = pickPort,
                maxBodyBytes = maxBodyBytes,
            ).also { sessions += it }
        }
    }

    private fun pidsFrom(progress: List<String>, key: String = "pid"): List<Long> =
        synchronized(progress) { progress.filter { it.startsWith("$key=") }.map { it.substringAfter('=').toLong() } }

    private fun isAlive(pid: Long) = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    @Test
    fun startPollsStatusUntilTheProcessListens() {
        val calls = AtomicInteger()
        server.status = { calls.incrementAndGet(); loaded() }
        val progress = mutableListOf<String>()
        val session = start(fakeCommand("Loading trace", "--delay=500"), progress)
        assertTrue(calls.get() >= 2, "polled ${calls.get()} times")
        assertEquals("v59.1", session.version)
        assertContains(synchronized(progress) { progress.toList() }, "Loading trace")
    }

    @Test
    fun startGivesUpWhenTheTraceNeverLoadsAndKillsTheProcess() {
        val progress = mutableListOf<String>()
        val e = assertFailsWith<TraceProcessorStartException> { start(fakeCommand("--no-listen"), progress, timeout = 2) }
        assertContains(e.message.orEmpty(), "didn't load")
        assertFalse(isAlive(pidsFrom(progress).single()), "process outlived the failed start")
    }

    @Test
    fun exitBeforeReadyReportsTheStderrTail() {
        val e = assertFailsWith<TraceProcessorStartException> {
            start(fakeCommand("Error: failed to parse trace: bad magic", "--exit"))
        }
        assertContains(e.message.orEmpty(), "failed to parse trace: bad magic")
        assertContains(e.message.orEmpty(), "exit code 3")
    }

    @Test
    fun failedBindRetriesOnANewPort() {
        val taken = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val ports = ArrayDeque(listOf(taken, server.port))
        val progress = mutableListOf<String>()
        val session = start(
            fakeCommand { port -> if (port == taken) listOf("--fail-listen") else emptyList() },
            progress,
            pickPort = { ports.removeFirst() },
        )
        assertTrue(ports.isEmpty())
        val (first, second) = pidsFrom(progress)
        assertFalse(isAlive(first), "the process that lost its port is still running")
        assertEquals(second, session.pid)
    }

    @Test
    fun failedBindThreeTimesFailsFast() {
        val picks = AtomicInteger()
        val began = System.nanoTime()
        val e = assertFailsWith<TraceProcessorStartException> {
            start(fakeCommand("--fail-listen"), pickPort = { picks.incrementAndGet(); server.port })
        }
        assertContains(e.message.orEmpty(), "free port")
        assertContains(e.message.orEmpty(), "Failed to listen")
        assertEquals(3, picks.get())
        assertTrue(System.nanoTime() - began < 20_000_000_000L, "took longer than 20 s")
    }

    @Test
    fun anotherServerOnThePortIsNotTakenForOurs() {
        // Another processor (another report window's) already serves a different trace on the chosen port.
        server.status = { StatusResult(loaded_trace_name = "/other/report/trace.pftrace (3 MB)") }
        val began = System.nanoTime()
        val e = assertFailsWith<TraceProcessorStartException> { start(fakeCommand("--delay=60000")) }
        assertContains(e.message.orEmpty(), "free port")
        assertTrue(System.nanoTime() - began < 20_000_000_000L, "took longer than 20 s")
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
        server.query = { QueryResult(error = "no such table: slices", batch = listOf(CellsBatch(is_last_batch = true))) }
        val session = start(fakeCommand())
        val e = assertFailsWith<QueryException> { runBlocking { session.query("SELECT * FROM slices") } }
        assertEquals("no such table: slices", e.message)
    }

    @Test
    fun replyOverTheByteCapThrowsTooLarge() {
        server.query = {
            QueryResult(
                column_names = listOf("name"),
                batch = listOf(CellsBatch(cells = List(100) { CellType.CELL_STRING }, string_cells = "slice\u0000".repeat(100), is_last_batch = true)),
            )
        }
        val session = start(fakeCommand(), maxBodyBytes = 200)
        val e = assertFailsWith<QueryException> { runBlocking { session.query("SELECT name FROM slice") } }
        assertEquals(TooLargeMessage, e.message)
    }

    @Test
    fun queryAfterTheProcessDiedReportsItsStderr() {
        val progress = mutableListOf<String>()
        val session = start(fakeCommand("--die-later"), progress)
        ProcessHandle.of(session.pid).ifPresent { it.onExit().get() }
        val e = assertFailsWith<QueryException> { runBlocking { session.query("SELECT 1") } }
        assertContains(e.message.orEmpty(), "exit code 4")
        assertContains(e.message.orEmpty(), "Segmentation fault in fake")
    }

    @Test
    fun closeKillsTheProcessAndItsChildren() {
        val progress = mutableListOf<String>()
        val session = start(fakeCommand("--child"), progress)
        val pid = pidsFrom(progress).single()
        val child = pidsFrom(progress, "child").single()
        assertTrue(isAlive(child))
        session.close()
        session.close() // A second close is a no-op.
        assertFalse(isAlive(pid), "process still running")
        assertFalse(isAlive(child), "child process still running")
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

    companion object {
        const val TRACE = "/reports/t.pftrace"

        /** How v59.1 names a loaded trace in /status: the path it was given and its size. */
        fun loaded() = StatusResult(loaded_trace_name = "$TRACE (0 MB)", human_readable_version = "v59.1")
    }
}

/**
 * Stand-in for trace_processor_shell. Prints `pid=`, its plain args, then v59.1's listen lines for `--port=N`
 * ("Failed to listen" with `--fail-listen`, none with `--no-listen`) after `--delay=ms`, and sleeps. `--exit` exits
 * with 3 before listening; `--die-later` exits with 4 shortly after; `--child` starts a sleeping child first.
 */
object FakeTraceProcessorMain {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.firstOrNull() == "--sleep") {
            System.err.println("child=${ProcessHandle.current().pid()}")
            Thread.sleep(600_000)
            return
        }
        fun option(name: String) = args.firstOrNull { it.startsWith("--$name=") }?.substringAfter('=')
        System.err.println("pid=${ProcessHandle.current().pid()}")
        args.filterNot { it.startsWith("--") }.forEach(System.err::println)
        System.err.flush()
        if ("--exit" in args) kotlin.system.exitProcess(3)
        if ("--child" in args) {
            val child = ProcessBuilder(
                ProcessHandle.current().info().command().get(),
                "-cp", System.getProperty("java.class.path"),
                FakeTraceProcessorMain::class.java.name, "--sleep",
            ).start()
            System.err.println(child.errorStream.bufferedReader().readLine())
        }
        option("delay")?.let { Thread.sleep(it.toLong()) }
        if ("--no-listen" !in args) {
            val address = "127.0.0.1:${option("port")}"
            System.err.println("[123.456]       http_server.cc:72 [HTTP] Starting HTTP server on $address")
            if ("--fail-listen" in args) {
                System.err.println("[123.457]       http_server.cc:77 Failed to listen on IPv4 socket: \"$address\" (errno: 48, Address already in use)")
            }
            System.err.println("[123.458]            httpd.cc:158 [HTTP] This server can be used by reloading https://ui.perfetto.dev")
        }
        System.err.flush()
        if ("--die-later" in args) {
            Thread.sleep(500)
            System.err.println("Segmentation fault in fake")
            System.err.flush()
            kotlin.system.exitProcess(4)
        }
        Thread.sleep(600_000)
    }
}

/** A loopback HTTP/1.1 server answering `GET /status` and `POST /query` (chunked, cut into small pieces). */
private class FakeRpcServer : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val port: Int get() = socket.localPort

    @Volatile var status: () -> StatusResult = { TraceProcessorSessionTest.loaded() }
    @Volatile var query: (QueryArgs) -> QueryResult = { QueryResult(batch = listOf(CellsBatch(is_last_batch = true))) }

    private val acceptor = thread(isDaemon = true, name = "fake-trace-processor") {
        while (!socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            thread(isDaemon = true) { client.use { runCatching { serve(it) } } }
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
            when (requestLine.split(' ')[1]) {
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
