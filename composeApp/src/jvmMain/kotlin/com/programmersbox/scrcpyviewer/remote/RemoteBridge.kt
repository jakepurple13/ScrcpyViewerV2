package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One linked device's link as the bridge sees it. */
sealed interface BridgeStatus {
    /** Dialing the device. */
    data object Connecting : BridgeStatus

    /** Linked since [since] (wall clock), over [path]: adb can reach the device on its local port. */
    /** Linked since [since] over [path]; [adbReady] as the device's Hello said (false: remote debugging is off on it). */
    data class Up(val path: LinkPath, val since: Long, val adbReady: Boolean = true) : BridgeStatus

    /** Not linked since [since]; the bridge tries again after a backoff. */
    data class Down(val reason: String, val since: Long) : BridgeStatus

    /** The device is in a session with another linked [computer]. */
    data class Busy(val computer: String) : BridgeStatus

    /** Remote access is off for the device, or it was removed: no port, no dialing. */
    data object Off : BridgeStatus
}

/**
 * Makes every enabled linked device reachable by adb as `127.0.0.1:<port>` (spec 5.1): one iroh endpoint for this
 * computer, one link per device (dialed, kept with the control channel's heartbeat, redialed with [backoff]), and a
 * loopback [ServerSocket] per device whose every accepted socket is piped to a new stream on that device's link. A
 * socket accepted while the link is down is closed at once; adb sees the device offline until the link is back.
 */
