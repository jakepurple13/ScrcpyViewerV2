package com.programmersbox.scrcpyviewer.capture.tunnel

import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.protocol.RELAY_UPSTREAM_PORT
import com.programmersbox.scrcpyviewer.capture.protocol.StatusReason
import com.programmersbox.scrcpyviewer.capture.protocol.newRelayToken
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "CaptureTunnel"

/** How long hev must stay up after start before it counts as started (Task 2: a stale stop bit can end it at once). */
private const val HEV_SETTLE_MS = 200L

private const val HEALTH_CHECK_MS = 1_000L

/** Why a start failed: the Status [state] to report ("NotInstalled" or "Error") and its [reason], if known. */
data class TunnelFailure(val state: String, val reason: String? = null)

/** The Status reason for a hev call that hung. */
internal fun hungReason(e: HevHungException): String =
    if (e.op == "start") StatusReason.TUNNEL_START_TIMEOUT else StatusReason.TUNNEL_STOP_TIMEOUT

/** What the desktop's Start asked for. */
data class TunnelRun(
    val mode: CaptureMode,
    val packages: List<String>,
    val token: String,
    val blockQuic: Boolean,
    val ipv6Upstream: Boolean,
)

/**
 * The full tunnel: a VPN per [vpnPlan], hev-socks5-tunnel on its fd, and the [SocksServer] + [FlowRelay] that send
 * each flow to the desktop. Every start and stop runs on one owner thread, in order, through the [TunnelPhase] state
 * machine, so a stop can never race a start (the spike's bug) and hev never starts or stops on the main thread.
 * Teardown order: stop accepting SOCKS, stop hev, close the tun fd, close the relays. Every [HEALTH_CHECK_MS] the
 * owner thread checks hev is alive while Running; a dead hev is restarted once on the same fd, and if that fails the
 * tunnel goes down and [onDied] runs (on the owner thread: it must not block on the service's lock), so watched apps
 * are never left on a tun nobody reads.
 *
 * Every hev start and stop is bounded ([BoundedHev], [HEV_CALL_BOUND_MS]). One that hangs closes the VPN without
 * waiting for hev and runs [onHung] once, with its [StatusReason] (on the owner thread; it must not block on the
 * service's lock): the service tells the desktop and, while hev stays stuck, ends the process ([afterHevHung]).
 */
