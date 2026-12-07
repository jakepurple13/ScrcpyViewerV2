package com.programmersbox.scrcpyviewer.capture.remote

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import com.programmersbox.scrcpyviewer.capture.remote.restore.TurnOnState
import com.programmersbox.scrcpyviewer.capture.remote.restore.adbTurnOn
import com.programmersbox.scrcpyviewer.capture.remote.restore.pairNotificationsBlocked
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
    /** Where "Turn on remote debugging" stands ([adbTurnOn]). */
    val turnOn: TurnOnState = TurnOnState.Idle,
    /** The companion paired with Wireless debugging once, so turning on again needs no new code. */
    val adbPaired: Boolean = false,
    /** The pairing notification would be dropped ([pairNotificationsBlocked]): a run can't get its code. */
    val notificationsBlocked: Boolean = false,
    /** The session notification would be hidden ([sessionNotificationsHidden]): the cards say so while on. */
    val sessionNotificationsHidden: Boolean = false,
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
                    Probe(
                        prefs.enabled, adbListening(), activeNetworkLabel(app), relayInUseLine(prefs, debuggable(app)),
                        prefs.adbPaired, pairNotificationsBlocked(app), sessionNotificationsHidden(app),
                    )
                }.flowOn(Dispatchers.IO)
            emitAll(
                combine(state, probes, linked.all, recent.all, adbTurnOn(app).state) { st, p, computers, past, turnOn ->
                    RemoteView(
                        st, p.enabled, p.adbReady, p.network, computers, past, AndroidIroh.available, p.relay,
                        turnOn, p.adbPaired, p.notificationsBlocked, p.sessionNotificationsHidden,
                    )
                },
            )
        }
        return live.stateIn(scope, SharingStarted.WhileSubscribed(5_000), initialView(state.value, AndroidIroh.available))
    }
}

/** What [RemoteStatus.view] re-reads every few seconds. */
private data class Probe(
    val enabled: Boolean,
    val adbReady: Boolean,
    val network: String?,
    val relay: String,
    val adbPaired: Boolean,
    val notificationsBlocked: Boolean,
    val sessionNotificationsHidden: Boolean,
)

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

    /**
     * Starts "Turn on remote debugging" (a no-op while one runs). The run works on its own IO scope. Not started while
     * the pairing notification would be dropped: the screens ask for notifications first.
     */
    fun turnOnAdb(context: Context) {
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            if (!pairNotificationsBlocked(app)) adbTurnOn(app).start()
            RemoteStatus.refreshNow()
        }
    }

    /** Re-reads prefs and probes now (back from Settings, or after a permission answer). */
    fun refresh() = RemoteStatus.refreshNow()

    /** The app's notification settings, where its notifications or the setup channel can be turned back on. */
    fun openNotificationSettings(context: Context) {
        val flags = if (context is android.app.Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(flags),
            )
        }
    }

    /** Stops a "Turn on remote debugging" run and takes its notification away. */
    fun cancelTurnOn(context: Context) = adbTurnOn(context).cancel()

    /** Opens Developer options, or About phone (where Build number turns them on) when they are still hidden. */
    fun openDeveloperOptions(context: Context) {
        val flags = if (context is android.app.Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK
        val opened = runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(flags))
        }.isSuccess
        if (!opened) runCatching { context.startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(flags)) }
    }

    private fun send(context: Context, action: String, extras: Intent.() -> Unit = {}) {
        val app = context.applicationContext
        app.startService(Intent(app, RemoteAccessService::class.java).setAction(action).apply(extras))
    }
}

/** Android 13+ without POST_NOTIFICATIONS: the pairing notification would be dropped, so ask before a turn-on run. */
fun needsNotificationPermission(context: Context): Boolean =
    android.os.Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED

/**
 * Asks for POST_NOTIFICATIONS before Turn on and Link a computer (Android 13+), so the session notification can show.
 * [then] runs the action at once when nothing needs asking ([needed] false); otherwise it calls [ask] and runs the
 * action once the answer comes back ([answered]), granted or not: a denial still turns on or links, and the cards say
 * notifications are off ([RemoteView.sessionNotificationsHidden]). A second tap while asking replaces the first.
 */
class NotificationAsk(private val needed: () -> Boolean, private val ask: () -> Unit) {
    private var pending: (() -> Unit)? = null

    fun then(action: () -> Unit) {
        if (needed()) {
            pending = action
            ask()
        } else {
            action()
        }
    }

    /** The permission dialog closed (or the system answered at once). */
    fun answered() {
        val action = pending ?: return
        pending = null
        action()
    }
}