class RemoteBridge(
    private val transport: RemoteTransport,
    private val identity: SecretIdentity,
    parent: CoroutineScope,
    private val relay: RelayConfig = RelayConfig.Public,
    private val backoff: List<Duration> = listOf(1.seconds, 2.seconds, 5.seconds, 10.seconds, 30.seconds, 60.seconds),
    private val helloTimeout: Duration = 10.seconds,
    private val pingEvery: Duration = 5.seconds,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val _status = MutableStateFlow<Map<PeerId, BridgeStatus>>(emptyMap())
    val status: StateFlow<Map<PeerId, BridgeStatus>> = _status.asStateFlow()

    /** Bound on the first dial, so a computer with no linked device never starts iroh. */
    private val endpoint: Deferred<RemoteEndpoint> =
        scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) { transport.bind(identity, relay, ALPN_REMOTE) }
    private val lock = Any()
    private val workers = HashMap<PeerId, Worker>()

    /** This computer's lasting endpoint (bound on first use): code linking runs on it, so the device trusts its id. */
    suspend fun endpoint(): RemoteEndpoint = endpoint.await()

    /** Set by [follow]: told when a device should stop being dialed (it ended the session, or a Connect failed). */
    @Volatile private var onPark: (PeerId, Parked) -> Unit = { _, _ -> }

    /** Peers whose next worker dials once on request: what to park them with if that dial doesn't come up. */
    private val dialOnce = ConcurrentHashMap<PeerId, Parked>()

    /**
     * Keeps one worker per enabled, unparked record in [devices]; a removed, disabled or parked device's worker stops.
     * [onPark] is called when a device sends EndSession (the bridge stops dialing it at once) and when a [dialOnce]
     * Connect doesn't come up; it should store the park so the record comes back parked.
     */
    fun follow(devices: Flow<List<RemoteDeviceRecord>>, onPark: (PeerId, Parked) -> Unit = { _, _ -> }) {
        this.onPark = onPark
        scope.launch { devices.collect(::reconcile) }
    }

    /**
     * The user pressed Connect on parked [peer]: call this before the store clears the park. The next worker for
     * [peer] dials once; if that first session ends without coming up (Busy aside), the bridge parks it again with
     * [ifItFails] marked failed, and stops dialing.
     */
    fun dialOnce(peer: PeerId, ifItFails: Parked) {
        dialOnce[peer] = ifItFails
    }

    /** Asks [peer] to turn remote access off, over its live control channel; false when it isn't linked now. */
    suspend fun sendDisable(peer: PeerId): Boolean {
        val control = synchronized(lock) { workers[peer] }?.control ?: return false
        return runCatching { control.send(RemoteControl.Disable) }.isSuccess
    }

    fun close() {
        synchronized(lock) {
            workers.values.forEach { it.stop() }
            workers.clear()
        }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        if (endpoint.isCompleted) runCatching { endpoint.getCompleted().close() }
        scope.cancel()
    }

    private fun reconcile(list: List<RemoteDeviceRecord>) = synchronized(lock) {
        val wanted = list.filter { it.enabled && it.parked == null }.associateBy { it.id }
        workers.entries.removeAll { (id, w) ->
            val keep = wanted[id]?.port == w.record.port
            if (!keep) {
                w.stop()
                set(id, BridgeStatus.Off)
            }
            !keep
        }
        list.filter { it.id !in wanted && it.id !in workers }.forEach { set(it.id, BridgeStatus.Off) }
        _status.update { m -> m.filterKeys { id -> list.any { it.id == id } } }
        wanted.values.filter { it.id !in workers }.forEach { r -> workers[r.id] = Worker(r).also { it.start() } }
    }

    private fun set(id: PeerId, s: BridgeStatus) = _status.update { it + (id to s) }

    /** How one session ended. */
    private sealed interface Ending {
        /** The device is in another computer's session. */
        data object Busy : Ending

        /** The device sent EndSession: stop dialing it. */
        data class Ended(val reason: String) : Ending

        /** The link failed, or dropped without EndSession. */
        data class Down(val reason: String) : Ending
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private inner class Worker(val record: RemoteDeviceRecord) {
        private val job = SupervisorJob(scope.coroutineContext[Job])
        private val wscope = CoroutineScope(scope.coroutineContext + job)
        private val sockets = ConcurrentHashMap.newKeySet<Socket>()
        @Volatile var link: RemoteLink? = null
        @Volatile var control: ControlChannel? = null
        @Volatile private var server: ServerSocket? = null
        private var step = 0
        /** Whether the current session's Hello came: a session that came up is a Connect that worked. */
        private var cameUp = false

        fun start() {
            wscope.launch { run() }
        }

        fun stop() {
            runCatching { server?.close() }
            runCatching { control?.close() }
            runCatching { link?.close("remote access off") }
            closeSockets()
            job.cancel()
        }

        private fun status(s: BridgeStatus) {
            if (job.isActive) set(record.id, s)
        }

        private suspend fun pause() {
            delay(backoff[step.coerceAtMost(backoff.lastIndex)])
            step++
        }

        private suspend fun run() {
            // Taken now: a Connect on a parked device starts this worker right after dialOnce.
            var once = dialOnce.remove(record.id)
            while (wscope.isActive) {
                val bound = runCatching {
                    runInterruptible(Dispatchers.IO) { ServerSocket(record.port, 50, InetAddress.getLoopbackAddress()) }
                }.getOrNull()
                if (bound != null) {
                    server = bound
                    break
                }
                status(BridgeStatus.Down("Port ${record.port} is in use by another program", clock()))
                pause()
            }
            step = 0
            val srv = server ?: return
            wscope.launch(Dispatchers.IO) { accept(srv) }
            while (wscope.isActive) {
                status(BridgeStatus.Connecting)
                cameUp = false
                val ending = try {
                    session()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Ending.Down(e.message ?: e.toString())
                }
                closeSockets()
                val failedOnce = once
                once = null
                when (ending) {
                    // Busy: the other computer's session may last; try again after the longest wait.
                    Ending.Busy -> delay(backoff.last())
                    is Ending.Ended -> {
                        // The device ended it: no redial, even before the store's park comes back through follow.
                        park(Parked(parkReasonOf(ending.reason), clock()))
                        return
                    }
                    is Ending.Down -> {
                        status(BridgeStatus.Down(ending.reason, clock()))
                        if (failedOnce != null && !cameUp) {
                            park(failedOnce.copy(failed = true, since = clock()))
                            return
                        }
                        pause()
                    }
                }
            }
        }

        private fun park(parked: Parked) {
            if (!job.isActive) return
            status(BridgeStatus.Off)
            onPark(record.id, parked)
        }

        /** One link from dial to close, and how it ended. */
        private suspend fun session(): Ending {
            val ep = endpoint.await()
            val l = ep.connect(record.id, alpn = ALPN_REMOTE)
            val c = l.openControl(wscope, pingEvery)
            try {
                val hello = withTimeoutOrNull(helloTimeout) { c.messages.first { it is RemoteControl.Hello } }
                    ?: return Ending.Down("The device didn't answer")
                check(hello is RemoteControl.Hello)
                link = l
                control = c
                step = 0
                cameUp = true
                status(BridgeStatus.Up(l.path.value, clock(), hello.adbReady))
                var busy: String? = null
                var ended: String? = null
                c.messages.collect { m ->
                    when (m) {
                        is RemoteControl.Busy -> {
                            busy = m.computerName
                            status(BridgeStatus.Busy(m.computerName))
                            c.close()
                        }
                        is RemoteControl.EndSession -> {
                            ended = m.reason
                            c.close()
                        }
                        else -> Unit
                    }
                }
                if (busy != null) return Ending.Busy
                ended?.let { return Ending.Ended(it) }
                return Ending.Down(withTimeoutOrNull(2.seconds) { l.awaitClosed() } ?: "The link ended")
            } finally {
                link = null
                control = null
                c.close()
            }
        }

        private fun accept(srv: ServerSocket) {
            while (!srv.isClosed) {
                val socket = try {
                    srv.accept()
                } catch (_: IOException) {
                    return
                }
                val l = link
                if (l == null) {
                    runCatching { socket.close() }
                    continue
                }
                sockets += socket
                wscope.launch(Dispatchers.IO) {
                    try {
                        pipe(l.openStream(), socket)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // The link went away between accept and open.
                    } finally {
                        runCatching { socket.close() }
                        sockets -= socket
                    }
                }
            }
        }

        private fun closeSockets() {
            sockets.forEach { runCatching { it.close() } }
            sockets.clear()
        }
    }
}

/** The park for a device's EndSession [endSessionReason]: "remote access off" is the owner turning remote access off. */
internal fun parkReasonOf(endSessionReason: String): ParkReason =
    if (endSessionReason == "remote access off") ParkReason.TurnedOffOnPhone else ParkReason.EndedOnPhone
