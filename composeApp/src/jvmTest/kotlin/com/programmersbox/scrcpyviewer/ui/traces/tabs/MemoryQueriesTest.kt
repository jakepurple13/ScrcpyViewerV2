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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MS = 1_000_000L
private const val MB = 1_000_000L

/** One value of a process memory counter ([track]: `mem.rss`, `mem.rss.anon`, `mem.rss.file`, `mem.swap`, `oom_score_adj`). */
internal data class FakeProcCounter(val upid: Long, val track: String, val ts: Long, val value: Double)

/** One system meminfo value ([track]: `MemAvailable`, `MemFree`, …). */
internal data class FakeMeminfo(val track: String, val ts: Long, val value: Double)

/** A row of the stdlib's `android_lmk_events`. */
internal data class FakeLmk(val ts: Long, val upid: Long?, val pid: Long?, val name: String?, val oomAdj: Long?, val reason: String?)

/** A row of the stdlib's `android_garbage_collection_events`, its GC running on thread [utid]. */
internal data class FakeGc(
    val ts: Long,
    val dur: Long,
    val utid: Long,
    val upid: Long?,
    val pid: Long?,
    val name: String?,
    val type: String?,
    val reclaimedMb: Double?,
)

/** A thread slice: [name] on thread [utid] (its thread track's id is 1000 + utid); [parent] is another slice's id. */
internal data class FakeSlice(val id: Long, val ts: Long, val dur: Long, val utid: Long, val name: String, val parent: Long? = null)

/**
 * A trace processor stand-in for the Memory queries: an in-memory SQLite database with `trace_bounds`, `process`,
 * `process_counter_track`, `counter_track` (the meminfo tracks), `counter`, `instant`, `slice`, `thread_track`,
 * `thread` and `process_track`. The stdlib modules are there only when given ([lmkModule], [gcModule] non-null): then
 * `INCLUDE PERFETTO MODULE` of it is dropped from the query; any other `INCLUDE` is a [QueryException], as the
 * processor's error for a missing module is. [lmkInstants] are legacy `mem.lmk` instants on a process track.
 */
