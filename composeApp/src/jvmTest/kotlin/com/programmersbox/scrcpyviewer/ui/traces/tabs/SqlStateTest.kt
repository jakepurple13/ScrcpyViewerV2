package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryException
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SqlStateTest {
    private val asked = mutableListOf<String>()
    private val rows = QueryRows(listOf("a"), listOf(listOf(1L)))
    private val answer: suspend (String) -> QueryRows = { asked += it; rows }

    @Test
    fun badQueryShowsError() = runTest {
        val s = SqlState({ throw QueryException("no such table: nope") }, backgroundScope)
        s.setText("SELECT * FROM nope")
        s.run()
        runCurrent()
        assertEquals(SqlResult.Error("no such table: nope"), s.result.value)
    }

    @Test
    fun zeroRowsShowsNoRows() = runTest {
        val s = SqlState({ QueryRows(listOf("a"), emptyList()) }, backgroundScope)
        s.setText("SELECT 1 AS a WHERE 0")
        s.run()
        runCurrent()
        val r = assertIs<SqlResult.Rows>(s.result.value)
        assertTrue(r.rows.rows.isEmpty())
        assertEquals("0 rows · ${r.ms} ms", sqlCountText(0, r.ms))
    }

    @Test
    fun rowsAndTime() = runTest {
        val s = SqlState(answer, backgroundScope)
        s.setText("  select a from t  ")
        s.run()
        runCurrent()
        assertEquals(rows, assertIs<SqlResult.Rows>(s.result.value).rows)
        assertEquals(listOf("select a from t"), asked)
        assertEquals("1,234 rows · 85 ms", sqlCountText(1234, 85))
        assertEquals("1 row · 3 ms", sqlCountText(1, 3))
    }

    /** RF3: cancel stops waiting at once, and the answer that comes later is never published. */
    @Test
    fun cancelStopsRunning() = runTest {
        val gate = CompletableDeferred<QueryRows>()
        var cancelled = false
        val s = SqlState({
            try {
                gate.await()
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }, backgroundScope)
        s.setText("SELECT 1")
        s.run()
        runCurrent()
        assertEquals(SqlResult.Running, s.result.value)
        s.cancel()
        runCurrent()
        assertNull(s.result.value, "back to what was shown before")
        assertTrue(cancelled, "the query's wait was cancelled")
        gate.complete(rows)
        runCurrent()
        assertNull(s.result.value, "nothing published after cancel")
    }

    /** Cancel keeps the earlier answer on screen. */
    @Test
    fun cancelKeepsEarlierResult() = runTest {
        var gate: CompletableDeferred<QueryRows>? = null
        val s = SqlState({ gate?.await() ?: rows }, backgroundScope)
        s.setText("SELECT 1")
        s.run()
        runCurrent()
        val first = assertIs<SqlResult.Rows>(s.result.value)
        gate = CompletableDeferred()
        s.run()
        runCurrent()
        s.cancel()
        runCurrent()
        assertEquals(first, s.result.value)
    }

    /** A processor that never answers after a cancel: its restart is asked for once, and the note says so. */
    @Test
    fun stuckAfterCancelReloads() = runTest {
        var asks = 0
        var restarts = 0
        val s = SqlState({ awaitCancellation() }, backgroundScope, reloader = { asks++; { restarts++ } })
        s.setText("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM c) SELECT max(x) FROM c")
        s.run()
        runCurrent()
        s.cancel()
        runCurrent()
        assertNull(s.note.value, "not before the probe times out")
        advanceTimeBy(StuckProbeTimeout + 1.seconds)
        runCurrent()
        assertEquals(1, asks)
        assertEquals(1, restarts, "restarted once")
        assertEquals(StuckReloadedText, s.note.value)
        s.cancel()
        advanceTimeBy(StuckProbeTimeout + 1.seconds)
        assertEquals(1, restarts, "a cancel with nothing running does nothing")
        s.setText("SELECT 1")
        s.run()
        assertNull(s.note.value, "the next run clears the note")
    }

    /** The cancelled statement ends and the probe answers: no restart. */
    @Test
    fun finishedAfterCancelDoesNotReload() = runTest {
        val gate = CompletableDeferred<QueryRows>()
        var restarts = 0
        val s = SqlState({ sql -> if (sql == "SELECT 1") rows else gate.await() }, backgroundScope, reloader = { { restarts++ } })
        s.setText("SELECT slow()")
        s.run()
        runCurrent()
        s.cancel()
        advanceTimeBy(StuckProbeTimeout + 1.seconds)
        runCurrent()
        assertEquals(0, restarts)
        assertNull(s.note.value)
    }

    @Test
    fun refusesWrites() = runTest {
        val s = SqlState(answer, backgroundScope)
        for (sql in listOf(
            "DELETE FROM slice",
            "drop table slice",
            "CREATE TABLE x (a INT)",
            "  -- hi\n INSERT INTO x VALUES (1)",
            "WITH a AS (SELECT 1) DELETE FROM slice",
            "WITH a AS (SELECT 1) REPLACE INTO x VALUES (1)",
            "PRAGMA foo",
            "INCLUDE something",
            "ATTACH 'x.db' AS x",
        )) {
            s.setText(sql)
            s.run()
            runCurrent()
            assertEquals(SqlResult.Error(ReadOnlyQueriesText), s.result.value, sql)
        }
        assertTrue(asked.isEmpty(), "nothing sent: $asked")
    }

    @Test
    fun refusesSecondStatement() = runTest {
        val s = SqlState(answer, backgroundScope)
        for (sql in listOf("SELECT 1; SELECT 2", "SELECT 1;DROP TABLE slice", "INCLUDE PERFETTO MODULE android.frames.timeline; SELECT 1")) {
            s.setText(sql)
            s.run()
            runCurrent()
            assertEquals(SqlResult.Error(OneStatementText), s.result.value, sql)
        }
        assertTrue(asked.isEmpty(), "nothing sent: $asked")
    }

    @Test
    fun readQueriesRun() = runTest {
        val s = SqlState(answer, backgroundScope)
        val ok = listOf(
            "SELECT 1" to "SELECT 1",
            "-- note\n/* block; with semicolon */ select ';', \"a;b\", 'it''s; ok' FROM slice" to
                "-- note\n/* block; with semicolon */ select ';', \"a;b\", 'it''s; ok' FROM slice",
            "with a as (select 1) select * from a" to "with a as (select 1) select * from a",
            "VALUES (1, 2)" to "VALUES (1, 2)",
            "EXPLAIN QUERY PLAN SELECT * FROM slice" to "EXPLAIN QUERY PLAN SELECT * FROM slice",
            "include perfetto module android.frames.timeline" to "include perfetto module android.frames.timeline",
            "SELECT 1;  -- done\n" to "SELECT 1",
            "SELECT replace(name, 'a', 'b') AS deleted_rows FROM slice" to "SELECT replace(name, 'a', 'b') AS deleted_rows FROM slice",
            "SELECT \"delete\" FROM t" to "SELECT \"delete\" FROM t",
        )
        for ((sql, sent) in ok) {
            asked.clear()
            s.setText(sql)
            s.run()
            runCurrent()
            assertIs<SqlResult.Rows>(s.result.value, sql)
            assertEquals(listOf(sent), asked, sql)
        }
    }

    @Test
    fun emptyTextDoesNothing() = runTest {
        val s = SqlState(answer, backgroundScope)
        s.setText("  -- only a comment\n")
        s.run()
        runCurrent()
        assertNull(s.result.value)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun csvQuotesCommasQuotesNewlines() {
        val q = QueryRows(
            listOf("name", "n", "x"),
            listOf(
                listOf("plain", 1L, 1.5),
                listOf("a,b", null, "say \"hi\""),
                listOf("line1\nline2", 2L, "cr\rhere"),
            ),
        )
        assertEquals(
            "name,n,x\r\nplain,1,1.5\r\n\"a,b\",,\"say \"\"hi\"\"\"\r\n\"line1\nline2\",2,\"cr\rhere\"\r\n",
            q.toCsv(),
        )
    }
}
