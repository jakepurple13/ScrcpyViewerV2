package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.Flaky
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AgentServerTest {
    private val key = AccessKey.generate()
    private val activity = AgentActivity()
    private val toolStarted = CompletableDeferred<Unit>()
    private val hanging = MutableStateFlow(0)
    private val transports = HashMap<Client, StreamableHttpClientTransport>()
    private val closeHookRuns = MutableStateFlow(0)
    private val cleanup = mutableListOf<suspend () -> Unit>()

    /** The stub ping tool, plus a `hang` tool that never returns, for the pending-call test. */
    private val tools = object : AgentTools {
        override fun register(server: Server, session: AgentSessionContext) {
            PingTools.register(server, session)
            session.onClose { closeHookRuns.update { it + 1 } }
            server.addTool(name = "hang", description = "Never returns") {
                toolStarted.complete(Unit)
                hanging.update { it + 1 }
                awaitCancellation()
            }
            server.addTool(name = AgentServer.WAIT_TOOL, description = "Never returns either") {
                hanging.update { it + 1 }
                awaitCancellation()
            }
            server.addTool(name = "logcat_wait_for", description = "Never returns either") {
                hanging.update { it + 1 }
                awaitCancellation()
            }
            server.addTool(name = "gated", description = "Returns once the test opens the gate") {
                hanging.update { it + 1 }
                gate.await()
                CallToolResult(content = listOf(TextContent(text = "opened")))
            }
        }
    }

    private val gate = CompletableDeferred<Unit>()

    /** Watch lists and grants the test pretends mirror windows hold, by tool name. */
    private val heldElsewhere = MutableStateFlow(emptySet<String>())

    @AfterTest
    fun tearDown(): Unit = runBlocking { cleanup.asReversed().forEach { runCatching { it() } } }

    private fun freePort(): Int = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { it.localPort }

    private suspend fun startServer(
        settings: AgentSettings = AgentSettings(enabled = true, port = freePort(), key = key),
        callQueueMs: Long = AgentServer.CALL_QUEUE_MS,
    ): Pair<AgentServer, MutableStateFlow<AgentSettings>> {
        val flow = MutableStateFlow(settings)
        val server = AgentServer(
            flow, tools, activity, appVersion = "9.9.9", toolsInUse = { heldElsewhere.value }, callQueueMs = callQueueMs,
        )
        cleanup += { server.stop() }
        server.start()
        return server to flow
    }

    private fun listeningPort(state: StateFlow<ServerState>): Int =
        assertIs<ServerState.Listening>(state.value).port

    /** A raw HTTP/1.1 POST, so the test sets Host and Origin freely. Returns the status code. */
    private fun rawPost(
        port: Int,
        host: String = "127.0.0.1:$port",
        origin: String? = null,
        auth: String? = "Bearer $key",
        address: InetAddress = InetAddress.getLoopbackAddress(),
    ): Int {
        val body = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",""" +
            """"capabilities":{},"clientInfo":{"name":"raw","version":"1"}}}"""
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, port), 5_000)
            socket.soTimeout = 10_000
            val request = buildString {
                append("POST /mcp HTTP/1.1\r\n")
                append("Host: $host\r\n")
                if (origin != null) append("Origin: $origin\r\n")
                if (auth != null) append("Authorization: $auth\r\n")
                append("Content-Type: application/json\r\n")
                append("Accept: application/json, text/event-stream\r\n")
                append("Content-Length: ${body.toByteArray().size}\r\n")
                append("Connection: close\r\n\r\n")
                append(body)
            }
            socket.getOutputStream().apply { write(request.toByteArray()); flush() }
            val status = socket.getInputStream().bufferedReader().readLine()
            return status.split(" ")[1].toInt()
        }
    }

    private suspend fun connectClient(port: Int, name: String = "Claude Code", bearer: String = key): Client {
        val http = HttpClient(CIO) { install(SSE) }
        val client = Client(Implementation(name = name, version = "1.0"))
        val transport = StreamableHttpClientTransport(http, "http://127.0.0.1:$port/mcp") {
            header(HttpHeaders.Authorization, "Bearer $bearer")
        }
        cleanup += { runCatching { client.close() }; http.close() }
        client.connect(transport)
        transports[client] = transport
        return client
    }

    @Test
    fun `missing or wrong key is refused with 401 and logged without the key`(): Unit = runBlocking {
        val (server, _) = startServer()
        val port = listeningPort(server.state)
        val wrong = "sv_" + "x".repeat(43)
        assertEquals(401, rawPost(port, auth = null))
        assertEquals(401, rawPost(port, auth = "Bearer $wrong"))
        assertEquals(401, rawPost(port, auth = "bearer $key"))
        val refused = activity.events.value.filter { it.refused }
        // Repeats within 5 s make one line with a count.
        assertEquals(1, refused.size)
        assertEquals(3, refused.single().count)
        assertTrue(refused.all { it.summary == "Refused (wrong key)" })
        val logged = activity.events.value.joinToString { it.toString() }
        assertFalse(key in logged)
        assertFalse(wrong in logged)
    }

    @Test
    fun `right key lists the ping tool and the session shows the client's name`(): Unit = runBlocking {
        val (server, _) = startServer()
        val client = connectClient(listeningPort(server.state), name = "Claude Code")
        val names = client.listTools().tools.map { it.name }
        assertTrue("ping" in names, "tools: $names")
        val result = client.callTool("ping", emptyMap())
        assertEquals("pong", (result.content.single() as TextContent).text)
        val sessions = withTimeout(10_000) { server.sessions.first { s -> s.any { it.lastCallAt != null } } }
        assertEquals("Claude Code", sessions.single().toolName)
        assertTrue(activity.events.value.none { it.refused })
    }

    @Test
    fun sessionCloseRunsTheHooks(): Unit = runBlocking {
        val (server, _) = startServer()
        val client = connectClient(listeningPort(server.state))
        client.callTool("ping", emptyMap())
        assertEquals(0, closeHookRuns.value)
        transports.getValue(client).terminateSession()
        withTimeout(10_000) { closeHookRuns.first { it >= 1 } }
        server.stop()
        delay(200)
        assertEquals(1, closeHookRuns.value, "the hook runs once, however the session ends")
    }

    @Test
    fun `server info carries the app name and version`(): Unit = runBlocking {
        val (server, _) = startServer()
        val client = connectClient(listeningPort(server.state))
        assertEquals("scrcpy-vwr", client.serverVersion?.name)
        assertEquals("9.9.9", client.serverVersion?.version)
        assertTrue(!client.serverInstructions.isNullOrBlank())
    }

    @Test
    fun `a request with an Origin header is refused with 403 even with the right key`(): Unit = runBlocking {
        val (server, _) = startServer()
        val port = listeningPort(server.state)
        assertEquals(403, rawPost(port, origin = "https://evil.example"))
        assertEquals(403, rawPost(port, origin = "http://127.0.0.1:$port"))
        // Sandboxed iframes and file:// pages send the literal "null": still a browser page.
        assertEquals(403, rawPost(port, origin = "null"))
        assertTrue(activity.events.value.all { it.refused && it.summary == "Refused (browser page)" })
    }

    @Test
    fun `a foreign Host is refused with 403 before the key is checked`(): Unit = runBlocking {
        val (server, _) = startServer()
        val port = listeningPort(server.state)
        assertEquals(403, rawPost(port, host = "evil.example:$port"))
        assertEquals(403, rawPost(port, host = "evil.example:$port", auth = null))
        assertEquals(403, rawPost(port, host = "127.0.0.1:${port + 1}"))
        assertEquals(403, rawPost(port, host = "127.0.0.1"))
        assertTrue(activity.events.value.all { it.refused && it.summary == "Refused (wrong host)" })
        // Both loopback names pass the Host check (and then answer as MCP).
        assertEquals(200, rawPost(port, host = "localhost:$port"))
        assertEquals(200, rawPost(port, host = "127.0.0.1:$port"))
    }

    @Test
    fun `a taken port falls back to a free one when allowed`(): Unit = runBlocking {
        ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { taken ->
            val (server, _) = startServer(AgentSettings(enabled = true, port = taken.localPort, key = key))
            val state = assertIs<ServerState.Listening>(server.state.value)
            assertTrue(state.fellBack)
            assertNotEquals(taken.localPort, state.port)
            val client = connectClient(state.port)
            assertTrue(client.listTools().tools.isNotEmpty())
        }
    }

    @Test
    fun `a taken port falls back to the next free port in order`(): Unit = runBlocking {
        // Two taken ports in a row, then a free one: the fallback is wanted+2, the same on every launch.
        var held: List<ServerSocket>? = null
        var wanted = 0
        for (i in 0 until 50) {
            val p = freePort()
            if (p + 2 > 65_535) continue
            val sockets = runCatching {
                listOf(p, p + 1).map { ServerSocket(it, 0, InetAddress.getByName("127.0.0.1")) }
            }.getOrNull() ?: continue
            if (runCatching { ServerSocket(p + 2, 0, InetAddress.getByName("127.0.0.1")).close() }.isFailure) {
                sockets.forEach { it.close() }
                continue
            }
            held = sockets
            wanted = p
            break
        }
        val sockets = checkNotNull(held) { "no three free ports in a row" }
        try {
            val (server, _) = startServer(AgentSettings(enabled = true, port = wanted, key = key))
            assertEquals(ServerState.Listening(wanted + 2, fellBack = true), server.state.value)
        } finally {
            sockets.forEach { it.close() }
        }
    }

    @Test
    fun `the fallback ports stay in range`() {
        assertEquals((47_322..47_331).toList(), AgentServer.fallbackPorts(47_321))
        assertEquals(listOf(65_534, 65_535), AgentServer.fallbackPorts(65_533))
    }

    @Test
    fun `a session runs at most four calls and two waits at once`(): Unit = runBlocking {
        // A short queue: past the cap, calls wait this long for a slot, then get the refusal.
        val (server, _) = startServer(callQueueMs = 300)
        val client = connectClient(listeningPort(server.state))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cleanup += { scope.cancel() }
        repeat(2) { scope.async { client.callTool(AgentServer.WAIT_TOOL, emptyMap()) } }
        withTimeout(10_000) { hanging.first { it == 2 } }
        val thirdWait = withTimeout(10_000) { client.callTool(AgentServer.WAIT_TOOL, emptyMap()) }
        assertEquals(true, thirdWait.isError)
        assertEquals(AgentServer.TOO_MANY, (thirdWait.content.single() as TextContent).text)
        repeat(2) { scope.async { client.callTool("hang", emptyMap()) } }
        withTimeout(10_000) { hanging.first { it == 4 } }
        val fifth = withTimeout(10_000) { client.callTool("ping", emptyMap()) }
        assertEquals(true, fifth.isError)
        assertEquals(AgentServer.TOO_MANY, (fifth.content.single() as TextContent).text)
        // Another session has its own slots.
        val other = connectClient(listeningPort(server.state), name = "Codex")
        assertEquals(false, withTimeout(10_000) { other.callTool("ping", emptyMap()) }.isError ?: false)
    }

    @Test
    fun `logcat_wait_for counts against the wait slots`(): Unit = runBlocking {
        val (server, _) = startServer(callQueueMs = 300)
        val client = connectClient(listeningPort(server.state))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cleanup += { scope.cancel() }
        scope.async { client.callTool("logcat_wait_for", emptyMap()) }
        scope.async { client.callTool(AgentServer.WAIT_TOOL, emptyMap()) }
        withTimeout(10_000) { hanging.first { it == 2 } }
        val third = withTimeout(10_000) { client.callTool("logcat_wait_for", emptyMap()) }
        assertEquals(true, third.isError)
        assertEquals(AgentServer.TOO_MANY, (third.content.single() as TextContent).text)
    }

    @Test
    fun `a fifth call waits for a free slot instead of failing`(): Unit = runBlocking {
        val (server, _) = startServer()
        val client = connectClient(listeningPort(server.state))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cleanup += { scope.cancel() }
        val held = List(4) { scope.async { client.callTool("gated", emptyMap()) } }
        withTimeout(10_000) { hanging.first { it == 4 } }
        val fifth = scope.async { client.callTool("ping", emptyMap()) }
        delay(500)
        assertFalse(fifth.isCompleted, "the fifth call waits")
        gate.complete(Unit)
        assertEquals("pong", (withTimeout(10_000) { fifth.await() }.content.single() as TextContent).text)
        held.forEach { assertEquals("opened", (withTimeout(10_000) { it.await() }.content.single() as TextContent).text) }
    }

    @Test
    fun `a ninth tool name is refused at initialize with the copy`(): Unit = runBlocking {
        val (server, _) = startServer()
        val port = listeningPort(server.state)
        val clients = (1..8).map { connectClient(port, name = "tool-$it") }
        withTimeout(10_000) { server.sessions.first { it.size == 8 } }
        val refused = assertFailsWith<Exception> { withTimeout(10_000) { connectClient(port, name = "tool-9") } }
        assertTrue(
            generateSequence<Throwable>(refused) { it.cause }.any { AgentServer.TOO_MANY_TOOLS in it.message.orEmpty() },
            "refusal: $refused",
        )
        assertTrue(activity.events.value.any { it.refused && it.summary == "Refused (too many tools)" })
        // A name already in use still gets more sessions.
        assertTrue(connectClient(port, name = "tool-3").listTools().tools.isNotEmpty())
        // The refused session is closed, and no session ever took the ninth name.
        delay(AgentServer.REFUSED_CLOSE_MS + 500)
        assertTrue(server.sessions.value.none { it.toolName == "tool-9" })
        // Once a name's sessions are gone (and no window holds it), a new name fits.
        heldElsewhere.value = setOf("tool-1")
        server.disconnectAll()
        withTimeout(10_000) { server.sessions.first { it.isEmpty() } }
        val fresh = (2..8).map { connectClient(port, name = "again-$it") }
        assertFailsWith<Exception> { withTimeout(10_000) { connectClient(port, name = "one-more") } }
        heldElsewhere.value = emptySet()
        assertTrue(connectClient(port, name = "one-more").listTools().tools.isNotEmpty())
        assertEquals(8, clients.size)
        assertEquals(7, fresh.size)
    }

    @Test
    fun `a refused ninth tool's tool calls are refused with the copy until its session closes`(): Unit = runBlocking {
        val (server, _) = startServer()
        val port = listeningPort(server.state)
        (1..8).forEach { connectClient(port, name = "tool-$it") }
        val http = HttpClient(CIO)
        cleanup += { http.close() }
        suspend fun post(body: String, session: String?) = http.post("http://127.0.0.1:$port/mcp") {
            header(HttpHeaders.Authorization, "Bearer $key")
            header(HttpHeaders.Accept, "application/json, text/event-stream")
            if (session != null) header("Mcp-Session-Id", session)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val init = post(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",""" +
                """"capabilities":{},"clientInfo":{"name":"tool-9","version":"1"}}}""",
            null,
        )
        assertTrue(AgentServer.TOO_MANY_TOOLS in init.bodyAsText())
        val session = checkNotNull(init.headers["Mcp-Session-Id"]) { "no session id" }
        // Even if it says initialized anyway, its calls are refused.
        post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""", session)
        val call = post("""{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"ping","arguments":{}}}""", session)
        val text = call.bodyAsText()
        assertTrue(AgentServer.TOO_MANY_TOOLS in text, text)
        assertFalse("pong" in text, text)
        assertTrue(server.sessions.value.none { it.toolName == "tool-9" })
    }

    @Test
    fun `a session's tool name is fixed at its first initialize`(): Unit = runBlocking {
        val (server, _) = startServer()
        val port = listeningPort(server.state)
        val http = HttpClient(CIO)
        cleanup += { http.close() }
        suspend fun post(body: String, session: String?) = http.post("http://127.0.0.1:$port/mcp") {
            header(HttpHeaders.Authorization, "Bearer $key")
            header(HttpHeaders.Accept, "application/json, text/event-stream")
            if (session != null) header("Mcp-Session-Id", session)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        fun initialize(name: String) = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":""" +
            """{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"$name","version":"1"}}}"""
        val first = post(initialize("Claude Code"), null)
        val session = checkNotNull(first.headers["Mcp-Session-Id"]) { "no session id: ${first.bodyAsText()}" }
        post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""", session)
        withTimeout(10_000) { server.sessions.first { it.size == 1 } }
        // A second initialize on the same session, under another name, never renames it.
        runCatching { post(initialize("Someone Else").replace("\"id\":1", "\"id\":2"), session).bodyAsText() }
        post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""", session)
        delay(300)
        assertEquals(listOf("Claude Code"), server.sessions.value.map { it.toolName })
    }

    @Test
    fun `a taken port fails with the copy when fallback is off`(): Unit = runBlocking {
        ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { taken ->
            val p = taken.localPort
            val (server, _) = startServer(AgentSettings(enabled = true, port = p, portFallback = false, key = key))
            assertEquals(ServerState.Failed("Port $p is in use by another app. Pick another port."), server.state.value)
        }
    }

    @Test
    fun `stop ends a pending call and frees the port`(): Unit = runBlocking {
        val (server, _) = startServer()
        val port = listeningPort(server.state)
        val client = connectClient(port)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cleanup += { scope.cancel() }
        val pending = scope.async { client.callTool("hang", emptyMap()) }
        withTimeout(10_000) { toolStarted.await() }
        withTimeout(10_000) { server.stop() }
        assertEquals(ServerState.Off, server.state.value)
        // The call ends (with an error or a closed connection) instead of hanging.
        withTimeout(10_000) { runCatching { pending.await() } }
        assertTrue(pending.isCompleted)
        ServerSocket().use { it.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port)) }
    }

    @Test
    fun `disconnectAll drops the sessions`(): Unit = runBlocking {
        val (server, _) = startServer()
        val client = connectClient(listeningPort(server.state))
        client.listTools()
        withTimeout(10_000) { server.sessions.first { it.size == 1 } }
        server.disconnectAll()
        withTimeout(10_000) { server.sessions.first { it.isEmpty() } }
        assertFailsWith<Exception> { client.listTools() }
    }

    @Test
    fun `listens on loopback only`(): Unit = runBlocking {
        val (server, _) = startServer()
        val port = listeningPort(server.state)
        val outside = NetworkInterface.networkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?: return@runBlocking // No non-loopback address on this machine: nothing to check.
        assertFailsWith<IOException> {
            Socket().use { it.connect(InetSocketAddress(outside, port), 2_000) }
        }
    }

    @Test
    @Flaky(
        reason = "After a key change restarts the engine on the same port, the next raw POST can hit the old engine " +
            "as it closes and get a SocketException (macOS CI, run 50868883902 on PR #198).",
        retries = 1,
    )
    fun `follows the settings - port change restarts, key change drops sessions, off stops`(): Unit = runBlocking {
        val first = freePort()
        val flow = MutableStateFlow(AgentSettings(enabled = false, port = first, key = key))
        val server = AgentServer(flow, tools, activity, appVersion = "9.9.9")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cleanup += { scope.cancel(); server.stop() }
        server.followSettings(scope)
        assertEquals(ServerState.Off, server.state.value)

        flow.value = flow.value.copy(enabled = true)
        withTimeout(10_000) { server.state.first { it == ServerState.Listening(first, fellBack = false) } }
        val client = connectClient(first)
        client.listTools()
        withTimeout(10_000) { server.sessions.first { it.size == 1 } }

        val newKey = AccessKey.generate()
        flow.value = flow.value.copy(key = newKey)
        withTimeout(10_000) { server.sessions.first { it.isEmpty() } }
        // The state stays Listening(first) across the restart. On Windows the stopping engine can still take a
        // connection (and close it unanswered) after the new one first answers, so one answer isn't the signal: wait
        // until three rounds in a row reach only the new engine, which refuses the old key and takes the new one.
        withTimeout(10_000) {
            var rounds = 0
            while (rounds < 3) {
                val newOnly = runCatching { rawPost(first) == 401 && rawPost(first, auth = "Bearer $newKey") == 200 }.getOrDefault(false)
                rounds = if (newOnly) rounds + 1 else 0
                if (!newOnly) delay(20)
            }
        }

        val second = freePort()
        flow.value = flow.value.copy(port = second)
        withTimeout(10_000) { server.state.first { it == ServerState.Listening(second, fellBack = false) } }

        flow.value = flow.value.copy(enabled = false)
        withTimeout(10_000) { server.state.first { it == ServerState.Off } }
        assertFailsWith<IOException> { Socket().use { it.connect(InetSocketAddress("127.0.0.1", second), 2_000) } }
    }

    @Test
    fun `repeated refusals coalesce within 5 s only`() {
        val log = AgentActivity()
        val t0 = Instant.parse("2026-12-01T10:00:00Z")
        repeat(3) { log.record(ActivityEvent(t0.plusSeconds(it.toLong()), null, "connect", "Refused (wrong key)", refused = true)) }
        log.record(ActivityEvent(t0.plusSeconds(3), "t", "ping", "ok", refused = false))
        log.record(ActivityEvent(t0.plusSeconds(4), null, "connect", "Refused (wrong key)", refused = true))
        log.record(ActivityEvent(t0.plusSeconds(20), null, "connect", "Refused (wrong key)", refused = true))
        val events = log.events.value
        assertEquals(listOf(4, 1), events.filter { it.refused }.map { it.count })
        assertEquals("ok", events[0].summary)
    }

    @Test
    fun `a polling agent's identical reads coalesce like refusals`() {
        val log = AgentActivity()
        val t0 = Instant.parse("2026-12-01T10:00:00Z")
        log.record(ActivityEvent(t0, null, "connect", "Refused (wrong key)", refused = true))
        repeat(300) { log.record(ActivityEvent(t0.plusMillis(it * 100L), "codex", "list_requests", "serial · 0 rows", refused = false)) }
        val events = log.events.value
        assertEquals(2, events.size)
        assertEquals("Refused (wrong key)", events[0].summary)
        assertEquals(300, events[1].count)
        // A read with another summary is its own line.
        log.record(ActivityEvent(t0.plusSeconds(31), "codex", "list_requests", "serial · 2 rows", refused = false))
        assertEquals(3, log.events.value.size)
    }

    @Test
    fun `activity keeps the last 200 events`() {
        val log = AgentActivity()
        repeat(250) { log.record(ActivityEvent(Instant.EPOCH, "t", "call$it", "s", refused = false)) }
        assertEquals(200, log.events.value.size)
        assertEquals("call249", log.events.value.last().call)
        assertEquals("call50", log.events.value.first().call)
    }
}
