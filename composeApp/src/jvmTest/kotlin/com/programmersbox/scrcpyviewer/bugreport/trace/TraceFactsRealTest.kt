package com.programmersbox.scrcpyviewer.bugreport.trace

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Runs [TraceFacts] on real traces. Local only: skipped unless `-PtraceProcessor=PATH` and `-PtraceProcessorTrace=PATH`
 * (a full Android trace: scheduling, CPU freq, atrace, frame timeline, logcat, process stats, battery) are given;
 * `-PtraceProcessorSchedTrace=PATH` adds a sched + freq only trace like a bug report's.
 */
class TraceFactsRealTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)
    private val trace: Path? = System.getProperty("scrcpyviewer.traceProcessorTrace")?.let(Path::of)?.takeIf(Files::exists)
    private val schedTrace: Path? = System.getProperty("scrcpyviewer.traceProcessorSchedTrace")?.let(Path::of)?.takeIf(Files::exists)

    private fun withFacts(file: Path, block: suspend (TraceFacts) -> Unit) {
        val session = runBlocking { TraceProcessorSession.start(binary!!, file) }
        try {
            runBlocking { block(TraceFacts(session::query)) }
        } finally {
            session.close()
        }
    }

    @Test
    fun readsFactsFromTheRealTrace() {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        withFacts(trace!!) { facts ->
            val info = facts.info(TraceProcessorManifest.VERSION)
            val sources = facts.sources()
            val standOuts = facts.standOuts()
            println("facts: $info, $sources, $standOuts, ${facts.startup()}")
            assertTrue(
                sources.containsAll(
                    setOf(
                        DataSource.Scheduling, DataSource.CpuFrequency, DataSource.AppTracing, DataSource.FrameTimeline,
                        DataSource.Logcat, DataSource.MemoryCounters, DataSource.BatteryCounters,
                    ),
                ),
                "sources $sources",
            )
            assertFalse(DataSource.JavaHeap in sources || DataSource.NativeHeap in sources, "heaps are absent")
            assertNotNull(info.device)
            assertNotNull(info.build)
            assertNotNull(info.sdk)
            assertNotNull(info.recordedAt)
            assertNotNull(info.bufferUsedPct)
            assertTrue(info.durationNs in 5_000_000_000L..20_000_000_000L, "duration ${info.durationNs}")
            assertTrue(info.config.orEmpty().contains("linux.ftrace"))
            assertTrue(standOuts.any { it.kind == StandOutKind.JankyFrames }, "janky frames")
            val block = standOuts.single { it.kind == StandOutKind.LongestMainThreadBlock }
            // The longest main-thread slice overall is the shell's `cmd` (106 ms); the app-scoped answer must not be it.
            assertTrue(!block.detail.contains(" in cmd at"), "app process, got ${block.detail}")
            println("main thread block: $block")
        }
    }

    @Test
    fun schedOnlyTraceHasNoOtherSources() {
        assumeTrue("no -PtraceProcessorSchedTrace", binary != null && schedTrace != null)
        withFacts(schedTrace!!) { facts ->
            val sources = facts.sources()
            assertTrue(DataSource.Scheduling in sources)
            assertFalse(DataSource.FrameTimeline in sources || DataSource.AppTracing in sources || DataSource.Logcat in sources)
            assertEquals(emptyList(), facts.standOuts().filter { it.kind == StandOutKind.JankyFrames })
            facts.info(TraceProcessorManifest.VERSION)
            assertEquals(null, facts.startup())
        }
    }
}
