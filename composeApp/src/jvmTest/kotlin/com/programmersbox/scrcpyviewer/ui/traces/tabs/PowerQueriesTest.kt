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

private const val MS = 1_000_000L
private const val SEC = 1_000_000_000L

/** One value of a counter on the global track [track] (`batt.capacity_pct`, `batt.current_ua`, `power.rails.cpu_big`, …). */
internal data class FakeCounter(val track: String, val ts: Long, val value: Double)

/** A power rail's metadata in the stdlib's `android_power_rails_metadata`, for the counter track named [track]. */
internal data class FakeRail(val track: String, val friendly: String?, val subsystem: String?)

/** A row of the stdlib's `android_app_wakelocks`. */
internal data class FakeWakelock(val ts: Long, val dur: Long, val name: String, val uid: Long?)

/** A process with its Android [uid] (null when the trace doesn't know it). */
internal data class FakeUidProcess(val upid: Long, val pid: Long, val name: String?, val uid: Long?)

/** A slice on a process track of [upid] (its track's id is 2000 + upid). */
internal data class FakeProcSlice(val ts: Long, val dur: Long, val upid: Long, val name: String)

/**
 * A trace processor stand-in for the Power queries: an in-memory SQLite database with `trace_bounds`, `counter_track`
 * (named global tracks, typed `battery_counter` or `power_rails` by name), `counter`, `process` (with `uid`),
 * `package_list`, `slice`, `process_track`, `thread_track` and `thread`. The stdlib modules are there only when given
 * ([railsModule], [wakelockModule] non-null): then `INCLUDE PERFETTO MODULE` of it is dropped from the query; any
 * other `INCLUDE` is a [QueryException], as the processor's error for a missing module is.
 */
