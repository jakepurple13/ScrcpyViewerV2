package com.programmersbox.scrcpyviewer.capture

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage
import com.programmersbox.scrcpyviewer.capture.protocol.HEARTBEAT_MS
import com.programmersbox.scrcpyviewer.capture.protocol.HEARTBEAT_TIMEOUT_MS
import com.programmersbox.scrcpyviewer.capture.protocol.RELAY_DEVICE_PORT
import com.programmersbox.scrcpyviewer.capture.tunnel.DEBUG_HANG_HEV_STOP_FILE
import com.programmersbox.scrcpyviewer.capture.tunnel.DebugHangingHev
import com.programmersbox.scrcpyviewer.capture.tunnel.FullTunnel
import com.programmersbox.scrcpyviewer.capture.tunnel.HevControl
import com.programmersbox.scrcpyviewer.capture.tunnel.HevTunnel
import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelRun
import com.programmersbox.scrcpyviewer.capture.tunnel.afterHevHung
import com.programmersbox.scrcpyviewer.capture.tunnel.privateDnsLabel
import com.programmersbox.scrcpyviewer.capture.ui.CAPTURE_NOTIFICATION_ID
import com.programmersbox.scrcpyviewer.capture.ui.captureNotification
import com.programmersbox.scrcpyviewer.capture.ui.ensureCaptureChannel
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

private const val TAG = "CaptureVpn"
private const val START_TIMEOUT_MS = 10_000L

/**
 * The capture VPN. Started by [StartActivity]; it then only listens on the control socket and routes nothing until a
 * trusted `Start` arrives. It stops itself if none comes within 10 s. Two ways to capture:
 * - Full tunnel ([FullTunnel], where [HevTunnel.available]): every TCP and UDP flow of the picked apps (or of every
 *   app but this one, in All mode) goes through hev-socks5-tunnel to the desktop with per-flow attribution.
 * - Proxy (phase 1, devices without the tunnel library): a per-app VPN whose only job is its HTTP proxy ([Relay]).
 *   Picked mode only.
 * Status states sent to the desktop: Idle, Watching, Disconnected (see [statusName]) and NoConsent / NotInstalled /
 * Error. Every Status also carries the underlying network's Private DNS mode and whether the tunnel is available.
 */
class CaptureVpnService : VpnService() {
    private val lock = Any()
    private lateinit var scheduler: ScheduledExecutorService
    private var control: ControlLink? = null
    private var relay: Relay? = null
    private var tunnel: FullTunnel? = null
    private var vpn: ParcelFileDescriptor? = null
    private var watchdog: Watchdog? = null
    private var startTimeout: ScheduledFuture<*>? = null

    /** The desktop's latest Start; its token goes in every relayed connection. */
    private var lastStart: ControlMessage.Start? = null
    private val relayToken get() = lastStart?.token.orEmpty()
    @Volatile private var lastSent: CaptureState? = null

    /**
     * The seq of the last Start applied, echoed in every Status. Set after the state holds that Start's result, and
     * read before the state, so a Status never pairs an older mode with a newer seq. A new run's Hello clears it.
     */
    private val appliedSeq = AppliedSeq()
    @Volatile private var lastNotified: String? = null

