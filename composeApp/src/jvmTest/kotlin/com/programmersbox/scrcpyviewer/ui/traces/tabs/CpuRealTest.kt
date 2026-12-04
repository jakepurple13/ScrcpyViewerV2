package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession
import com.programmersbox.scrcpyviewer.bugreport.trace.long
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The CPU queries on a real trace. Local only: skipped unless `-PtraceProcessor=PATH` and `-PtraceProcessorTrace=PATH`
 * (the Galaxy A15 trace: 8 CPUs, six little and two big, with sched, cpufreq and thread states) are given.
 */
class CpuRealTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)
    private val trace: Path? = System.getProperty("scrcpyviewer.traceProcessorTrace")?.let(Path::of)?.takeIf(Files::exists)

    private fun withSession(block: suspend (TraceProcessorSession) -> Unit) {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        val session = runBlocking { TraceProcessorSession.start(binary!!, trace!!) }
        try {
            runBlocking { block(session) }
        } finally {
            session.close()
        }
    }

    /**
     * Every core's use is 0–100 % of the span, and the cores' busy time adds up to the CPU time of the processes plus
     * that of the threads with no process (each slice counted once, in one place).
     */
    @Test
    fun a15PerCoreSumsToBusy() = withSession { session ->
        val f = assertNotNull(cpuFacts(session::query), "the A15 trace has sched")
        assertEquals((0..7).toList(), f.perCore.map { it.cpu })
        assertTrue(f.perCore.all { it.fraction in 0f..1f && it.busyNs > 0 }, "each core 0–100 %: ${f.perCore}")
        val busy = f.perCore.sumOf { it.busyNs }
        assertTrue(!f.processesCapped, "the A15 trace's processes fit")
        val orphans = session.query(
            "SELECT sum(s.dur) FROM sched s JOIN thread t USING (utid) WHERE s.utid != 0 AND t.upid IS NULL",
        ).rows.first().long(0) ?: 0L
        val byProcess = f.byProcess.sumOf { it.cpuNs } + orphans
        // Clipping a still-running slice to the trace's end can only shave a few ms.
        assertTrue(abs(busy - byProcess) < 50_000_000L, "busy $busy vs processes $byProcess")
        assertEquals(f.byProcess.size, f.byProcess.map { it.upid }.toSet().size, "process keys unique")
        assertEquals(f.topThreads.size, f.topThreads.map { it.utid }.toSet().size, "thread keys unique")
        assertTrue(f.topThreads.zipWithNext().all { (a, b) -> a.runningNs >= b.runningNs }, "busiest threads first")
        assertTrue(f.topThreads.all { (it.runnableNs ?: -1) >= 0 }, "the A15 trace has thread states")
        assertTrue(f.topThreads.any { (it.runnableNs ?: 0) > 0 }, "some threads waited to run")
    }

    /** Two clusters (CPU 0–5, CPU 6–7), each with its time at every frequency adding up to about the trace's span. */
    @Test
    fun a15FreqResidencyPerCluster() = withSession { session ->
        val f = assertNotNull(cpuFacts(session::query))
        assertEquals(listOf("CPU 0–5", "CPU 6–7"), f.freqResidency.map { it.label })
        for (c in f.freqResidency) {
            val total = c.freqs.sumOf { it.ns }
            assertTrue(total <= f.spanNs && total > f.spanNs * 9 / 10, "${c.label}: $total of ${f.spanNs}")
            assertTrue(c.freqs.size > 5 && c.freqs.zipWithNext().all { (a, b) -> a.khz < b.khz }, "${c.label}: by frequency")
        }
    }
}
