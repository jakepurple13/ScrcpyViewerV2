package com.programmersbox.scrcpyviewer.bugreport.trace

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TraceTimelineTest {
    /** Records every SQL string and answers with [answer]. */
    private class FakeSession(private val answer: (String) -> QueryRows) {
        val sql = mutableListOf<String>()
        suspend fun query(q: String): QueryRows {
            sql += q
            return answer(q)
        }
    }

    private fun rows(vararg columns: String, body: List<List<Any?>>) = QueryRows(columns.toList(), body)

    @Test
    fun boundsReadsTraceBounds() = runBlocking {
        val fake = FakeSession { rows("start_ts", "end_ts", body = listOf(listOf(100L, 900L))) }
        assertEquals(TraceBounds(100L, 900L), TraceTimeline(fake::query).bounds())
        assertContains(fake.sql.single(), "trace_bounds")
    }

    @Test
    fun boundsOfAnEmptyTraceAreZero() = runBlocking {
        val fake = FakeSession { rows("start_ts", "end_ts", body = listOf(listOf(null, null))) }
        assertEquals(TraceBounds(0L, 0L), TraceTimeline(fake::query).bounds())
    }

    @Test
    fun tracksMapRowsInOrder() = runBlocking {
        val fake = FakeSession {
            rows(
                "utid", "tid", "name", "upid", "pid", "process", "max_depth", "process_slices",
                body = listOf(
                    listOf(1L, 1L, "main", 1L, 1L, "app", 2L, 40L),
                    listOf(4L, 2L, null, 1L, 1L, "app", 0L, 40L),
                    listOf(3L, 5L, "kworker", null, null, null, 0L, 1L),
                ),
            )
        }
        val tracks = TraceTimeline(fake::query).tracks()
        assertEquals(
            listOf(
                ThreadTrack(1L, 1L, "main", 1L, 1L, "app", 2),
                ThreadTrack(4L, 2L, null, 1L, 1L, "app", 0),
                ThreadTrack(3L, 5L, "kworker", null, null, null, 0),
            ),
            tracks,
        )
        val sql = fake.sql.single()
        assertContains(sql, "thread_track")
        assertContains(sql, "ORDER BY process_slices DESC")
        assertContains(sql, "LIMIT")
    }

    @Test
    fun slicesQueryTheWindowAndMinDur() = runBlocking {
        val fake = FakeSession {
            rows(
                "id", "utid", "ts", "dur", "name", "depth",
                body = listOf(
                    listOf(7L, 1L, 1_000L, 16_000L, "doFrame", 0L),
                    listOf(8L, 1L, 2_000L, 0L, null, 1L),
                ),
            )
        }
        val slices = TraceTimeline(fake::query).slices(start = 123_456L, end = 987_654L, minDur = 4_321L)
        assertEquals(
            listOf(TraceSlice(7L, 1L, 1_000L, 16_000L, "doFrame", 0), TraceSlice(8L, 1L, 2_000L, 0L, "", 1)),
            slices,
        )
        val sql = fake.sql.single()
        assertContains(sql, "s.ts < 987654")
        assertContains(sql, "s.ts + s.dur > 123456")
        assertContains(sql, "s.dur != 0") // instants come from instants() instead
        assertContains(sql, "WHERE dur >= 4321")
        // Shorter ones merge into one 4321 ns stand-in per thread, depth and pixel.
        assertContains(sql, "CASE WHEN n = 1 THEN ts ELSE (ts / 4321) * 4321 END")
        assertContains(sql, "GROUP BY utid, depth, ts / 4321")
        assertContains(sql, "ORDER BY utid, depth, ts")
        assertContains(sql, "LIMIT $MAX_TIMELINE_SLICES")
    }

    @Test
    fun instantsAreTheirOwnSmallQuery() = runBlocking {
        val fake = FakeSession { rows("id", "utid", "first_ts", "name", "depth", "n", body = listOf(listOf(9L, 2L, 5_000L, "vsync", 0L, 4L))) }
        assertEquals(
            listOf(TraceSlice(9L, 2L, 5_000L, 0L, "vsync", 0, merged = 4)),
            TraceTimeline(fake::query).instants(1_000L, 9_000L, minDur = 250L),
        )
        val sql = fake.sql.single()
        assertContains(sql, "s.dur = 0 AND s.ts >= 1000 AND s.ts < 9000")
        // One per thread, depth and pixel, so a zoomed-out view isn't only the earliest LIMIT of them.
        assertContains(sql, "GROUP BY utid, depth, ts / 250")
        assertContains(sql, "ORDER BY first_ts")
        assertContains(sql, "LIMIT $MAX_TIMELINE_INSTANTS")
    }

    @Test
    fun hasJankAsksForOneRow() = runBlocking {
        val yes = FakeSession { rows("1", body = listOf(listOf(1L))) }
        assertTrue(TraceTimeline(yes::query).hasJank())
        assertContains(yes.sql.single(), "LIMIT 1")
        assertEquals(false, TraceTimeline(FakeSession { rows("1", body = emptyList()) }::query).hasJank())
        assertEquals(false, TraceTimeline(FakeSession { throw QueryException("no such table: actual_frame_timeline_slice") }::query).hasJank())
    }

    @Test
    fun mergedCountsComeBack() = runBlocking {
        val fake = FakeSession {
            rows("cpu", "ts", "dur", "utid", "name", "process", "n", body = listOf(listOf(1L, 4_000L, 1_000L, 5L, "t", "p", 7L)))
        }
        assertEquals(listOf(SchedSlice(1, 4_000L, 1_000L, 5L, "t", "p", merged = 7)), TraceTimeline(fake::query).sched(0L, 9_000L, 1_000L))
    }

    @Test
    fun unfinishedSlicesRunToTheTraceEnd() = runBlocking {
        val fake = FakeSession { rows("id", "utid", "ts", "dur", "name", "depth", body = emptyList()) }
        TraceTimeline(fake::query).slices(0L, 10L, 1L)
        val sql = fake.sql.single()
        // dur -1 overlaps any window after its start, and SQL turns it into "until trace_bounds.end_ts".
        assertContains(sql, "s.dur < 0 OR")
        assertContains(sql, "CASE WHEN s.dur < 0 THEN (SELECT end_ts FROM trace_bounds) - s.ts ELSE s.dur END")
    }

    @Test
    fun jankMapsRowsAndQueriesTheWindow() = runBlocking {
        val fake = FakeSession {
            rows(
                "ts", "dur", "jank_type", "layer_name",
                body = listOf(listOf(5_000L, 20_000L, "App Deadline Missed", "TX - com.example/.Main#0")),
            )
        }
        val jank = TraceTimeline(fake::query).jank(start = 1_000L, end = 50_000L)
        assertEquals(listOf(JankFrame(5_000L, 20_000L, "App Deadline Missed", "TX - com.example/.Main#0")), jank)
        val sql = fake.sql.single()
        assertContains(sql, "actual_frame_timeline_slice")
        assertContains(sql, "jank_type != 'None'")
        assertContains(sql, "ts < 50000")
        assertContains(sql, "ts + dur > 1000")
    }

    @Test
    fun jankIsEmptyWhenTheTableIsMissing() = runBlocking {
        val fake = FakeSession { throw QueryException("no such table: actual_frame_timeline_slice") }
        assertEquals(emptyList(), TraceTimeline(fake::query).jank(0L, 10L))
    }

    @Test
    fun otherQueryErrorsStillThrow() {
        val fake = FakeSession { throw QueryException("syntax error") }
        assertFailsWith<QueryException> { runBlocking { TraceTimeline(fake::query).jank(0L, 10L) } }
    }

    @Test
    fun cpusListDistinctCpus() = runBlocking {
        val fake = FakeSession { rows("cpu", body = listOf(listOf(0L), listOf(1L), listOf(7L))) }
        assertEquals(listOf(CpuTrack(0), CpuTrack(1), CpuTrack(7)), TraceTimeline(fake::query).cpus())
        assertContains(fake.sql.single(), "SELECT DISTINCT cpu FROM sched ORDER BY cpu")
    }

    @Test
    fun cpusAreEmptyWithoutSched() = runBlocking {
        assertEquals(emptyList(), TraceTimeline(FakeSession { rows("cpu", body = emptyList()) }::query).cpus())
        assertEquals(
            emptyList(),
            TraceTimeline(FakeSession { throw QueryException("no such table: sched") }::query).cpus(),
        )
    }

    @Test
    fun schedQueriesTheWindowWithoutIdle() = runBlocking {
        val fake = FakeSession {
            rows(
                "cpu", "ts", "dur", "utid", "name", "process",
                body = listOf(
                    listOf(0L, 1_000L, 111_384L, 12L, "rx_thread", null),
                    listOf(3L, 2_000L, 72_000L, 11L, "main_thread", "com.example"),
                ),
            )
        }
        val sched = TraceTimeline(fake::query).sched(start = 500L, end = 9_000_000L, minDur = 250L)
        assertEquals(
            listOf(
                SchedSlice(0, 1_000L, 111_384L, 12L, "rx_thread", null),
                SchedSlice(3, 2_000L, 72_000L, 11L, "main_thread", "com.example"),
            ),
            sched,
        )
        val sql = fake.sql.single()
        assertContains(sql, "JOIN thread t USING (utid) LEFT JOIN process p USING (upid)")
        assertContains(sql, "s.utid != 0")
        assertContains(sql, "s.ts < 9000000")
        assertContains(sql, "s.ts + s.dur > 500")
        assertContains(sql, "WHERE dur >= 250")
        assertContains(sql, "GROUP BY cpu, ts / 250")
        assertContains(sql, "ORDER BY m.cpu, m.ts")
        assertContains(sql, "LIMIT $MAX_SCHED_SLICES")
    }

    @Test
    fun negativeDurationsNeverReachTheModel() = runBlocking {
        val fake = FakeSession { rows("cpu", "ts", "dur", "utid", "name", "process", body = listOf(listOf(0L, 5L, -1L, 2L, "t", "p"))) }
        assertTrue(TraceTimeline(fake::query).sched(0L, 10L, 1L).all { it.dur >= 0 })
    }
}
