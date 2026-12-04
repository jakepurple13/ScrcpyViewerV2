package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The SQL tab on a real trace. Local only: skipped unless `-PtraceProcessor=PATH` and `-PtraceProcessorTrace=PATH`
 * (the Galaxy A15 trace) are given.
 */
class SqlRealTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)
    private val trace: Path? = System.getProperty("scrcpyviewer.traceProcessorTrace")?.let(Path::of)?.takeIf(Files::exists)

    private fun withSession(block: suspend (TraceProcessorSession) -> Unit) {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        val session = runBlocking { TraceProcessorSession.start(binary!!, trace!!) }
        try {
            runBlocking { block(session) }
        } finally {
            session.close()
        }
    }

    /** Every example chip's query passes the read-only check and returns rows on v59.1. */
    @Test
    fun examplesAllRunOnA15() = withSession { session ->
        for (ex in SqlExamples) {
            val sql = assertIs<SqlCheck.Ok>(checkReadOnlySql(ex.sql), ex.label).sql
            val rows = session.query(sql)
            assertTrue(rows.rows.isNotEmpty(), "${ex.label}: rows")
            assertTrue(rows.columns.isNotEmpty(), "${ex.label}: columns")
        }
    }

    /** INCLUDE PERFETTO MODULE runs alone, and its tables are there for the next query. */
    @Test
    fun includeModuleThenSelect() = withSession { session ->
        val include = assertIs<SqlCheck.Ok>(checkReadOnlySql("INCLUDE PERFETTO MODULE android.frames.timeline;")).sql
        session.query(include)
        session.query("SELECT COUNT(*) FROM android_frames")
    }

    /**
     * A cancelled long query leaves the shared session usable: the next query (another tab's) answers once the
     * processor has finished the cancelled statement.
     */
    @Test
    fun cancelLeavesSessionUsable() = withSession { session ->
        coroutineScopeTest(session)
    }

    private suspend fun coroutineScopeTest(session: TraceProcessorSession) = kotlinx.coroutines.coroutineScope {
        val state = SqlState(session::query, this)
        state.setText("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 30000000) SELECT COUNT(*) FROM c")
        state.run()
        delay(200)
        assertEquals(SqlResult.Running, state.result.value)
        state.cancel()
        assertEquals(null, state.result.value)
        val after = withTimeout(60_000) { session.query("SELECT 1 AS one") }
        assertEquals(listOf(listOf<Any?>(1L)), after.rows)
        delay(100)
        assertEquals(null, state.result.value, "nothing published after cancel")
    }
}
