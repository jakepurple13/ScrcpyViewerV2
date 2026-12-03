package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The control stream of a link: [RemoteControl] messages plus a heartbeat. It sends a [RemoteControl.Ping] every
 * [pingEvery]. When nothing at all has arrived for twice that, the peer is gone (process killed, signal lost) and it
 * closes the link with "heartbeat timeout" instead of waiting for QUIC's much longer idle timeout.
 *
 * [clock] is monotonic by default; with a wall clock, a jump back still can't stall the pings or the watchdog for
 * longer than one interval.
 */
class ControlChannel(
    private val link: RemoteLink,
    private val stream: RemoteStream,
    scope: CoroutineScope,
    private val pingEvery: Duration = 5.seconds,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val incoming = Channel<RemoteControl>(Channel.UNLIMITED)
    private val writeLock = Mutex()
    private val _alive = MutableStateFlow(true)
    private val _lastHeard = MutableStateFlow(clock())
    private val jobs = mutableListOf<Job>()

    /** Everything the peer sends except pings and unknown types. Completes when the channel ends. */
    val messages: Flow<RemoteControl> = incoming.receiveAsFlow()

    val alive: StateFlow<Boolean> = _alive.asStateFlow()

    /** [clock] time of the last message of any kind from the peer (monotonic ms by default, not wall time). */
    val lastHeard: StateFlow<Long> = _lastHeard.asStateFlow()

    init {
        jobs += scope.launch(Dispatchers.IO) {
            try {
                while (true) {
                    val m = readRemoteControl(stream.input) ?: break
                    _lastHeard.value = clock()
                    if (m !is RemoteControl.Ping && m !is RemoteControl.Unknown) incoming.send(m)
                }
                finish("control stream ended")
            } catch (_: IOException) {
                finish("control stream failed")
            }
        }
        jobs += scope.launch {
            // Fixed rate: a slow write delays one ping, not every ping after it.
            var nextAt = clock()
            while (isActive && _alive.value) {
                runCatching { send(RemoteControl.Ping(clock())) }
                nextAt += pingEvery.inWholeMilliseconds
                val wait = nextAt - clock()
                if (wait > pingEvery.inWholeMilliseconds) nextAt = clock() + pingEvery.inWholeMilliseconds // clock went back
                delay(wait.coerceIn(0, pingEvery.inWholeMilliseconds))
            }
        }
        jobs += scope.launch {
            val limit = pingEvery.inWholeMilliseconds * 2
            while (isActive && _alive.value) {
                val now = clock()
                if (now < _lastHeard.value) _lastHeard.value = now // clock went back: restart the window
                val wait = _lastHeard.value + limit - now
                if (wait <= 0) {
                    finish("heartbeat timeout")
                    break
                }
                delay(wait)
            }
        }
    }

    suspend fun send(m: RemoteControl) {
        if (!_alive.value) throw IOException("control channel closed")
        writeLock.withLock { withContext(Dispatchers.IO) { writeRemoteControl(stream.output, m) } }
    }

    /** Ends the channel and closes the link. */
    fun close() = finish("closed")

    private fun finish(reason: String) {
        if (!_alive.compareAndSet(expect = true, update = false)) return
        incoming.close()
        link.close(reason)
        runCatching { stream.close() }
        jobs.forEach { it.cancel() }
    }
}

/** Opens stream 0 of a link this side dialed and wraps it. */
suspend fun RemoteLink.openControl(scope: CoroutineScope, pingEvery: Duration = 5.seconds): ControlChannel =
    ControlChannel(this, openStream(), scope, pingEvery)

/** Takes the first stream the dialing side opened as the control stream; null if the link closed first. */
suspend fun RemoteLink.acceptControl(scope: CoroutineScope, pingEvery: Duration = 5.seconds): ControlChannel? =
    acceptStream()?.let { ControlChannel(this, it, scope, pingEvery) }
