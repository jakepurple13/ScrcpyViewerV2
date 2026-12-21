package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.relayTokenMatches
import com.programmersbox.scrcpyviewer.capture.protocol.newRelayToken
import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.capture.protocol.CONTROL_SOCKET
import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage
import com.programmersbox.scrcpyviewer.capture.protocol.HEARTBEAT_MS
import com.programmersbox.scrcpyviewer.capture.protocol.HEARTBEAT_TIMEOUT_MS
import com.programmersbox.scrcpyviewer.capture.protocol.RELAY_UPSTREAM_PORT
import com.programmersbox.scrcpyviewer.capture.protocol.UnsupportedRelayVersionException
import com.programmersbox.scrcpyviewer.capture.protocol.readControl
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.protocol.companionVersionCode
import com.programmersbox.scrcpyviewer.capture.protocol.RelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHandshake
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeaderV3
import com.programmersbox.scrcpyviewer.capture.protocol.StatusReason
import com.programmersbox.scrcpyviewer.capture.protocol.readRelayHandshake
import com.programmersbox.scrcpyviewer.capture.protocol.writeRelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.writeControl
import com.programmersbox.scrcpyviewer.database.SuStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** How the phone gives root for the system CA install: none, an adb root shell, or `su`. */
sealed interface RootAccess {
    data object None : RootAccess
    data object AdbRoot : RootAccess
    data class Su(val style: SuStyle) : RootAccess
}

sealed interface SessionState {
    /** Not capturing. [reason] says why when capture ended on its own (the phone went away). */
    data class Off(val reason: String? = null) : SessionState
    data object Starting : SessionState
    data class Watching(val packages: Set<String>) : SessionState

    /** The user pressed Stop in the companion's notification or screen, or another VPN took over. */
    data object StoppedOnPhone : SessionState
    data class Failed(val message: String) : SessionState
}

/** What the Network tab's controller drives: [CaptureSession] in the app, a fake in tests. */
interface CaptureControl {
    val state: StateFlow<SessionState>

    /** True while our CA is a system certificate on the phone (rooted phones), so every app's HTTPS is readable. */
    val rootCaInstalled: StateFlow<Boolean>

    /** Relayed connections closed before the proxy because they came from apps nobody watches; counts up for good. */
    val refused: StateFlow<Int>

    /**
     * How this run's companion's release differs from this app's, by its Hello on the adb-only control socket; null
     * when they match. The Network tab then asks to update one or the other. Never set from a relay header: any app
     * on the phone can reach the relay. Cleared at each start.
     */
    val companionMismatch: StateFlow<CompanionMismatch?>

    /**
     * False once the phone said it can't run the full tunnel (no supported ABI): All apps is then unavailable and
     * picked apps go through the phase-1 proxy. True until the phone says otherwise.
     */
    val tunnelAvailable: StateFlow<Boolean>

    /**
     * The phone's Private DNS mode from its last status: "off", "automatic", "strict:<host>", or null when unknown
     * (not started yet, or a companion that doesn't say). Cleared at each start.
     */
    val privateDns: StateFlow<String?>

    /** Starts watching [packages] ([CaptureMode.Picked]) or every app ([CaptureMode.All]). */
    suspend fun start(
        packages: Set<String>,
        computerName: String,
        root: RootAccess = RootAccess.None,
        mode: CaptureMode = CaptureMode.Picked,
    )

    fun setPackages(packages: Set<String>)

    /**
     * Switches the running capture to [mode]: the phone re-establishes its VPN once [mode] stops changing for a
     * moment. Ignored when not running or already in [mode].
     */
    fun setMode(mode: CaptureMode)

    suspend fun stop()

    /** Intercepts every host again that was being passed through (the user cleared the capture). */
    fun forgetPassThrough() {}
}

