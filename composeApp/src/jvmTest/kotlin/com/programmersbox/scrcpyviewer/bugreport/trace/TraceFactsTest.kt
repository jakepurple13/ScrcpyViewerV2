package com.programmersbox.scrcpyviewer.bugreport.trace

import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TraceFactsTest {
    private val none = QueryRows(listOf("x"), emptyList())
    private fun rows(vararg body: List<Any?>) = QueryRows(listOf("a", "b", "c", "d"), body.toList())

    private class Fake(private val answer: (String) -> QueryRows) {
        val sql = mutableListOf<String>()
        suspend fun query(q: String): QueryRows {
            sql += q
            return answer(q)
        }
    }

    @Test
    fun sourcesFromTables() = runBlocking {
        val fake = Fake { q ->
            when {
                "sched_slice" in q || "cpufreq" in q || "android_logs" in q || "mem.rss" in q -> rows(listOf(1L))
                else -> none
            }
        }
        assertEquals(
            setOf(DataSource.Scheduling, DataSource.CpuFrequency, DataSource.Logcat, DataSource.MemoryCounters),
            TraceFacts(fake::query).sources(),
        )
        assertTrue(fake.sql.all { it.trim().endsWith("LIMIT 1") })
        assertEquals(10, fake.sql.size)
    }

    /** System meminfo without process stats is still memory counters: asked only when mem.rss isn't there. */
    @Test
    fun meminfoAloneIsMemoryCounters() = runBlocking {
        val fake = Fake { q -> if ("MemAvailable" in q) rows(listOf(1L)) else none }
        assertEquals(setOf(DataSource.MemoryCounters), TraceFacts(fake::query).sources())
        assertEquals(11, fake.sql.size, "the meminfo check runs after the mem.rss one finds nothing")
    }

    @Test
    fun missingTableIsAbsent() = runBlocking {
        val fake = Fake { throw QueryException("no such table: heap_graph_object") }
        val facts = TraceFacts(fake::query)
        assertEquals(emptySet(), facts.sources())
        assertEquals(emptyList(), facts.standOuts())
        assertNull(facts.startup())
    }

    @Test
    fun infoReadsMetadataAndStats() = runBlocking {
        val fake = Fake { q ->
            when {
                "FROM metadata" in q -> rows(
                    listOf("android_device_manufacturer", "Google", null),
                    listOf("android_build_fingerprint", "google/raven/raven:13", null),
                    listOf("android_sdk_version", null, 33L),
                    listOf("trace_size_bytes", null, 2048L),
                    listOf("trace_config_pbtxt", "buffers {}", null),
                )
                "FROM stats" in q -> rows(
                    listOf("traced_buf_chunks_discarded", 4L, "data_loss"),
                    listOf("ftrace_cpu_overrun_end", 2L, "data_loss"),
                    listOf("ftrace_bundle_invalid_paddding", 1L, "error"),
                    listOf("traced_buf_buffer_size", 1000L, "info"),
                    listOf("traced_buf_bytes_written", 250L, "info"),
                )
                "trace_bounds" in q -> rows(listOf(1_000L, 5_001_000L))
                "clock_snapshot" in q -> rows(listOf(1_700_000_000_000_000_000L))
                else -> none
            }
        }
        val info = TraceFacts(fake::query).info("v59.1")
        assertEquals("Google", info.device)
        assertEquals("google/raven/raven:13", info.build)
        assertEquals(33, info.sdk)
        assertEquals(Instant.ofEpochSecond(1_700_000_000L), info.recordedAt)
        assertEquals(5_000_000L, info.durationNs)
        assertEquals(2048L, info.traceBytes)
        assertEquals(4L, info.droppedEvents)
        assertEquals(2L, info.overruns)
        assertEquals(1L, info.ftraceErrors)
        assertEquals(25, info.bufferUsedPct)
        assertEquals("buffers {}", info.config)
        assertEquals("v59.1", info.processorVersion)
    }

    @Test
    fun standOutsOnlyWithData() = runBlocking {
        val fake = Fake { q ->
            when {
                "FROM trace_bounds" in q -> rows(listOf(0L))
                "t.tid = p.pid" in q -> rows(listOf(4_210_000_000L, 48_200_000L, "Choreographer#doFrame", "com.example"))
                else -> throw QueryException("no such table: actual_frame_timeline_slice")
            }
        }
        val out = TraceFacts(fake::query).standOuts()
        assertEquals(listOf(StandOutKind.LongestMainThreadBlock), out.map { it.kind })
        assertEquals("48.2 ms", out.single().value)
        assertEquals("Choreographer#doFrame in com.example at 4.210 s", out.single().detail)
        assertEquals(4_210_000_000L, out.single().atNs)
    }

    @Test
    fun jankyFramesCountAndWorst() = runBlocking {
        val frameQueries = mutableListOf<String>()
        val fake = Fake { q ->
            if ("actual_frame_timeline_slice" in q) frameQueries += q
            when {
                "FROM trace_bounds" in q -> rows(listOf(1_000_000_000L))
                "count(*)" in q -> rows(listOf(612L, 14L))
                "ORDER BY dur DESC" in q -> rows(listOf(5_210_000_000L, 48_200_000L))
                else -> none
            }
        }
        val jank = TraceFacts(fake::query).standOuts().single()
        assertEquals(StandOutKind.JankyFrames, jank.kind)
        assertEquals("14 of 612", jank.value)
        assertEquals("worst 48.2 ms at 4.210 s", jank.detail)
        assertEquals(5_210_000_000L, jank.atNs)
        // Finished frames only, as the Frames tab counts them.
        assertEquals(listOf(FrameCountSql, "SELECT ts, dur FROM $FinishedFrames AND $JankyFrameWhere ORDER BY dur DESC LIMIT 1"), frameQueries)
    }

    @Test
    fun longestMainThreadBlockIsMaxDepth0OnMainThread() = runBlocking {
        val fake = Fake { none }
        TraceFacts(fake::query).standOuts()
        val sql = fake.sql.first { "t.tid = p.pid" in it }
        assertContains(sql, "s.depth = 0")
        assertContains(sql, "ORDER BY s.dur DESC LIMIT 1")
        assertContains(sql, "p.android_appid >= 10000")
    }

    @Test
    fun appMainThreadBeatsLongerSystemOne() = runBlocking {
        val fake = Fake { q ->
            when {
                "FROM trace_bounds" in q -> rows(listOf(0L))
                // A real query would never return the longer system row for the app-only SQL.
                "android_appid" in q -> rows(listOf(2_000_000_000L, 20_000_000L, "doFrame", "com.example"))
                "t.tid = p.pid" in q -> rows(listOf(1_000_000_000L, 90_000_000L, "binder", "surfaceflinger"))
                else -> none
            }
        }
        val block = TraceFacts(fake::query).standOuts().single()
        assertEquals("20.0 ms", block.value)
        assertContains(block.detail, "com.example")
    }

    @Test
    fun noAppSlicesFallsBackToAllMainThreads() = runBlocking {
        val fake = Fake { q ->
            when {
                "FROM trace_bounds" in q -> rows(listOf(0L))
                "android_appid" in q -> none
                "t.tid = p.pid" in q -> rows(listOf(1_000_000_000L, 90_000_000L, "binder", "surfaceflinger"))
                else -> none
            }
        }
        val block = TraceFacts(fake::query).standOuts().single()
        assertEquals("90.0 ms", block.value)
        assertContains(block.detail, "surfaceflinger")
    }

    @Test
    fun coldStartIsPreferredAndAsked() = runBlocking {
        val fake = Fake { q ->
            when {
                "FROM trace_bounds" in q -> rows(listOf(0L))
                "FROM android_startups" in q -> rows(listOf(7L, "com.example", 900_000_000L, "cold"))
                else -> none
            }
        }
        val out = TraceFacts(fake::query).standOuts().single()
        assertEquals(StandOutKind.ColdStart, out.kind)
        assertEquals("com.example", out.detail)
        assertContains(fake.sql.first { "FROM android_startups" in it }, "(startup_type = 'cold') DESC, ts")
    }

    @Test
    fun warmOnlyStartIsAppStartup() = runBlocking {
        val fake = Fake { q ->
            when {
                "FROM trace_bounds" in q -> rows(listOf(0L))
                "FROM android_startups" in q -> rows(listOf(7L, "com.example", 300_000_000L, "warm"))
                else -> none
            }
        }
        val out = TraceFacts(fake::query).standOuts().single()
        assertEquals(StandOutKind.AppStartup, out.kind)
        assertEquals("com.example (warm start)", out.detail)
        assertEquals("warm", TraceFacts(fake::query).startup()?.type)
    }

    @Test
    fun startupNullWithoutModule() = runBlocking {
        val fake = Fake { throw QueryException("Module 'android.startup.startups' not found") }
        assertNull(TraceFacts(fake::query).startup())
    }

    @Test
    fun startupReadsPhases() = runBlocking {
        val fake = Fake { q ->
            when {
                "android_startups" in q -> rows(listOf(7L, "com.example", 900_000_000L))
                "opinionated_breakdown" in q -> rows(listOf("bind_application", 400L), listOf("activity_start", 300L))
                else -> none
            }
        }
        val facts = TraceFacts(fake::query)
        assertEquals(
            StartupPhases("com.example", 900_000_000L, listOf("bind_application" to 400L, "activity_start" to 300L)),
            facts.startup(),
        )
        assertContains(fake.sql.first(), "INCLUDE PERFETTO MODULE android.startup.startups;")
    }

    @Test
    fun formatting() {
        assertEquals("48.2 ms", formatMillis(48_200_000L))
        assertEquals("4.210 s", formatSeconds(4_210_000_000L))
    }
}
