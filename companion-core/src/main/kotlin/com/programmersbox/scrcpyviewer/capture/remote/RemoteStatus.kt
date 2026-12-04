package com.programmersbox.scrcpyviewer.capture.remote

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.programmersbox.scrcpyviewer.remote.PeerId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

const val ACTION_REMOVE = "com.programmersbox.scrcpyviewer.capture.remote.REMOVE"
internal const val EXTRA_REMOVE_ID = "id"

/** What the screens show, from the service (or Off when it isn't running). */
data class RemoteView(
    val state: RemoteState,
    val enabled: Boolean,
    val adbReady: Boolean,
    val network: String?,
    val computers: List<LinkedComputer>,
    val recent: List<PastSession>,
    val available: Boolean,
    /** The About line, from [relayLine]. */
    val relay: String = relayLine(emptyList(), null),
)

/** "Wi-Fi", "Mobile data" or "Ethernet" for the transports of the active network; Wi-Fi wins over cellular. */
fun networkLabel(transports: Set<Int>): String? = when {
    NetworkCapabilities.TRANSPORT_WIFI in transports -> "Wi-Fi"
    NetworkCapabilities.TRANSPORT_CELLULAR in transports -> "Mobile data"
    NetworkCapabilities.TRANSPORT_ETHERNET in transports -> "Ethernet"
    else -> null
}

private val ALL_TRANSPORTS = listOf(
    NetworkCapabilities.TRANSPORT_WIFI,
    NetworkCapabilities.TRANSPORT_CELLULAR,
    NetworkCapabilities.TRANSPORT_ETHERNET,
)

private fun activeNetworkLabel(context: Context): String? {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return null) ?: return null
    return networkLabel(ALL_TRANSPORTS.filterTo(HashSet()) { caps.hasTransport(it) })
}

/** Reads once at start, then again every [period] and whenever [refresh] fires. */
internal fun <T> probes(refresh: Flow<Unit>, period: Duration, read: () -> T): Flow<T> {
    val tick = flow { while (true) { delay(period); emit(Unit) } }
    return merge(tick, refresh).onStart { emit(Unit) }.map { read() }
}

object RemoteStatus {
    private val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Re-reads prefs and probes now (after the user turns remote access on or off, or removes a computer). */
    internal fun refreshNow() {
        refresh.tryEmit(Unit)
    }

    private val _state = MutableStateFlow<RemoteState>(RemoteState.Off)

    /** Set by [RemoteAccessService]; Off after onDestroy. */
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    internal fun publish(state: RemoteState) {
        _state.value = state
    }

    /**
     * Combines state, prefs, linked computers and recent sessions; probes adbd and the network on IO every 5 s. Safe to
     * call on the main thread: the stores are opened (and their files read) on IO, and until then the view is
     * [initialView].
     */
    fun view(context: Context, scope: CoroutineScope): StateFlow<RemoteView> {
        val app = context.applicationContext
        val live: Flow<RemoteView> = flow {
            val (linked, recent, prefs) = withContext(Dispatchers.IO) {
                val dir = File(app.filesDir, "remote")
                Triple(sharedLinkedComputers(dir), sharedRecentSessions(dir), RemotePrefs(dir))
            }
            val probes: Flow<Probe> =
                probes(refresh, 5.seconds) {
                    Probe(prefs.enabled, adbListening(), activeNetworkLabel(app), relayLine(prefs.relayUrls, prefs.relaySetBy))
                }.flowOn(Dispatchers.IO)
            emitAll(
                combine(state, probes, linked.all, recent.all) { st, p, computers, past ->
                    RemoteView(st, p.enabled, p.adbReady, p.network, computers, past, AndroidIroh.available, p.relay)
                },
            )
        }
        return live.stateIn(scope, SharingStarted.WhileSubscribed(5_000), initialView(state.value, AndroidIroh.available))
    }
}

/** What [RemoteStatus.view] re-reads every few seconds. */
private data class Probe(val enabled: Boolean, val adbReady: Boolean, val network: String?, val relay: String)

/** What the screens show before the stores are read: [state] as it is, nothing linked or probed yet. */
internal fun initialView(state: RemoteState, available: Boolean): RemoteView =
    RemoteView(state, enabled = false, adbReady = false, network = null, computers = emptyList(), recent = emptyList(), available = available)

/** What the screens ask of the service; the service is the app's own, so no DUMP is needed. */
object RemoteActions {
    fun turnOn(context: Context) {
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            RemotePrefs(File(app.filesDir, "remote")).enabled = true
            RemoteStatus.refreshNow()
            // Background-start limits (ForegroundServiceStartNotAllowedException) and missing permission must not crash a tap.
            runCatching {
                app.startForegroundService(Intent(app, RemoteAccessService::class.java).setAction(ACTION_START))
            }
        }
    }

    /** Ends any session with EndSession, then stops. */
    fun turnOff(context: Context) {
        send(context, ACTION_STOP)
        // The service writes enabled = false; read again once it has had a moment.
        CoroutineScope(Dispatchers.IO).launch { repeat(3) { delay(400); RemoteStatus.refreshNow() } }
    }

    fun endSession(context: Context) = send(context, ACTION_END_SESSION)

    /** The service ends that computer's session, then unlinks it. */
    fun remove(context: Context, id: PeerId) = send(context, ACTION_REMOVE) { putExtra(EXTRA_REMOVE_ID, id.hex) }

    private fun send(context: Context, action: String, extras: Intent.() -> Unit = {}) {
        val app = context.applicationContext
        app.startService(Intent(app, RemoteAccessService::class.java).setAction(action).apply(extras))
    }
}
