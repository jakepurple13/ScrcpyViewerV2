package com.programmersbox.scrcpyviewer.capture.remote

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.programmersbox.scrcpyviewer.remote.LocalSetup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.time.Duration.Companion.minutes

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
 * Keeps this device reachable by linked computers (spec 5.1). Started by adb (`am start-foreground-service`), which
 * holds DUMP as the manifest requires, or by the companion itself. Linking happens only on the setup socket, which
 * answers adb (shell) and root alone.
 */
class RemoteAccessService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir by lazy { File(filesDir, "remote") }
    private val linked by lazy { LinkedComputers(dir) }
    private val prefs by lazy { RemotePrefs(dir) }
    private var core: RemoteAccessCore? = null
    private var setup: LocalSetupServer? = null
    private var setupTimeout: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureRemoteChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        startInForeground(remoteNotification(this, core?.state?.value ?: RemoteState.Off))
        when {
            action == ACTION_END_SESSION -> core?.endSession()
            !restartDecision(action, prefs.enabled) -> {
                if (action == ACTION_STOP) prefs.enabled = false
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
                .onFailure { Log.w(TAG, "setup socket unavailable", it) }.getOrNull()
        }
        if (prefs.enabled) turnOn() else closeSetupLater()
    }

    private fun handleSetup(m: LocalSetup): LocalSetup {
        if (!AndroidIroh.available) {
            return LocalSetup.Done(false, "Remote access isn't available on this device: it needs a 64-bit ARM or x86_64 CPU.")
        }
        val c = ensureCore()
        val id = transportId()
        return LocalSetupHandler(id, linked, prefs, { deviceHello(this) }, onEnable = ::turnOn, onDisable = {
            c.stop()
            shutDown()
        }).handle(m)
    }

    private fun transportId() = AndroidIroh.transport(this).peerIdOf(IdentityStore(dir).loadOrCreate())

    @Synchronized
    private fun ensureCore(): RemoteAccessCore = core ?: RemoteAccessCore(
        AndroidIroh.transport(this), IdentityStore(dir).loadOrCreate(), linked, { deviceHello(this) }, scope,
    ).also { c ->
        core = c
        scope.launch { c.state.collect(::onState) }
        scope.launch {
            c.events.collect { e ->
                if (e == RemoteEvent.DisableRequested) {
                    prefs.enabled = false
                    shutDown()
                }
            }
        }
    }

    private fun turnOn() {
        if (!AndroidIroh.available) return shutDown()
        setupTimeout?.cancel()
        val c = ensureCore()
        scope.launch {
            runCatching { c.start() }.onFailure { Log.w(TAG, "remote access failed to start", it) }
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
        startInForeground(remoteNotification(this, state))
        if (state is RemoteState.InSession) {
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:session").apply { acquire(12 * 60 * 60 * 1000L) }
            }
        } else {
            wakeLock?.takeIf { it.isHeld }?.release()
            wakeLock = null
        }
    }

    private fun shutDown() {
        setupTimeout?.cancel()
        core?.stop()
        setup?.close()
        setup = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        core?.stop()
        setup?.close()
        wakeLock?.takeIf { it.isHeld }?.release()
        scope.cancel()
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
