package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Memory queries on real traces. Local only: skipped unless `-PtraceProcessor=PATH` and the trace named by each
 * test are given: `-PtraceProcessorMemoryTrace=PATH` (a 10 s Memory-preset trace from the Galaxy A15: process stats
 * and meminfo, no app tracing) and `-PtraceProcessorTrace=PATH` (the Galaxy A15 trace: process stats and atrace with
 * three ART GCs, no meminfo).
 */
class MemoryRealTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)

    private fun trace(property: String): Path? = System.getProperty(property)?.let(Path::of)?.takeIf(Files::exists)

    private fun withSession(property: String, block: suspend (TraceProcessorSession) -> Unit) {
        val trace = trace(property)
        assumeTrue("no -PtraceProcessor and $property", binary != null && trace != null)
        val session = runBlocking { TraceProcessorSession.start(binary!!, trace!!) }
        try {
            runBlocking { block(session) }
        } finally {
            session.close()
        }
    }

    /**
     * The Memory-preset trace: at most eight RSS lines, biggest peak first, each with samples inside the trace; the
     * system line is MemAvailable; every process with an RSS is in the at-end table once, its parts no bigger than it.
     */
    @Test
    fun realRssSeriesNonEmpty() = withSession("scrcpyviewer.traceProcessorMemoryTrace") { session ->
        val f = assertNotNull(memoryFacts(session::query), "the Memory trace has process stats")
        assertTrue(f.rssSeries.size in 1..RssSeriesLimit, "${f.rssSeries.size} RSS lines")
        assertTrue(f.rssSeries.all { s -> s.points.isNotEmpty() && s.points.all { it.first in f.rangeNs && it.second > 0 } })
        val peaks = f.rssSeries.map { s -> s.points.maxOf { it.second } }
        assertTrue(peaks.zipWithNext().all { (a, b) -> a >= b }, "biggest peak first: $peaks")
        val system = assertNotNull(f.systemFree, "the Memory trace has meminfo")
        assertEquals(SystemAvailableLabel, system.label)
        assertTrue(system.points.size >= 5 && system.points.all { it.second > 0 }, "a sample a second")
        assertTrue(f.atEnd.size > RssSeriesLimit, "${f.atEnd.size} processes at the end")
        assertEquals(f.atEnd.size, f.atEnd.map { it.upid }.toSet().size, "keyed by upid")
        assertTrue(f.atEnd.zipWithNext().all { (a, b) -> a.rssBytes >= b.rssBytes }, "biggest first")
        assertTrue(f.atEnd.all { (it.anonBytes ?: 0) <= it.rssBytes && (it.fileBytes ?: 0) <= it.rssBytes })
        assertTrue(f.atEnd.any { it.oomAdj != null && it.swapBytes != null }, "oom_adj and swap read")
        assertTrue(f.gcs.isEmpty(), "no app tracing, so no GC slices")
    }

    /** The A15 trace's three ART GCs, each with what it freed and a pause shorter than the GC; no meminfo. */
    @Test
    fun a15GcEvents() = withSession("scrcpyviewer.traceProcessorTrace") { session ->
        val f = assertNotNull(memoryFacts(session::query))
        assertEquals(RssSeriesLimit, f.rssSeries.size)
        assertEquals(null, f.systemFree)
        assertEquals(listOf("com.gabb.screensaver", "system_server", "com.samsung.android.app.contacts"), f.gcs.map { it.process })
        for (gc in f.gcs) {
            assertTrue((gc.freedMb ?: 0.0) > 0.0, "freed: $gc")
            val paused = assertNotNull(gc.pausedNs, "paused: $gc")
            assertTrue(paused in 1 until gc.durNs, "pause inside the GC: $gc")
        }
        assertTrue(f.lmks.isEmpty(), "no kills")
    }
}
