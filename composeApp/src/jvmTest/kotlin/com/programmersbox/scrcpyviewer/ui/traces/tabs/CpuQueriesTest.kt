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

/** A process of the fake trace: a null [name] is an unnamed one. */
internal data class FakeProcess(val upid: Long, val pid: Long, val name: String?)

/** A thread of the fake trace, in process [upid] (null: none known). */
internal data class FakeThread(val utid: Long, val tid: Long, val name: String?, val upid: Long?)

/** One scheduling slice: [utid] ran on [cpu] from [ts] for [dur] (utid 0 is the idle task). */
internal data class FakeSched(val ts: Long, val dur: Long, val cpu: Int, val utid: Long)

/** One thread state: [utid] was in [state] ("R", "R+", "S", "Running", …) from [ts] for [dur]. */
internal data class FakeState(val ts: Long, val dur: Long, val utid: Long, val state: String)

/** One cpufreq change: [cpu] switched to [khz] at [ts]. */
internal data class FakeFreq(val ts: Long, val cpu: Int, val khz: Long)

/**
 * A trace processor stand-in for the CPU queries: an in-memory SQLite database with `trace_bounds`, and, when given,
 * `sched` (and the `sched_slice` view the data-source check reads), `thread`, `process`, `thread_state`, and the
 * cpufreq `counter` and `cpu_counter_track` tables, and the `cpu` table with each CPU's `cluster_id` ([clusters]). A
 * null list (or map) leaves its table out, so a query on it is a
 * [QueryException], as the processor's error is. The `linux.cpu.frequency` module isn't here, so the raw counters
 * are what the frequency query reads.
 */
