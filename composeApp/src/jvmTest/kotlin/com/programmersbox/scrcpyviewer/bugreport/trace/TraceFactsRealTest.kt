package com.programmersbox.scrcpyviewer.bugreport.trace

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertTrue

/** Runs [TraceFacts] on a real trace. Local only: skipped unless `-PtraceProcessor=PATH` and `-PtraceProcessorTrace=PATH` are given. */
class TraceFactsRealTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)
    private val trace: Path? = System.getProperty("scrcpyviewer.traceProcessorTrace")?.let(Path::of)?.takeIf(Files::exists)

    @Test
    fun readsFactsFromTheRealTrace() {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        val session = runBlocking { TraceProcessorSession.start(binary!!, trace!!) }
        try {
            val facts = TraceFacts(session::query)
            runBlocking {
                val info = facts.info(TraceProcessorManifest.VERSION)
                val sources = facts.sources()
                println("facts: $info, $sources, ${facts.standOuts()}, ${facts.startup()}")
                assertTrue(info.durationNs > 0, "trace has a duration")
                assertTrue(sources.isNotEmpty(), "trace has some data source")
            }
        } finally {
            session.close()
        }
    }
}
