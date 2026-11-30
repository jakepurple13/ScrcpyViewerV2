package com.programmersbox.scrcpyviewer.capture

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage
import com.programmersbox.scrcpyviewer.capture.protocol.HEARTBEAT_MS
import com.programmersbox.scrcpyviewer.capture.protocol.HEARTBEAT_TIMEOUT_MS
import com.programmersbox.scrcpyviewer.capture.protocol.RELAY_DEVICE_PORT
import com.programmersbox.scrcpyviewer.capture.ui.CAPTURE_NOTIFICATION_ID
import com.programmersbox.scrcpyviewer.capture.ui.captureNotification
import com.programmersbox.scrcpyviewer.capture.ui.ensureCaptureChannel
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

private const val TAG = "CaptureVpn"
private const val START_TIMEOUT_MS = 10_000L

/**
 * Per-app VPN whose only job is its HTTP proxy (the [Relay]). Started by [StartActivity]; it then only listens on the
 * control socket and routes nothing until a trusted `Start` arrives. It stops itself if none comes within 10 s.
 * Status states sent to the desktop: Idle, Watching, Disconnected (see [statusName]) and NoConsent / NotInstalled /
 * Error.
 */
class CaptureVpnService : VpnService() {
    private val lock = Any()
    private lateinit var scheduler: ScheduledExecutorService
    private var control: ControlLink? = null
    private var relay: Relay? = null
    private var vpn: ParcelFileDescriptor? = null
    private var watchdog: Watchdog? = null
    private var startTimeout: ScheduledFuture<*>? = null

    /** The relay token of the desktop's latest Start; every relayed connection carries it. */
    private var relayToken = ""
    @Volatile private var lastSent: CaptureState? = null
    @Volatile private var lastNotified: String? = null

    override fun onCreate() {
        super.onCreate()
        scheduler = Executors.newSingleThreadScheduledExecutor { Thread(it, "capture-tick").apply { isDaemon = true } }
        ensureCaptureChannel(this)
        startInForeground(captureNotification(this, CaptureStateHolder.state.value))
        try {
            control = ControlLink(::onControl).also { it.start() }
        } catch (e: IOException) {
            Log.e(TAG, "control socket unavailable", e)
        }
        scheduler.scheduleWithFixedDelay(::tick, HEARTBEAT_MS.toLong(), HEARTBEAT_MS.toLong(), TimeUnit.MILLISECONDS)
        startTimeout = scheduler.schedule({ stopIfNeverStarted() }, START_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            scheduler.execute { stopOnPhone() }
        } else if (control == null) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        // Another VPN took over or the user turned ours off in Settings.
        scheduler.execute { stopOnPhone() }
    }

    override fun onDestroy() {
        synchronized(lock) {
            teardown()
            CaptureStateHolder.update { CaptureState.Idle }
        }
        control?.close()
        scheduler.shutdownNow()
        super.onDestroy()
    }

    private fun onControl(m: ControlMessage) {
        when (m) {
            is ControlMessage.Hello -> control?.send(ControlMessage.Hello(appVersion()))
            is ControlMessage.Heartbeat -> watchdog?.beat()
            is ControlMessage.Start, is ControlMessage.Update -> synchronized(lock) {
                if (m is ControlMessage.Start) {
                    startTimeout?.cancel(false)
                    relayToken = m.token
                    lateinit var dog: Watchdog
                    dog = Watchdog(HEARTBEAT_TIMEOUT_MS.toLong(), System::currentTimeMillis) { onWatchdogExpired(dog) }
                    watchdog = dog
                } else if (CaptureStateHolder.state.value !is CaptureState.Watching) {
                    return
                }
                watchdog?.beat()
                val now = System.currentTimeMillis()
                val next = reduce(CaptureStateHolder.state.value, m, now)
                if (wantsVpn(next) && establish((next as CaptureState.Watching).packages)) {
                    // Reduce again atomically so counts added meanwhile by the relay are kept.
                    CaptureStateHolder.update { reduce(it, m, now) }
                } else if (next is CaptureState.Watching && next.packages.isEmpty()) {
                    // No app picked yet: watching, but with no VPN (one with no allowed app would route every app).
                    closeVpn()
                    CaptureStateHolder.update { reduce(it, m, now) }
                } else {
                    teardown()
                    CaptureStateHolder.update { CaptureState.Idle }
                }
            }
            ControlMessage.Stop -> {
                synchronized(lock) {
                    teardown()
                    CaptureStateHolder.update { CaptureState.Idle }
                }
                sendStatus()
                stopSelf()
            }
            is ControlMessage.Status, ControlMessage.StoppedOnPhone -> Unit
        }
        sendStatusIfChanged()
    }

