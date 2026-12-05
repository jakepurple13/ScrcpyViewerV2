package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Logcat query on a real trace. Local only: skipped unless `-PtraceProcessor=PATH` and `-PtraceProcessorTrace=PATH`
 * (the Galaxy A15 trace: 830 logcat lines from 36 processes, levels V to E) are given.
 */
class LogcatRealTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)
    private val trace: Path? = System.getProperty("scrcpyviewer.traceProcessorTrace")?.let(Path::of)?.takeIf(Files::exists)

    /** The A15 trace's lines: oldest first, every level known, each with a process, not capped. */
    @Test
    fun a15HasLogLines() {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        val session = runBlocking { TraceProcessorSession.start(binary!!, trace!!) }
        try {
            val page = assertNotNull(runBlocking { logLines(session::query) }, "the A15 trace has logcat")
            assertTrue(page.lines.size >= 100, "${page.lines.size} lines")
            assertFalse(page.capped)
            assertTrue(page.lines.zipWithNext().all { (a, b) -> a.tsNs <= b.tsNs }, "oldest first")
            assertTrue(page.lines.all { it.level in "VDIWEF" }, "levels: ${page.lines.map { it.level }.toSet()}")
            assertTrue(setOf('D', 'I', 'W', 'E').all { l -> page.lines.any { it.level == l } }, "several levels")
            assertTrue(page.lines.count { it.process != null } > page.lines.size / 2, "most lines have a process")
            assertTrue(page.lines.map { it.process }.toSet().size >= 5, "several processes")
        } finally {
            session.close()
        }
    }
}