internal class MemoryDb(
    processes: List<FakeProcess> = emptyList(),
    counters: List<FakeProcCounter> = emptyList(),
    meminfo: List<FakeMeminfo> = emptyList(),
    private val lmkModule: List<FakeLmk>? = null,
    private val gcModule: List<FakeGc>? = null,
    lmkInstants: List<Pair<Long, Long>> = emptyList(),
    slices: List<FakeSlice> = emptyList(),
    threads: List<FakeThread> = emptyList(),
    bounds: LongRange = 0L..10_000 * MS,
) : TraceQueries {
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    override val version = "v59.1"
    val asked = mutableListOf<String>()

    init {
        fun exec(sql: String) = db.createStatement().use { it.execute(sql) }
        exec("CREATE TABLE trace_bounds (start_ts INT, end_ts INT)")
        exec("INSERT INTO trace_bounds VALUES (${bounds.first}, ${bounds.last})")
        exec("CREATE TABLE process (upid INT, pid INT, name TEXT)")
        for (p in processes) exec("INSERT INTO process VALUES (${p.upid}, ${p.pid}, ${p.name.sql()})")
        exec("CREATE TABLE process_counter_track (id INT, name TEXT, upid INT)")
        exec("CREATE TABLE counter_track (id INT, name TEXT)")
        exec("CREATE TABLE counter (ts INT, value REAL, track_id INT)")
        val procTracks = counters.map { it.upid to it.track }.distinct().withIndex().associate { (i, k) -> k to 100L + i }
        for ((k, id) in procTracks) exec("INSERT INTO process_counter_track VALUES ($id, ${k.second.sql()}, ${k.first})")
        for (c in counters) exec("INSERT INTO counter VALUES (${c.ts}, ${c.value}, ${procTracks.getValue(c.upid to c.track)})")
        val memTracks = meminfo.map { it.track }.distinct().withIndex().associate { (i, k) -> k to 5000L + i }
        for ((k, id) in memTracks) exec("INSERT INTO counter_track VALUES ($id, ${k.sql()})")
        for (m in meminfo) exec("INSERT INTO counter VALUES (${m.ts}, ${m.value}, ${memTracks.getValue(m.track)})")
        exec("CREATE TABLE process_track (id INT, upid INT)")
        exec("CREATE TABLE instant (ts INT, track_id INT, name TEXT)")
        for ((i, l) in lmkInstants.withIndex()) {
            exec("INSERT INTO process_track VALUES (${9000 + i}, ${l.second})")
            exec("INSERT INTO instant VALUES (${l.first}, ${9000 + i}, 'mem.lmk')")
        }
        exec("CREATE TABLE thread_track (id INT, utid INT)")
        exec("CREATE TABLE thread (utid INT, tid INT, name TEXT, upid INT)")
        for (t in threads) exec("INSERT INTO thread VALUES (${t.utid}, ${t.tid}, ${t.name.sql()}, ${t.upid ?: "NULL"})")
        exec("CREATE TABLE slice (id INT, ts INT, dur INT, track_id INT, name TEXT, depth INT, parent_id INT)")
        for (utid in slices.map { it.utid }.distinct()) exec("INSERT INTO thread_track VALUES (${1000 + utid}, $utid)")
        for (s in slices) {
            exec(
                "INSERT INTO slice VALUES (${s.id}, ${s.ts}, ${s.dur}, ${1000 + s.utid}, ${s.name.sql()}, " +
                    "${if (s.parent == null) 0 else 1}, ${s.parent ?: "NULL"})",
            )
        }
        if (lmkModule != null) {
            exec("CREATE TABLE android_lmk_events (ts INT, upid INT, pid INT, process_name TEXT, oom_score_adj INT, kill_reason TEXT)")
            for (l in lmkModule) {
                exec(
                    "INSERT INTO android_lmk_events VALUES (${l.ts}, ${l.upid ?: "NULL"}, ${l.pid ?: "NULL"}, ${l.name.sql()}, " +
                        "${l.oomAdj ?: "NULL"}, ${l.reason.sql()})",
                )
            }
        }
        if (gcModule != null) {
            exec(
                "CREATE TABLE android_garbage_collection_events (gc_ts INT, gc_dur INT, utid INT, upid INT, pid INT, " +
                    "process_name TEXT, gc_type TEXT, reclaimed_mb REAL)",
            )
            for (g in gcModule) {
                exec(
                    "INSERT INTO android_garbage_collection_events VALUES (${g.ts}, ${g.dur}, ${g.utid}, ${g.upid ?: "NULL"}, " +
                        "${g.pid ?: "NULL"}, ${g.name.sql()}, ${g.type.sql()}, ${g.reclaimedMb ?: "NULL"})",
                )
            }
        }
    }

    private fun String?.sql() = if (this == null) "NULL" else "'" + replace("'", "''") + "'"

    private val include = Regex("""INCLUDE PERFETTO MODULE ([\w.]+);\s*""")

    override suspend fun query(sql: String): QueryRows = synchronized(db) {
        asked += sql
        var body = sql
        for (m in include.findAll(sql)) {
            val present = when (m.groupValues[1]) {
                "android.memory.lmk" -> lmkModule != null
                "android.garbage_collection" -> gcModule != null
                else -> false
            }
            if (!present) throw QueryException("no module ${m.groupValues[1]}")
            body = body.replace(m.value, "")
        }
        try {
            db.createStatement().use { s ->
                s.executeQuery(body).use { r ->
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

/** An RSS sample of [upid] at [sec] seconds of [mb] megabytes. */
private fun rss(upid: Long, sec: Int, mb: Long) = FakeProcCounter(upid, "mem.rss", sec * 1_000 * MS, (mb * MB).toDouble())

class MemoryQueriesTest {
    private val dbs = mutableListOf<MemoryDb>()

    private fun MemoryDb.kept() = also { dbs += it }

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    /**
     * Ten processes, each with an RSS that peaks at a different size (one peaking early, then shrinking below others'
     * last values): the chart has the eight with the highest peaks, biggest peak first, each labelled by its name (an
     * unnamed one by its pid); the other two are only in the at-end table.
     */
    @Test
    fun rssTopEightByPeak() = runBlocking {
        val processes = (1L..10L).map { FakeProcess(it, 1000 + it, if (it == 3L) null else "app$it") }
        // Process n peaks at n * 100 MB at 1 s, then drops to n * 10 MB; process 1 peaks at 2000 MB.
        val counters = (1L..10L).flatMap { n ->
            val peak = if (n == 1L) 2_000L else n * 100
            listOf(rss(n, 0, n * 50), rss(n, 1, peak), rss(n, 2, n * 10))
        }
        val f = assertNotNull(memoryFacts(MemoryDb(processes, counters).kept()::query))
        assertEquals(8, f.rssSeries.size)
        assertEquals(listOf("app1", "app10", "app9", "app8", "app7", "app6", "app5", "app4"), f.rssSeries.map { it.label })
        assertEquals(listOf(0L, 1_000 * MS, 2_000 * MS), f.rssSeries.first().points.map { it.first }, "oldest first")
        assertEquals(2_000.0 * MB, f.rssSeries.first().points.maxOf { it.second })
        assertEquals(10, f.atEnd.size, "every process is in the at-end table")
        assertTrue("<unknown> (pid 1003)" in f.atEnd.map { it.name }, "unnamed by pid")
        assertEquals(f.atEnd.size, f.atEnd.map { it.upid }.toSet().size, "keyed by upid")
    }

    /** No memory counters, kills or GC events at all: null, so the tab shows the no-data card. */
    @Test
    fun noCountersIsNull() = runBlocking {
        assertNull(memoryFacts(MemoryDb().kept()::query), "empty tables, no modules")
        assertNull(memoryFacts(MemoryDb(lmkModule = emptyList(), gcModule = emptyList()).kept()::query), "modules with no rows")
    }

    /**
     * At the end, each process's last RSS, anon, file, swap and oom_adj (from the last sample of each counter), biggest
     * RSS first; two processes sharing a pid are two rows.
     */
    @Test
    fun atEndTakesLastValues() = runBlocking {
        val processes = listOf(FakeProcess(1, 500, "old"), FakeProcess(2, 500, "new"))
        val counters = listOf(
            rss(1, 0, 300), rss(1, 5, 80),
            FakeProcCounter(1, "mem.rss.anon", 5_000 * MS, 50.0 * MB),
            FakeProcCounter(1, "oom_score_adj", 0, 0.0), FakeProcCounter(1, "oom_score_adj", 4_000 * MS, 900.0),
            rss(2, 1, 100), rss(2, 6, 120),
            FakeProcCounter(2, "mem.rss.file", 6_000 * MS, 40.0 * MB), FakeProcCounter(2, "mem.swap", 6_000 * MS, 7.0 * MB),
        )
        val f = assertNotNull(memoryFacts(MemoryDb(processes, counters).kept()::query))
        val (first, second) = f.atEnd
        assertEquals(ProcessMemory(2, 500, "new", 120 * MB, null, 40 * MB, 7 * MB, null), first)
        assertEquals(ProcessMemory(1, 500, "old", 80 * MB, 50 * MB, null, null, 900), second)
        assertTrue(!f.atEndCapped)
    }

    /** MemAvailable when the trace has it (named so), else MemFree; neither, null. */
    @Test
    fun systemFreePrefersAvailable() = runBlocking {
        val both = listOf(FakeMeminfo("MemFree", 0, 100.0 * MB), FakeMeminfo("MemAvailable", 0, 800.0 * MB), FakeMeminfo("MemAvailable", 1_000 * MS, 790.0 * MB))
        val a = assertNotNull(memoryFacts(MemoryDb(meminfo = both).kept()::query), "meminfo alone is memory data")
        assertEquals(SystemAvailableLabel, a.systemFree?.label)
        assertEquals(listOf(800.0 * MB, 790.0 * MB), a.systemFree?.points?.map { it.second })
        assertTrue(a.rssSeries.isEmpty() && a.atEnd.isEmpty())
        val free = assertNotNull(memoryFacts(MemoryDb(meminfo = both.filter { it.track == "MemFree" }).kept()::query))
        assertEquals(SystemFreeLabel, free.systemFree?.label)
        val none = assertNotNull(memoryFacts(MemoryDb(counters = listOf(rss(1, 0, 10))).kept()::query))
        assertNull(none.systemFree)
    }

    /** Kills from the stdlib module, oldest first, unnamed by pid; GC events with their freed MB and paused time. */
    @Test
    fun lmksAndGcsFromModules() = runBlocking {
        val db = MemoryDb(
            lmkModule = listOf(
                FakeLmk(3_000 * MS, 7, 777, null, 900, "LOW_MEM_AND_SWAP"),
                FakeLmk(1_000 * MS, 6, 666, "com.example.cached", 905, null),
            ),
            gcModule = listOf(FakeGc(2_000 * MS, 40 * MS, 11, 5, 1886, "system_server", "full", 27.27)),
            slices = listOf(
                FakeSlice(1, 2_000 * MS, 40 * MS, 11, "Background concurrent mark compact GC"),
                FakeSlice(2, 2_010 * MS, 3 * MS, 11, "MarkingPause", 1),
                // Inside MarkingPause: counted once, through its parent.
                FakeSlice(3, 2_010 * MS, 2 * MS, 11, "Mutator threads suspended for ScopedPause", 2),
                FakeSlice(4, 2_020 * MS, 5 * MS, 11, "CompactionPause", 1),
                // Another thread's pause at the same time isn't this GC's.
                FakeSlice(5, 2_020 * MS, 9 * MS, 12, "MarkingPause"),
            ),
        ).kept()
        val f = assertNotNull(memoryFacts(db::query))
        assertEquals(listOf(1_000 * MS, 3_000 * MS), f.lmks.map { it.tsNs }, "oldest first")
        assertEquals(listOf("com.example.cached", "<unknown> (pid 777)"), f.lmks.map { it.process })
        assertEquals(listOf(905L, 900L), f.lmks.map { it.oomAdj })
        assertEquals("LOW_MEM_AND_SWAP", f.lmks[1].reason)
        val gc = f.gcs.single()
        assertEquals(GcEvent(2_000 * MS, 40 * MS, 5, 1886, "system_server", "full", 27.27, 8 * MS), gc)
    }

    /** Without the stdlib modules: kills from `mem.lmk` instants, GCs from ART's GC slices (freed unknown). */
    @Test
    fun fallsBackWithoutModules() = runBlocking {
        val db = MemoryDb(
            processes = listOf(FakeProcess(4, 4444, "com.example")),
            lmkInstants = listOf(2_000 * MS to 4L),
            slices = listOf(
                FakeSlice(1, 1_000 * MS, 30 * MS, 21, "Background concurrent copying GC"),
                FakeSlice(2, 1_005 * MS, 1 * MS, 21, "MarkingPause", 1),
                FakeSlice(3, 4_000 * MS, 1 * MS, 21, "not a gc"),
            ),
            threads = listOf(FakeThread(21, 4450, "HeapTaskDaemon", 4)),
        ).kept()
        val f = assertNotNull(memoryFacts(db::query))
        val kill = f.lmks.single()
        assertEquals(2_000 * MS, kill.tsNs)
        assertEquals("com.example", kill.process)
        val gc = f.gcs.single()
        assertEquals(1_000 * MS, gc.tsNs)
        assertEquals("com.example", gc.process)
        assertEquals("Background concurrent copying GC", gc.type)
        assertNull(gc.freedMb)
        assertEquals(1 * MS, gc.pausedNs)
    }

    /** The lmk module is there but has no rows (v59.1 on a trace with legacy kills only): the `mem.lmk` instants count. */
    @Test
    fun lmkFallsBackWhenModuleIsEmpty() = runBlocking {
        val db = MemoryDb(
            processes = listOf(FakeProcess(4, 4444, "com.example")),
            lmkModule = emptyList(),
            lmkInstants = listOf(2_000 * MS to 4L),
        ).kept()
        val kill = assertNotNull(memoryFacts(db::query)).lmks.single()
        assertEquals(2_000 * MS, kill.tsNs)
        assertEquals("com.example", kill.process)
    }

    /** More kills than the table lists: the first ones by time, and a flag for the cap note. */
    @Test
    fun lmksAreCapped() = runBlocking {
        val kills = (1..LmksLimit + 3).map { FakeLmk(it * MS, it.toLong(), it.toLong(), "p$it", 900, null) }
        val f = assertNotNull(memoryFacts(MemoryDb(lmkModule = kills).kept()::query))
        assertEquals(LmksLimit, f.lmks.size)
        assertTrue(f.lmksCapped)
        assertEquals(1 * MS, f.lmks.first().tsNs)
    }

    /** A long RSS line keeps at most [ChartPointsLimit] points, its first and last among them, none twice. */
    @Test
    fun longLinesAreThinned() = runBlocking {
        val n = ChartPointsLimit * 2 + 501
        val counters = (0 until n).map { FakeProcCounter(1, "mem.rss", it * MS, (it + 1).toDouble()) }
        val f = assertNotNull(memoryFacts(MemoryDb(listOf(FakeProcess(1, 1, "app")), counters).kept()::query))
        val points = f.rssSeries.single().points
        assertTrue(points.size in ChartPointsLimit / 2..ChartPointsLimit, "${points.size} points")
        assertEquals(0L, points.first().first)
        assertEquals((n - 1) * MS, points.last().first)
        assertEquals(points.size, points.map { it.first }.toSet().size, "no point twice")
    }

    @Test
    fun formatsMegabytes() {
        assertEquals("309 MB", formatMb(308_539_392.0))
        assertEquals("7.0 MB", formatMb(7.0 * MB))
        assertEquals("0.0 MB", formatMb(0.0))
    }
}
