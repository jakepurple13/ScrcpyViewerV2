package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryException
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import kotlinx.coroutines.runBlocking
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A logcat line in `android_logs`, written by thread [tid] of process [pid] named [process] (null: no name). */
internal data class FakeLog(val ts: Long, val prio: Int, val tag: String, val msg: String, val pid: Long, val process: String?, val tid: Long = pid)

/**
 * A trace processor stand-in for the Logcat queries: an in-memory SQLite database with `trace_bounds`, `android_logs`,
 * `thread` and `process`. Without [logsTable] there is no `android_logs` (a [QueryException], as the processor's).
 */
internal class LogDb(logs: List<FakeLog> = emptyList(), private val logsTable: Boolean = true, bounds: LongRange = 0L..1_000_000_000L) : TraceQueries {
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    override val version = "v59.1"
    val asked = mutableListOf<String>()

    init {
        fun exec(sql: String) = db.createStatement().use { it.execute(sql) }
        fun String?.sql() = if (this == null) "NULL" else "'" + replace("'", "''") + "'"
        exec("CREATE TABLE trace_bounds (start_ts INT, end_ts INT)")
        exec("INSERT INTO trace_bounds VALUES (${bounds.first}, ${bounds.last})")
        exec("CREATE TABLE process (upid INT, pid INT, name TEXT)")
        exec("CREATE TABLE thread (utid INT, tid INT, name TEXT, upid INT)")
        val pids = logs.map { it.pid to it.process }.distinct()
        for ((i, p) in pids.withIndex()) exec("INSERT INTO process VALUES (${i + 1}, ${p.first}, ${p.second.sql()})")
        val tids = logs.map { Triple(it.tid, it.pid, it.process) }.distinct()
        for ((i, t) in tids.withIndex()) {
            exec("INSERT INTO thread VALUES (${i + 1}, ${t.first}, NULL, ${pids.indexOf(t.second to t.third) + 1})")
        }
        if (logsTable) {
            exec("CREATE TABLE android_logs (id INT, ts INT, utid INT, prio INT, tag TEXT, msg TEXT)")
            // Inserted in reverse, so the query's order is what sorts them.
            for ((i, l) in logs.withIndex().reversed()) {
                val utid = tids.indexOf(Triple(l.tid, l.pid, l.process)) + 1
                exec("INSERT INTO android_logs VALUES ($i, ${l.ts}, $utid, ${l.prio}, ${l.tag.sql()}, ${l.msg.sql()})")
            }
        }
    }

    override suspend fun query(sql: String): QueryRows = synchronized(db) {
        asked += sql
        try {
            db.createStatement().use { s ->
                s.executeQuery(sql).use { r ->
                    val n = r.metaData.columnCount
                    val columns = (1..n).map { r.metaData.getColumnName(it) }
                    val rows = buildList { while (r.next()) add((1..n).map { r.getObject(it) }) }
                    QueryRows(columns, rows)
                }
            }
        } catch (e: SQLException) {
            throw QueryException(e.message ?: "query failed")
        }
    }

    override fun close() = db.close()
}

class LogcatQueriesTest {
    private val dbs = mutableListOf<LogDb>()

    private fun LogDb.kept() = also { dbs += it }

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    /** prio 2..7 are V D I W E F; anything else is "?". Oldest first, with the tag, pid, process and message. */
    @Test
    fun levelsMapped() = runBlocking {
        val logs = (0..8).map { p -> FakeLog(100L * (9 - p), p, "Tag$p", "message $p", 100L + p, "com.example.p$p") }
        val page = assertNotNull(logLines(LogDb(logs).kept()::query))
        // Oldest first: prio 8 was written first (ts 100), prio 0 last (ts 900).
        assertEquals(listOf('?', 'F', 'E', 'W', 'I', 'D', 'V', '?', '?'), page.lines.map { it.level })
        val e = page.lines.single { it.tag == "Tag6" }
        assertEquals(TraceLogLine(300, 'E', "Tag6", 106, "com.example.p6", "message 6"), e)
        assertFalse(page.capped)
        assertEquals(listOf('V', 'D', 'I', 'W', 'E', 'F'), (2..7).map { levelLetter(it.toLong()) })
        assertEquals('?', levelLetter(null))
    }

    /** Lines at the same time keep the order they were logged in (the row id). */
    @Test
    fun sameTimeKeepsLogOrder() = runBlocking {
        val logs = listOf(FakeLog(5, 4, "A", "first", 1, "p"), FakeLog(5, 4, "B", "second", 1, "p"), FakeLog(5, 4, "C", "third", 1, "p"))
        assertEquals(listOf("first", "second", "third"), assertNotNull(logLines(LogDb(logs).kept()::query)).lines.map { it.msg })
    }

    /** More lines than the limit: the first ones by time, and the capped flag. */
    @Test
    fun cappedFlag() = runBlocking {
        val logs = (1..13).map { FakeLog(it.toLong(), 4, "T", "line $it", 1, "p") }
        val db = LogDb(logs).kept()
        val page = assertNotNull(logLines(db::query, limit = 10))
        assertEquals(10, page.lines.size)
        assertEquals("line 1", page.lines.first().msg)
        assertTrue(page.capped)
        val exact = assertNotNull(logLines(LogDb(logs.take(10)).kept()::query, limit = 10))
        assertFalse(exact.capped, "exactly the limit is not capped")
    }

    /** A thread whose process has no name: the process is null; the pid is still the process's. */
    @Test
    fun unnamedProcess() = runBlocking {
        val page = assertNotNull(logLines(LogDb(listOf(FakeLog(1, 5, "T", "m", 77, null, tid = 78))).kept()::query))
        assertEquals(77, page.lines.single().pid)
        assertNull(page.lines.single().process)
    }

    /** No lines, or no `android_logs` table: null, so the tab shows the no-data card. */
    @Test
    fun noLogsIsNull() = runBlocking {
        assertNull(logLines(LogDb().kept()::query))
        assertNull(logLines(LogDb(logsTable = false).kept()::query))
    }
}
