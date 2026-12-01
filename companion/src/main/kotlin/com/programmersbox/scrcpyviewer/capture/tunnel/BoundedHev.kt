package com.programmersbox.scrcpyviewer.capture.tunnel

import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * How long one hev start or stop may take on the tunnel's owner thread. Then the companion gives hev up: see
 * [afterHevHung]. With [HEV_HUNG_GRACE_MS] it stays under the 5 s heartbeat watchdog, the longest the design lets a
 * broken tunnel keep the phone without network.
 */
const val HEV_CALL_BOUND_MS = 3_000L

/** After a hang, how long the stuck native call gets to return before the process ends ([afterHevHung]). */
const val HEV_HUNG_GRACE_MS = 1_000L

/** hev's [op] ("start" or "stop") did not return within its bound: the native layer is wedged. */
class HevHungException(val op: String) : RuntimeException("hev $op did not return in time")

/**
 * Runs [inner]'s start and stop with a bound of [boundMs] each, on a helper thread, so the tunnel's owner thread never
 * waits on a stuck native call longer than that ([HevTunnel.stop] joins hev's thread and can block forever). A call
 * that overruns throws [HevHungException]. From then on hev is [wedged]: its native lock may be held forever, so every
 * later start or stop throws at once instead of piling up threads. [stuck] stays true until the overrun call returns.
 */
class BoundedHev(private val inner: HevControl, private val boundMs: Long = HEV_CALL_BOUND_MS) : HevControl {
    @Volatile
    var wedged = false
        private set

    @Volatile
    private var hung: FutureTask<Unit>? = null

    /** True while a call that overran its bound has still not returned. */
    val stuck: Boolean get() = hung?.isDone == false

    /** Waits up to [ms] for the overrun call to return; true when nothing is stuck (any more). */
    fun awaitUnstuck(ms: Long): Boolean {
        val task = hung ?: return true
        return try {
            task.get(ms, TimeUnit.MILLISECONDS)
            true
        } catch (_: TimeoutException) {
            false
        } catch (_: ExecutionException) {
            true
        }
    }

    /** Reads an atomic in the native layer; it never blocks, so it is not bounded. */
    override val running: Boolean get() = inner.running

    override fun start(tunFd: Int, socksPort: Int, mtu: Int, password: String) =
        bounded("start") { inner.start(tunFd, socksPort, mtu, password) }

    override fun stop() = bounded("stop") { inner.stop() }

    private fun bounded(op: String, block: () -> Unit) {
        if (wedged) throw HevHungException(op)
        val task = FutureTask(block)
        Thread(task, "hev-$op").apply { isDaemon = true }.start()
        try {
            task.get(boundMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            hung = task
            wedged = true
            throw HevHungException(op)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("interrupted while waiting for hev $op", e)
        }
    }
}

/**
 * What the companion does once hev hung, in this order: [closeVpn] (closing the tun fd takes the VPN down, so apps go
 * back to the network directly), [report] the reason to the desktop, then wait up to [graceMs] for the stuck call. If
 * it is still stuck, or it returned but hev's native thread runs ([hevAlive]: a late start runs hev on the tun fd the
 * teardown closed, which may be reused by now, and nothing can stop it since hev is wedged), [exit] ends the process.
 * A stuck thread holds hev's native lock, so this process could never run the tunnel again, and the process ending is
 * what makes Android drop anything of the VPN that is left. A failing step never skips the exit. Returns whether it
 * exited.
 */
fun afterHevHung(
    closeVpn: () -> Unit,
    report: () -> Unit,
    awaitUnstuck: (Long) -> Boolean,
    hevAlive: () -> Boolean,
    graceMs: Long = HEV_HUNG_GRACE_MS,
    exit: () -> Unit,
): Boolean {
    runCatching(closeVpn)
    runCatching(report)
    val returned = runCatching { awaitUnstuck(graceMs) }.getOrDefault(false)
    if (returned && !runCatching(hevAlive).getOrDefault(true)) return false
    exit()
    return true
}
