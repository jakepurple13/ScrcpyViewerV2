package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.ALPN_REMOTE
import com.programmersbox.scrcpyviewer.remote.ControlChannel
import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import com.programmersbox.scrcpyviewer.remote.RemoteControl
import com.programmersbox.scrcpyviewer.remote.RemoteEndpoint
import com.programmersbox.scrcpyviewer.remote.RemoteLink
import com.programmersbox.scrcpyviewer.remote.RemoteStream
import com.programmersbox.scrcpyviewer.remote.RemoteTransport
import com.programmersbox.scrcpyviewer.remote.SecretIdentity
import com.programmersbox.scrcpyviewer.remote.acceptControl
import com.programmersbox.scrcpyviewer.remote.pipe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.Socket
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

sealed interface RemoteState {
    data object Off : RemoteState
    data object Starting : RemoteState
    data class Online(val id: PeerId) : RemoteState
    data class InSession(val id: PeerId, val computer: LinkedComputer, val since: Long) : RemoteState
}

/** What the control stream asks of the device that the service carries out. */
sealed interface RemoteEvent {
    data object DisableRequested : RemoteEvent
    data class Forgotten(val id: PeerId) : RemoteEvent

    /** A computer set a different relay (now in prefs): the service calls [RemoteAccessCore.restart]. */
    data object RelayChanged : RemoteEvent
}

/**
 * The device side of remote access, without Android: an endpoint that takes links only from [linked] computers, one
 * at a time (another gets [RemoteControl.Busy]), and pipes every stream after the control stream to [adbd].
 */
