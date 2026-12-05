package com.programmersbox.scrcpyviewer.ui.traces

import com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportSaveDir
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolPlatform
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.TraceEntry
import com.programmersbox.scrcpyviewer.traces.TraceLibrary
import com.programmersbox.scrcpyviewer.traces.TraceTrash
import com.programmersbox.scrcpyviewer.traces.TracesDir
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeStarter
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.Collections
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeText

/**
 * A real [TraceLibrary] over temp folders and a real [TraceSessions] whose processor is faked: [ready] picks a tool
 * that is ready (sessions start with [starter]) or not downloaded (every trace waits for the tool). [close] cleans up.
 */
class TracesFixture(ready: Boolean = false) : AutoCloseable {
    val root: Path = createTempDirectory("traces-screen")
    val tracesDir: Path = root.resolve("Traces").createDirectories()
    val reportsDir: Path = root.resolve("Bug reports").createDirectories()
    val elsewhere: Path = root.resolve("elsewhere").createDirectories()
    val settings = AppSettings(root.resolve("settings.json"))
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val trashed: MutableList<Path> = Collections.synchronizedList(mutableListOf())

    /** False: the fake trash fails to move the file (it is kept). */
    @Volatile var trashWorks = true
    val closed: MutableList<AutoCloseable> = Collections.synchronizedList(mutableListOf())
    val starter = FakeStarter()
    private val build = TraceProcessorManifest.builds.getValue(ToolPlatform.MacArm64)
    val tool = FakeTraceTool(
        initial = if (ready) ToolState.Ready(root.resolve("v59.1/trace_processor_shell"), "v59.1", build.bytes) else ToolState.NotDownloaded,
    )
    val library = TraceLibrary(
        TracesDir(tracesDir), BugReportSaveDir(reportsDir), BugReportCacheDir(root.resolve("cache")),
        MutableStateFlow(emptyList()), settings, scope,
        object : TraceTrash {
            override fun trash(path: Path): Boolean {
                trashed.add(path)
                return trashWorks
            }
        },
    )
    val sessions = TraceSessions(tool, scope, starter.start) { closed.add(it) }

    /** A trace file in [dir], [ageSeconds] older than a fixed time. */
    fun trace(dir: Path, name: String, ageSeconds: Long): Path = dir.resolve(name).also {
        it.writeText(name)
        it.setLastModifiedTime(FileTime.fromMillis(1_764_770_000_000L - ageSeconds * 1000))
    }

    /** A saved bug report holding the trace [entry]. */
    fun reportZip(name: String, entry: String): Path =
        writeFixtureZip(reportsDir.resolve(name), "main_entry.txt" to "main.txt", "main.txt" to "text", "FS/data/misc/perfetto-traces/$entry" to "x")

    /** Recorded "a15-startup", opened "mine.pftrace" and a report's "snap.pftrace". */
    fun standard(): TracesFixture {
        trace(tracesDir, "a15-startup.perfetto-trace", 10)
        trace(tracesDir, "pixel-scroll.pftrace", 100)
        library.addOpened(listOf(trace(elsewhere, "mine.pftrace", 50)))
        reportZip("r.zip", "bugreport/snap.pftrace")
        return this
    }

    /** Reads the disk and waits for the report scan. */
    fun reload(): List<TraceEntry> = runBlocking {
        library.refresh()
        withTimeout(10_000) { library.scanningReports.first { !it } }
        library.entries.value
    }

    fun key(name: String): TraceKey = library.entries.value.first { it.name == name }.key

    override fun close() {
        scope.cancel()
        root.toFile().deleteRecursively()
    }
}
