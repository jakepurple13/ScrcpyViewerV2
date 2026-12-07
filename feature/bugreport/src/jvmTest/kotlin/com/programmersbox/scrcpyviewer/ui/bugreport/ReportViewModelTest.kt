package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.bugreport.bugReportFixture
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportSaveDir
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorStartException
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.TraceLibrary
import com.programmersbox.scrcpyviewer.traces.TracesDir
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashGrouping
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.Locale
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * ReportViewModel's handles: a report or log that finishes opening after its window closed is closed, not leaked.
 * Gated fakes hold the open (and the log build) until the view model has been closed.
 */
class ReportViewModelTest {
    private val dir: Path = createTempDirectory("report-vm-close")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private val zip = writeFixtureZip(
        dir.resolve("r.zip"),
        "main_entry.txt" to "bugreport-x.txt",
        "bugreport-x.txt" to "== dumpstate: 2026-11-30 11:42:07\n" +
            "------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------\n" +
            "11-30 11:37:59.140 10231 18244 18244 D ShopApp: Cart opened with 3 items\n",
    )

    /** True once [check] throws: the handle behind it is closed. */
    private suspend fun awaitClosed(check: () -> Unit) = withTimeout(30_000) {
        while (runCatching(check).isSuccess) delay(10)
    }

    @Test
    fun badgesIncludeMemoryAndHeat() = runBlocking<Unit> {
        val text = "== dumpstate: 2026-11-30 11:50:00\n\n" +
            "------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------\n" +
            "11-30 11:20:00.000  1000   500   500 I lowmemorykiller: Kill 'com.a' (1), uid 10188, oom_score_adj 900 to free 241MB\n" +
            "11-30 11:21:00.000  1000   500   500 I lmkd: Kill 'com.b' (2), uid 10190, oom_score_adj 800 to free 2048kB rss, reason foo\n" +
            "------ 0.050s was the duration of 'SYSTEM LOG' ------\n\n" +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" +
            "DUMP OF SERVICE meminfo:\n" + bugReportFixture("meminfo-sample.txt") + "\n" +
            "DUMP OF SERVICE thermalservice:\nThermal Status: 1\n" +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n"
        val z = writeFixtureZip(dir.resolve("badges.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        val vm = ReportViewModel(z, dir.resolve("badges-cache"), scope)
        try {
            val badges = withTimeout(30_000) {
                vm.badges.first { ReportSection.Memory in it && ReportSection.Heat in it }
            }
            assertEquals(SectionBadge.Count(2, alert = false), badges[ReportSection.Memory])
            assertEquals(SectionBadge.Dot, badges[ReportSection.Heat])
            assertEquals(null, badges[ReportSection.Crashes], "no crashes, no crash badge")
        } finally {
            vm.close()
        }
    }

    @Test
    fun closingWhileTheReportOpensClosesTheFile() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val opened = CompletableDeferred<BugReportFile>()
        val vm = ReportViewModel(
            zip, dir.resolve("cache"), scope,
            openFile = { z, c ->
                started.complete(Unit)
                gate.await()
                BugReportFile.open(z, c).also { opened.complete(it) }
            },
        )
        withTimeout(30_000) { started.await() }
        vm.close()
        gate.complete(Unit)
        val file = withTimeout(30_000) { opened.await() }
        awaitClosed { check(!file.isClosed) }
        assertTrue(vm.state.value is ReportState.Loading, "a closed window never shows the report")
    }

    @Test
    fun closingWhileTheLogBuildsClosesTheLog() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val built = CompletableDeferred<ReportLog>()
        val vm = ReportViewModel(
            zip, dir.resolve("cache"), scope,
            buildLog = { f ->
                started.complete(Unit)
                gate.await()
                ReportLog.build(f).also { built.complete(it) }
            },
        )
        assertIs<ReportState.Ready>(withTimeout(30_000) { vm.state.first { it !is ReportState.Loading } })
        vm.section(ReportSection.Logcat)
        withTimeout(30_000) { started.await() }
        vm.close()
        gate.complete(Unit)
        val log = withTimeout(30_000) { built.await() }
        awaitClosed { log.line(0) }
    }

    @Test
    fun aLogBuiltBeforeCloseClosesWithTheWindow() = runBlocking<Unit> {
        val vm = ReportViewModel(zip, dir.resolve("cache"), scope)
        val logcat = withTimeout(30_000) { vm.section(ReportSection.Logcat).first { it !is SectionState.Loading } }
        val log = assertIs<SectionState.Ready<ReportLog>>(logcat).data
        assertEquals("ShopApp", log.line(0).tag)
        vm.close()
        awaitClosed { log.line(0) }
    }

