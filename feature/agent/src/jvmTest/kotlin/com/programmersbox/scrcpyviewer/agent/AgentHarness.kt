package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.tools.AgentRecordings
import com.programmersbox.scrcpyviewer.agent.tools.AgentSessions
import com.programmersbox.scrcpyviewer.agent.tools.PhoneDeps
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeCapture
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeInstaller
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeProbe
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeSetup
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.ui.mirror.network.app
import com.programmersbox.scrcpyviewer.ui.mirror.network.exchange
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * An MCP client against [AgentServer] with the real tools over a fake capture, shared by the tool tests. The
 * controller lives on its own thread, as on the UI thread. Call [close] after each test.
 */
internal class AgentHarness(
    private val phoneDeps: PhoneDeps = PhoneDeps.None,
    settings: AgentSettings? = null,
    /** The recordings the tools keep; null: the tools' own. */
    private val recordings: AgentRecordings? = null,
    /** start_session's sessions; null: none. */
    private val sessions: AgentSessions? = null,
    /** Background sessions the gate sees beside the mirror windows; null: windows only. */
    private val background: DeviceWindows? = null,
    /** What the gate asks in the main window. */
    private val questions: AppQuestions = AppQuestions(),
) {
    val key: String = settings?.key ?: AccessKey.generate()
    val activity = AgentActivity()
    val cleanup = mutableListOf<suspend () -> Unit>()
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "fake-ui") }
    val ui = executor.asCoroutineDispatcher()
    val scope = CoroutineScope(SupervisorJob() + ui)
    val registry = CaptureRegistry(scope)
    val downloads: Path = Files.createTempDirectory("agent-har")

    @Volatile
    var settings: AgentSettings = settings ?: AgentSettings(enabled = true, key = key).mode(ChangeMode.Ask)

    lateinit var controller: NetworkController
    lateinit var agentServer: AgentServer

    /** The tools [start] built, for calling their helpers directly. */
    lateinit var tools: AgentToolsImpl

    /** The gate [start] built, for the user's Take back. */
    lateinit var gate: PermissionGate

    /** The port [start] listened on. */
    var port: Int = 0
        private set
    val transports = HashMap<Client, StreamableHttpClientTransport>()
    lateinit var capture: FakeCapture
    val installer = FakeInstaller()
    val setup = FakeSetup()

    val phone = Device("serial", DeviceState.Device, "device", "SM_A156U1", "a15", 1, false, DeviceInfo("SM-A156U1", "14", 34))

    fun close(): Unit = runBlocking {
        cleanup.asReversed().forEach { runCatching { it() } }
        scope.cancel()
        executor.shutdownNow()
        downloads.toFile().deleteRecursively()
    }

    fun openWindow() {
        controller = openWindowFor("serial")
    }

    /** Opens a mirror window (its capture side) for [serial]; [openWindow] opens the one for "serial". */
    fun openWindowFor(
        serial: String,
        radios: com.programmersbox.scrcpyviewer.capture.PhoneRadios? = null,
        onUsb: () -> Boolean = { true },
    ): NetworkController = runBlocking {
        withContext(ui) {
            NetworkController(
                serial = serial, installer = installer, setup = setup,
                sessionFactory = { sink -> FakeCapture(sink).also { capture = it } }, probe = FakeProbe(),
                apps = { listOf(app("com.a"), app("com.b")) }, parentScope = scope, registry = registry, notify = {},
                telemetry = FakeTelemetry(), autoStart = false, saveAutoStart = {}, computerName = { "Studio" },
                deviceName = { "Galaxy A15" }, radios = radios, onUsb = onUsb,
            )
        }
    }

    /** Starts the server with the real tools; returns its port. */
    suspend fun start(): Int {
        val captures = AgentCaptures(
            registry, { listOf(phone) }, { settings }, Dispatchers.IO,
            sessionOf = { serial -> sessions?.kind(serial)?.wire },
        )
        val windows = background?.let { registry + it } ?: registry
        val gate = PermissionGate({ settings }, windows, questions = questions).also { this.gate = it }
        tools = AgentToolsImpl(
            captures, gate, registry, { settings }, appVersion = "9.9.9", downloads = { downloads },
            now = { LocalDateTime.of(2026, 12, 1, 10, 30, 5) }, phone = phoneDeps, windows = windows,
            recordings = recordings, sessions = sessions ?: AgentSessions.None,
        )
        val port = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { it.localPort }
        settings = settings.copy(port = port)
        val flow = kotlinx.coroutines.flow.MutableStateFlow(settings)
        val server = AgentServer(flow, tools, activity, appVersion = "9.9.9").also { agentServer = it }
        cleanup += { server.stop() }
        server.start()
        return assertIs<ServerState.Listening>(server.state.value).port.also { this.port = it }
    }

    /** A client for [name] on the port [start] returned. */
    suspend fun connect(name: String): Client = connect(port, name)

    /** A client for [name] on [port] (from [start]). */
    suspend fun connect(port: Int, name: String): Client {
        val http = HttpClient(CIO) { install(SSE) }
        val client = Client(Implementation(name = name, version = "1.0"))
        val transport = StreamableHttpClientTransport(http, "http://127.0.0.1:$port/mcp") {
            header(HttpHeaders.Authorization, "Bearer $key")
        }
        cleanup += { runCatching { client.close() }; http.close() }
        client.connect(transport)
        transports[client] = transport
        return client
    }

    /** Polls [cond] (on the UI thread) until it holds; no fixed sleeps. */
    suspend fun until(cond: () -> Boolean) = withTimeout(10_000) {
        while (!withContext(ui) { cond() }) delay(10)
    }

    suspend fun <T> onUi(block: () -> T): T = withContext(ui) { block() }

    suspend fun feed(vararg es: Exchange) {
        es.forEach(capture.onExchange)
        until { es.all { controller.exchange(it.id) != null } }
    }

    fun bg(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { s -> cleanup += { s.cancel() } }
}

internal suspend fun Client.call(name: String, vararg args: Pair<String, Any?>): CallToolResult {
    val json = JsonObject(args.associate { (k, v) -> k to toJson(v) })
    return callTool(CallToolRequest(CallToolRequestParams(name = name, arguments = json)))
}

private fun toJson(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is String -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is List<*> -> JsonArray(v.map(::toJson))
    is Map<*, *> -> JsonObject(v.entries.associate { (k, e) -> k.toString() to toJson(e) })
    else -> error("unsupported $v")
}

internal val CallToolResult.text: String get() = (content.single() as TextContent).text
internal val CallToolResult.obj: JsonObject get() = Json.parseToJsonElement(text).jsonObject

internal fun CallToolResult.ok(): CallToolResult = apply { assertTrue(isError != true, "expected success, got $text") }

internal fun CallToolResult.error(): String {
    assertEquals(true, isError, "expected an error, got $text")
    return text
}