/**
 * Capture on one phone: sets it up, runs the relay server the companion forwards app connections to, and drives
 * the companion over its control socket (design 5.2).
 *
 * [start] runs: VPN consent, the CA file for the companion's "Save certificate", the system CA when rooted, `adb reverse
 * tcp:8898` to the relay server, `adb forward` to the control socket, the companion's StartActivity, then `Start`.
 * While watching, a heartbeat goes out every second; a phone silent for [heartbeatTimeoutMs], or a closed control
 * connection, ends the session as [SessionState.Off] with a reason, as does the phone going Idle on its own. A phone
 * that never reports Watching within [startAckMs] of `Start` fails the run. Every relayed connection is handed to a
 * [CaptureProxy] made for this run, whose exchanges go to [onExchange]; ending a run closes that proxy, so its open
 * exchanges end with the error "Interrupted".
 *
 * The relay server listens behind `adb reverse`, which every app on the phone can reach. A relayed connection is
 * served only when its header carries the run's token (sent to the companion in `Start` over the adb-only control
 * socket) and its uid is a watched package's; others are closed before the proxy sees them, logged and counted in
 * [refused]. A header of another relay version is closed and logged; it can't flag the companion (any app could send
 * one): only the companion's Hello sets [companionMismatch]. Refusal log lines are coalesced
 * ([RefusalLog]); the count stays exact.
 *
 * Full-tunnel flows (relay header v3) go to a [FlowRouter] instead of the proxy, after the same token check and
 * [tunnelUidAllowed]; every v3 header gets one [RelayAck] byte.
 */