    @Test
    fun timelineMergesTheLogWithMemoryAndBattery() = runBlocking<Unit> {
        val events = writeFixtureZip(
            dir.resolve("events.zip"),
            "main_entry.txt" to "bugreport-x.txt",
            "bugreport-x.txt" to "== dumpstate: 2026-11-30 11:42:07\n" +
                "------ EVENT LOG (logcat -b events -v threadtime -v printable -v uid -d *:v) ------\n" +
                "11-30 11:30:00.000  1000  1202  4154 I screen_toggled: 1\n" +
                "------ 0.010s was the duration of 'EVENT LOG' ------\n",
        )
        val vm = ReportViewModel(events, dir.resolve("cache-events"), scope)
        try {
            val state = withTimeout(30_000) { vm.section(ReportSection.Timeline).first { it !is SectionState.Loading } }
            val data = assertIs<TimelineData>(assertIs<SectionState.Ready<*>>(state).data)
            assertEquals(listOf("Screen on", "Report taken"), data.events.map { it.title })
            // Memory and Battery were asked for (and settled) on the way, not parsed again later.
            assertTrue(vm.section(ReportSection.Memory).value !is SectionState.Loading, "Memory settled")
            assertTrue(vm.section(ReportSection.Battery).value !is SectionState.Loading, "Battery settled")
        } finally {
            vm.close()
        }
    }

    @Test
    fun searchBuildsTheTimelineOnceAndCountsItsRows() = runBlocking<Unit> {
        val events = writeFixtureZip(
            dir.resolve("search-events.zip"),
            "main_entry.txt" to "bugreport-x.txt",
            "bugreport-x.txt" to "== dumpstate: 2026-11-30 11:42:07\n" +
                "------ EVENT LOG (logcat -b events -v threadtime -v printable -v uid -d *:v) ------\n" +
                "11-30 11:30:00.000  1000  1202  4154 I screen_toggled: 1\n" +
                "11-30 11:35:00.000  1000  1202  4154 I screen_toggled: 0\n" +
                "------ 0.010s was the duration of 'EVENT LOG' ------\n",
        )
        val builds = java.util.concurrent.atomic.AtomicInteger()
        val vm = ReportViewModel(
            events, dir.resolve("cache-search-events"), scope,
            buildLog = { builds.incrementAndGet(); ReportLog.build(it) },
        )
        try {
            // Only the event log's screen_toggled lines become "Screen on": no log text holds those words.
            vm.search = "screen on"
            val first = withTimeout(30_000) { vm.searchCounts.first { it[ReportSection.Timeline] != null } }
            val timeline = withTimeout(30_000) { vm.section(ReportSection.Timeline).first { it !is SectionState.Loading } }
            val data = assertIs<TimelineData>(assertIs<SectionState.Ready<*>>(timeline).data)
            val shown = data.events.count { it.title.contains("screen on", true) || it.detail.contains("screen on", true) }
            assertEquals(1, shown)
            assertEquals(shown, first[ReportSection.Timeline], "the badge counts the section's rows")

            vm.search = "screen"
            withTimeout(30_000) { vm.searchCounts.first { it[ReportSection.Timeline] == 2 } }
            assertEquals(1, builds.get(), "the log (and the timeline on it) built once for both searches")
            assertTrue(vm.section(ReportSection.Timeline).value === timeline, "the same timeline, not rebuilt")
        } finally {
            vm.close()
        }
    }

    @Test
    fun searchCountsArriveAndClearWithTheSearch() = runBlocking<Unit> {
        val vm = ReportViewModel(zip, dir.resolve("cache"), scope)
        try {
            vm.search = "CART"
            val counts = withTimeout(30_000) { vm.searchCounts.first { it.size == ReportSection.entries.size } }
            assertEquals(1, counts[ReportSection.Logcat])
            assertEquals(0, counts[ReportSection.Crashes])
            // A new search keeps each count until its new one arrives: the badges never all drop out.
            val seen = mutableListOf<Map<ReportSection, Int>>()
            val watch = scope.launch { vm.searchCounts.collect { seen += it } }
            vm.search = "nothing matches this"
            withTimeout(30_000) { vm.searchCounts.first { it[ReportSection.Logcat] == 0 && it.values.all { n -> n == 0 } } }
            watch.cancel()
            assertTrue(seen.all { it.size == ReportSection.entries.size }, "no reset: $seen")
            vm.search = "cart opened with 3 items and more"
            vm.search = ""
            assertEquals(emptyMap(), withTimeout(30_000) { vm.searchCounts.first { it.isEmpty() } })
            delay(400)
            assertEquals(emptyMap(), vm.searchCounts.value, "the cancelled search never lands")
        } finally {
            vm.close()
        }
    }

