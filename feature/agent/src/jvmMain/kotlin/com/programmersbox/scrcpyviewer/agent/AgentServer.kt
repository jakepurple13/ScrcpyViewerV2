package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.Os
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.ServerSession
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.InitializeRequest
import io.modelcontextprotocol.kotlin.sdk.types.McpException
import io.modelcontextprotocol.kotlin.sdk.types.Method
import io.modelcontextprotocol.kotlin.sdk.types.RPCError
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.toJSON
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** The agent server's listening state, for Settings' status line. */
sealed interface ServerState {
    data object Off : ServerState

    /** [fellBack]: the chosen port was taken and "Use a free port if this one is taken" picked [port] instead. */
    data class Listening(val port: Int, val fellBack: Boolean) : ServerState

    data class Failed(val message: String) : ServerState
}

/** A connected agent. [toolName] is the MCP `clientInfo.name` it sent when it initialized. */
data class AgentSession(val id: String, val toolName: String, val connectedAt: Instant, val lastCallAt: Instant?)

/**
 * The agent a set of tools is registered for. [sessionId] and [toolName] are known once the agent has initialized
 * (tools only run after that); [record] adds a line to the activity list under this agent's name.
 */
class AgentSessionContext internal constructor(
    private val activity: AgentActivity,
    private val clock: () -> Instant,
    /** At most [AgentServer.MAX_CALLS_PER_SESSION] calls, [AgentServer.MAX_WAITS_PER_SESSION] of them waits, at once. */
    internal val slots: CallSlots = CallSlots(AgentServer.MAX_CALLS_PER_SESSION, AgentServer.MAX_WAITS_PER_SESSION, AgentServer.CALL_QUEUE_MS),
) {
    @Volatile
    var sessionId: String? = null
        internal set

    /** The `clientInfo.name` the client sent with its first `initialize`; a later one never changes it. */
    @Volatile
    internal var clientName: String? = null

    /** Refused at initialize (too many tools): its tool calls are refused until it closes. */
    @Volatile
    internal var refused: Boolean = false

    /** The client's name made safe to show and log ([AgentLabels.clean]): no control characters, at most 40. */
    val toolName: String get() = nameOf(clientName)

    /** Tool calls running for this session; ended when the session closes (the client went away). */
    internal val calls: MutableSet<Job> = ConcurrentHashMap.newKeySet()

    internal fun cancelCalls() = calls.toList().forEach { it.cancel() }

    private val closeHooks = ArrayList<() -> Unit>()
    private var closed = false

    /**
     * Runs [block] once when this agent's session ends (its transport closed or the server stopped). Added after it
     * ended, it runs at once. A throwing block never stops the others.
     */
    fun onClose(block: () -> Unit) {
        val now = synchronized(closeHooks) { if (closed) true else { closeHooks += block; false } }
        if (now) runHook(block)
    }

    /** Ends the session's work: runs the [onClose] hooks (once, whichever of the close paths comes first). */
    internal fun runCloseHooks() {
        val hooks = synchronized(closeHooks) {
            if (closed) return
            closed = true
            closeHooks.toList().also { closeHooks.clear() }
        }
        hooks.forEach(::runHook)
    }

    private fun runHook(hook: () -> Unit) {
        try {
            hook()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.getLogger("scrcpyviewer.AgentSession").log(System.Logger.Level.WARNING, "Agent session close hook failed", e)
        }
    }

    /** Logs a call; [summary] must be short and never hold a secret or a body. */
    fun record(call: String, summary: String, refused: Boolean = false) =
        activity.record(ActivityEvent(clock(), toolName, call, summary, refused))

    companion object {
        const val UNKNOWN_TOOL = "Unknown tool"

        /** [clientName] as [toolName] shows it. */
        internal fun nameOf(clientName: String?): String =
            clientName?.let(AgentLabels::clean)?.takeIf { it.isNotBlank() } ?: UNKNOWN_TOOL
    }
}

