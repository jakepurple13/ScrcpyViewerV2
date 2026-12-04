package com.programmersbox.scrcpyviewer.bugreport.trace

// Asking the processor for rows where a missing table or module (a [QueryException]) means no data, not a failure.
// Shared by the Overview's facts and the viewer tabs' queries.

/** [sql]'s rows, or none when the processor can't run it. */
internal suspend fun rowsOrEmpty(q: suspend (String) -> QueryRows, sql: String): List<List<Any?>> = try {
    q(sql).rows
} catch (_: QueryException) {
    emptyList()
}

/**
 * The rows of the first of [sqls] that runs (a missing module or table is a [QueryException]); with [skipEmpty], the
 * first that runs and has rows. None of them: empty.
 */
internal suspend fun firstRows(q: suspend (String) -> QueryRows, sqls: List<String>, skipEmpty: Boolean): List<List<Any?>> {
    for (sql in sqls) {
        val found = try {
            q(sql).rows
        } catch (_: QueryException) {
            continue
        }
        if (!skipEmpty || found.isNotEmpty()) return found
    }
    return emptyList()
}

/** The trace's start and end timestamps from `trace_bounds`; 0..0 when the processor can't say. */
internal suspend fun traceRange(q: suspend (String) -> QueryRows): LongRange {
    val bounds = rowsOrEmpty(q, "SELECT start_ts, end_ts FROM trace_bounds").firstOrNull()
    return (bounds?.long(0) ?: 0L)..(bounds?.long(1) ?: 0L)
}