class CaptureSession(
    private val serial: String,
    private val adb: AdbClient,
    private val setup: PhoneSetup,
    /** The capture CA, built (or read from disk) on first use, off the UI thread, when a run starts. */
    private val caProvider: () -> CertAuthority,
    private val scope: CoroutineScope,
    private val onExchange: (Exchange) -> Unit,
    private val debounceMs: Long = 500,
    private val controlConnectMs: Long = 5_000,
    private val heartbeatTimeoutMs: Long = HEARTBEAT_TIMEOUT_MS.toLong(),
    /** How long after `Start` the phone has to report Watching before the run fails. */
    private val startAckMs: Long = START_ACK_MS,
    /** How long `adb reverse` and `adb forward` may take before the start fails (a half-dead adb hangs them). */
    private val adbSetupMs: Long = ADB_SETUP_MS,
    /** Which origin addresses the proxy refuses; by default anything on this computer. */
    private val upstreamPolicy: UpstreamPolicy = UpstreamPolicy.ThisComputer,
    /** "Let emulator apps reach this computer": on emulator serials, full-tunnel flows to 10.0.2.2 reach loopback. */
    private val emulatorHostAccess: () -> Boolean = { false },
    /** "Block QUIC", read at each [start]. */
    private val blockQuic: () -> Boolean = { true },
    /** Whether this computer has a global IPv6 route, read once at each [start]. */
    private val ipv6Upstream: () -> Boolean = { false },
    /** Where refusal log lines go (coalesced by [RefusalLog]); tests read them. */
    refusalSink: (String) -> Unit = { log.log(System.Logger.Level.INFO, it) },
    /** The phone's network condition, kept by its mirror window across runs; every run's relay shapes through it. */
    private val shaper: Shaper = Shaper(),
) : CaptureControl {
    @Volatile
    private var caLoaded: CertAuthority? = null
    private val ca: CertAuthority get() = caLoaded ?: caProvider().also { caLoaded = it }

    private val _state = MutableStateFlow<SessionState>(SessionState.Off())
    override val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _packageUids = MutableStateFlow<Map<Int, List<String>>>(emptyMap())

    /** Installed packages by uid, read at each [start], for naming the app behind an exchange's uid. */
    val packageUids: StateFlow<Map<Int, List<String>>> = _packageUids.asStateFlow()

    private val _rootCaInstalled = MutableStateFlow(false)

    override val rootCaInstalled: StateFlow<Boolean> = _rootCaInstalled.asStateFlow()

    private val _refused = MutableStateFlow(0)
    override val refused: StateFlow<Int> = _refused.asStateFlow()

    private val _companionMismatch = MutableStateFlow<CompanionMismatch?>(null)
    override val companionMismatch: StateFlow<CompanionMismatch?> = _companionMismatch.asStateFlow()

    /** At most one log line a second per refusal reason: an app retrying in a loop can't flood the log. */
    private val refusalLog = RefusalLog(sink = refusalSink)

    private val _tunnelAvailable = MutableStateFlow(true)
    override val tunnelAvailable: StateFlow<Boolean> = _tunnelAvailable.asStateFlow()

    private val _privateDns = MutableStateFlow<String?>(null)
    override val privateDns: StateFlow<String?> = _privateDns.asStateFlow()

    private val lock = Mutex()

    /** One counter for every run, so an exchange id is never reused on this phone (the views key rows by it). */
    private val exchangeIds = java.util.concurrent.atomic.AtomicLong()

    /** The last Start seq any run of this session sent; the next run's seqs start above it. */
    private val lastStartSeq = java.util.concurrent.atomic.AtomicLong()

    @Volatile
    private var run: Run? = null

    /** The local relay server's port while a run is up. */
    val relayPort: Int? get() = run?.relay?.localPort

    private inner class Run(
        val root: RootAccess,
        @Volatile var packages: Set<String>,
        /**
         * Which apps the phone tunnels, as last sent to it. In [CaptureMode.All] every uid's full-tunnel flow is
         * served ([tunnelUidAllowed]); proxy-relay (v2) connections keep the picked-apps rule either way.
         */
        @Volatile var mode: CaptureMode,
        val computerName: String,
    ) {
        val job = SupervisorJob(this@CaptureSession.scope.coroutineContext[Job])
        val scope = CoroutineScope(this@CaptureSession.scope.coroutineContext + job)
        val ending = AtomicBoolean(false)
        val handoff: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()

        /** The mode [setMode] asked for last; sent once it stops changing for [debounceMs]. */
        @Volatile var wantedMode: CaptureMode = mode

        /** The mode the phone's VPN may be set up for: see [PhoneModeTracker]. */
        val phoneMode = PhoneModeTracker()

        /**
         * The last [ControlMessage.Start.seq] sent. Guarded by the run's lock. It starts from the clock (and past any
         * earlier run's), so a run's seqs are always above an earlier run's, even one of an earlier app launch: a
         * phone still watching under an old run's seq never confirms this run's Starts.
         */
        var startSeq = maxOf(System.currentTimeMillis(), lastStartSeq.get())
        var modeDebounce: Job? = null

        /**
         * True once setup sent this run's first Start. A mode switch's Start waits for it, so it never goes out first
         * with default settings ([blockQuic], [ipv6Upstream] not read yet). Guarded by the run's lock.
         */
        var startSent = false

        /** Read at the start, so a mode switch's Start says the same. */
        var blockQuic = true
        var ipv6Upstream = false

        /** Proves a relayed connection came from the companion: it got this in Start. */
        val token: String = newRelayToken()
        var proxy: CaptureProxy? = null
        var relay: ServerSocket? = null
        var reversed = false
        var controlPort: Int? = null
        var control: Socket? = null
        var rootCaTried = false
        var debounce: Job? = null

        @Volatile
        var lastHeard = System.currentTimeMillis()

        /** True once the phone reported Watching for this run. */
        @Volatile
        var acked = false

        fun send(m: ControlMessage) {
            val socket = control ?: throw IOException("not connected")
            synchronized(this) { writeControl(socket.getOutputStream(), m) }
        }
    }

    /** Starts watching [packages] in [mode]; a run already up is stopped first. Failures end as [SessionState.Failed]. */
    override suspend fun start(packages: Set<String>, computerName: String, root: RootAccess, mode: CaptureMode) {
        lock.withLock {
            run?.let { teardown(it, SessionState.Off(), sendStop = true) }
            _state.value = SessionState.Starting
            _companionMismatch.value = null
            _privateDns.value = null
            val r = Run(root, packages, mode, computerName)
            run = r
            try {
                setUp(r)
            } catch (e: CancellationException) {
                withContext(NonCancellable) { teardown(r, SessionState.Off(), sendStop = false) }
                throw e
            } catch (e: Exception) {
                teardown(r, SessionState.Failed(e.message ?: e.toString()), sendStop = true)
            }
        }
    }

    private suspend fun setUp(r: Run) {
        // Built (or read) here, off the UI thread; a CA that can't load fails this start, not the mirror window.
        withContext(Dispatchers.IO) { ca }
        attempt { setup.packageUids() }?.let { _packageUids.value = it }
        setup.grantVpn()
        pushCaFile()
        val su = r.root.su
        if (r.root != RootAccess.None) {
            r.rootCaTried = true
            // Without it capture still works: HTTPS is decrypted only for apps that trust user CAs.
            _rootCaInstalled.value = attempt { setup.installRootCa(ca.caPem(), ca.caHashName(), su) } != null
        }
        val proxy = CaptureProxy(ca, r.scope, onExchange, ids = exchangeIds, upstreamPolicy = upstreamPolicy, shaper = shaper).also { r.proxy = it }
        val relay = withContext(Dispatchers.IO) { ServerSocket(0, 50, LOOPBACK) }.also { r.relay = it }
        val router = FlowRouter(proxy, serial, emulatorHostAccessFor(serial, emulatorHostAccess()))
        thread(isDaemon = true, name = "capture-relay-$serial") { acceptLoop(r, relay, proxy, router) }
        adbOk("reverse", "tcp:$RELAY_UPSTREAM_PORT", "tcp:${relay.localPort}")
        r.reversed = true
        val forward = adbOk("forward", "tcp:0", "localabstract:$CONTROL_SOCKET")
        r.controlPort = forward.stdout.trim().lines().firstOrNull()?.trim()?.toIntOrNull()
            ?: throw IOException("adb forward gave no port: ${forward.stdout.trim()}")
        setup.launchCompanion()
        r.control = connectControl(r.controlPort!!)
        r.blockQuic = blockQuic()
        r.ipv6Upstream = ipv6Upstream()
        // The latest set and mode: a setPackages or setMode during setup is carried here rather than sent later.
        withContext(Dispatchers.IO) {
            synchronized(r) {
                r.mode = r.wantedMode
                r.send(startMessage(r))
                r.startSent = true
            }
        }
        r.lastHeard = System.currentTimeMillis()
        r.scope.launch(Dispatchers.IO) { readLoop(r) }
        r.scope.launch { heartbeats(r) }
        r.scope.launch {
            delay(startAckMs)
            if (!r.acked) end(r, SessionState.Failed(NO_ANSWER), sendStop = true)
        }
    }

    /** Sends the new watched set once [packages] stop changing for [debounceMs]. Ignored when not running. */
    override fun setPackages(packages: Set<String>) {
        val r = run ?: return
        r.packages = packages
        // A package installed since the start has a uid the relay doesn't know yet: read them again.
        val known = _packageUids.value.values.flatten().toSet()
        if (known.isNotEmpty() && packages.any { it !in known }) {
            r.scope.launch { attempt { setup.packageUids() }?.let { _packageUids.value = it } }
        }
        synchronized(r) {
            r.debounce?.cancel()
            r.debounce = r.scope.launch {
                delay(debounceMs)
                if (r.control == null) return@launch // still starting: Start sends r.packages
                withContext(Dispatchers.IO) {
                    try {
                        r.send(ControlMessage.Update(packages.toList()))
                    } catch (_: IOException) {
                        // The read loop sees the dead connection and ends the run.
                    }
                }
            }
        }
    }

    override fun setMode(mode: CaptureMode) {
        val r = run ?: return
        synchronized(r) {
            r.wantedMode = mode
            r.modeDebounce?.cancel()
            r.modeDebounce = r.scope.launch {
                delay(debounceMs)
                withContext(Dispatchers.IO) { sendModeStart(r) }
            }
        }
    }

    /**
     * Sends [r]'s wanted mode as a new Start when it differs from the one last sent. Before setup's first Start nothing
     * goes out: that Start carries [Run.wantedMode].
     */
    private fun sendModeStart(r: Run) {
        synchronized(r) {
            if (!r.startSent || r.wantedMode == r.mode) return
            r.mode = r.wantedMode
            try {
                // Start, not Update: the phone re-establishes its VPN for the new mode, keeping this run's token.
                r.send(startMessage(r))
            } catch (_: IOException) {
                // The read loop sees the dead connection and ends the run.
            }
        }
    }

    /**
     * The next Start for [r], with a new seq. Call under the run's lock, right before sending: the phone mode counts it
     * as in flight from here, since a flow of an All window can reach the relay before the phone confirms it.
     */
    private fun startMessage(r: Run): ControlMessage.Start {
        val seq = ++r.startSeq
        lastStartSeq.accumulateAndGet(seq, ::maxOf)
        r.phoneMode.sent(r.mode, seq)
        return ControlMessage.Start(
            r.packages.toList(), r.computerName, r.token, mode = r.mode, blockQuic = r.blockQuic,
            ipv6Upstream = r.ipv6Upstream, seq = seq,
        )
    }

    override fun forgetPassThrough() {
        run?.proxy?.forgetPassThrough()
    }

    /** Sends `Stop`, removes the system CA and the adb tunnels, and goes [SessionState.Off]. */
    override suspend fun stop() {
        lock.withLock {
            val r = run ?: return
            teardown(r, SessionState.Off(), sendStop = true)
        }
    }

    private fun acceptLoop(r: Run, server: ServerSocket, proxy: CaptureProxy, router: FlowRouter) {
        while (true) {
            val socket = try {
                server.accept()
            } catch (_: IOException) {
                return
            }
            try {
                r.handoff.execute {
                    try {
                        socket.soTimeout = RELAY_HEADER_TIMEOUT_MS
                        val header = when (val h = readRelayHandshake(socket.getInputStream())) {
                            is RelayHandshake.V2 -> h.header
                            is RelayHandshake.V3 -> return@execute tunnelFlow(r, h.header, socket, router)
                        }
                        val refusal = when {
                            !relayTokenMatches(r.token, header.token) ->
                                if (header.token.isEmpty()) "no relay token" else "a wrong relay token"
                            !relayUidAllowed(header.uid, r.packages, _packageUids.value) ->
                                if (header.uid < 0) "an unknown app" else "unwatched uid ${header.uid}"
                            else -> null
                        }
                        if (refusal == null) {
                            proxy.handle(header, socket)
                        } else {
                            // Only the reason: never traffic content.
                            refusalLog.refused("Refused a relayed connection: $refusal")
                            _refused.update { it + 1 }
                            socket.close()
                        }
                    } catch (e: UnsupportedRelayVersionException) {
                        // Unauthenticated: an old companion or any app writing a version byte. The Hello decides.
                        // One reason for every version byte, so cycling them can't get past the coalescing.
                        refusalLog.refused(UNSUPPORTED_RELAY_REFUSAL)
                        runCatching { socket.close() }
                    } catch (_: Exception) {
                        runCatching { socket.close() }
                    }
                }
            } catch (_: Exception) {
                runCatching { socket.close() }
            }
        }
    }

    /**
     * A full-tunnel flow (relay header v3). The run's token is checked first, in constant time, before anything in the
     * header is acted on; then the uid ([tunnelUidAllowed]: -1 is kept, tagged with its reason). A refusal answers
     * [RelayAck.Refused], is counted in [refused] and closes; an accepted flow goes to [router], which acks it.
     */
    private fun tunnelFlow(r: Run, header: RelayHeaderV3, socket: Socket, router: FlowRouter) {
        val refusal = when {
            !relayTokenMatches(r.token, header.token) -> if (header.token.isEmpty()) "no relay token" else "a wrong relay token"
            !tunnelUidAllowed(header.uid, r.mode, r.packages, _packageUids.value) -> "unwatched uid ${header.uid}"
            else -> null
        }
        if (refusal == null) return router.route(header, socket, anyApp = mayBeAnyApp(r.mode, r.wantedMode, r.phoneMode.mode))
        // Only the reason: never traffic content or the destination.
        refusalLog.refused("Refused a tunneled connection: $refusal")
        _refused.update { it + 1 }
        runCatching { writeRelayAck(socket.getOutputStream(), RelayAck.Refused) }
        runCatching { socket.close() }
    }

    private suspend fun readLoop(r: Run) {
        val input = r.control?.getInputStream() ?: return
        while (true) {
            val m = try {
                readControl(input)
            } catch (_: SerializationException) {
                continue
            } catch (_: IOException) {
                null
            }
            if (m == null) return lost(r, "Lost the connection to the phone")
            r.lastHeard = System.currentTimeMillis()
            when (m) {
                is ControlMessage.Status -> {
                    // Every status says it; an Error to an All apps Start comes with false.
                    _tunnelAvailable.value = m.tunnelAvailable
                    _privateDns.value = m.privateDns
                    if (m.state == "Watching") m.mode?.let { r.phoneMode.confirmed(it, m.seq) }
                    if (m.state == "Error") r.phoneMode.refused()
                    when (m.state) {
                        "Watching" -> if (!r.ending.get()) {
                            r.acked = true
                            _state.value = SessionState.Watching(m.packages.toSet())
                        }
                        // The companion reports Idle after Hello, which can arrive after Start went out; only an Idle
                        // once it watched means it stopped. Before that, the [startAckMs] timeout ends a stuck start.
                        "Idle" -> if (r.acked) end(r, SessionState.Off(PHONE_STOPPED), sendStop = false)
                        "NoConsent" -> end(r, SessionState.Failed(NO_CONSENT), sendStop = true)
                        "NotInstalled" -> end(r, SessionState.Failed(NOT_INSTALLED), sendStop = true)
                        "Error" -> if (r.mode == CaptureMode.All && !m.tunnelAvailable && !r.ending.get()) {
                            // All apps on a phone without the full tunnel: watch the picked apps instead, in this run.
                            // The controller sees tunnelAvailable go false and says so.
                            withContext(Dispatchers.IO) {
                                synchronized(r) { r.wantedMode = CaptureMode.Picked }
                                sendModeStart(r)
                            }
                        } else {
                            val why = when (m.reason) {
                                StatusReason.TUNNEL_STOP_TIMEOUT -> APP_STOPPED_TUNNEL_HUNG
                                StatusReason.TUNNEL_START_TIMEOUT -> TUNNEL_START_TIMEOUT
                                else -> "The capture app could not start its VPN"
                            }
                            end(r, SessionState.Failed(why), sendStop = true)
                        }
                        else -> Unit
                    }
                }
                ControlMessage.StoppedOnPhone -> end(r, SessionState.StoppedOnPhone, sendStop = false)
                else -> Unit
            }
        }
    }

    private suspend fun heartbeats(r: Run) {
        while (r.scope.isActive) {
            delay(HEARTBEAT_MS.toLong())
            if (System.currentTimeMillis() - r.lastHeard > heartbeatTimeoutMs) return lost(r, "The phone stopped responding")
            try {
                withContext(Dispatchers.IO) { r.send(ControlMessage.Heartbeat(System.currentTimeMillis())) }
            } catch (_: IOException) {
                return lost(r, "Lost the connection to the phone")
            }
        }
    }

    private fun lost(r: Run, reason: String) = end(r, SessionState.Off(reason), sendStop = false)

    /** Ends [r] from one of its own coroutines: the teardown runs outside the run's scope, which it cancels. */
    private fun end(r: Run, state: SessionState, sendStop: Boolean) {
        if (r.ending.get()) return
        _state.value = state
        scope.launch {
            lock.withLock { teardown(r, state, sendStop) }
        }
    }

    /** Undoes whatever [r] set up; runs once per run. Call under [lock]. */
    private suspend fun teardown(r: Run, state: SessionState, sendStop: Boolean) {
        if (!r.ending.compareAndSet(false, true)) return
        withContext(NonCancellable + Dispatchers.IO) {
            if (sendStop && r.control != null) runCatching { r.send(ControlMessage.Stop) }
            runCatching { r.control?.close() }
            runCatching { r.relay?.close() }
            r.proxy?.close()
            r.handoff.shutdownNow()
            r.job.cancel()
            refusalLog.flush()
            if (r.rootCaTried) {
                withTimeoutOrNull(CLEANUP_ROOT_MS) { runCatching { setup.removeRootCa(r.root.su) } }
                _rootCaInstalled.value = false
            }
            if (r.reversed) cleanupAdb("reverse", "--remove", "tcp:$RELAY_UPSTREAM_PORT")
            r.controlPort?.let { cleanupAdb("forward", "--remove", "tcp:$it") }
            if (run === r) run = null
            _state.value = state
        }
    }

    /** Pushes the CA where the companion's "Save certificate" reads it. Best effort: capture works without it. */
    private suspend fun pushCaFile() {
        val tmp = withContext(Dispatchers.IO) {
            Files.createTempFile("scrcpy-vwr-ca", ".crt").also { Files.writeString(it, ca.caPem()) }
        }
        try {
            attempt { adb.exec("-s", serial, "push", tmp.toString(), CA_DEVICE_PATH) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { Files.deleteIfExists(tmp) }
        }
    }

    /**
     * Connects to the control socket through the forward and waits for the companion's Hello. `adb forward` accepts
     * before the companion listens and then closes, so this retries until [controlConnectMs] runs out.
     */
    private suspend fun connectControl(port: Int): Socket = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + controlConnectMs
        var last: Exception? = null
        while (System.currentTimeMillis() < deadline) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(LOOPBACK, port), CONTROL_ATTEMPT_MS)
                socket.soTimeout = CONTROL_ATTEMPT_MS
                writeControl(socket.getOutputStream(), ControlMessage.Hello(APP_VERSION))
                while (true) {
                    val m = readControl(socket.getInputStream()) ?: throw IOException("closed before Hello")
                    if (m !is ControlMessage.Hello) continue
                    if (m.appVersion != APP_VERSION) {
                        log.log(System.Logger.Level.WARNING, "Capture companion is version ${m.appVersion}, this app $APP_VERSION")
                        _companionMismatch.value = companionMismatch(m.appVersion, APP_VERSION)
                    }
                    break
                }
                socket.soTimeout = 0
                return@withContext socket
            } catch (e: IOException) {
                last = e
            } catch (e: SerializationException) {
                last = e
            }
            runCatching { socket.close() }
            delay(CONTROL_RETRY_MS)
        }
        throw IOException("The capture app did not answer on the phone", last)
    }

    private suspend fun adbOk(vararg args: String): ProcessResult {
        val r = adb.execWithTimeout(adbSetupMs, "-s", serial, *args)
            ?: throw IOException("adb ${args.first()} didn't finish in ${adbSetupMs / 1000} s")
        if (r.exitCode != 0) throw IOException("adb ${args.first()} failed: ${(r.stderr.ifBlank { r.stdout }).trim()}")
        return r
    }

    private suspend fun cleanupAdb(vararg args: String) {
        runCatching { adb.execWithTimeout(CLEANUP_ADB_MS, "-s", serial, *args) }
    }

    /** [block]'s result, or null when it failed; cancellation still propagates. */
    private suspend fun <T : Any> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private val RootAccess.su: SuStyle?
        get() = (this as? RootAccess.Su)?.style

    companion object {
        /** Where the companion's "Save certificate" reads the CA (its getExternalFilesDir). */
        const val CA_DEVICE_PATH = "/sdcard/Android/data/$COMPANION_PACKAGE/files/scrcpy-vwr-ca.crt"
        const val NO_CONSENT = "The phone did not allow the capture VPN. Open the capture app on the phone and allow it."
        private val LOOPBACK: InetAddress = InetAddress.getByName("127.0.0.1")
        private val log: System.Logger = System.getLogger("scrcpyviewer.CaptureSession")
        private const val RELAY_HEADER_TIMEOUT_MS = 10_000
        private const val CONTROL_ATTEMPT_MS = 1_000
        private const val CONTROL_RETRY_MS = 200L
        private const val CLEANUP_ADB_MS = 5_000L
        private const val CLEANUP_ROOT_MS = 20_000L
        const val START_ACK_MS = 10_000L
        const val NO_ANSWER = "The capture app didn't respond"
        const val NOT_INSTALLED = "The app to watch isn't installed on the phone any more"
        const val ADB_SETUP_MS = 10_000L
        const val PHONE_STOPPED = "The phone stopped capture"

        /** The companion's tunnel hung on stop; it closed its VPN (and its process) to give the phone its network back. */
        const val APP_STOPPED_TUNNEL_HUNG =
            "The capture app stopped: its network tunnel stopped responding, so it closed to restore the phone's network"

        /** The companion's tunnel did not start within its bound; its VPN is closed. */
        const val TUNNEL_START_TIMEOUT = "The capture app's network tunnel didn't start in time. Try again."
        internal const val UNSUPPORTED_RELAY_REFUSAL = "Refused a relayed connection: an unsupported relay version"
    }
}

