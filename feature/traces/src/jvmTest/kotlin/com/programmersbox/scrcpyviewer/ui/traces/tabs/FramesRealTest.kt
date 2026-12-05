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
 * The Frames queries on a real trace. Local only: skipped unless `-PtraceProcessor=PATH` and
 * `-PtraceProcessorTrace=PATH` (the Galaxy A15 trace, with frame timeline) are given.
 */
class FramesRealTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)
    private val trace: Path? = System.getProperty("scrcpyviewer.traceProcessorTrace")?.let(Path::of)?.takeIf(Files::exists)

    @Test
    fun a15HasFramesAndJank() {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        val session = runBlocking { TraceProcessorSession.start(binary!!, trace!!) }
        try {
            runBlocking {
                val f = assertNotNull(framesFacts(session::query), "the A15 trace has a frame timeline")
                assertTrue(f.count > 0, "frames ${f.count}")
                assertTrue(f.janky in 1..f.count, "janky ${f.janky} of ${f.count}")
                assertTrue(f.p50Ns in 1 until f.p99Ns, "p50 ${f.p50Ns} < p99 ${f.p99Ns}")
                assertTrue(f.p90Ns in f.p50Ns..f.p99Ns, "p90 between")
                // Recorded at 90 Hz.
                assertTrue(f.budgetNs in 8_000_000L..17_000_000L, "budget ${f.budgetNs}")
                assertEquals(f.count, f.histogram.sumOf { it.count }, "the histogram counts every frame")
                assertEquals(f.janky, f.jankyRows.size, "under the cap, every janky frame is listed")
                assertTrue(f.jankyRows.all { it.jankType.isNotBlank() && it.jankType != "None" }, "every janky row has a type")
                assertTrue(f.jankyRows.all { it.layer.isNotBlank() && it.frame >= 0 }, "layer and frame token (0 on a dropped display frame)")
                assertTrue(f.jankyRows.count { it.frame > 0 } > f.janky / 2, "most janky frames have a token")
                assertEquals(f.janky, jankyFrameCount(session::query), "the label's count")
            }
        } finally {
            session.close()
        }
    }
}
