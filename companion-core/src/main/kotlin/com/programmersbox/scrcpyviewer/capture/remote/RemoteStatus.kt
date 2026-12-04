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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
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

object RemoteStatus {
    private val _state = MutableStateFlow<RemoteState>(RemoteState.Off)

    /** Set by [RemoteAccessService]; Off after onDestroy. */
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    internal fun publish(state: RemoteState) {
        _state.value = state
    }

    /** Combines state, prefs, linked computers and recent sessions; probes adbd and the network on IO every 5 s. */
    fun view(context: Context, scope: CoroutineScope): StateFlow<RemoteView> {
        val app = context.applicationContext
        val dir = File(app.filesDir, "remote")
        val linked = sharedLinkedComputers(dir)
        val recent = sharedRecentSessions(dir)
        val prefs = RemotePrefs(dir)
        val probes: Flow<Triple<Boolean, Boolean, String?>> = flow {
            while (true) {
                emit(Triple(prefs.enabled, adbListening(), activeNetworkLabel(app)))
                delay(5.seconds)
            }
        }.flowOn(Dispatchers.IO)
        val initial = RemoteView(RemoteState.Off, false, false, null, linked.all.value, recent.all.value, AndroidIroh.available)
        return combine(state, probes, linked.all, recent.all) { st, (enabled, adb, net), computers, past ->
            RemoteView(st, enabled, adb, net, computers, past, AndroidIroh.available)
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), initial)
    }
}

/** What the screens ask of the service; the service is the app's own, so no DUMP is needed. */
object RemoteActions {
    fun turnOn(context: Context) {
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            RemotePrefs(File(app.filesDir, "remote")).enabled = true
            app.startForegroundService(Intent(app, RemoteAccessService::class.java).setAction(ACTION_START))
        }
    }

    /** Ends any session with EndSession, then stops. */
    fun turnOff(context: Context) = send(context, ACTION_STOP)

    fun endSession(context: Context) = send(context, ACTION_END_SESSION)

    /** The service ends that computer's session, then unlinks it. */
    fun remove(context: Context, id: PeerId) = send(context, ACTION_REMOVE) { putExtra(EXTRA_REMOVE_ID, id.hex) }

    private fun send(context: Context, action: String, extras: Intent.() -> Unit = {}) {
        val app = context.applicationContext
        app.startService(Intent(app, RemoteAccessService::class.java).setAction(action).apply(extras))
    }
}