/** Registers the MCP tools on each session's [Server]. Task 5 brings the real ones; [PingTools] stands in until then. */
fun interface AgentTools {
    fun register(server: Server, session: AgentSessionContext)

    /** The server stopped and every session ended: drop what the sessions left behind. Runs off the UI thread. */
    fun serverStopped() = Unit
}

/** A single `ping` tool that answers "pong": proves the connection and the key. */
object PingTools : AgentTools {
    override fun register(server: Server, session: AgentSessionContext) {
        server.addTool(name = "ping", description = "Checks that Scrcpy Vwr is reachable. Answers \"pong\".") {
            CallToolResult(content = listOf(TextContent(text = "pong")))
        }
    }
}

/**
 * The local MCP server agents (Claude Code, Codex, …) connect to: Streamable HTTP at `http://127.0.0.1:<port>/mcp`.
 *
 * Security: it binds `127.0.0.1` only, so other machines can't reach it. Every request passes, in this order, a
 * Host check (`127.0.0.1:<port>` or `localhost:<port>` only: DNS rebinding), an Origin check (any `Origin` header
 * means a browser page: refused), and the bearer key ([AccessKey.matches], constant time), before the MCP SDK sees
 * it. Refusals answer 403/401 with a short message and are logged in [activity] without anything the caller sent.
 *
 * [start]/[stop] run it now; [followSettings] keeps it in step with [settings] (on/off, port, fallback, key: any
 * change restarts it, which drops the sessions). Tool calls run on [toolDispatcher], never the UI thread.
 */