internal class CpuDb(
    sched: List<FakeSched>?,
    processes: List<FakeProcess> = emptyList(),
    threads: List<FakeThread> = emptyList(),
    states: List<FakeState>? = null,
    freqs: List<FakeFreq>? = null,
    bounds: LongRange = 0L..1_000 * MS,
    clusters: Map<Int, Long>? = null,
    cpuInfo: Boolean = false,
) : TraceQueries {
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    override val version = "v59.1"
    val asked = mutableListOf<String>()

    init {
        fun exec(sql: String) = db.createStatement().use { it.execute(sql) }
        exec("CREATE TABLE trace_bounds (start_ts INT, end_ts INT)")
        exec("INSERT INTO trace_bounds VALUES (${bounds.first}, ${bounds.last})")
        if (sched != null) {
            exec("CREATE TABLE sched (ts INT, dur INT, cpu INT, utid INT)")
            exec("CREATE VIEW sched_slice AS SELECT * FROM sched")
            exec("CREATE TABLE thread (utid INT, tid INT, name TEXT, upid INT)")
            exec("CREATE TABLE process (upid INT, pid INT, name TEXT)")
            exec("INSERT INTO thread VALUES (0, 0, 'swapper', NULL)")
            for (s in sched) exec("INSERT INTO sched VALUES (${s.ts}, ${s.dur}, ${s.cpu}, ${s.utid})")
            for (t in threads) exec("INSERT INTO thread VALUES (${t.utid}, ${t.tid}, ${t.name.sql()}, ${t.upid ?: "NULL"})")
            for (p in processes) exec("INSERT INTO process VALUES (${p.upid}, ${p.pid}, ${p.name.sql()})")
        }
        if (states != null) {
            exec("CREATE TABLE thread_state (ts INT, dur INT, utid INT, state TEXT)")
            for (s in states) exec("INSERT INTO thread_state VALUES (${s.ts}, ${s.dur}, ${s.utid}, '${s.state}')")
        }
        if (freqs != null) {
            exec("CREATE TABLE cpu_counter_track (id INT, name TEXT, cpu INT)")
            exec("CREATE TABLE counter (ts INT, value REAL, track_id INT)")
            for (cpu in freqs.map { it.cpu }.distinct()) {
                exec("INSERT INTO cpu_counter_track VALUES (${100 + cpu}, 'cpufreq', $cpu)")
                exec("INSERT INTO cpu_counter_track VALUES (${200 + cpu}, 'cpuidle', $cpu)")
            }
            for (f in freqs) exec("INSERT INTO counter VALUES (${f.ts}, ${f.khz}.0, ${100 + f.cpu})")
            // An idle-state counter on the same CPUs: never read as a frequency.
            for (cpu in freqs.map { it.cpu }.distinct()) exec("INSERT INTO counter VALUES (0, 4294967295.0, ${200 + cpu})")
        }
        if (clusters != null) {
            exec("CREATE TABLE cpu (id INT, cpu INT, cluster_id INT, processor TEXT)")
            val processor = if (cpuInfo) "'AArch64'" else "NULL"
            for ((cpu, cluster) in clusters) exec("INSERT INTO cpu VALUES ($cpu, $cpu, $cluster, $processor)")
        }
    }

    private fun String?.sql() = if (this == null) "NULL" else "'" + replace("'", "''") + "'"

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

class CpuQueriesTest {
    private val dbs = mutableListOf<CpuDb>()

    private fun db(
        sched: List<FakeSched>?,
        processes: List<FakeProcess> = emptyList(),
        threads: List<FakeThread> = emptyList(),
        states: List<FakeState>? = null,
        freqs: List<FakeFreq>? = null,
        clusters: Map<Int, Long>? = null,
        cpuInfo: Boolean = false,
    ) = CpuDb(sched, processes, threads, states, freqs, clusters = clusters, cpuInfo = cpuInfo).also { dbs += it }

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    /**
     * Two processes that share a pid (a pid reused after the first died) and a name: two rows, each keyed by its own
     * upid, with its own CPU time, most first.
     */
    @Test
    fun byProcessKeyedByUpid() = runBlocking {
        val f = assertNotNull(
            cpuFacts(
                db(
                    sched = listOf(FakeSched(0, 100 * MS, 0, 1), FakeSched(100 * MS, 300 * MS, 0, 2), FakeSched(0, 50 * MS, 1, 3)),
                    processes = listOf(FakeProcess(10, 500, "com.example"), FakeProcess(11, 500, "com.example")),
                    threads = listOf(FakeThread(1, 500, "main", 10), FakeThread(2, 500, "main", 11), FakeThread(3, 501, "worker", 10)),
                )::query,
            ),
        )
        assertEquals(listOf(11L, 10L), f.byProcess.map { it.upid }, "one row per upid, most CPU first")
        assertEquals(listOf(300 * MS, 150 * MS), f.byProcess.map { it.cpuNs })
        assertEquals(f.byProcess.size, f.byProcess.map { it.upid }.toSet().size, "keys unique")
        assertEquals(listOf(2L, 1L, 3L), f.topThreads.map { it.utid }, "threads by utid, most running first")
        assertEquals("com.example", f.topThreads.first().process)
    }

    @Test
    fun unnamedProcessShowsPid() = runBlocking {
        val f = assertNotNull(
            cpuFacts(
                db(
                    sched = listOf(FakeSched(0, 10 * MS, 0, 1)),
                    processes = listOf(FakeProcess(4, 1234, null)),
                    threads = listOf(FakeThread(1, 1240, null, 4)),
                )::query,
            ),
        )
        assertEquals("<unknown> (pid 1234)", f.byProcess.single().name)
        assertEquals(1234L, f.byProcess.single().pid)
        assertEquals("<unknown> (tid 1240)", f.topThreads.single().name)
        assertEquals("<unknown> (pid 1234)", f.topThreads.single().process)
    }

    @Test
    fun noSchedIsNull() = runBlocking {
        assertNull(cpuFacts(db(null)::query), "no sched or cpufreq tables")
        assertNull(cpuFacts(db(emptyList())::query), "tables without rows")
    }

    /**
     * Each CPU's share of the trace's 1 s span spent running a thread other than the idle task (utid 0); a slice
     * running past the trace's end (or still running, dur -1) counts up to the end.
     */
    @Test
    fun perCoreUseIsBusyShare() = runBlocking {
        val f = assertNotNull(
            cpuFacts(
                db(
                    sched = listOf(
                        FakeSched(0, 250 * MS, 0, 1), FakeSched(250 * MS, 750 * MS, 0, 0),
                        FakeSched(0, 1_000 * MS, 1, 0),
                        FakeSched(900 * MS, 500 * MS, 2, 1),
                        FakeSched(950 * MS, -1, 3, 1),
                    ),
                    processes = listOf(FakeProcess(1, 10, "app")),
                    threads = listOf(FakeThread(1, 10, "app", 1)),
                )::query,
            ),
        )
        assertEquals(listOf(0, 1, 2, 3), f.perCore.map { it.cpu })
        assertEquals(listOf(250 * MS, 0L, 100 * MS, 50 * MS), f.perCore.map { it.busyNs })
        assertEquals(0.25f, f.perCore[0].fraction, 1e-6f)
        assertTrue(f.perCore.all { it.fraction in 0f..1f })
    }

    /**
     * Running time from sched and runnable time ('R' and 'R+') from thread states; without thread states the runnable
     * time is unknown (null), not 0.
     */
    @Test
    fun runnableFromThreadState() = runBlocking {
        val sched = listOf(FakeSched(0, 100 * MS, 0, 1), FakeSched(0, 40 * MS, 1, 2))
        val procs = listOf(FakeProcess(1, 10, "app"))
        val threads = listOf(FakeThread(1, 10, "main", 1), FakeThread(2, 11, "bg", 1))
        val states = listOf(
            FakeState(100 * MS, 30 * MS, 1, "R"), FakeState(200 * MS, 20 * MS, 1, "R+"),
            FakeState(300 * MS, 500 * MS, 1, "S"), FakeState(40 * MS, 5 * MS, 2, "D"),
        )
        val with = assertNotNull(cpuFacts(db(sched, procs, threads, states)::query))
        assertEquals(listOf(100 * MS to 50 * MS, 40 * MS to 0L), with.topThreads.map { it.runningNs to it.runnableNs })
        val without = assertNotNull(cpuFacts(db(sched, procs, threads)::query))
        assertEquals(listOf(null, null), without.topThreads.map { it.runnableNs }, "no thread_state")
    }

    /**
     * CPUs 0 and 1 change between the same frequencies (one cluster), CPU 2 has its own (another): each cluster's time
     * at each frequency is the time a value held until the next change, the last until the trace's end, averaged over
     * the cluster's CPUs.
     */
    @Test
    fun freqResidencyGroupsClusters() = runBlocking {
        val freqs = listOf(
            FakeFreq(0, 0, 500_000), FakeFreq(400 * MS, 0, 1_000_000),
            FakeFreq(0, 1, 500_000), FakeFreq(400 * MS, 1, 1_000_000), FakeFreq(800 * MS, 1, 500_000),
            FakeFreq(0, 2, 2_000_000), FakeFreq(500 * MS, 2, 1_000_000),
        )
        val f = assertNotNull(cpuFacts(db(sched = null, freqs = freqs)::query), "cpufreq alone is still CPU data")
        assertTrue(f.perCore.isEmpty() && f.byProcess.isEmpty() && f.topThreads.isEmpty())
        assertEquals(2, f.freqResidency.size)
        val little = f.freqResidency[0]
        assertEquals(listOf(0, 1), little.cpus)
        assertEquals("CPU 0–1", little.label)
        // CPU 0: 400 ms at 500 MHz, 600 at 1000; CPU 1: 600 at 500, 400 at 1000.
        assertEquals(listOf(500_000L to 500 * MS, 1_000_000L to 500 * MS), little.freqs.map { it.khz to it.ns })
        val big = f.freqResidency[1]
        assertEquals("CPU 2", big.label)
        assertEquals(listOf(1_000_000L to 500 * MS, 2_000_000L to 500 * MS), big.freqs.map { it.khz to it.ns })
    }

    /**
     * The trace's clusters (`cpu.cluster_id`) win over the frequencies seen: CPU 1, seen at one frequency only (offline
     * most of the trace), joins CPU 0's cluster, and CPUs 2 and 3, seen at the same frequencies as CPU 0 but in
     * another cluster, stay apart from it.
     */
    @Test
    fun freqResidencyGroupsByClusterId() = runBlocking {
        val freqs = listOf(
            FakeFreq(0, 0, 500_000), FakeFreq(500 * MS, 0, 1_000_000),
            FakeFreq(0, 1, 500_000),
            FakeFreq(0, 2, 500_000), FakeFreq(500 * MS, 2, 1_000_000),
            FakeFreq(0, 3, 500_000), FakeFreq(500 * MS, 3, 1_000_000),
        )
        val f = assertNotNull(cpuFacts(db(sched = null, freqs = freqs, clusters = mapOf(0 to 0L, 1 to 0L, 2 to 1L, 3 to 1L))::query))
        assertEquals(listOf("CPU 0–1", "CPU 2–3"), f.freqResidency.map { it.label })
        // CPU 0: 500 ms at each; CPU 1: 1000 ms at 500 MHz. Averaged: 750 and 250.
        assertEquals(listOf(500_000L to 750 * MS, 1_000_000L to 250 * MS), f.freqResidency[0].freqs.map { it.khz to it.ns })
        assertEquals(listOf(500_000L to 500 * MS, 1_000_000L to 500 * MS), f.freqResidency[1].freqs.map { it.khz to it.ns })
    }

    /** A trace whose CPUs all share one cluster id (no CPU info recorded) keeps the grouping by frequencies seen. */
    @Test
    fun oneClusterIdKeepsGroupingByFrequencies() = runBlocking {
        val freqs = listOf(
            FakeFreq(0, 0, 500_000), FakeFreq(500 * MS, 0, 1_000_000),
            FakeFreq(0, 1, 2_000_000),
        )
        val f = assertNotNull(cpuFacts(db(sched = null, freqs = freqs, clusters = mapOf(0 to 0L, 1 to 0L))::query))
        assertEquals(listOf("CPU 0", "CPU 1"), f.freqResidency.map { it.label })
    }

    /** A trace with CPU info whose CPUs all share one cluster id is one cluster, whatever frequencies each was seen at. */
    @Test
    fun oneRecordedClusterIsOneCluster() = runBlocking {
        val freqs = listOf(
            FakeFreq(0, 0, 500_000), FakeFreq(500 * MS, 0, 1_000_000),
            FakeFreq(0, 1, 2_000_000),
        )
        val f = assertNotNull(cpuFacts(db(sched = null, freqs = freqs, clusters = mapOf(0 to 0L, 1 to 0L), cpuInfo = true)::query))
        assertEquals(listOf("CPU 0–1"), f.freqResidency.map { it.label })
        assertEquals(listOf(500_000L, 1_000_000L, 2_000_000L), f.freqResidency.single().freqs.map { it.khz })
    }

    @Test
    fun clusterLabels() {
        assertEquals("CPU 0–3", clusterLabel(listOf(0, 1, 2, 3)))
        assertEquals("CPU 4", clusterLabel(listOf(4)))
        assertEquals("CPU 0, 2, 5", clusterLabel(listOf(0, 2, 5)))
    }

    /** More threads than the table lists: the top ones by running time, and a flag for the cap note. */
    @Test
    fun threadsAreCapped() = runBlocking {
        val n = TopThreadsLimit + 5
        val sched = (1..n).map { FakeSched(0, it * 1_000L, 0, it.toLong()) }
        val threads = (1..n).map { FakeThread(it.toLong(), it.toLong(), "t$it", 1) }
        val f = assertNotNull(cpuFacts(db(sched, listOf(FakeProcess(1, 1, "app")), threads)::query))
        assertEquals(TopThreadsLimit, f.topThreads.size)
        assertTrue(f.threadsCapped)
        assertEquals(n.toLong(), f.topThreads.first().utid, "the busiest first")
        assertTrue(!f.processesCapped)
    }
}