/** How the companion's release differs from this app's ([companionMismatch]). */
enum class CompanionMismatch {
    /** An older release: update the companion. */
    Older,

    /** A newer release: update Scrcpy Vwr (or reinstall the companion to match). */
    Newer,

    /** Another release that can't be ordered (a dev or unreadable version): reinstall to match. */
    Unknown,
}

/**
 * How [companion]'s release differs from [app]'s, by their version codes ([companionVersionCode]); null when the
 * versions are the same. [CompanionMismatch.Unknown] when either can't be read or they differ only in text.
 */
internal fun companionMismatch(companion: String, app: String): CompanionMismatch? {
    if (companion == app) return null
    val theirs = runCatching { companionVersionCode(companion) }.getOrNull() ?: return CompanionMismatch.Unknown
    val ours = runCatching { companionVersionCode(app) }.getOrNull() ?: return CompanionMismatch.Unknown
    return when {
        theirs < ours -> CompanionMismatch.Older
        theirs > ours -> CompanionMismatch.Newer
        else -> CompanionMismatch.Unknown
    }
}

/**
 * Logs refusals through [sink], at most once per [intervalMs] per reason (the whole message): an app retrying in a
 * loop gets one line a second, and the next line says how many were held back. Held-back counts are never lost: an
 * evicted reason (past [maxReasons], oldest first) and [flush] (the run's end) log theirs. Counting is the caller's,
 * so it stays exact.
 */