    @Test
    fun extractedFilesGoWithTheWindow() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        val vm = ReportViewModel(zip, dir.resolve("cache"), scope, openFile = { z, c -> gate.await(); BugReportFile.open(z, c) })
        assertFailsWith<IllegalStateException> { vm.extract("main_entry.txt") }.let { assertEquals("The report isn't open yet.", it.message) }
        gate.complete(Unit)
        withTimeout(30_000) { vm.state.first { it is ReportState.Ready } }
        val out = vm.extract("main_entry.txt")
        assertTrue(Files.exists(out))
        vm.close()
        assertFalse(Files.exists(out.parent), "the extracted folder is deleted on close")
    }

    @Test
    fun goCrashesSetsFilter() {
        val vm = ReportViewModel(zip, dir.resolve("cache"), scope)
        try {
            vm.goCrashes(CrashType.Anr)
            assertEquals(ReportSection.Crashes, vm.selected)
            assertEquals(CrashType.Anr, vm.crashFilter)
            assertEquals(CrashGrouping.Time, vm.crashGrouping, "crashes start grouped by time")
        } finally {
            vm.close()
        }
    }

    @Test
    fun goCrashClearsAFilterThatHidesIt() {
        val vm = ReportViewModel(zip, dir.resolve("cache"), scope)
        val e = CrashEvent(CrashType.Crash, LocalDateTime.of(2026, 11, 30, 9, 0), "com.example", "boom", emptyList(), CrashSource.MainText(0))
        try {
            vm.crashFilter = CrashType.Anr
            vm.goCrash(e)
            assertEquals(ReportSection.Crashes, vm.selected)
            assertEquals(null, vm.crashFilter, "a filter on another type is cleared")
            assertEquals(e, vm.crashFocus)
            // A filter that already shows the crash stays.
            vm.crashFilter = CrashType.Crash
            vm.goCrash(e)
            assertEquals(CrashType.Crash, vm.crashFilter)
        } finally {
            vm.close()
        }
    }

    @Test
    fun titleShowsDeviceAndTime() {
        val taken = LocalDateTime.of(2026, 11, 30, 11, 42, 7)
        assertEquals("Bug report · Galaxy A15 5G · Nov 30, 11:42", reportTitle("Galaxy A15 5G", taken, "r.zip", Locale.US))
        assertEquals("Bug report · r.zip", reportTitle(null, null, "r.zip", Locale.US))
    }

    @Test
    fun anAppPageIsGatheredOnceAndKept() = runBlocking<Unit> {
        val vm = ReportViewModel(zip, dir.resolve("cache-app"), scope)
        val first = vm.appDetail("com.example.shop")
        assertTrue(first === vm.appDetail("com.example.shop"), "the same state for the same app")
        val ready = withTimeout(30_000) { first.first { it !is SectionState.Loading } }
        assertIs<SectionState.Ready<*>>(ready)
        vm.close()
    }

    @Test
    fun anAppPageIsMissingWhenTheReportFailsToOpen() = runBlocking<Unit> {
        val vm = ReportViewModel(zip, dir.resolve("cache-fail"), scope, openFile = { _, _ -> throw java.io.IOException("unreadable") })
        val state = withTimeout(30_000) { vm.appDetail("com.example.shop").first { it !is SectionState.Loading } }
        assertEquals(SectionState.Missing, state)
        vm.close()
    }

    @Test
    fun theKeptTreeIsDroppedAwayFromFiles() = runBlocking<Unit> {
        // Field 1 = "hello".
        val withProto = writeFixtureZip(
            dir.resolve("p.zip"),
            "main_entry.txt" to "bugreport-x.txt",
            "bugreport-x.txt" to "== dumpstate: 2026-11-30 11:42:07\n",
            "proto/activity.proto" to "\n\u0005hello",
        )
        val vm = ReportViewModel(withProto, dir.resolve("cache-tree"), scope, start = ReportSection.Files)
        val first = vm.fileTree("proto/activity.proto")
        assertIs<com.programmersbox.scrcpyviewer.bugreport.sections.FileTree.Proto>(first)
        assertTrue(first === vm.fileTree("proto/activity.proto"), "kept while Files shows")
        vm.go(ReportSection.Overview)
        vm.go(ReportSection.Files)
        val again = vm.fileTree("proto/activity.proto")
        assertEquals(first, again)
        assertFalse(first === again, "read again after another section showed")
        vm.close()
    }

    private val traceEntry = "FS/data/misc/perfetto-traces/bugreport/systrace.pftrace"

    private fun tracedZip(name: String) = writeFixtureZip(
        dir.resolve(name),
        "main_entry.txt" to "bugreport-x.txt",
        "bugreport-x.txt" to "== dumpstate: 2026-11-30 11:42:07\n",
        traceEntry to "not really a trace",
    )

    /** The shared trace library over [cache] (its report traces go next to it, in `report-traces-cache`). */
    private fun library(cache: Path) = TraceLibrary(
        TracesDir(dir.resolve("Traces")), BugReportSaveDir(dir.resolve("Bug reports")), BugReportCacheDir(cache),
        MutableStateFlow(emptyList()), AppSettings(dir.resolve("settings.json")), scope,
    )

    @Test
    fun closingTheWindowCancelsATraceProcessorStillStarting() = runBlocking<Unit> {
        val traced = tracedZip("traced.zip")
        val tool = FakeTraceTool(initial = ToolState.Ready(dir.resolve("tps"), "v59.1", 1))
        val starter = FakeStarter(hold = true)
        val sessions = TraceSessions(tool, scope, starter.start)
        val cache = dir.resolve("cache-trace")
        val vm = ReportViewModel(
            traced, cache, scope, traceSessions = sessions, traceTool = tool, resolveTrace = library(cache)::resolve,
        )
        withTimeout(30_000) { vm.state.first { it is ReportState.Ready } }
        vm.trace!!.show(TraceFile(traceEntry, "systrace.pftrace", 18))
        withTimeout(30_000) { starter.started.await() }
        // The processor gets the copied-out file, by its real path.
        val trace = starter.starts.single().second
        assertEquals("not really a trace", Files.readString(trace))
        assertEquals(trace, trace.toRealPath())
        vm.close()
        withTimeout(30_000) { starter.cancelled.await() }
        assertTrue(sessions.loaded.value.isEmpty())
    }

    @Test
    fun closingTheWindowStopsItsTraceProcessor() = runBlocking<Unit> {
        val traced = tracedZip("traced2.zip")
        val tool = FakeTraceTool(initial = ToolState.Ready(dir.resolve("tps"), "v59.1", 1))
        val starter = FakeStarter()
        val sessions = TraceSessions(tool, scope, starter.start)
        val cache = dir.resolve("cache-trace2")
        val vm = ReportViewModel(
            traced, cache, scope, traceSessions = sessions, traceTool = tool, resolveTrace = library(cache)::resolve,
        )
        withTimeout(30_000) { vm.state.first { it is ReportState.Ready } }
        val t = vm.trace!!
        t.show(TraceFile(traceEntry, "systrace.pftrace", 18))
        withTimeout(30_000) { t.handle.value!!.state.first { it is TraceLoad.Ready } }
        vm.close()
        withTimeout(30_000) { starter.sessions.single().closed.await() }
    }

    /**
     * RF2: a trace window shows the report's trace; the report closes. The file was resolved into the library's cache
     * (not the window's `extracted` folder, which goes with the window), so a retry there still finds it.
     */
    @Test
    fun `trace window outlives the report`() = runBlocking<Unit> {
        val traced = tracedZip("traced3.zip")
        val tool = FakeTraceTool(initial = ToolState.Ready(dir.resolve("tps"), "v59.1", 1))
        val starter = FakeStarter(fail = TraceProcessorStartException("trace processor stopped (exit code 1)"))
        val sessions = TraceSessions(tool, scope, starter.start)
        val cache = dir.resolve("cache-trace3")
        val library = library(cache)
        val vm = ReportViewModel(traced, cache, scope, traceSessions = sessions, traceTool = tool, resolveTrace = library::resolve)
        withTimeout(30_000) { vm.state.first { it is ReportState.Ready } }
        val t = vm.trace!!
        val file = TraceFile(traceEntry, "systrace.pftrace", 18)
        t.show(file)
        val key = t.key(file)
        // The trace window opened from the report holds the same key.
        val window = sessions.acquire(key) { library.resolve(key) }
        withTimeout(30_000) { window.state.first { it is TraceLoad.Failed } }
        val path = starter.starts.single().second
        assertTrue(path.startsWith(dir.resolve("report-traces-cache").toRealPath()), "in the library's cache: $path")
        assertFalse(path.startsWith(cache.toRealPath()), "not in the window's extracted folder: $path")
        vm.close()
        assertTrue(Files.exists(path), "the file outlives the report")
        assertEquals(setOf<TraceKey>(key), sessions.loaded.value)
        starter.fail = null
        sessions.retry(key)
        withTimeout(30_000) { window.state.first { it is TraceLoad.Ready } }
        assertEquals(2, starter.starts.size)
        assertEquals(path, starter.starts.last().second)
        window.release()
    }
}
