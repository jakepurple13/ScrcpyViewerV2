package com.programmersbox.scrcpyviewer.capture.remote.restore

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.time.Duration

/**
 * Runs a pair that can't be cancelled (Kadb's `pair` blocks a thread on sockets with no timeout) so the caller never
 * waits on it: the pair runs in its own scope, launched on one lazily made thread, and the caller awaits it for at
 * most `timeout` (or until the caller is cancelled), then moves on. Only one pair runs at a time, so a pair stuck
 * forever pins at most one thread; a new pair while one is stuck fails at once with an [IOException].
 */
internal class OnePairAtATime {
    private val scope by lazy {
        val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "companion-adb-pair").apply { isDaemon = true } }
        CoroutineScope(SupervisorJob() + thread.asCoroutineDispatcher())
    }
    private val busy = AtomicBoolean(false)

    /** [block]'s result, or null when it took longer than [timeout]. Throws what [block] throws. */
    suspend fun <T> run(timeout: Duration, block: suspend () -> T): T? {
        if (!busy.compareAndSet(false, true)) throw IOException("An earlier pairing is still stuck")
        val pair = try {
            scope.async {
                try {
                    block()
                } finally {
                    busy.set(false)
                }
            }
        } catch (e: Throwable) {
            busy.set(false)
            throw e
        }
        return withTimeoutOrNull(timeout) { pair.await() }
    }
}

/**
 * Waits for one callback answer: [make] builds the listener around a resume function, [start] registers it, and
 * cancelling the wait calls [stop] with it, so no listener outlives the look (an NSD resolve, for one).
 */
internal suspend fun <T, L : Any> awaitCallback(make: ((T) -> Unit) -> L, start: (L) -> Unit, stop: (L) -> Unit): T =
    suspendCancellableCoroutine { cont ->
        val listener = make { v -> if (cont.isActive) cont.resume(v) }
        cont.invokeOnCancellation { runCatching { stop(listener) } }
        start(listener)
    }

/**
 * Whether the pairing notification would be dropped: POST_NOTIFICATIONS not granted (Android 13+), the app's
 * notifications turned off, or its "Remote access setup" channel blocked. A run then can't get its code.
 */
fun pairNotificationsBlocked(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        return true
    }
    val nm = context.getSystemService(NotificationManager::class.java) ?: return true
    if (!nm.areNotificationsEnabled()) return true
    return nm.getNotificationChannel(PAIR_CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
}