internal class RefusalLog(
    private val intervalMs: Long = 1_000,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxReasons: Int = 256,
    private val sink: (String) -> Unit,
) {
    private class Seen(var at: Long, var held: Int)

    // Insertion order: the eldest reason goes first when the map is full.
    private val seen = LinkedHashMap<String, Seen>()

    fun refused(reason: String) {
        val now = clock()
        val lines = ArrayList<String>(2)
        synchronized(this) {
            val s = seen[reason]
            when {
                s == null -> {
                    // Reasons carry a uid: keep the map bounded, dropping the eldest (with its held count logged).
                    if (seen.size >= maxReasons) {
                        val eldest = seen.entries.first()
                        seen.remove(eldest.key)
                        if (eldest.value.held > 0) lines += held(eldest.key, eldest.value.held)
                    }
                    seen[reason] = Seen(now, 0)
                    lines += reason
                }
                now - s.at < intervalMs -> s.held++
                else -> {
                    lines += if (s.held > 0) held(reason, s.held) else reason
                    s.at = now
                    s.held = 0
                }
            }
        }
        lines.forEach(sink)
    }

    /** Logs every held-back count and forgets the reasons: the run ended. */
    fun flush() {
        val lines = synchronized(this) {
            val out = seen.filterValues { it.held > 0 }.map { (reason, s) -> held(reason, s.held) }
            seen.clear()
            out
        }
        lines.forEach(sink)
    }

    private fun held(reason: String, n: Int) = "$reason (and $n more since the last line)"
}

