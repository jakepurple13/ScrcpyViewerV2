package com.programmersbox.scrcpyviewer.capture.remote

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.programmersbox.scrcpyviewer.capture.remote.restore.adbTurnOn
import com.programmersbox.scrcpyviewer.remote.EXTRA_SETUP_NONCE
import com.programmersbox.scrcpyviewer.remote.LocalSetup
import com.programmersbox.scrcpyviewer.remote.PeerId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val TAG = "RemoteAccess"
const val ACTION_START = "com.programmersbox.scrcpyviewer.capture.remote.START"
const val ACTION_STOP = "com.programmersbox.scrcpyviewer.capture.remote.STOP"
const val ACTION_END_SESSION = "com.programmersbox.scrcpyviewer.capture.remote.END_SESSION"

/** How long the setup socket stays open when adb starts the service with remote access off. */
private val SETUP_WINDOW = 2.minutes

/**
 * Whether the service should keep running after [intentAction] arrives: adb's START always (setup, or turning on);
 * STOP never; a null action is Android restarting it after a kill, so only when remote access is on.
 */
fun restartDecision(intentAction: String?, enabled: Boolean): Boolean = when (intentAction) {
    ACTION_STOP -> false
    null -> enabled
    else -> true
}

/**
 * Runs [start] (a startForeground call); false when Android refuses it, as Android 12+ may when it restarts a sticky
 * service after a kill (ForegroundServiceStartNotAllowedException is an IllegalStateException).
 */
fun tryForeground(start: () -> Unit): Boolean = try {
    start()
    true
} catch (_: IllegalStateException) {
    false
}

/**
 * Keeps this device reachable by linked computers (spec 5.1). Started by adb (`am start-foreground-service`), which
 * holds DUMP as the manifest requires, or by the companion itself. Linking happens only on the setup socket, which
 * answers adb (shell) and root alone, and echoes the START intent's nonce (LocalSetup's doc).
 *
 * Threads: every field below is read and written on the main thread only. The setup socket's thread answers from the
 * stores (which lock themselves) and posts what it changes in the service to the main thread.
 */