class AgentServer(
    private val settings: StateFlow<AgentSettings>,
    private val tools: AgentTools,
    private val activity: AgentActivity,
    private val appVersion: String,
    private val toolDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Instant = Instant::now,
    /** The tool names holding a watch list or an Ask me grant in a mirror window: they count toward [MAX_TOOL_NAMES]. */
    toolsInUse: () -> Set<String> = { emptySet() },
    /** How long a call past the per-session cap waits for a slot before [TOO_MANY]. */
    private val callQueueMs: Long = CALL_QUEUE_MS,
) {
    private val toolNames = ToolNames(MAX_TOOL_NAMES, toolsInUse)

    private val _state = MutableStateFlow<ServerState>(ServerState.Off)
    val state: StateFlow<ServerState> = _state.asStateFlow()

    private val _sessions = MutableStateFlow<List<AgentSession>>(emptyList())
    val sessions: StateFlow<List<AgentSession>> = _sessions.asStateFlow()

    private val lock = Mutex()

    /** Tool calls running now, across sessions; for tests. */
    internal val liveCalls = AtomicInteger()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The running engine and its per-session MCP servers; null while off. Written under [lock]; read from any thread. */
    @Volatile
    private var running: Running? = null

    private class Running(val engine: EmbeddedServer<*, *>, val servers: MutableSet<Server>) {
        /** The port actually listened on; 0 until bound (the Host check refuses everything until then). */
        @Volatile
        var port: Int = 0
    }

    /** Listens with the current settings (even when they say off: callers decide). No-op while already listening. */
    suspend fun start() = lock.withLock {
        if (running == null) startLocked()
    }

    /** Ends every session and pending call and frees the port, bounded by [STOP_TIMEOUT_MS]. */
    suspend fun stop() = lock.withLock {
        stopLocked()
        _state.value = ServerState.Off
    }

    /** Ends every live session (their next request gets 404 and they reconnect); the server keeps listening. */
    fun disconnectAll() {
        val servers = running?.servers?.toList() ?: return
        scope.launch { servers.forEach { closeQuietly(it) } }
    }

    /** Starts, stops and restarts the server as [settings] change, on [scope], until [scope] ends. */
    fun followSettings(scope: CoroutineScope): Job = scope.launch {
        settings.map { Config(it.enabled, it.port, it.portFallback, it.key) }
            .distinctUntilChanged()
            .collect { config ->
                lock.withLock {
                    stopLocked()
                    if (config.enabled) startLocked() else _state.value = ServerState.Off
                }
            }
    }

    private data class Config(val enabled: Boolean, val port: Int, val fallback: Boolean, val key: String?)

    private suspend fun startLocked() = withContext(Dispatchers.IO) {
        val s = settings.value
        val wanted = s.port
        val taken = portTaken(wanted)
        if (taken && !s.portFallback) {
            _state.value = ServerState.Failed(portInUse(wanted))
            return@withContext
        }
        val first = if (taken) null else attempt { listen(wanted) }
        val run = first?.getOrNull()
        if (run != null) {
            running = run
            _state.value = ServerState.Listening(run.port, fellBack = false)
            return@withContext
        }
        val error = first?.exceptionOrNull()
        if (error != null && !error.isBindFailure()) {
            log.log(System.Logger.Level.WARNING, "Agent server didn't start on port $wanted", error)
            _state.value = ServerState.Failed(error.message ?: "The agent server didn't start.")
            return@withContext
        }
        if (!s.portFallback) {
            _state.value = ServerState.Failed(portInUse(wanted))
            return@withContext
        }
        // A stable fallback first (the next few ports, in order), so the tools' configs stay valid across restarts.
        for (port in fallbackPorts(wanted)) {
            if (portTaken(port)) continue
            val run = attempt { listen(port) }.getOrNull() ?: continue
            running = run
            _state.value = ServerState.Listening(run.port, fellBack = true)
            return@withContext
        }
        attempt { listen(0) }
            .onSuccess {
                running = it
                _state.value = ServerState.Listening(it.port, fellBack = true)
            }
            .onFailure {
                log.log(System.Logger.Level.WARNING, "Agent server didn't start on a free port", it)
                _state.value = ServerState.Failed(it.message ?: "The agent server didn't start.")
            }
    }

    private suspend fun stopLocked() {
        val run = running ?: return
        running = null
        withContext(NonCancellable + Dispatchers.IO) {
            // The whole stop fits in STOP_BUDGET_MS, so app quit never waits on it longer (the process exit closes the
            // socket anyway). Closing the sessions first ends their pending calls and open streams, so the engine
            // stops at once.
            withTimeoutOrNull(STOP_BUDGET_MS) {
                withTimeoutOrNull(SESSIONS_CLOSE_MS) { run.servers.toList().forEach { closeQuietly(it) } }
                run.engine.stopSuspend(gracePeriodMillis = 0, timeoutMillis = STOP_TIMEOUT_MS)
            }
            _sessions.value = emptyList()
            toolNames.clear()
            runCatching { tools.serverStopped() }
        }
    }

    private suspend fun listen(port: Int): Running {
        val servers: MutableSet<Server> = ConcurrentHashMap.newKeySet()
        lateinit var run: Running
        val engine = embeddedServer(
            factory = CIO,
            environment = applicationEnvironment(),
            configure = {
                connector {
                    host = LOOPBACK
                    this.port = port
                }
                // Lets a restart re-bind its own port while old connections linger in TIME_WAIT. Not on Windows,
                // where SO_REUSEADDR would let us share a port another app holds.
                reuseAddress = !Os.isWindows
            },
        ) {
            guards { run.port }
            mcpStreamableHttp(
                path = "/mcp",
                // The SDK's own Host check stays on behind ours; our guard already refuses every Origin.
                enableDnsRebindingProtection = true,
                allowedHosts = listOf(LOOPBACK, "localhost"),
                maxSessions = MAX_SESSIONS,
            ) { sessionServer(servers) }
        }
        run = Running(engine, servers)
        try {
            engine.startSuspend(wait = false)
            run.port = engine.engine.resolvedConnectors().first().port
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                try {
                    engine.stopSuspend(0, STOP_TIMEOUT_MS)
                } catch (e: Exception) {
                    log.log(System.Logger.Level.DEBUG, "Stopping a half-started agent server failed", e)
                }
            }
            throw t
        }
        return run
    }

    /** Host, then Origin, then key: a request that fails one is answered here and never reaches MCP. */
    private fun Application.guards(port: () -> Int) {
        intercept(ApplicationCallPipeline.Plugins) {
            val headers = call.request.headers
            val p = port()
            val hosts = headers.getAll(HttpHeaders.Host).orEmpty()
            val hostOk = p != 0 && hosts.size == 1 &&
                (hosts[0].equals("$LOOPBACK:$p", ignoreCase = true) || hosts[0].equals("localhost:$p", ignoreCase = true))
            val refusal = when {
                !hostOk -> Refusal(HttpStatusCode.Forbidden, "Forbidden", "Refused (wrong host)")
                headers.contains(HttpHeaders.Origin) -> Refusal(HttpStatusCode.Forbidden, "Forbidden", "Refused (browser page)")
                !AccessKey.matches(settings.value.key.orEmpty(), headers[HttpHeaders.Authorization]) ->
                    Refusal(HttpStatusCode.Unauthorized, "Unauthorized", "Refused (wrong key)")
                else -> null
            } ?: return@intercept
            activity.record(ActivityEvent(clock(), tool = null, call = "connect", summary = refusal.summary, refused = true))
            if (refusal.status == HttpStatusCode.Unauthorized) call.response.header(HttpHeaders.WWWAuthenticate, "Bearer")
            call.respondText(refusal.message, status = refusal.status)
            finish()
        }
    }

    private class Refusal(val status: HttpStatusCode, val message: String, val summary: String)

    /** A new MCP server for one agent session, with the tools registered for it and its lifecycle tracked. */
    private fun sessionServer(servers: MutableSet<Server>): Server {
        val context = AgentSessionContext(activity, clock, CallSlots(MAX_CALLS_PER_SESSION, MAX_WAITS_PER_SESSION, callQueueMs))
        val server = Server(
            serverInfo = Implementation(name = SERVER_NAME, version = appVersion),
            options = ServerOptions(capabilities = ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = false))),
            instructions = INSTRUCTIONS,
        )
        tools.register(server, context)
        wrapTools(server, context)
        servers += server
        server.onConnect {
            val session = server.sessions.values.firstOrNull() ?: return@onConnect
            context.sessionId = session.sessionId
            guardInitialize(server, session, context)
            session.onInitialized {
                // Only when initialize wasn't hooked; never null after this, so tool calls run ("" shows Unknown tool).
                if (context.clientName == null && !context.refused) context.clientName = session.clientVersion?.name.orEmpty()
                val entry = AgentSession(session.sessionId, context.toolName, clock(), lastCallAt = null)
                _sessions.update { list -> list.filterNot { it.id == entry.id } + entry }
            }
            session.onClose {
                // A pending wait or Ask me prompt ends with its client; the prompt is withdrawn.
                context.cancelCalls()
                context.runCloseHooks()
                toolNames.release(context)
                servers -= server
                _sessions.update { list -> list.filterNot { it.id == session.sessionId } }
            }
        }
        server.onClose {
            context.cancelCalls()
            context.runCloseHooks()
            toolNames.release(context)
            servers -= server
        }
        return server
    }

    /**
     * Fixes the session's tool name at its first `initialize` (a later one, or a changed `clientInfo`, never renames
     * it) and refuses a name past [MAX_TOOL_NAMES] with [TOO_MANY_TOOLS]; a refused session is closed.
     */
    private fun guardInitialize(server: Server, session: ServerSession, context: AgentSessionContext) {
        val original = session.requestHandlers[Method.Defined.Initialize.value]
        if (original == null) {
            // The SDK changed how it registers initialize: names still come from onInitialized, but nothing caps them.
            log.log(
                System.Logger.Level.WARNING,
                "Couldn't hook the MCP initialize handler; the limit of $MAX_TOOL_NAMES AI tools is off for this session",
            )
            return
        }
        session.setRequestHandler<InitializeRequest>(Method.Defined.Initialize) { request, extra ->
            if (context.clientName == null) {
                val raw = request.clientInfo.name
                if (!toolNames.claim(context, AgentSessionContext.nameOf(raw))) {
                    context.refused = true
                    activity.record(ActivityEvent(clock(), tool = null, call = "connect", summary = "Refused (too many tools)", refused = true))
                    // After the refusal has gone out, so the client reads the words rather than a dropped connection.
                    scope.launch {
                        delay(REFUSED_CLOSE_MS)
                        closeQuietly(server)
                    }
                    throw McpException(RPCError.ErrorCode.INVALID_REQUEST, TOO_MANY_TOOLS)
                }
                context.clientName = raw
            }
            original(request.toJSON(), extra)
        }
    }

    /**
     * Every tool call: off the UI thread on [toolDispatcher], and stamped as the session's last call. A session runs at
     * most [MAX_CALLS_PER_SESSION] calls and [MAX_WAITS_PER_SESSION] waits at once (more wait in turn for a slot up to
     * [callQueueMs], then are refused with [TOO_MANY]), and one `save_har` runs at a time across sessions (the others
     * queue): a misbehaving agent can't flood the app.
     */
    private fun wrapTools(server: Server, context: AgentSessionContext) {
        server.tools.values.forEach { registered ->
            val name = registered.tool.name
            val isWait = name in WAIT_TOOLS
            server.removeTool(name)
            server.addTool(registered.tool) { request ->
                val id = context.sessionId
                val now = clock()
                // No name yet: a session refused at initialize (closing in a moment) or one that never initialized.
                if (context.clientName == null || context.refused) {
                    return@addTool CallToolResult(content = listOf(TextContent(text = TOO_MANY_TOOLS)), isError = true)
                }
                _sessions.update { list -> list.map { if (it.id == id) it.copy(lastCallAt = now) else it } }
                withContext(toolDispatcher) {
                    // Registered before queueing, so a call waiting for a slot ends when its client goes away.
                    val job = coroutineContext[Job]
                    if (job != null) context.calls += job
                    try {
                        context.slots.run(isWait, refused = { tooMany(context, name) }) {
                            liveCalls.incrementAndGet()
                            try {
                                if (name == HAR_TOOL) harLock.withLock { registered.handler(this@addTool, request) }
                                else registered.handler(this@addTool, request)
                            } finally {
                                liveCalls.decrementAndGet()
                            }
                        }
                    } finally {
                        if (job != null) context.calls -= job
                    }
                }
            }
        }
    }

    /** One `save_har` at a time: each can build a large file in memory. */
    private val harLock = Mutex()

    private fun tooMany(context: AgentSessionContext, call: String): CallToolResult {
        context.record(call, "too many calls at once", refused = true)
        return CallToolResult(content = listOf(TextContent(text = TOO_MANY)), isError = true)
    }

    private suspend fun closeQuietly(server: Server) {
        try {
            server.close()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.log(System.Logger.Level.DEBUG, "Closing an agent session failed", e)
        }
    }

    /**
     * True when another app listens on [port]: checked on loopback and on the wildcard address, since on macOS a
     * reuse-address bind to 127.0.0.1 would otherwise succeed beside an app listening on 0.0.0.0.
     */
    private fun portTaken(port: Int): Boolean = listOf(LOOPBACK, "0.0.0.0").any { address ->
        try {
            ServerSocket().use {
                it.reuseAddress = !Os.isWindows
                it.bind(InetSocketAddress(InetAddress.getByName(address), port))
            }
            false
        } catch (_: BindException) {
            true
        } catch (_: Exception) {
            false
        }
    }

    /** [runCatching] that lets cancellation through. */
    private inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun Throwable.isBindFailure(): Boolean =
        generateSequence(this) { it.cause }.any { it is BindException || it.message?.contains("Address already in use") == true }

    companion object {
        const val SERVER_NAME = "scrcpy-vwr"
        const val LOOPBACK = "127.0.0.1"

        /** The engine force-closes what is left after this. */
        const val STOP_TIMEOUT_MS = 1_500L

        /** Longest closing the sessions may take before the engine stops anyway. */
        const val SESSIONS_CLOSE_MS = 1_000L

        /** Longest a whole stop takes (sessions, then engine): under app quit's 3 s. */
        const val STOP_BUDGET_MS = 2_500L
        const val MAX_SESSIONS = 32

        /** Calls one session may run at once; more wait for a slot up to [CALL_QUEUE_MS], then get [TOO_MANY]. */
        const val MAX_CALLS_PER_SESSION = 4

        /** `wait_for_request` calls one session may run at once. */
        const val MAX_WAITS_PER_SESSION = 2

        /** How long a call past the cap waits for a free slot. */
        const val CALL_QUEUE_MS = 10_000L

        /** Distinct tool names one server run serves ([ToolNames]); a new one past this gets [TOO_MANY_TOOLS]. */
        const val MAX_TOOL_NAMES = 8
        const val TOO_MANY_TOOLS = "Too many different AI tools are connected. Disconnect one in Scrcpy Vwr Settings › AI."

        /** How long a refused session stays open, so its refusal reaches the client first. */
        const val REFUSED_CLOSE_MS = 2_000L

        const val WAIT_TOOL = "wait_for_request"

        /** Tools that wait for something on the phone: they take wait slots, not call slots. */
        val WAIT_TOOLS: Set<String> = setOf(WAIT_TOOL, "logcat_wait_for")
        const val HAR_TOOL = "save_har"
        const val TOO_MANY = "Too many calls at once; try again when one of your calls finishes."

        /** How many ports after the chosen one a taken port falls back to, in order, before any free port. */
        const val FALLBACK_SPAN = 10

        /** The ports tried, in order, when [wanted] is taken: wanted+1 to wanted+[FALLBACK_SPAN], within range. */
        fun fallbackPorts(wanted: Int): List<Int> = (wanted + 1..wanted + FALLBACK_SPAN).filter { it <= 65_535 }

        fun portInUse(port: Int) = "Port $port is in use by another app. Pick another port."

        val INSTRUCTIONS = """
            Scrcpy Vwr mirrors Android phones on this computer and captures their network traffic (HTTP, websockets,
            MQTT, DNS, raw TCP/UDP). Start with list_devices. Capture needs the phone's mirror window open in
            Scrcpy Vwr and its companion app (Scrcpy Vwr Capture) installed; if either is missing, tell the user what
            to do. Never install, update or uninstall the companion yourself (no adb install): ask the user to press
            Install or Update in the mirror window's Network tab.
            Every tool but list_devices and ping has a switch in the user's Settings › AI; a refused call names the
            switch to ask the user for. list_devices shows the switches that are on (capabilities). Each tool that
            changes something (start_capture, set_apps, set_mode and the phone changes below) is Off, Ask or Allow:
            Ask prompts the user on the first call and waits up to 60 s (if they say no, don't retry for a minute);
            Allow needs no prompt. Your apps go into your own watch list; the user's
            views never change, and your stop only lets go of your apps. Watching every app (mode "all") needs its own
            switch. Secrets in headers and query strings are masked unless the user turned that off.
            Network conditions: set_network_conditions slows a phone's captured traffic down (slow_3g, fast_3g,
            lossy_wifi, custom), or cuts it off (offline; scope whole_phone also turns off Wi-Fi and mobile data, USB
            only, its own switch), to test an app on a bad network; it needs capture running and answers the previous
            condition. clear_network_conditions puts it back to normal. Your condition ends with your session.
            Requests carry addedMs: the time the condition added.
            Phone tools work on any attached phone, mirror window or not; leave serial out when only one phone has a
            mirror window open, or only one is attached:
            - Logs and bug reports: logcat_query searches the log, logcat_wait_for waits for a new line;
              bugreport_start takes a bug report, bugreport_status follows it, bugreport_summary reads it.
            - Screen: ui_tree reads the text, buttons and layout on screen; screenshot returns a picture of it;
              recording_start records the phone's session (a window or background session; it never asks first),
              recording_stop saves the video. To record the phone while you test it, call recording_start before and
              recording_stop after. Recordings stop on their own after a time limit.
            - Inspect: check_accessibility checks the screen for missing labels, small touch targets and low
              contrast, and its issues also show in the user's Inspect tab; performance_stats measures the app in
              front for a few seconds (fps, janky frames, worst frame, CPU, memory).
            - Apps: list_apps lists installed packages, app_info reads one app's version and permissions;
              list_databases lists an app's SQLite databases, db_query runs one read-only SELECT on a copy of one
              (a debuggable app, or any app once the user grants root in the mirror window's Data tab).
            - Files: list_dir lists a folder on the phone, pull_file copies one file to Downloads/Scrcpy Vwr/agent
              on this computer.
            - Device: device_state reads battery, network, language, display and animation settings.
            - Quick actions: list_actions lists the quick actions the user made.
            - Macros: list_macros lists the user's recorded macros, each step summarized (typed text is hidden;
              textLeftOut names steps that need text). play_macro plays one on a phone (it needs a session, see
              Sessions) and answers each step's result.
            - Repro: save_repro saves a repro of a phone's mirror window (screen video, taps, log, requests, a
              screenshot; typed text is always hidden) and answers the file. It needs the phone's mirror window open.
            - Emulators (no serial, no session; each change has its own switch and asks in Scrcpy Vwr's main window):
              list_emulators lists the emulators on this computer and how far each is, list_android_versions the Android
              versions to create one on. create_emulator makes one and can download its version first: follow that with
              list_emulators. start_emulator starts one with no window: follow it with list_emulators until it is
              running, then use its serial with the phone tools and start_session. stop_emulator stops one,
              delete_emulator deletes one with its data. Only the user can accept Google's licenses, install or update
              the Android Emulator, wipe an emulator, or delete an Android version, all in Scrcpy Vwr.
            - Sessions: the changes below and recording_start need a session on the phone, its mirror window or a
              background session with no window; list_devices shows each phone's session (window, background, or
              none) and the user's sessionMode. Before one of them on a phone with no session: under sessionMode
              ask, ask the user in the chat "background or a window?", then call start_session with window false or
              true; under window or background, call start_session without asking (the setting decides). A background session
              waits for the user's answer on a system notification when the tool is at Ask. stop_session ends a background
              session you started; never a mirror window, the user closes those.
            - Change the phone (each has its own switch; all need a session, see Sessions): tap, swipe, type_text
              and press_key drive the screen (tap can find a button by its text; read ui_tree first); launch_app,
              stop_app, clear_app_data (erases the app's data), set_permission and open_link control apps;
              push_file copies a file to the phone (local files only from the user's home folder, outside hidden
              folders); set_device_setting changes dark mode, font size, animations, stay awake or show taps (it
              answers the previous value to pass back to undo; locale is refused); run_action runs a quick action
              (one that asks to confirm, or one an agent made or changed, asks the user every time; values are
              filled quoted and refused for commands that evaluate text); logcat_clear empties the log;
              post_notification posts a test notification (it shows as Shell, Android 10+), send_broadcast sends
              am broadcast with an action, an optional receiver component and typed extras, and start_activity starts
              an activity (component, or package for its launcher activity) with an action, data, flags and extras and
              answers the launch time. Each answers the command it ran; what they send shows in the Send tab's Recent.
            Changing the phone follows each tool's setting in Settings › AI, Off, Ask or Allow: Off refuses it; Ask
            prompts the user on the first change, in the mirror window or on a notification for a background session,
            and waits up to 60 s (if they say no, don't retry for a minute), and the user's yes covers every tool
            that isn't Off until that window closes (or the background session ends) or you stay disconnected for
            30 s; Allow needs no prompt. Other Phone tools never change the phone
            (bugreport_start does start a bug report).
            Use these tools rather than adb while Scrcpy Vwr is connected.
        """.trimIndent()

        private val log = System.getLogger("scrcpyviewer.AgentServer")
    }
}