/**
 * Whether a relayed connection from [uid] may reach the proxy: one of [watched]'s uids in [byUid] (another user's uid
 * matches by app id). Never -1: the phone gives it only to apps outside its VPN, which are not watched. When the
 * phone's packages couldn't be read ([byUid] empty), every other uid is allowed: the companion's own uid filter still
 * applies.
 */
internal fun relayUidAllowed(uid: Int, watched: Set<String>, byUid: Map<Int, List<String>>): Boolean {
    if (uid < 0) return false
    if (byUid.isEmpty()) return true
    val packages = byUid[uid] ?: byUid.entries.firstOrNull { it.key % 100_000 == uid % 100_000 }?.value ?: return false
    return packages.any { it in watched }
}

/**
 * The mode the phone's VPN may be set up for, as far as the desktop knows: the most permissive one in flight. A Start
 * in All apps raises it to All as it goes out. A Start counts as applied only once the phone confirms it:
 * - a Watching status whose [ControlMessage.Status.seq] is at least the Start's seq;
 * - from an older companion (no seq), a Watching status whose mode differs from the one it reported last. A repeat
 *   (the companion sends Watching on every count change) never confirms anything.
 * Until then an All apps Start keeps the mode All, so flows of its window are never stamped as a picked app's. Null
 * until the phone reports a mode and no All Start is in flight.
 */