    private fun onWatchdogExpired(dog: Watchdog) {
        synchronized(lock) {
            // A Start may have replaced this watchdog while it was firing.
            if (watchdog !== dog) return
            Log.i(TAG, "heartbeats stopped; tearing the VPN down")
            teardown()
            CaptureStateHolder.update { expire(it, System.currentTimeMillis()) }
        }
    }

    /** Notification Stop or a revoked VPN: stop locally and tell the desktop. */
    private fun stopOnPhone() {
        synchronized(lock) {
            teardown()
            CaptureStateHolder.update { reduce(it, ControlMessage.StoppedOnPhone, System.currentTimeMillis()) }
        }
        control?.send(ControlMessage.StoppedOnPhone)
        sendStatus()
        stopSelf()
    }

    private fun stopIfNeverStarted() {
        if (CaptureStateHolder.state.value == CaptureState.Idle && vpn == null) {
            Log.i(TAG, "no Start within ${START_TIMEOUT_MS} ms; stopping")
            stopSelf()
        }
    }

    private fun tick() = runTick(
        check = { watchdog?.check() },
        onError = { Log.e(TAG, "tick failed", it) },
    ) {
        control?.send(ControlMessage.Heartbeat(System.currentTimeMillis()))
        sendStatusIfChanged()
        val state = CaptureStateHolder.state.value
        val key = when (state) {
            is CaptureState.Watching -> "${state.packages}"
            else -> state.statusName
        }
        if (key != lastNotified) {
            lastNotified = key
            getSystemService(NotificationManager::class.java).notify(CAPTURE_NOTIFICATION_ID, captureNotification(this, state))
        }
    }

    private fun sendStatusIfChanged() {
        if (CaptureStateHolder.state.value != lastSent) sendStatus()
    }

    private fun sendStatus() {
        val s = CaptureStateHolder.state.value
        lastSent = s
        val (packages, counts) = when (s) {
            is CaptureState.Watching -> s.packages to s.counts
            is CaptureState.Disconnected -> s.packages to emptyMap()
            CaptureState.Idle -> emptyList<String>() to emptyMap()
        }
        control?.send(ControlMessage.Status(s.statusName, packages, counts))
    }

    /** (Re)establishes the VPN for [packages]; the new interface replaces the old one. Call under [lock]. */
    private fun establish(packages: List<String>): Boolean {
        if (prepare(this) != null) {
            Log.w(TAG, "VPN consent missing (appops ACTIVATE_VPN)")
            control?.send(ControlMessage.Status("NoConsent", packages, emptyMap()))
            return false
        }
        val builder = Builder()
            .setSession("Scrcpy Vwr Capture")
            .addAddress("10.111.222.1", 32)
            .addRoute("10.111.222.0", 30)
            .setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", RELAY_DEVICE_PORT))
        val uids = HashSet<Int>()
        for (pkg in packages) {
            try {
                builder.addAllowedApplication(pkg)
                uids += packageManager.getPackageUid(pkg, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                Log.w(TAG, "not installed: $pkg")
            }
        }
        // With no allowed app a VPN covers every app; never establish that. Tell the desktop at once.
        if (uids.isEmpty()) {
            control?.send(ControlMessage.Status("NotInstalled", packages, emptyMap()))
            return false
        }
        try {
            val r = relay ?: Relay(getSystemService(ConnectivityManager::class.java), ::onRequest).also {
                relay = it
                it.start()
            }
            r.token = relayToken
            r.watchedUids = uids
            val next = builder.establish() ?: return false
            vpn?.let { runCatching { it.close() } }
            vpn = next
            Log.i(TAG, "VPN up for $packages")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "establish failed", e)
            control?.send(ControlMessage.Status("Error", packages, emptyMap()))
            return false
        }
    }

    /** VPN down and every relayed connection closed, so apps reconnect directly. Call under [lock]. */
    private fun teardown() {
        watchdog = null
        closeVpn()
    }

    /**
     * VPN and relay down, the watchdog kept: watching no app. Call under [lock]. The VPN goes first: while it is up
     * its proxy setting points apps at 127.0.0.1:8899, and with the relay closed first another app could bind it.
     */
    private fun closeVpn() {
        vpn?.let { runCatching { it.close() } }
        vpn = null
        relay?.close()
        relay = null
    }

    /** [uid] is a watched app's: the relay serves no other. */
    private fun onRequest(uid: Int) {
        val packages = packageManager.getPackagesForUid(uid) ?: return
        CaptureStateHolder.update { s -> packages.fold(s, ::countRequest) }
    }

    private fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()

    private fun startInForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(CAPTURE_NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(CAPTURE_NOTIFICATION_ID, n)
        }
    }

    companion object {
        const val ACTION_STOP = "com.programmersbox.scrcpyviewer.capture.STOP"
    }
}
