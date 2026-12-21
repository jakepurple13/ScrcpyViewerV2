package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.NetworkCondition

/** How soon after a failure the same request counts as its retry. */
private const val RETRY_WITHIN_MS = 2_000L

/** A condition that loses data, so the list marks the apps' retries. */
fun NetworkCondition.marksRetries(): Boolean = !isNormal && !isOffline && lossPercent > 0

/** A failed request: a connection error or a 5xx. */
private fun Exchange.failed(): Boolean = error != null || (status ?: 0) >= 500

/**
 * The ids of [rows] that repeat a failed request (same host, path and method) within 2 s of its end: the app's
 * retries under a lossy condition. Only the list shows them; nothing records them.
 */
fun retriedIds(rows: List<Exchange>): Set<Long> {
    val out = HashSet<Long>()
    val byKey = rows.groupBy { Triple(it.host, pathOf(it), it.method) }
    for (group in byKey.values) {
        if (group.size < 2) continue
        val sorted = group.sortedBy { it.startedAt }
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            if (!prev.failed()) continue
            val end = prev.startedAt + (prev.timing.totalMs ?: 0L)
            if (sorted[i].startedAt - end in 0..RETRY_WITHIN_MS) out += sorted[i].id
        }
    }
    return out
}

/** "Server 120 ms · Slow 3G +544 ms": what the exchange took without the condition, and what the condition added. */
fun addedHeadline(e: Exchange, conditionName: String?): String? {
    val added = e.timing.addedMs ?: return null
    val total = e.timing.totalMs ?: return null
    return "Server ${(total - added).coerceAtLeast(0)} ms · ${conditionName ?: "Conditions"} +$added ms"
}