internal class PhoneModeTracker {
    private data class Sent(val mode: CaptureMode, val seq: Long)

    /** Starts the phone has not confirmed yet, oldest first. */
    private val pending = ArrayDeque<Sent>()

    /** The mode of the last Start the phone confirmed. */
    private var applied: CaptureMode? = null

    /** The mode in the last Watching status (older companions only). */
    private var lastReported: CaptureMode? = null

    @Volatile
    var mode: CaptureMode? = null
        private set

    @Synchronized
    fun sent(m: CaptureMode, seq: Long) {
        pending.addLast(Sent(m, seq))
        update()
    }

    /** A Watching status for [m], echoing the Start [seq] it applied (null from an older companion). */
    @Synchronized
    fun confirmed(m: CaptureMode, seq: Long?) {
        if (seq != null) {
            while (pending.firstOrNull()?.let { it.seq <= seq } == true) pending.removeFirst()
            applied = m
        } else if (m != lastReported) {
            lastReported = m
            // The phone applies Starts in order: the oldest pending one in this mode, and every one before it.
            val k = pending.indexOfFirst { it.mode == m }
            repeat(k + 1) { pending.removeFirst() }
            applied = m
        }
        update()
    }

    /** An Error status: the phone will not confirm the Starts in flight. The mode stays until it confirms one. */
    @Synchronized
    fun refused() {
        if (pending.any { it.mode == CaptureMode.All }) applied = CaptureMode.All
        pending.clear()
        update()
    }

