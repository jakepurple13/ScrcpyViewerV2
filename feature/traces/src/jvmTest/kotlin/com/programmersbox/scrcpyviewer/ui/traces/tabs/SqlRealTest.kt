package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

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
     * The session-changing statements are refused, and each of them really would change v59.1's session: run directly,
     * each succeeds and leaves something behind for the next query.
     */
    @Test
    fun sessionChangesAreRefusedAndWouldChangeTheSession() = withSession { session ->
        val changes = listOf(
            "SELECT import('android.frames.timeline')" to "SELECT COUNT(*) FROM android_frames",
            "SELECT create_function('vwr_f()', 'INT', 'SELECT 1')" to "SELECT vwr_f()",
            "SELECT \"create_function\"('vwr_q()', 'INT', 'SELECT 7')" to "SELECT vwr_q()",
            "SELECT [create_view_function]('vwr_w()', 'x INT', 'SELECT 3 AS x')" to "SELECT * FROM vwr_w()",
            "SELECT run_metric('android/android_startup.sql')" to "SELECT COUNT(*) FROM android_startup_output",
            "SELECT create_view_function('vwr_v()', 'x INT', 'SELECT 1 AS x')" to "SELECT * FROM vwr_v()",
            "CREATE PERFETTO FUNCTION vwr_g() RETURNS INT AS SELECT 2" to "SELECT vwr_g()",
        )
        for ((change, after) in changes) {
            assertEquals(SqlCheck.Refused(SessionChangeText), checkReadOnlySql(change), change)
            session.query(change)
            session.query(after)
        }
    }

    /** The processor's decimals (doubles) show without an exponent. */
    @Test
    fun decimalsArePlain() = withSession { session ->
        val row = session.query("SELECT 1e-7 AS tiny, 1e20 AS big, 2.5 AS half, 10 / 4.0 AS q").rows.single()
        assertEquals(listOf("0.0000001", "100000000000000000000", "2.5", "2.5"), row.map(::sqlCellText))
    }

    /**
     * A cancelled query that ends on its own leaves the shared session usable and asks for no reload: the next query
     * (another tab's) answers once the processor has finished the cancelled statement.
     */
    @Test
    fun cancelLeavesSessionUsable() = withSession { session ->
        coroutineScope {
            var reloads = 0
            val state = SqlState(session::query, this, reloader = { { reloads++ } })
            state.setText("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 30000000) SELECT COUNT(*) FROM c")
            state.run()
            delay(200)
            assertEquals(SqlResult.Running, state.result.value)
            state.cancel()
            assertEquals(null, state.result.value)
            val after = withTimeout(60_000) { session.query("SELECT 1 AS one") }
            assertEquals(listOf(listOf<Any?>(1L)), after.rows)
            delay(StuckProbeTimeout + 1.seconds)
            assertEquals(0, reloads, "the probe answered: no reload")
            assertEquals(null, state.result.value, "nothing published after cancel")
        }
    }

    /**
     * A runaway query (no end) keeps the processor busy after its cancel: the probe gets no answer, the trace is read
     * again in a new processor, and the next query answers there.
     */
    @Test
    fun runawayCancelReloads() {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        var current = runBlocking { TraceProcessorSession.start(binary!!, trace!!) }
        val started = mutableListOf(current)
        try {
            runBlocking {
                coroutineScope {
                    val fresh = CompletableDeferred<TraceProcessorSession>()
                    var reloads = 0
                    val state = SqlState({ q -> current.query(q) }, this, reloader = {
                        val stuck = current
                        {
                            reloads++
                            launch(Dispatchers.IO) {
                                stuck.close()
                                current = TraceProcessorSession.start(binary!!, trace!!).also { started += it }
                                fresh.complete(current)
                            }
                        }
                    })
                    state.setText("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM c) SELECT max(x) FROM c")
                    state.run()
                    delay(300)
                    state.cancel()
                    val next = withTimeout(60_000) { fresh.await() }
                    assertEquals(1, reloads)
                    assertEquals(StuckReloadedText, state.note.value)
                    val after = withTimeout(30_000) { next.query("SELECT 1 AS one") }
                    assertEquals(listOf(listOf<Any?>(1L)), after.rows)
                }
            }
        } finally {
            started.forEach { it.close() }
        }
    }
}