    override fun onCreate() {
        super.onCreate()
        scheduler = Executors.newSingleThreadScheduledExecutor { Thread(it, "capture-tick").apply { isDaemon = true } }
        ensureCaptureChannel(this)
        startInForeground(captureNotification(this, CaptureStateHolder.state.value))
        if (HevTunnel.available) {
            tunnel = FullTunnel(this, ::onRequest, { scheduler.execute(::onTunnelDied) }, ::onTunnelHung, hevNative())
        }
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
        // First, and without the lock (a control thread may hold it while it waits on the tunnel): the tunnel stops
        // on its own thread; hev never stops on the main thread.
        tunnel?.shutdown()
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
            is ControlMessage.Hello -> {
                // A new desktop run: its seqs say nothing about the last run's Starts.
                appliedSeq.onMessage(m)
                control?.send(ControlMessage.Hello(appVersion()))
            }
            is ControlMessage.Heartbeat -> watchdog?.beat()
            is ControlMessage.Start, is ControlMessage.Update -> synchronized(lock) {
                if (m is ControlMessage.Start) {
                    startTimeout?.cancel(false)
                    lastStart = m
                    lateinit var dog: Watchdog
                    dog = Watchdog(HEARTBEAT_TIMEOUT_MS.toLong(), System::currentTimeMillis) { onWatchdogExpired(dog) }
                    watchdog = dog
                } else if (CaptureStateHolder.state.value !is CaptureState.Watching) {
                    return
                }
                watchdog?.beat()
                val now = System.currentTimeMillis()
                val next = reduce(CaptureStateHolder.state.value, m, now)
                if (wantsVpn(next) && establish(next as CaptureState.Watching)) {
                    // Reduce again atomically so counts added meanwhile by the relay are kept.
                    CaptureStateHolder.update { reduce(it, m, now) }
                } else if (!wantsVpn(next) && next is CaptureState.Watching) {
                    // No app picked yet: watching, but with no VPN (one with no allowed app would route every app).
                    closeVpn()
                    CaptureStateHolder.update { reduce(it, m, now) }
                } else {
                    teardown()
                    CaptureStateHolder.update { CaptureState.Idle }
                }
                if (m is ControlMessage.Start) appliedSeq.applied(m)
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

    /** hev died and would not restart; the tunnel is already down. Stop watching and tell the desktop. */
    private fun onTunnelDied() {
        val packages = synchronized(lock) {
            val s = CaptureStateHolder.state.value
            teardown()
            CaptureStateHolder.update { CaptureState.Idle }
            (s as? CaptureState.Watching)?.packages.orEmpty()
        }
        sendStatus("Error", packages)
        sendStatusIfChanged()
    }

    /**
     * A hev start or stop hung past its bound; the tunnel already closed its tun fd. On its own thread (the scheduler
     * may be shut down by now, and the exit must still happen): VPN down, tell the desktop why ([reason], so it says
     * the capture app stopped), stop the service, and end the process if hev is still stuck ([afterHevHung]), all
     * within the 5 s watchdog.
     */
    private fun onTunnelHung(reason: String) {
        Thread({
            var packages = emptyList<String>()
            afterHevHung(
                closeVpn = {
                    synchronized(lock) {
                        packages = (CaptureStateHolder.state.value as? CaptureState.Watching)?.packages.orEmpty()
                        teardown()
                        CaptureStateHolder.update { CaptureState.Idle }
                    }
                },
                report = {
                    Log.e(TAG, "hev hung ($reason); the VPN is down")
                    sendStatus("Error", packages, reason = reason)
                    lastSent = CaptureStateHolder.state.value
                    stopSelf()
                },
                awaitUnstuck = { ms -> tunnel?.awaitHevUnstuck(ms) ?: true },
                hevAlive = { tunnel?.hevRunning == true },
                exit = {
                    Log.e(TAG, "hev is still stuck; ending the process so the phone gets its network back")
                    Process.killProcess(Process.myPid())
                },
            )
        }, "capture-hev-hung").start()
    }

    /**
     * hev itself, or in a debuggable build with [DEBUG_HANG_HEV_STOP_FILE] in the app's external files dir, a hev
     * whose stop hangs (to check the hang handling on a device: `adb shell touch` the file).
     */
    private fun hevNative(): HevControl {
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val flag = if (debuggable) getExternalFilesDir(null)?.let { File(it, DEBUG_HANG_HEV_STOP_FILE) } else null
        return if (flag != null) DebugHangingHev(HevTunnel, flag::exists) else HevTunnel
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
        val seq = appliedSeq.value
        val s = CaptureStateHolder.state.value
        lastSent = s
        val (packages, counts) = when (s) {
            is CaptureState.Watching -> s.packages to s.counts
            is CaptureState.Disconnected -> s.packages to emptyMap()
            CaptureState.Idle -> emptyList<String>() to emptyMap()
        }
        // The mode is sent once the state holds it, which is after establish() set the VPN up for it: the desktop
        // treats flows without an owner as any app's until the phone says Picked.
        sendStatus(s.statusName, packages, counts, (s as? CaptureState.Watching)?.mode, seq = seq)
    }

    private fun sendStatus(
        state: String,
        packages: List<String>,
        counts: Map<String, Int> = emptyMap(),
        mode: CaptureMode? = null,
        reason: String? = null,
        seq: Long? = appliedSeq.value,
    ) {
        control?.send(ControlMessage.Status(state, packages, counts, privateDns(), HevTunnel.available, mode, reason, seq))
    }

    /**
     * The underlying network's Private DNS mode. This app is outside its own VPN in both modes, so its active network
     * is the underlying one. Null when unknown.
     */
    private fun privateDns(): String? = try {
        val cm = getSystemService(ConnectivityManager::class.java)
        cm.activeNetwork?.let(cm::getLinkProperties)?.let { privateDnsLabel(it.isPrivateDnsActive, it.privateDnsServerName) }
    } catch (e: RuntimeException) {
        Log.w(TAG, "private DNS lookup failed: $e")
        null
    }

    /** (Re)establishes the VPN for [w]: the full tunnel where available, else the phase-1 proxy. Call under [lock]. */
    private fun establish(w: CaptureState.Watching): Boolean {
        if (prepare(this) != null) {
            Log.w(TAG, "VPN consent missing (appops ACTIVATE_VPN)")
            sendStatus("NoConsent", w.packages)
            return false
        }
        val t = tunnel ?: return establishProxy(w)
        val start = lastStart
        val failure = t.apply(
            TunnelRun(
                mode = w.mode,
                packages = w.packages,
                token = relayToken,
                blockQuic = start?.blockQuic ?: true,
                ipv6Upstream = start?.ipv6Upstream ?: false,
            ),
        )
        if (failure != null) {
            sendStatus(failure.state, w.packages, reason = failure.reason)
            return false
        }
        return true
    }

    /** The phase-1 proxy VPN for [w]'s packages; the new interface replaces the old one. Call under [lock]. */
    private fun establishProxy(w: CaptureState.Watching): Boolean {
        val packages = w.packages
        if (w.mode == CaptureMode.All) {
            // A proxy VPN covering every app is not offered: without the tunnel, All mode is unavailable.
            Log.w(TAG, "All apps mode needs the full tunnel, which this device lacks")
            sendStatus("Error", packages)
            return false
        }
        val builder = Builder()
            .setSession("Scrcpy Vwr Companion")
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
            sendStatus("NotInstalled", packages)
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
            sendStatus("Error", packages)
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
        tunnel?.stop()
        vpn?.let { runCatching { it.close() } }
        vpn = null
        relay?.close()
        relay = null
    }

    /** One request (proxy) or flow (tunnel) from [uid]. */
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
