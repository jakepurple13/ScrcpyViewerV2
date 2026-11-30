package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.capture.protocol.CONTROL_SOCKET
import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage
import com.programmersbox.scrcpyviewer.capture.protocol.HEARTBEAT_MS
import com.programmersbox.scrcpyviewer.capture.protocol.HEARTBEAT_TIMEOUT_MS
import com.programmersbox.scrcpyviewer.capture.protocol.RELAY_UPSTREAM_PORT
import com.programmersbox.scrcpyviewer.capture.protocol.readControl
import com.programmersbox.scrcpyviewer.capture.protocol.readRelayHeader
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

    suspend fun start(packages: Set<String>, computerName: String, root: RootAccess = RootAccess.None)

    fun setPackages(packages: Set<String>)

    suspend fun stop()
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
 * [CaptureProxy] made for this run, whose exchanges go to [onExchange] (uid -1 when the phone could not tell the app);
 * ending a run closes that proxy, so its open exchanges end with the error "Interrupted".
 */
class CaptureSession(
    private val serial: String,
    private val adb: AdbClient,
    private val setup: PhoneSetup,
    private val ca: CertAuthority,
    private val scope: CoroutineScope,
    private val onExchange: (Exchange) -> Unit,
    private val debounceMs: Long = 500,
    private val controlConnectMs: Long = 5_000,
    private val heartbeatTimeoutMs: Long = HEARTBEAT_TIMEOUT_MS.toLong(),
    /** How long after `Start` the phone has to report Watching before the run fails. */
    private val startAckMs: Long = START_ACK_MS,
) : CaptureControl {
    private val _state = MutableStateFlow<SessionState>(SessionState.Off())
    override val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _packageUids = MutableStateFlow<Map<Int, List<String>>>(emptyMap())

    /** Installed packages by uid, read at each [start], for naming the app behind an exchange's uid. */
    val packageUids: StateFlow<Map<Int, List<String>>> = _packageUids.asStateFlow()

    private val _rootCaInstalled = MutableStateFlow(false)

    override val rootCaInstalled: StateFlow<Boolean> = _rootCaInstalled.asStateFlow()

    private val lock = Mutex()

    /** One counter for every run, so an exchange id is never reused on this phone (the views key rows by it). */
    private val exchangeIds = java.util.concurrent.atomic.AtomicLong()

    @Volatile
    private var run: Run? = null

    /** The local relay server's port while a run is up. */
    val relayPort: Int? get() = run?.relay?.localPort

    private inner class Run(val root: RootAccess, @Volatile var packages: Set<String>) {
        val job = SupervisorJob(this@CaptureSession.scope.coroutineContext[Job])
        val scope = CoroutineScope(this@CaptureSession.scope.coroutineContext + job)
        val ending = AtomicBoolean(false)
        val handoff: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()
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

    /** Starts watching [packages]; a run already up is stopped first. Failures end as [SessionState.Failed]. */
    override suspend fun start(packages: Set<String>, computerName: String, root: RootAccess) {
        lock.withLock {
            run?.let { teardown(it, SessionState.Off(), sendStop = true) }
            _state.value = SessionState.Starting
            val r = Run(root, packages)
            run = r
            try {
                setUp(r, computerName)
            } catch (e: CancellationException) {
                withContext(NonCancellable) { teardown(r, SessionState.Off(), sendStop = false) }
                throw e
            } catch (e: Exception) {
                teardown(r, SessionState.Failed(e.message ?: e.toString()), sendStop = true)
            }
        }
    }

    private suspend fun setUp(r: Run, computerName: String) {
        attempt { setup.packageUids() }?.let { _packageUids.value = it }
        setup.grantVpn()
        pushCaFile()
        val su = r.root.su
        if (r.root != RootAccess.None) {
            r.rootCaTried = true
            // Without it capture still works: HTTPS is decrypted only for apps that trust user CAs.
            _rootCaInstalled.value = attempt { setup.installRootCa(ca.caPem(), ca.caHashName(), su) } != null
        }
        val proxy = CaptureProxy(ca, r.scope, onExchange, ids = exchangeIds).also { r.proxy = it }
        val relay = withContext(Dispatchers.IO) { ServerSocket(0, 50, LOOPBACK) }.also { r.relay = it }
        thread(isDaemon = true, name = "capture-relay-$serial") { acceptLoop(r, relay, proxy) }
        adbOk("reverse", "tcp:$RELAY_UPSTREAM_PORT", "tcp:${relay.localPort}")
        r.reversed = true
        val forward = adbOk("forward", "tcp:0", "localabstract:$CONTROL_SOCKET")
        r.controlPort = forward.stdout.trim().lines().firstOrNull()?.trim()?.toIntOrNull()
            ?: throw IOException("adb forward gave no port: ${forward.stdout.trim()}")
        setup.launchCompanion()
        r.control = connectControl(r.controlPort!!)
        // The latest set: a setPackages during setup is carried here rather than in an Update.
        withContext(Dispatchers.IO) { r.send(ControlMessage.Start(r.packages.toList(), computerName)) }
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

    /** Sends `Stop`, removes the system CA and the adb tunnels, and goes [SessionState.Off]. */
    override suspend fun stop() {
        lock.withLock {
            val r = run ?: return
            teardown(r, SessionState.Off(), sendStop = true)
        }
    }

    private fun acceptLoop(r: Run, server: ServerSocket, proxy: CaptureProxy) {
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
                        proxy.handle(readRelayHeader(socket.getInputStream()), socket)
                    } catch (_: Exception) {
                        runCatching { socket.close() }
                    }
                }
            } catch (_: Exception) {
                runCatching { socket.close() }
            }
        }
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
                is ControlMessage.Status -> when (m.state) {
                    "Watching" -> if (!r.ending.get()) {
                        r.acked = true
                        _state.value = SessionState.Watching(m.packages.toSet())
                    }
                    // The companion reports Idle after Hello, which can arrive after Start went out; only an Idle
                    // once it watched means it stopped. Before that, the [startAckMs] timeout ends a stuck start.
                    "Idle" -> if (r.acked) end(r, SessionState.Off(PHONE_STOPPED), sendStop = false)
                    "NoConsent" -> end(r, SessionState.Failed(NO_CONSENT), sendStop = true)
                    "Error" -> end(r, SessionState.Failed("The capture app could not start its VPN"), sendStop = true)
                    else -> Unit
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
                    if (m is ControlMessage.Hello) break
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
        val r = adb.exec("-s", serial, *args)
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
        private const val RELAY_HEADER_TIMEOUT_MS = 10_000
        private const val CONTROL_ATTEMPT_MS = 1_000
        private const val CONTROL_RETRY_MS = 200L
        private const val CLEANUP_ADB_MS = 5_000L
        private const val CLEANUP_ROOT_MS = 20_000L
        const val START_ACK_MS = 10_000L
        const val NO_ANSWER = "The capture app didn't respond"
        const val PHONE_STOPPED = "The phone stopped capture"
    }
}
