package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportSaveDir
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessionStarter
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.TraceLibrary
import com.programmersbox.scrcpyviewer.traces.TracesDir
import com.programmersbox.scrcpyviewer.ui.traces.tabs.cpuFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.framesFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.logLines
import com.programmersbox.scrcpyviewer.ui.traces.tabs.memoryFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.powerFacts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.io.path.outputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The bug report's Trace section on a real trace, through the real shared sessions and a real trace_processor_shell.
 * Local only: skipped unless `-PtraceProcessor=PATH` and `-PtraceProcessorTrace=PATH` are given;
 * `realReportTraceSectionLoads` needs `-PtraceProcessor=PATH` and `-PrealReport=ZIP`.
 */
class ReportTraceRealTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)
    private val trace: Path? = System.getProperty("scrcpyviewer.traceProcessorTrace")?.let(Path::of)?.takeIf(Files::exists)
    private val report: Path? = System.getProperty("scrcpyviewer.realReport")?.let(Path::of)?.takeIf(Files::exists)

    private val dir: Path = createTempDirectory("report-trace-real")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val traceEntry = "FS/data/misc/perfetto-traces/bugreport/systrace.pftrace"
    private val starts = AtomicInteger()
    private val made = mutableListOf<AutoCloseable>()

    @AfterTest
    fun tearDown() {
        made.forEach { runCatching { it.close() } }
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    /** A report zip around the real trace (streamed, not read into memory). */
    private fun wrapTrace(real: Path): Path {
        val zip = dir.resolve("report.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            fun text(name: String, content: String) {
                out.putNextEntry(ZipEntry(name))
                out.write(content.toByteArray())
                out.closeEntry()
            }
            text("main_entry.txt", "bugreport-x.txt")
            text("bugreport-x.txt", "== dumpstate: 2026-11-30 11:42:07\n")
            out.putNextEntry(ZipEntry(traceEntry))
            Files.copy(real, out)
            out.closeEntry()
        }
        return zip
    }

    private fun library(cache: Path) = TraceLibrary(
        TracesDir(dir.resolve("Traces")), BugReportSaveDir(dir.resolve("Bug reports")), BugReportCacheDir(cache),
        MutableStateFlow(emptyList()), AppSettings(dir.resolve("settings.json")), scope,
    )

    /** Real sessions, counting each processor started. */
    private fun sessions(tool: FakeTraceTool): TraceSessions {
        val start: TraceSessionStarter = { b, t, onProgress ->
            starts.incrementAndGet()
            TraceProcessorSession.start(b, t, onProgress)
        }
        return TraceSessions(tool, scope, start)
    }

    private fun tool() = FakeTraceTool(initial = ToolState.Ready(binary!!, "v59.1", 1))

    private fun viewModel(zip: Path, sessions: TraceSessions, tool: FakeTraceTool): ReportViewModel {
        val cache = dir.resolve("cache")
        return ReportViewModel(
            zip, cache, scope, traceSessions = sessions, traceTool = tool, resolveTrace = library(cache)::resolve,
        ).also { made += it }
    }

    private suspend fun ready(h: TraceHandle): TraceLoad.Ready {
        val s = withTimeout(120_000) { h.state.first { it is TraceLoad.Ready || it is TraceLoad.Failed } }
        assertTrue(s is TraceLoad.Ready, "load failed: $s")
        return s
    }

    @Test
    fun reportTraceLoadsEveryTab() {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        runBlocking {
            val tool = tool()
            val vm = viewModel(wrapTrace(trace!!), sessions(tool), tool)
            withTimeout(60_000) { vm.state.first { it is ReportState.Ready } }
            val t = assertNotNull(vm.trace)
            t.show(TraceFile(traceEntry, "systrace.pftrace", Files.size(trace)))
            val loaded = ready(assertNotNull(t.handle.value)).trace
            // Overview, Timeline and Trace info read the load's summary.
            assertTrue(loaded.summary.durationNs > 0 && loaded.summary.cpus > 0, "summary ${loaded.summary}")
            assertTrue(loaded.cpus.isNotEmpty() && loaded.tracks.isNotEmpty(), "timeline lanes")
            val q = loaded.queries::query
            assertNotNull(cpuFacts(q), "CPU")
            framesFacts(q)
            memoryFacts(q)
            powerFacts(q)
            logLines(q)
            assertTrue(loaded.queries.query("SELECT count(*) FROM slice").rows.isNotEmpty(), "SQL")
            println("report trace: ${loaded.summary}, version ${loaded.version}")
        }
    }

    @Test
    fun reportAndPanelShareOneProcessor() {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        runBlocking {
            val tool = tool()
            val sessions = sessions(tool)
            val vm = viewModel(wrapTrace(trace!!), sessions, tool)
            withTimeout(60_000) { vm.state.first { it is ReportState.Ready } }
            val t = assertNotNull(vm.trace)
            val file = TraceFile(traceEntry, "systrace.pftrace", Files.size(trace))
            t.show(file)
            val mine = ready(assertNotNull(t.handle.value))
            // The Traces panel (or a trace window) opens the same key.
            val key = t.key(file)
            val library = library(dir.resolve("cache"))
            val panel = sessions.acquire(key) { library.resolve(key) }
            made += AutoCloseable { panel.release() }
            val theirs = ready(panel)
            assertEquals(1, starts.get(), "one trace_processor_shell for both")
            assertTrue(mine.trace.queries === theirs.trace.queries, "the same processor")
            // The report lets go; the panel still has it.
            vm.close()
            assertTrue(sessions.loaded.value.contains(key), "kept by the panel")
            assertEquals(1, starts.get())
        }
    }

    @Test
    fun realReportTraceSectionLoads() {
        assumeTrue("no -PtraceProcessor and -PrealReport", binary != null && report != null)
        runBlocking {
            val tool = tool()
            val vm = viewModel(report!!, sessions(tool), tool)
            withTimeout(300_000) { vm.state.first { it is ReportState.Ready } }
            val section = withTimeout(120_000) { vm.section(ReportSection.Trace).first { it !is SectionState.Loading } }
            val data = (section as? SectionState.Ready<*>)?.data as? TraceData
            assumeTrue("this report has no trace", data != null && data.traces.isNotEmpty())
            val t = assertNotNull(vm.trace)
            t.showFirst(data!!)
            val loaded = ready(assertNotNull(t.handle.value)).trace
            assertTrue(loaded.summary.durationNs > 0, "summary ${loaded.summary}")
            println("real report trace ${data.traces.first().name}: ${loaded.summary}")
        }
    }
}