    private fun update() {
        mode = if (applied == CaptureMode.All || pending.any { it.mode == CaptureMode.All }) CaptureMode.All else applied
    }
}

/**
 * Whether a full-tunnel flow accepted now may come from any app ([Exchange.anyApp]): while the run tunnels every app
 * ([sent] or [wanted] All), and after a switch to Picked apps until the phone says its VPN is set up for it ([phone]).
 */
internal fun mayBeAnyApp(sent: CaptureMode, wanted: CaptureMode, phone: CaptureMode?): Boolean =
    sent == CaptureMode.All || wanted == CaptureMode.All || phone == CaptureMode.All

/**
 * Whether a full-tunnel flow from [uid] is served. Unlike the proxy relay, -1 is kept: only watched apps' traffic
 * enters the tunnel, so it is one of them whose owner the phone couldn't find (the flow is tagged with the reason).
 * In [CaptureMode.All] every uid is watched; in [CaptureMode.Picked] a known uid must be a watched package's
 * ([relayUidAllowed]).
 */
internal fun tunnelUidAllowed(uid: Int, mode: CaptureMode, watched: Set<String>, byUid: Map<Int, List<String>>): Boolean =
    uid < 0 || mode == CaptureMode.All || relayUidAllowed(uid, watched, byUid)
