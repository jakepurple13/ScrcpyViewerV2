package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryException
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.long
import com.programmersbox.scrcpyviewer.bugreport.trace.string

/**
 * A logcat line recorded in the trace: when ([tsNs]), its [level] letter (V D I W E F, or '?' for a priority logcat
 * doesn't have), [tag], the [pid] and name ([process], null when the trace doesn't know it) of the process that wrote
 * it, and its message ([msg]).
 */
data class TraceLogLine(val tsNs: Long, val level: Char, val tag: String, val pid: Long, val process: String?, val msg: String)

/** The trace's logcat lines, oldest first, at most the query's limit ([capped] when there were more). */
data class LogPage(val lines: List<TraceLogLine>, val capped: Boolean)

/** The most lines the Logcat tab reads from a trace. */
const val LogLinesLimit = 50_000

/** The level letters logcat's priorities 2 to 7 stand for. */
const val LogLevelLetters = "VDIWEF"

/** Logcat's priority [prio] (`android_logs.prio`) as its letter: 2 V, 3 D, 4 I, 5 W, 6 E, 7 F; anything else '?'. */
fun levelLetter(prio: Long?): Char = if (prio != null && prio in 2..7) LogLevelLetters[(prio - 2).toInt()] else '?'

/**
 * The trace's logcat lines from `android_logs`, oldest first (lines at the same time in the order they were logged),
 * at most [limit]; null when the trace has none. Only numbers are formatted into the SQL.
 */
suspend fun logLines(q: suspend (String) -> QueryRows, limit: Int = LogLinesLimit): LogPage? {
    val rows = try {
        q(
            "SELECT l.ts, l.prio, l.tag, coalesce(p.pid, t.tid, 0), p.name, l.msg FROM android_logs l " +
                "LEFT JOIN thread t ON l.utid = t.utid LEFT JOIN process p ON t.upid = p.upid " +
                "ORDER BY l.ts, l.id LIMIT ${limit + 1}",
        ).rows
    } catch (_: QueryException) {
        return null
    }
    if (rows.isEmpty()) return null
    val lines = rows.take(limit).map { r ->
        TraceLogLine(
            tsNs = r.long(0) ?: 0L,
            level = levelLetter(r.long(1)),
            tag = r.string(2).orEmpty(),
            pid = r.long(3) ?: 0L,
            process = r.string(4)?.takeIf { it.isNotBlank() },
            msg = r.string(5).orEmpty(),
        )
    }
    return LogPage(lines, capped = rows.size > limit)
}