class FullTunnel(
    private val service: VpnService,
    private val onFlow: (uid: Int) -> Unit,
    private val onDied: () -> Unit,
    private val onHung: (reason: String) -> Unit,
    native: HevControl = HevTunnel,
) {
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "capture-tunnel").apply { isDaemon = true } }
    private val bounded = BoundedHev(native)
    private val hev = HevSupervisor(bounded, HEV_SETTLE_MS, Thread::sleep) { Log.w(TAG, it) }
    private var hungReported = false
    private val password = newRelayToken()
    private val connectivity = service.getSystemService(ConnectivityManager::class.java)

    // Owner-thread state.
    private var phase = TunnelPhase.Idle
    private var tun: ParcelFileDescriptor? = null
    private var plan: VpnPlan? = null
    private var socks: SocksServer? = null
    private var relay: FlowRelay? = null

    init {
        worker.scheduleWithFixedDelay(::healthCheck, HEALTH_CHECK_MS, HEALTH_CHECK_MS, TimeUnit.MILLISECONDS)
    }

    /**
     * Starts the tunnel for [run], or reconfigures a running one (a new VPN plan means a new tun fd and a new hev; a
     * new token or Block QUIC setting does not). Blocks until done; never call it on the main thread. Returns null
     * when the tunnel runs, else what to report (the tunnel is then down).
     */
    fun apply(run: TunnelRun): TunnelFailure? {
        check(Looper.myLooper() != Looper.getMainLooper()) { "FullTunnel.apply on the main thread" }
        return try {
            worker.submit<TunnelFailure?> { start(run) }.get(30, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            Log.e(TAG, "tunnel start failed", e.cause)
            TunnelFailure("Error")
        } catch (e: Exception) {
            Log.e(TAG, "tunnel start failed", e)
            TunnelFailure("Error")
        }
    }

    /** After [onHung]: waits up to [ms] for the stuck hev call to return; true when nothing is stuck. */
    fun awaitHevUnstuck(ms: Long): Boolean = bounded.awaitUnstuck(ms)

    /** Whether hev's native thread runs: after a hang, a late start may have started it on a closed fd. */
    val hevRunning: Boolean get() = bounded.running

    /** Tears the tunnel down on the owner thread; returns at once (safe on the main thread). */
    fun stop() {
        runCatching { worker.execute(::teardown) }
    }

    /** [stop], then ends the owner thread once the teardown is done. */
    fun shutdown() {
        stop()
        worker.shutdown()
    }

    private fun start(run: TunnelRun): TunnelFailure? {
        val next = try {
            vpnPlan(run.mode, run.packages, service.packageName, run.ipv6Upstream)
        } catch (_: IllegalArgumentException) {
            teardown()
            return TunnelFailure("NotInstalled")
        }
        if (phase == TunnelPhase.Running && next == plan && hev.running) {
            relay?.token = run.token
            relay?.blockQuic = run.blockQuic
            return null
        }
        phase = transition(phase, TunnelEvent.Start)
            ?: return TunnelFailure("Error").also { Log.w(TAG, "start refused in $phase") }
        val failure = try {
            establishAndRun(next, run)?.let(::TunnelFailure)
        } catch (e: HevHungException) {
            hung(e)
            TunnelFailure("Error", hungReason(e))
        } catch (e: Exception) {
            Log.e(TAG, "tunnel start failed", e)
            TunnelFailure("Error")
        }
        if (failure != null) {
            phase = transition(phase, TunnelEvent.StartFailed)!!
            closeAll()
            return failure
        }
        phase = transition(phase, TunnelEvent.Started)!!
        plan = next
        return null
    }

    /** Builds the VPN and (re)starts hev on it. Returns null on success, else the Status state to report. */
    private fun establishAndRun(next: VpnPlan, run: TunnelRun): String? {
        val r = relay ?: FlowRelay(RELAY_UPSTREAM_PORT, ::ownerUid, onFlow) { Log.d(TAG, it) }.also { relay = it }
        r.token = run.token
        r.blockQuic = run.blockQuic
        val s = socks ?: SocksServer(password, r::handle, log = { Log.d(TAG, it) }, warn = { Log.w(TAG, it) }).also {
            socks = it
            it.start()
        }
        val builder = service.Builder()
            .setSession("Scrcpy Vwr Companion")
            .setMtu(next.mtu)
            .setBlocking(false)
        next.addresses.forEach { builder.addAddress(it.address, it.prefix) }
        next.routes.forEach { builder.addRoute(it.address, it.prefix) }
        next.dnsServers.forEach { builder.addDnsServer(it) }
        var allowed = 0
        for (pkg in next.allowed) {
            try {
                builder.addAllowedApplication(pkg)
                allowed++
            } catch (_: PackageManager.NameNotFoundException) {
                Log.w(TAG, "not installed: $pkg")
            }
        }
        // With no allowed app a VPN covers every app; in Picked mode never establish that.
        if (next.allowed.isNotEmpty() && allowed == 0) return "NotInstalled"
        next.disallowed.forEach { builder.addDisallowedApplication(it) }
        val fresh = builder.establish() ?: return "Error"
        // The new interface has replaced the old one; the old hev reads a dead fd now. The fresh fd is kept first so
        // a stop that hangs still has it closed by the teardown, and the old fd is closed even then.
        val old = tun
        tun = fresh
        try {
            hev.stop()
        } finally {
            old?.let { runCatching { it.close() } }
        }
        if (!hev.start(fresh.fd, s.port, password)) return "Error"
        Log.i(TAG, "tunnel up: mode=${run.mode} allowed=${next.allowed} ipv6=${run.ipv6Upstream} socks=${s.port}")
        return null
    }

    /** On the owner thread: a Running tunnel whose hev died gets one restart, else goes down. Never throws. */
    private fun healthCheck() {
        try {
            if (phase != TunnelPhase.Running) return
            val fd = tun?.fd ?: return
            val port = socks?.port ?: return
            if (hev.ensureRunning(fd, port, password)) return
            Log.e(TAG, "hev died and would not restart; taking the VPN down")
            teardown()
            onDied()
        } catch (e: HevHungException) {
            // teardown() closes the VPN without waiting for hev, which is wedged now.
            hung(e)
            teardown()
        } catch (t: Throwable) {
            Log.e(TAG, "tunnel health check failed", t)
        }
    }

    private fun teardown() {
        val stopping = transition(phase, TunnelEvent.Stop)
        if (stopping == null) {
            // Idle already (or a failed start that cleaned up); nothing to stop.
            if (phase == TunnelPhase.Idle) closeAll()
            return
        }
        phase = stopping
        closeAll()
        phase = transition(phase, TunnelEvent.Stopped)!!
        Log.i(TAG, "tunnel down")
    }

    /**
     * Stop accepting SOCKS, stop hev, close the tun fd, close the relays (the order matters). A hev stop that hangs
     * past its bound does not keep the VPN up: the tun fd is closed anyway and the hang is reported.
     */
    private fun closeAll() {
        socks?.stopAccepting()
        val hang = try {
            hev.stop()
            null
        } catch (e: HevHungException) {
            e
        }
        tun?.let { runCatching { it.close() } }
        tun = null
        plan = null
        relay?.closeAll()
        socks?.closeAll()
        relay = null
        socks = null
        hang?.let(::hung)
    }

    /** Reports the first hang through [onHung]; hev is wedged from then on, so later ones are the same hang. */
    private fun hung(e: HevHungException) {
        if (hungReported) return
        hungReported = true
        Log.e(TAG, "hev ${e.op} did not return within $HEV_CALL_BOUND_MS ms; closing the VPN without it")
        runCatching { onHung(hungReason(e)) }.onFailure { Log.e(TAG, "hang report failed", it) }
    }

    private fun ownerUid(proto: Int, local: java.net.InetSocketAddress, remote: java.net.InetSocketAddress): Int =
        connectivity.getConnectionOwnerUid(proto, local, remote)
}