internal class PowerDb(
    counters: List<FakeCounter> = emptyList(),
    private val railsModule: List<FakeRail>? = null,
    private val wakelockModule: List<FakeWakelock>? = null,
    processes: List<FakeUidProcess> = emptyList(),
    packages: List<Pair<String, Long>> = emptyList(),
    slices: List<FakeProcSlice> = emptyList(),
    bounds: LongRange = 0L..10 * SEC,
) : TraceQueries {
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    override val version = "v59.1"
    val asked = mutableListOf<String>()

    init {
        fun exec(sql: String) = db.createStatement().use { it.execute(sql) }
        exec("CREATE TABLE trace_bounds (start_ts INT, end_ts INT)")
        exec("INSERT INTO trace_bounds VALUES (${bounds.first}, ${bounds.last})")
        exec("CREATE TABLE counter_track (id INT, name TEXT, type TEXT)")
        exec("CREATE TABLE counter (ts INT, value REAL, track_id INT)")
        val tracks = counters.map { it.track }.distinct().withIndex().associate { (i, k) -> k to 100L + i }
        for ((name, id) in tracks) {
            val type = if (name.startsWith("batt.")) "battery_counter" else if (name.startsWith("power.rails.")) "power_rails" else "counter"
            exec("INSERT INTO counter_track VALUES ($id, ${name.sql()}, ${type.sql()})")
        }
        for (c in counters) exec("INSERT INTO counter VALUES (${c.ts}, ${c.value}, ${tracks.getValue(c.track)})")
        if (railsModule != null) {
            exec("CREATE TABLE android_power_rails_metadata (power_rail_name TEXT, friendly_name TEXT, track_id INT, subsystem_name TEXT)")
            for (r in railsModule) {
                exec(
                    "INSERT INTO android_power_rails_metadata VALUES (${r.track.sql()}, ${r.friendly.sql()}, " +
                        "${tracks.getValue(r.track)}, ${r.subsystem.sql()})",
                )
            }
        }
        if (wakelockModule != null) {
            exec("CREATE TABLE android_app_wakelocks (ts INT, dur INT, name TEXT, uid INT)")
            for (w in wakelockModule) exec("INSERT INTO android_app_wakelocks VALUES (${w.ts}, ${w.dur}, ${w.name.sql()}, ${w.uid ?: "NULL"})")
        }
        exec("CREATE TABLE process (upid INT, pid INT, name TEXT, uid INT)")
        for (p in processes) exec("INSERT INTO process VALUES (${p.upid}, ${p.pid}, ${p.name.sql()}, ${p.uid ?: "NULL"})")
        exec("CREATE TABLE package_list (package_name TEXT, uid INT)")
        for ((name, uid) in packages) exec("INSERT INTO package_list VALUES (${name.sql()}, $uid)")
        exec("CREATE TABLE process_track (id INT, upid INT)")
        exec("CREATE TABLE thread_track (id INT, utid INT)")
        exec("CREATE TABLE thread (utid INT, tid INT, name TEXT, upid INT)")
        exec("CREATE TABLE slice (id INT, ts INT, dur INT, track_id INT, name TEXT, depth INT, parent_id INT)")
        for (upid in slices.map { it.upid }.distinct()) exec("INSERT INTO process_track VALUES (${2000 + upid}, $upid)")
        for ((i, s) in slices.withIndex()) {
            exec("INSERT INTO slice VALUES ($i, ${s.ts}, ${s.dur}, ${2000 + s.upid}, ${s.name.sql()}, 0, NULL)")
        }
    }

    private fun String?.sql() = if (this == null) "NULL" else "'" + replace("'", "''") + "'"

    private val include = Regex("""INCLUDE PERFETTO MODULE ([\w.]+);\s*""")

    override suspend fun query(sql: String): QueryRows = synchronized(db) {
        asked += sql
        var body = sql
        for (m in include.findAll(sql)) {
            val present = when (m.groupValues[1]) {
                "android.power_rails" -> railsModule != null
                "android.app_wakelocks" -> wakelockModule != null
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

/** A rail's energy counter (µJ since boot) from [fromUj] at 0 s to [toUj] at [sec] s, with a sample in between. */
private fun rail(track: String, fromUj: Double, toUj: Double, sec: Int = 10) = listOf(
    FakeCounter(track, 0, fromUj),
    FakeCounter(track, sec * SEC / 2, (fromUj + toUj) / 2),
    FakeCounter(track, sec * SEC, toUj),
)

class PowerQueriesTest {
    private val dbs = mutableListOf<PowerDb>()

    private fun PowerDb.kept() = also { dbs += it }

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    /**
     * Three rails from the stdlib: each one's energy over the trace (last minus first value), biggest first, with its
     * friendly name, subsystem and average power over its span.
     */
    @Test
    fun railsSortedByEnergy() = runBlocking {
        val counters = rail("power.rails.cpu.little", 1_000.0, 2_000_000.0) +
            rail("power.rails.display", 5_000_000.0, 15_000_000.0) +
            rail("power.rails.gpu", 0.0, 500_000.0)
        val rails = listOf(
            FakeRail("power.rails.cpu.little", "cpu.little", "CPU"),
            FakeRail("power.rails.display", "display", "Display"),
            FakeRail("power.rails.gpu", "gpu", null),
        )
        val f = assertNotNull(powerFacts(PowerDb(counters, railsModule = rails).kept()::query))
        assertEquals(listOf("display", "cpu.little", "gpu"), f.rails.map { it.name })
        assertEquals(listOf("Display", "CPU", null), f.rails.map { it.subsystem })
        assertEquals(10_000_000.0, f.rails[0].energyUj, 0.001)
        assertEquals(1_999_000.0, f.rails[1].energyUj, 0.001)
        // 10 J over 10 s is 1 W.
        assertEquals(1_000.0, assertNotNull(f.rails[0].averageMw), 0.001)
        assertEquals(50.0, assertNotNull(f.rails[2].averageMw), 0.001)
        assertNull(f.level)
        assertNull(f.current)
        assertTrue(f.wakelocks.isEmpty())
    }

    /** Without the stdlib module: rails from `power.rails.*` counter tracks, named without the prefix. */
    @Test
    fun railsWithoutModule() = runBlocking {
        val counters = rail("power.rails.modem", 0.0, 3_000_000.0) + rail("power.rails.wifi", 0.0, 4_000_000.0)
        val f = assertNotNull(powerFacts(PowerDb(counters).kept()::query))
        assertEquals(listOf("wifi", "modem"), f.rails.map { it.name })
        assertEquals(listOf(null, null), f.rails.map { it.subsystem })
        assertEquals(4_000_000.0, f.rails[0].energyUj, 0.001)
    }

    /** A rail with one sample has no span: its energy is 0 and its average power unknown. */
    @Test
    fun oneSampleRailHasNoAverage() = runBlocking {
        val f = assertNotNull(powerFacts(PowerDb(listOf(FakeCounter("power.rails.aoc", 2 * SEC, 9_000.0))).kept()::query))
        val r = f.rails.single()
        assertEquals(0.0, r.energyUj, 0.001)
        assertNull(r.averageMw)
    }

    /** Battery level in percent and current in mA (from µA), oldest first. */
    @Test
    fun batteryLevelAndCurrent() = runBlocking {
        val counters = listOf(
            FakeCounter("batt.capacity_pct", 0, 81.0), FakeCounter("batt.capacity_pct", SEC, 80.0),
            FakeCounter("batt.current_ua", SEC, -350_000.0), FakeCounter("batt.current_ua", 0, -420_000.0),
        )
        val f = assertNotNull(powerFacts(PowerDb(counters).kept()::query))
        assertEquals(listOf(0L to 81.0, SEC to 80.0), f.level?.points)
        assertEquals(listOf(0L to -420.0, SEC to -350.0), f.current?.points)
        assertEquals(BatteryLevelLabel, f.level?.label)
        assertEquals(BatteryCurrentLabel, f.current?.label)
        assertTrue(f.rails.isEmpty())
        assertEquals(0L..10 * SEC, f.rangeNs)
    }

    /** Only one battery counter: the other is null. */
    @Test
    fun levelWithoutCurrent() = runBlocking {
        val f = assertNotNull(powerFacts(PowerDb(listOf(FakeCounter("batt.capacity_pct", 0, 50.0))).kept()::query))
        assertNotNull(f.level)
        assertNull(f.current)
    }

    /** No battery counters, rails or wakelocks: null, so the tab shows the no-data card. */
    @Test
    fun noPowerIsNull() = runBlocking {
        assertNull(powerFacts(PowerDb().kept()::query), "empty tables, no modules")
        assertNull(powerFacts(PowerDb(railsModule = emptyList(), wakelockModule = emptyList()).kept()::query), "modules with no rows")
        assertNull(powerFacts(PowerDb(listOf(FakeCounter("mem.something", 0, 1.0))).kept()::query), "other counters")
        assertFalse(hasPowerData(PowerDb().kept()::query))
    }

    /**
     * Wakelocks from the stdlib, grouped by tag and owner, longest total first: the owner is the uid's package, else
     * a process with that uid, else "uid N".
     */
    @Test
    fun wakelocksFromModule() = runBlocking {
        val db = PowerDb(
            wakelockModule = listOf(
                FakeWakelock(1 * SEC, 200 * MS, "*job*/sync", 10_123),
                FakeWakelock(3 * SEC, 300 * MS, "*job*/sync", 10_123),
                FakeWakelock(2 * SEC, 4 * SEC, "AudioMix", 1_041),
                FakeWakelock(5 * SEC, 100 * MS, "NlpWakeLock", 10_200),
            ),
            processes = listOf(FakeUidProcess(1, 900, "audioserver", 1_041)),
            packages = listOf("com.example.sync" to 10_123L),
        ).kept()
        val f = assertNotNull(powerFacts(db::query))
        assertEquals(listOf("AudioMix", "*job*/sync", "NlpWakeLock"), f.wakelocks.map { it.tag })
        assertEquals(listOf("audioserver", "com.example.sync", "uid 10200"), f.wakelocks.map { it.owner })
        val sync = f.wakelocks[1]
        assertEquals(2, sync.count)
        assertEquals(500 * MS, sync.totalNs)
        assertEquals(1 * SEC, sync.firstNs)
        assertFalse(f.wakelocksCapped)
        assertTrue(hasPowerData(db::query), "wakelocks light the tab")
    }

    /**
     * Without the stdlib module (or with it empty): kernel `Wakelock(<tag>)` slices, tag inside the parentheses, owner
     * "kernel", longest total first.
     */
    @Test
    fun wakelocksFromSlices() = runBlocking {
        val slices = listOf(
            FakeProcSlice(1 * SEC, 30 * MS, 1, "Wakelock(PowerManagerService.Display)"),
            FakeProcSlice(2 * SEC, 20 * MS, 1, "Wakelock(PowerManagerService.Display)"),
            FakeProcSlice(3 * SEC, 90 * MS, 2, "Wakelock(eventpoll)"),
            // Still held at the end (10 s): counts to the trace's end.
            FakeProcSlice(9 * SEC, -1, 2, "Wakelock(radio-interface)"),
            // App sections named like wakelocks (GMS has them) are not wakelocks.
            FakeProcSlice(4 * SEC, 500 * MS, 1, "WakeLock"),
            FakeProcSlice(5 * SEC, 500 * MS, 1, "WakeLock *alarm*"),
            FakeProcSlice(6 * SEC, 500 * MS, 2, "not a wakelock"),
        )
        val processes = listOf(FakeUidProcess(1, 100, "com.google.android.gms", 10_050))
        for (module in listOf(null, emptyList<FakeWakelock>())) {
            val f = assertNotNull(powerFacts(PowerDb(slices = slices, processes = processes, wakelockModule = module).kept()::query))
            assertEquals(listOf("radio-interface", "eventpoll", "PowerManagerService.Display"), f.wakelocks.map { it.tag }, "module $module")
            assertEquals(listOf(KernelOwner), f.wakelocks.map { it.owner }.distinct())
            assertEquals(listOf(1, 1, 2), f.wakelocks.map { it.count })
            assertEquals(1 * SEC, f.wakelocks[0].totalNs)
            assertEquals(50 * MS, f.wakelocks[2].totalNs)
            assertEquals(1 * SEC, f.wakelocks[2].firstNs)
        }
    }

    /** Only app sections named "WakeLock": no wakelocks, so (with nothing else) no power data. */
    @Test
    fun appWakeLockSectionsAreNotWakelocks() = runBlocking {
        val db = PowerDb(slices = listOf(FakeProcSlice(0, 20 * MS, 1, "WakeLock"), FakeProcSlice(SEC, 20 * MS, 1, "WakeLock tag"))).kept()
        assertNull(powerFacts(db::query))
        assertFalse(hasPowerData(db::query))
    }

    /** More wakelock groups than the table lists: the longest held, and a flag for the cap note. */
    @Test
    fun wakelocksAreCapped() = runBlocking {
        val locks = (1..WakelocksLimit + 3).map { FakeWakelock(it * MS, it * MS, "lock$it", 1000L + it) }
        val f = assertNotNull(powerFacts(PowerDb(wakelockModule = locks).kept()::query))
        assertEquals(WakelocksLimit, f.wakelocks.size)
        assertTrue(f.wakelocksCapped)
        assertEquals("lock${WakelocksLimit + 3}", f.wakelocks.first().tag)
    }

    /** Lighting: any battery counter, rail or wakelock is power data. */
    @Test
    fun hasPowerDataChecksEachSource() = runBlocking {
        assertTrue(hasPowerData(PowerDb(listOf(FakeCounter("batt.current_ua", 0, 1.0))).kept()::query))
        assertTrue(hasPowerData(PowerDb(rail("power.rails.gpu", 0.0, 1.0)).kept()::query))
        assertTrue(hasPowerData(PowerDb(slices = listOf(FakeProcSlice(0, 1, 1, "Wakelock(eventpoll)"))).kept()::query))
        // Battery counters the tab doesn't read are not power data (the tab stays dimmed).
        assertFalse(hasPowerData(PowerDb(listOf(FakeCounter("batt.charge_uah", 0, 1.0), FakeCounter("batt.voltage_uv", 0, 1.0))).kept()::query))
        val db = PowerDb(slices = listOf(FakeProcSlice(0, 1, 1, "Choreographer#doFrame"))).kept()
        assertFalse(hasPowerData(db::query))
        assertTrue(db.asked.all { "LIMIT 1" in it }, "one-row checks: ${db.asked}")
    }

    @Test
    fun formatsEnergyAndPower() {
        assertEquals("0.5 mJ", formatEnergy(500.0))
        assertEquals("42 mJ", formatEnergy(42_000.0))
        assertEquals("3,599 mJ", formatEnergy(3_599_000.0))
        assertEquals("1.00 mWh", formatEnergy(3_600_000.0))
        assertEquals("27.78 mWh", formatEnergy(100_000_000.0))
        assertEquals("4.2 mW", formatPower(4.2))
        assertEquals("380 mW", formatPower(380.4))
        assertEquals("1.25 W", formatPower(1_250.0))
        assertEquals("-350 mA", formatCurrent(-350.0))
        assertEquals("0.8 mA", formatCurrent(0.8))
        assertEquals("80%", formatPercent(80.0))
    }
}