class RemoteAccessService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val coreScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir by lazy { File(filesDir, "remote") }
    private val linked by lazy { sharedLinkedComputers(dir) }
    private val recent by lazy { sharedRecentSessions(dir) }
    private val prefs by lazy { RemotePrefs(dir) }
    private var core: RemoteAccessCore? = null
    private var setup: LocalSetupServer? = null
    private var setupTimeout: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastStartId = 0
    private var stopping = false

    /** Set from the START intent on the main thread, read by the setup thread. */
    @Volatile private var nonce = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureRemoteChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        stopping = false
        val action = intent?.action
        if (!tryForeground { startInForeground(remoteNotification(this, core?.state?.value ?: RemoteState.Off)) }) {
            Log.w(TAG, "Android refused the foreground start; remote access waits for the next START")
            shutDown()
            return START_NOT_STICKY
        }
        intent?.getStringExtra(EXTRA_SETUP_NONCE)?.let { nonce = it }
        when {
            action == ACTION_END_SESSION -> core?.endSession()
            action == ACTION_REMOVE -> {
                val id = intent?.getStringExtra(EXTRA_REMOVE_ID)?.let(::PeerId)
                val c = core
                if (id != null) coreScope.launch(Dispatchers.IO) {
                    c?.endSessionWith(id) // waits for the end to be sent (2 s cap), then unlinks
                    linked.remove(id)
                }
                if (c == null) shutDown() // nothing runs: don't leave the service up just to unlink
            }
            !restartDecision(action, prefs.enabled) -> {
                if (action == ACTION_STOP) {
                    prefs.enabled = false
                    // The owner's Turn off also ends network adb where the companion can (paired once); on IO, and
                    // a failure never holds Turn off up.
                    adbTurnOn(this).closeNetworkAdbLater { RemoteStatus.refreshNow() }
                }
                shutDown()
                return START_NOT_STICKY
            }
            else -> bringUp()
        }
        return START_STICKY
    }

    private fun bringUp() {
        if (setup == null) {
            setup = runCatching { LocalSetupServer(::handleSetup).also { it.start() } }
                .onFailure { Log.w(TAG, "setup socket unavailable (another app may hold its name)", it) }.getOrNull()
        }
        if (prefs.enabled) turnOn() else closeSetupLater()
    }

    /** On the setup socket's thread. */
    private fun handleSetup(m: LocalSetup): LocalSetup {
        if (!AndroidIroh.available) {
            return LocalSetup.Done(false, "Remote access isn't available on this device: it needs a 64-bit ARM or x86_64 CPU.")
        }
        val id = AndroidIroh.transport(this).peerIdOf(IdentityStore(dir).loadOrCreate())
        return LocalSetupHandler(
            id, linked, prefs, { deviceHello(this) }, nonce = { nonce },
            onEnable = { main.post(::turnOn) },
            onDisable = { main.post(::shutDown) },
            onRelayChanged = { main.post(::restartCore) },
        ).handle(m)
    }

    private fun ensureCore(): RemoteAccessCore = core ?: RemoteAccessCore(
        AndroidIroh.transport(this), IdentityStore(dir).loadOrCreate(), linked, { deviceHello(this) }, coreScope,
        recent = recent, relay = { deviceRelay(this, prefs) }, prefs = prefs,
    ).also { c ->
        core = c
        scope.launch { c.state.collect { RemoteStatus.publish(it); onState(it) } }
        scope.launch {
            c.events.collect { e ->
                when (e) {
                    RemoteEvent.DisableRequested -> {
                        prefs.enabled = false
                        shutDown()
                    }
                    RemoteEvent.RelayChanged -> restartCore()
                    is RemoteEvent.Forgotten -> Unit
                }
            }
        }
    }

    private fun turnOn() {
        if (stopping) return
        if (!AndroidIroh.available) return shutDown()
        setupTimeout?.cancel()
        val c = ensureCore()
        coreScope.launch {
            runCatching { c.start() }.onFailure { Log.w(TAG, "remote access failed to start", it) }
        }
    }

    /**
     * Rebinds with the relay now saved, if remote access is running. A live session's link drops (no EndSession), so
     * the computer dials again on the new relay rather than parking this device.
     */
    private fun restartCore() {
        if (stopping) return
        val c = core ?: return
        coreScope.launch {
            runCatching { c.restart() }.onFailure { Log.w(TAG, "remote access failed to restart", it) }
        }
    }

    private fun closeSetupLater() {
        setupTimeout?.cancel()
        setupTimeout = scope.launch {
            delay(SETUP_WINDOW)
            if (!prefs.enabled) shutDown()
        }
    }

    private fun onState(state: RemoteState) {
        if (stopping) return
        tryForeground { startInForeground(remoteNotification(this, state)) }
        if (state is RemoteState.InSession) {
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:session").apply { acquire(12 * 60 * 60 * 1000L) }
            }
        } else {
            releaseWakeLock()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun shutDown() {
        stopping = true
        setupTimeout?.cancel()
        core?.stop()
        setup?.close()
        setup = null
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        // A START that arrived meanwhile has a newer id, so this doesn't drop it.
        stopSelf(lastStartId)
    }

    override fun onDestroy() {
        stopping = true
        core?.stop()
        setup?.close()
        releaseWakeLock()
        RemoteStatus.publish(RemoteState.Off)
        scope.cancel()
        // core.stop() sends EndSession on coreScope: give it its 2 s before cancelling.
        val cs = coreScope
        cs.launch { delay(3.seconds); cs.cancel() }
        super.onDestroy()
    }

    private fun startInForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(REMOTE_NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(REMOTE_NOTIFICATION_ID, n)
        }
    }
}
