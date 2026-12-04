package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryException
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.StandOutKind
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceFacts
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import kotlinx.coroutines.runBlocking
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MS = 1_000_000L

/** One row of the fake `actual_frame_timeline_slice`: a null [layer] is a display frame. */
internal data class FakeFrame(val ts: Long, val dur: Long, val jankType: String = "None", val layer: String? = "TX - com.example#0", val token: Long = ts / MS)

/**
 * A trace processor stand-in: an in-memory SQLite database holding the frame timeline tables (when [frames] is not
 * null) and `trace_bounds`, so the Frames queries run as written. A missing table is a [QueryException], as the
 * processor's error is.
 */
internal class FramesDb(frames: List<FakeFrame>?, expected: List<Long> = emptyList(), bounds: LongRange = 0L..1_000 * MS) : TraceQueries {
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    override val version = "v59.1"
    val asked = mutableListOf<String>()

    init {
        db.createStatement().use { s ->
            s.execute("CREATE TABLE trace_bounds (start_ts INT, end_ts INT)")
            s.execute("INSERT INTO trace_bounds VALUES (${bounds.first}, ${bounds.last})")
            if (frames != null) {
                s.execute("CREATE TABLE actual_frame_timeline_slice (ts INT, dur INT, name TEXT, layer_name TEXT, jank_type TEXT)")
                s.execute("CREATE TABLE expected_frame_timeline_slice (ts INT, dur INT)")
            }
        }
        if (frames != null) {
            db.autoCommit = false
            db.prepareStatement("INSERT INTO actual_frame_timeline_slice VALUES (?, ?, ?, ?, ?)").use { p ->
                for (f in frames) {
                    p.setLong(1, f.ts); p.setLong(2, f.dur); p.setString(3, f.token.toString())
                    p.setString(4, f.layer); p.setString(5, f.jankType)
                    p.addBatch()
                }
                p.executeBatch()
            }
            db.prepareStatement("INSERT INTO expected_frame_timeline_slice VALUES (0, ?)").use { p ->
                for (d in expected) {
                    p.setLong(1, d)
                    p.addBatch()
                }
                p.executeBatch()
            }
            db.commit()
            db.autoCommit = true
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

class FramesQueriesTest {
    private val dbs = mutableListOf<FramesDb>()

    private fun db(frames: List<FakeFrame>?, expected: List<Long> = emptyList()) = FramesDb(frames, expected).also { dbs += it }

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    /** Frames of 1, 2, … 100 ms: nearest-rank percentiles are 50, 90 and 99 ms; the budget is the expected median. */
    @Test
    fun percentilesFromFake() = runBlocking {
        val frames = (1..100).map { i -> FakeFrame(i * 5 * MS, i * MS, if (i > 16) "App Deadline Missed" else "None") }
        val expected = listOf(11_111_111L, 11_111_111L, 11_111_111L, 11_111_111L, 16_666_667L)
        val f = framesFacts(db(frames, expected)::query)!!
        assertEquals(100, f.count)
        assertEquals(84, f.janky)
        assertEquals(50 * MS, f.p50Ns)
        assertEquals(90 * MS, f.p90Ns)
        assertEquals(99 * MS, f.p99Ns)
        assertEquals(11_111_111L, f.budgetNs, "the expected frames' median")
        assertEquals(84, f.jankyRows.size)
        assertEquals(FakeFrame(17 * 5 * MS, 17 * MS).let { JankyFrame(it.ts, it.dur, "App Deadline Missed", "TX - com.example#0", it.token) }, f.jankyRows.first(), "by time")
        assertEquals(f.jankyRows.sortedBy { it.tsNs }, f.jankyRows)
    }

    /** Every frame falls in one bar, an outlier and a 0 ms frame included; the bars run from 0 without gaps. */
    @Test
    fun histogramBucketsCoverAll() = runBlocking {
        val frames = (1..200).map { i -> FakeFrame(i * 3 * MS, (5 + i % 20) * MS) } +
            FakeFrame(700 * MS, 500 * MS, "Dropped Frame") + FakeFrame(710 * MS, 0)
        val f = framesFacts(db(frames)::query)!!
        assertEquals(DefaultFrameBudgetNs, f.budgetNs, "no expected frames: 60 Hz")
        assertEquals(FrameHistogramBars, f.histogram.size)
        assertEquals(f.count, f.histogram.sumOf { it.count }, "every frame counted once")
        assertEquals(0L, f.histogram.first().fromNs)
        f.histogram.zipWithNext().forEach { (a, b) -> assertEquals(a.toNs, b.fromNs, "contiguous") }
        assertTrue(f.histogram.last().count >= 1, "the 500 ms outlier is in the last bar")
        assertTrue(f.histogram.last().toNs > f.budgetNs, "the budget line falls inside the bars")
    }

    @Test
    fun noFrameTimelineIsNull() = runBlocking {
        assertNull(framesFacts(db(null)::query), "no frame timeline tables")
        assertNull(framesFacts(db(emptyList())::query), "tables without frames")
        assertNull(jankyFrameCount(db(null)::query))
        assertNull(jankyFrameCount(db(emptyList())::query))
    }

    /** A trace with more janky frames than the table lists: the first ones by time, and the full count kept. */
    @Test
    fun jankyRowsAreCapped() = runBlocking {
        val frames = (0 until JankyFramesLimit + 10).map { i -> FakeFrame(i * MS, 20 * MS, "App Deadline Missed") }
        val f = framesFacts(db(frames)::query)!!
        assertEquals(JankyFramesLimit + 10, f.janky)
        assertEquals(JankyFramesLimit, f.jankyRows.size)
        assertEquals(0L, f.jankyRows.first().tsNs)
    }

    /** The label's count: janky frames only; a display frame's layer reads as Display. */
    @Test
    fun jankCountAndDisplayLayer() = runBlocking {
        val frames = listOf(
            FakeFrame(10 * MS, 8 * MS),
            FakeFrame(20 * MS, 30 * MS, "Display HAL", layer = null),
            FakeFrame(30 * MS, 30 * MS, "App Deadline Missed"),
        )
        assertEquals(2, jankyFrameCount(db(frames)::query))
        assertEquals(DisplayLayer, framesFacts(db(frames)::query)!!.jankyRows.first().layer)
    }

    /** An unfinished frame (dur -1) is left out of the counts, percentiles, histogram and rows. */
    @Test
    fun unfinishedFramesLeftOut() = runBlocking {
        val frames = (1..10).map { i -> FakeFrame(i * 10 * MS, i * MS) } +
            FakeFrame(200 * MS, -1, "App Deadline Missed") + FakeFrame(210 * MS, -1)
        val f = framesFacts(db(frames)::query)!!
        assertEquals(10, f.count)
        assertEquals(0, f.janky)
        assertEquals(10, f.histogram.sumOf { it.count })
        assertEquals(5 * MS, f.p50Ns)
        assertTrue(f.jankyRows.isEmpty())
        assertEquals(0, jankyFrameCount(db(frames)::query))
    }

    /**
     * The Overview's janky-frames card and the Frames tab count the same frames: an unfinished 'Unknown' frame at the
     * trace's end (dur -1) is in neither, and the card's worst frame is a finished one.
     */
    @Test
    fun overviewAndFramesAgree() = runBlocking {
        val frames = (1..20).map { i -> FakeFrame(i * 10 * MS, i * MS, if (i % 5 == 0) "App Deadline Missed" else "None") } +
            FakeFrame(900 * MS, -1, "Unknown") + FakeFrame(950 * MS, -1, "Unknown")
        val db = db(frames)
        val f = framesFacts(db::query)!!
        assertEquals(20, f.count)
        assertEquals(4, f.janky)
        assertEquals(4, jankyFrameCount(db::query))
        val card = TraceFacts(db::query).standOuts().single { it.kind == StandOutKind.JankyFrames }
        assertEquals("${f.janky} of ${f.count}", card.value)
        assertEquals(200 * MS, card.atNs, "the worst finished janky frame")
    }

    @Test
    fun percentileIndexNearestRank() {
        assertEquals(0, percentileIndex(1, 99))
        assertEquals(49, percentileIndex(100, 50))
        assertEquals(98, percentileIndex(100, 99))
        assertEquals(0, percentileIndex(3, 10))
    }
}