class RemoteAccessCore(
    private val transport: RemoteTransport,
    private val identity: SecretIdentity,
    private val linked: LinkedComputers,
    private val hello: () -> RemoteControl.Hello,
    private val scope: CoroutineScope,
    /** The relay to bind with, read at every start; the service gives it the saved relay, made [effective]. */
    private val relay: () -> RelayConfig = { RelayConfig.Public },
    private val adbd: () -> Socket = { Socket("127.0.0.1", 5555) },
    private val clock: () -> Long = System::currentTimeMillis,
    private val recent: RecentSessions? = null,
    /** Where a computer's [RemoteControl.SetRelay] is saved; null ignores it. */
    private val prefs: RemotePrefs? = null,
    /**
     * How often a session re-reads [hello] to catch remote debugging turning on or off; a change is sent to the
     * computer as a fresh Hello, so its row stops (or starts) asking to turn remote debugging on.
     */
    private val helloEvery: Duration = 5.seconds,
) {
    private class Session(
        val computer: LinkedComputer,
        val link: RemoteLink,
        val control: ControlChannel,
        val start: Long,
        /** adbReady in the last Hello the computer got. */
        var adbReady: Boolean,
    ) {
        lateinit var job: Job
    }

    private val _state = MutableStateFlow<RemoteState>(RemoteState.Off)
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<RemoteEvent>(extraBufferCapacity = 16)
    val events: Flow<RemoteEvent> = _events.asSharedFlow()

    private val lock = Mutex()
    private val startLock = Mutex()
    @Volatile private var endpoint: RemoteEndpoint? = null
    @Volatile private var acceptJob: Job? = null
    @Volatile private var session: Session? = null
    /** Counts [stop] calls, so a [restart] that overlaps one doesn't bring the endpoint back. */
    @Volatile private var stops = 0

    /** Binds the endpoint and starts taking links; does nothing if already started. */
    suspend fun start() = startLock.withLock { startLocked() }

    /** Called with [startLock] held. */
    private suspend fun startLocked() {
        if (endpoint != null) return
        val stopsBefore = stops
        _state.value = RemoteState.Starting
        val ep = try {
            transport.bind(identity, relay(), ALPN_REMOTE)
        } catch (e: IOException) {
            _state.value = RemoteState.Off
            throw e
        }
        if (stops != stopsBefore) {
            // stop() ran while bind waited (it had no endpoint to close): close this one and stay Off.
            withContext(Dispatchers.IO) { runCatching { ep.close() } }
            _state.value = RemoteState.Off
            return
        }
        endpoint = ep
        _state.value = RemoteState.Online(ep.id)
        acceptJob = scope.launch { ep.incoming().collect { link -> launch { handle(ep.id, link) } } }
    }

    private suspend fun handle(deviceId: PeerId, link: RemoteLink) {
        val computer = linked.find(link.peer) ?: return link.close("not linked")
        val control = withTimeoutOrNull(15.seconds) { link.acceptControl(scope) }
            ?: return link.close("no control stream")
        val greeting = withContext(Dispatchers.IO) { hello() }
        runCatching { control.send(greeting) }
        val busyWith = lock.withLock {
            val current = session
            if (current != null && current.computer.id != computer.id && current.control.alive.value) {
                current.computer.name
            } else {
                current?.link?.close("replaced") // the same computer redialing, or a session already gone
                begin(deviceId, Session(computer, link, control, clock(), greeting.adbReady))
                null
            }
        }
        if (busyWith != null) {
            runCatching { control.send(RemoteControl.Busy(busyWith)) }
            // Let the computer read it; it closes its side once it has.
            withTimeoutOrNull(5.seconds) { link.awaitClosed() }
            control.close()
        }
    }

    /** Called with [lock] held. */
    private fun begin(deviceId: PeerId, s: Session) {
        session = s
        _state.value = RemoteState.InSession(deviceId, s.computer, s.start)
        s.job = scope.launch {
            launch {
                while (true) {
                    val stream = s.link.acceptStream() ?: break
                    launch(Dispatchers.IO) { toAdbd(stream) }
                }
            }
            launch {
                // Remote debugging can turn on (or off) while linked: tell the computer, once per change.
                while (true) {
                    delay(helloEvery)
                    val now = withContext(Dispatchers.IO) { hello() }
                    if (now.adbReady != s.adbReady && runCatching { s.control.send(now) }.isSuccess) s.adbReady = now.adbReady
                }
            }
            launch {
                s.control.messages.collect { m ->
                    when (m) {
                        RemoteControl.Disable -> _events.emit(RemoteEvent.DisableRequested)
                        RemoteControl.Forget -> {
                            linked.remove(s.computer.id)
                            _events.emit(RemoteEvent.Forgotten(s.computer.id))
                            s.control.close()
                        }
                        is RemoteControl.SetRelay -> if (prefs != null) {
                            val changed = withContext(Dispatchers.IO) {
                                val before = relay()
                                prefs.setRelay(m.urls, s.computer.name)
                                relay() != before
                            }
                            if (changed) _events.emit(RemoteEvent.RelayChanged)
                        }
                        else -> Unit
                    }
                }
            }
            s.link.awaitClosed()
            coroutineContext.cancelChildren()
        }
        s.job.invokeOnCompletion {
            runCatching { recent?.add(PastSession(s.computer.name, s.start, maxOf(clock(), s.start))) }
            scope.launch {
                lock.withLock {
                    if (session === s) {
                        session = null
                        val ep = endpoint
                        _state.value = if (ep != null) RemoteState.Online(ep.id) else RemoteState.Off
                    }
                }
            }
        }
    }

    private suspend fun toAdbd(stream: RemoteStream) {
        val socket = try {
            adbd().apply { tcpNoDelay = true }
        } catch (_: IOException) {
            // adbd isn't in network mode (nothing on 5555): only this stream fails.
            withContext(Dispatchers.IO) { runCatching { stream.close() } }
            return
        }
        pipe(stream, socket)
    }

    /** Tells the computer the owner ended the session, then closes the link. The computer may dial again. */
    fun endSession() {
        val s = session ?: return
        scope.launch { endNow(s) }
    }

    /**
     * Sends EndSession, then gives the computer up to 2 s to close its side before closing ours. Closing at once can
     * drop the message while it is still in flight.
     */
    private suspend fun endNow(s: Session, reason: String = "ended by owner") {
        runCatching { s.control.send(RemoteControl.EndSession(reason)) }
        withTimeoutOrNull(2.seconds) { s.link.awaitClosed() }
        s.control.close()
    }

    /** Ends the session if it is with [id], waiting for it (2 s cap); another computer's session stays. */
    suspend fun endSessionWith(id: PeerId) {
        val s = session ?: return
        if (s.computer.id == id) endNow(s) // returns once the computer is told (2 s cap on its close)
    }

    /**
     * Rebinds the endpoint (with the relay [relay] now gives) when started; does nothing when off. A live session's
     * link just closes, without EndSession, so the computer sees a dropped link and dials again rather than parking
     * this device. Linked computers stay.
     */
    suspend fun restart() = startLock.withLock {
        val ep = endpoint ?: return@withLock
        val stopsBefore = stops
        val s = lock.withLock { session.also { session = null } } // so its end doesn't overwrite the new state
        acceptJob?.cancel()
        acceptJob = null
        endpoint = null
        s?.link?.close("relay changed")
        if (s != null) withTimeoutOrNull(2.seconds) { s.job.join() }
        withContext(Dispatchers.IO) { ep.close() }
        if (stops == stopsBefore) startLocked()
    }

    /**
     * Ends any session and closes the endpoint. Tells the computer first (2 s cap) so it knows the owner turned
     * remote access off; the state is Off at once.
     */
    fun stop() {
        stops++
        val s = session
        val ep = endpoint
        acceptJob?.cancel()
        acceptJob = null
        endpoint = null
        _state.value = RemoteState.Off
        scope.launch {
            if (s != null) withTimeoutOrNull(4.seconds) { endNow(s, "remote access off") }
            s?.link?.close("remote access off")
            ep?.close()
        }
    }
}
