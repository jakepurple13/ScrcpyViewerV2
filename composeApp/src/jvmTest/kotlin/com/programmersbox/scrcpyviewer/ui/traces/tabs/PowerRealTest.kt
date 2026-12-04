package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Power queries on real traces. Local only: skipped unless `-PtraceProcessor=PATH` and the trace named by each
 * test are given: `-PtraceProcessorTrace=PATH` (the Galaxy A15 trace: battery level and current a second, no power
 * rails, a few GMS app sections named "WakeLock") and `-PtraceProcessorPowerTrace=PATH` (a 10 s Battery-preset trace
 * from the Galaxy A15 with the wakelock sources: no power rails, and no wakelocks: the trace holds none of the
 * wakeup_source events, with 2 ftrace setup errors, and the app wakelocks data source wrote nothing).
 */
class PowerRealTest {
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

    /** The A15 trace recorded battery counters: a level line in 0..100 % and a current line, a sample a second. */
    @Test
    fun a15BatteryCountersPresent() = withSession("scrcpyviewer.traceProcessorTrace") { session ->
        val f = assertNotNull(powerFacts(session::query), "the A15 trace has battery counters")
        val level = assertNotNull(f.level, "battery level")
        assertTrue(level.points.size >= 5, "${level.points.size} level samples")
        assertTrue(level.points.all { it.first in f.rangeNs && it.second in 0.0..100.0 }, "percent inside the trace")
        val current = assertNotNull(f.current, "battery current")
        assertTrue(current.points.size >= 5, "${current.points.size} current samples")
        assertTrue(current.points.all { it.first in f.rangeNs }, "inside the trace")
        assertTrue(f.rails.isEmpty(), "the A15 has no power rails")
        assertTrue(f.wakelocks.isEmpty(), "GMS's WakeLock app sections are not wakelocks: ${f.wakelocks}")
        assertTrue(hasPowerData(session::query))
    }

    /**
     * The Battery-preset trace (power rails ticked): battery counters a second, and no rails, since the A15 exposes
     * none (the processor logs `power_rail_empty_packet`), which the tab shows as the rails hint, not the no-data card.
     */
    @Test
    fun batteryPresetTrace() = withSession("scrcpyviewer.traceProcessorPowerTrace") { session ->
        val f = assertNotNull(powerFacts(session::query), "the Battery trace has battery counters")
        assertTrue(assertNotNull(f.level, "battery level").points.size >= 5)
        assertTrue(assertNotNull(f.current, "battery current").points.size >= 5)
        assertTrue(f.rails.isEmpty(), "the A15 has no power rails: ${f.rails}")
        // Any wakelock found has the shape the table expects (none on the A15 so far).
        assertTrue(f.wakelocks.all { it.tag.isNotBlank() && it.count > 0 && it.totalNs >= 0 }, "${f.wakelocks}")
        assertTrue(hasPowerData(session::query))
    }
}
