package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.bugreport.BugReportSaveDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportWindows
import com.programmersbox.scrcpyviewer.bugreport.FakeBugreportAdb
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.bugreport.ReportOrigin
import com.programmersbox.scrcpyviewer.bugreport.StartResult
import com.programmersbox.scrcpyviewer.bugreport.bugReportFixture
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.bugreport.SAVED_MESSAGE
import com.programmersbox.scrcpyviewer.ui.bugreport.finishedMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BugReportToolsTest {
    private var harness: AgentHarness? = null
    private val root: Path = Files.createTempDirectory("bugreport-tools")
    private val saveDir: Path = root.resolve("Bug reports").also { Files.createDirectories(it) }
    private val cache: Path = root.resolve("cache")
    private val adb = FakeBugreportAdb()
    private val scope = AppScope()
    private val jobs = BugReportJobs(adb, scope, BugReportSaveDir(saveDir))
    private val serial = "R5CX12GDWPZ"
    private val device = Device(serial, DeviceState.Device, "device", "Galaxy", "a15", 1, false, DeviceInfo("Galaxy A15 5G", "14", 34))

    @AfterTest
    fun tearDown() {
        harness?.close()
        scope.cancel()
        root.toFile().deleteRecursively()
    }

    private fun harness(bugReports: BugReportJobs? = jobs) = AgentHarness(
        PhoneDeps(FakeAgentAdb(), { listOf(device) }, bugReports, { saveDir }, { cache }, { emptyList() }, LogcatBuffers { null }),
    ).also { harness = it }

    private fun fixtureZip(name: String, modified: Long? = null): Path {
        val zip = writeFixtureZip(
            saveDir.resolve(name),
            "main_entry.txt" to "bugreport-x.txt",
            "bugreport-x.txt" to bugReportFixture("main-small.txt"),
        )
        modified?.let { Files.setLastModifiedTime(zip, FileTime.fromMillis(it)) }
        return zip
    }

    @Test
    fun startIsRefusedWhileOneIsRunning(): Unit = runBlocking {
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        val first = client.call("bugreport_start", "serial" to serial).ok().text
        assertTrue("bugreport_status" in first && "minutes" in first, first)
        val second = client.call("bugreport_start", "serial" to serial).error()
        assertTrue("already running" in second, second)
    }

    @Test
    fun statusMapsACollectingJob(): Unit = runBlocking {
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        client.call("bugreport_start", "serial" to serial).ok()
        adb.stream(serial).send("PROGRESS:40/100\n")
        withTimeout(10_000) { jobs.jobs.first { it[serial]?.state == JobState.Collecting(0.4f) } }
        val r = client.call("bugreport_status", "serial" to serial).ok().obj
        assertEquals("collecting", r["state"]!!.jsonPrimitive.content)
        assertEquals(0.4f, r["fraction"]!!.jsonPrimitive.content.toFloat())
        assertNull(r["path"])
    }

    @Test
    fun statusWithNoJobNamesTheNewestZip(): Unit = runBlocking {
        fixtureZip("old.zip", modified = 1_000_000L)
        val newest = fixtureZip("new.zip", modified = 2_000_000L)
        Files.writeString(saveDir.resolve("notes.txt"), "x")
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("bugreport_status", "serial" to serial).ok().obj
        assertEquals("none", r["state"]!!.jsonPrimitive.content)
        assertEquals(newest.toString(), r["path"]!!.jsonPrimitive.content)
    }

    @Test
    fun statusWithNoJobAndNoReportsHasNoPath(): Unit = runBlocking {
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("bugreport_status", "serial" to serial).ok().obj
        assertEquals("none", r["state"]!!.jsonPrimitive.content)
        assertTrue(r["path"] == null || r["path"] is JsonNull)
    }

    @Test
    fun summaryReadsTheNewestReport(): Unit = runBlocking {
        fixtureZip("old.zip", modified = 1_000_000L)
        val newest = fixtureZip("new.zip", modified = 2_000_000L)
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("bugreport_summary").ok().obj
        assertEquals(newest.toString(), r["path"]!!.jsonPrimitive.content)
        assertEquals("SM-A156U1", r["model"]!!.jsonPrimitive.content)
        assertEquals("Android 14 · One UI 6.1", r["android"]!!.jsonPrimitive.content)
        assertEquals("BP1A.250505.005", r["build"]!!.jsonPrimitive.content)
        assertEquals("2026-11-30T11:42:07", r["takenAt"]!!.jsonPrimitive.content)
        val crashes = r["crashes"]!!.jsonArray
        assertEquals(1, crashes.size)
        assertEquals("Crash", crashes[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(r["timeline"]!!.jsonArray.any { it.jsonObject["lane"]!!.jsonPrimitive.content == "Crashes & ANRs" })
    }

    @Test
    fun statusReportsAFailedAgentReport(): Unit = runBlocking {
        fixtureZip("older.zip")
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        client.call("bugreport_start", "serial" to serial).ok()
        adb.stream(serial).send("FAIL:dumpstate broke\n")
        withTimeout(10_000) { jobs.lastAgentFinished.first { it[serial] != null } }
        withTimeout(10_000) { jobs.jobs.first { serial !in it } }
        val r = client.call("bugreport_status", "serial" to serial).ok().obj
        assertEquals("failed", r["state"]!!.jsonPrimitive.content)
        assertTrue("dumpstate broke" in r["message"]!!.jsonPrimitive.content, r.toString())
        // A newer start clears it.
        adb.resetStream(serial)
        client.call("bugreport_start", "serial" to serial).ok()
        assertNull(jobs.lastAgentFinished.value[serial], "the old failure is cleared by the newer start")
        assertEquals("collecting", client.call("bugreport_status", "serial" to serial).ok().obj["state"]!!.jsonPrimitive.content)
    }

    @Test
    fun statusReportsTheFinishedAgentReportsZip(): Unit = runBlocking {
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        adb.pullGate.complete(Unit)
        client.call("bugreport_start", "serial" to serial).ok()
        val stream = adb.stream(serial)
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        val done = withTimeout(10_000) { jobs.lastAgentFinished.first { it[serial]?.state is JobState.Done } }
        withTimeout(10_000) { jobs.jobs.first { serial !in it } }
        val r = client.call("bugreport_status", "serial" to serial).ok().obj
        assertEquals("done", r["state"]!!.jsonPrimitive.content)
        assertEquals((done.getValue(serial).state as JobState.Done).zip.toString(), r["path"]!!.jsonPrimitive.content)
    }

    @Test
    fun summaryOfACorruptZipIsAnError(): Unit = runBlocking {
        Files.writeString(saveDir.resolve("bad.zip"), "not a zip")
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        assertEquals("bad.zip isn't a readable bug report.", client.call("bugreport_summary").error())
    }

    @Test
    fun startSaysSoWhenThePhoneWentAway(): Unit = runBlocking {
        var attached = listOf(device)
        val h = AgentHarness(
            PhoneDeps(FakeAgentAdb(), { attached }, jobs, { saveDir }, { cache }, { emptyList() }, LogcatBuffers { null }),
        ).also { harness = it }
        val client = h.connect(h.start(), "claude-code")
        attached = emptyList()
        assertTrue("isn't attached" in client.call("bugreport_start", "serial" to serial).error())
    }

    @Test
    fun summaryAcceptsAZipInsideTheFolder(): Unit = runBlocking {
        val zip = fixtureZip("a.zip")
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("bugreport_summary", "path" to zip.toString()).ok().obj
        assertEquals(zip.toRealPath().toString(), r["path"]!!.jsonPrimitive.content)
    }

    @Test
    fun summaryRefusesPathsOutsideTheReportFolder(): Unit = runBlocking {
        val outside = writeFixtureZip(root.resolve("elsewhere.zip"), "main_entry.txt" to "m", "m" to "x")
        Files.writeString(saveDir.resolve("notes.txt"), "x")
        val link = saveDir.resolve("link.zip")
        Files.createSymbolicLink(link, outside)
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        for (path in listOf("/etc/passwd", "../elsewhere.zip", saveDir.resolve("notes.txt").toString(), outside.toString(), link.toString())) {
            val e = client.call("bugreport_summary", "path" to path).error()
            assertEquals("Pass a bug report from $saveDir, or leave path out for the newest.", e, path)
        }
    }

    @Test
    fun summariesKeepAtMostTwoCacheFolders(): Unit = runBlocking {
        val zips = listOf("a.zip", "b.zip", "c.zip").mapIndexed { i, n -> fixtureZip(n, modified = 1_000_000L * (i + 1)) }
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        for (zip in zips) client.call("bugreport_summary", "path" to zip.toString()).ok()
        val left = Files.list(cache).use { it.toList() }
        assertTrue(left.size <= 2, left.toString())
        assertTrue(left.any { it.fileName.toString() == com.programmersbox.scrcpyviewer.bugreport.BugReportFile.cacheKey(zips.last().toRealPath()) }, left.toString())
    }

    @Test
    fun bugReportSummariesKeepTheDatabaseCache(): Unit = runBlocking {
        val source = Files.createDirectories(root.resolve("device")).resolve("notes.db")
        java.sql.DriverManager.getConnection("jdbc:sqlite:$source").use { c ->
            c.createStatement().use { it.execute("CREATE TABLE notes (id INTEGER PRIMARY KEY)") }
        }
        val dbs = FakeDatabases(source)
        val dump = "Packages:\n  Package [com.example.notes] (1a2b3c):\n    versionCode=3 minSdk=24 targetSdk=34\n" +
            "    flags=[ DEBUGGABLE HAS_CODE ]\n"
        val h = AgentHarness(
            PhoneDeps(
                FakeAgentAdb("dumpsys package com.example.notes" to dump), { listOf(device) }, jobs, { saveDir }, { cache },
                { emptyList() }, LogcatBuffers { null }, databases = { dbs },
            ),
        ).also { harness = it }
        val client = h.connect(h.start(), "claude-code")
        suspend fun query() = client.call(
            "db_query", "serial" to serial, "package" to "com.example.notes", "db" to "notes.db", "sql" to "SELECT 1",
        ).ok()
        query()
        val copies = Files.walk(root).use { s ->
            s.filter { Files.isRegularFile(it) && it.fileName.toString() == "notes.db" && !it.startsWith(source.parent) }.toList()
        }
        val copy = copies.single()
        // Two summaries of different reports: the cache keeps two report folders and nothing else of theirs.
        for (zip in listOf(fixtureZip("a.zip", 1_000_000L), fixtureZip("b.zip", 2_000_000L))) {
            client.call("bugreport_summary", "path" to zip.toString()).ok()
        }
        assertTrue(Files.exists(copy), "the database copy survives the summaries")
        query()
        assertEquals(1, dbs.pulls, "the copy is reused, not pulled again")
    }

    @Test
    fun summaryWithNoReportsSaysSo(): Unit = runBlocking {
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        val e = client.call("bugreport_summary").error()
        assertTrue("No bug report" in e, e)
    }

    @Test
    fun toolsSayWhenBugReportsAreUnavailable(): Unit = runBlocking {
        val h = harness(bugReports = null)
        val client = h.connect(h.start(), "claude-code")
        for (tool in listOf("bugreport_start", "bugreport_status", "bugreport_summary")) {
            assertTrue("aren't available" in client.call(tool, "serial" to serial).error(), tool)
        }
    }

    @Test
    fun anOversizedSummaryTrimsTracesAndTimelineInsteadOfDroppingThem() {
        val huge = "x".repeat(2_000)
        val crashes = List(20) { CrashDto("Crash", "2026-11-30T11:00:00", "com.a", "m", List(15) { "at f$it $huge" }) }
        val timeline = List(30) { TimelineDto("2026-11-30T11:00:$it", "Crashes & ANRs", huge, null) }
        val dto = BugReportSummaryDto("/p.zip", null, null, null, null, null, crashes, timeline)
        val fitted = fitSummary(dto)
        val size = AgentToolsImpl.json.encodeToString(BugReportSummaryDto.serializer(), fitted).length
        assertTrue(size <= 64 * 1024, "size $size")
        assertEquals(20, fitted.crashes.size)
        assertTrue(fitted.crashes.all { it.trace.isNotEmpty() }, "every crash keeps its top frames")
        assertTrue(fitted.crashes.all { it.trace.first().startsWith("at f0 ") }, "the top frame comes first")
        assertTrue(fitted.timeline.isNotEmpty(), "the timeline keeps its first entries")
        assertEquals(timeline.first().at, fitted.timeline.first().at)
        val note = checkNotNull(fitted.note)
        assertTrue("trace" in note, note)
        val small = fitSummary(BugReportSummaryDto("/p.zip", null, null, null, null, null, emptyList(), emptyList()))
        assertNull(small.note)
    }

    @Test
    fun aSlightlyOversizedSummaryOnlyShortensTraces() {
        // About 70 KB of traces and a small timeline: the traces get shorter, the timeline stays whole.
        val crashes = List(20) { CrashDto("Native", "2026-11-30T11:00:00", "com.a", "signal 11", List(15) { "#$it ${"y".repeat(220)}" }) }
        val timeline = List(30) { TimelineDto("2026-11-30T11:00:00", "Crashes & ANRs", "t$it", null) }
        val fitted = fitSummary(BugReportSummaryDto("/p.zip", null, null, null, null, null, crashes, timeline))
        assertEquals(30, fitted.timeline.size)
        assertTrue(fitted.crashes.all { it.trace.size in 1 until 15 }, fitted.crashes.map { it.trace.size }.toString())
    }

    @Test
    fun onlyOversizedMessagesAreCutAndTheCapCountsBytes() {
        // 40,000 characters but 80,000 UTF-8 bytes: over the cap. No traces or timeline to cut.
        val crashes = List(20) { CrashDto("Crash", "2026-11-30T11:00:00", "com.a", "é".repeat(2_000), emptyList()) }
        val fitted = fitSummary(BugReportSummaryDto("/p.zip", null, null, null, null, null, crashes, emptyList(), note = "Earlier."))
        val bytes = AgentToolsImpl.json.encodeToString(BugReportSummaryDto.serializer(), fitted).toByteArray(Charsets.UTF_8).size
        assertTrue(bytes <= 64 * 1024, "bytes $bytes")
        assertTrue(fitted.crashes.all { it.message.length == 500 })
        val note = checkNotNull(fitted.note)
        assertTrue(note.startsWith("Earlier. "), note)
        assertTrue("crash messages" in note && "trace" !in note && "timeline" !in note && ": ." !in note, note)
    }

    @Test
    fun crashesAreNewestFirstWithRepeatsGroupedAndUntimedLast() {
        val src = CrashSource.ZipEntry("t")
        val old = List(25) { i ->
            CrashEvent(CrashType.Native, LocalDateTime.of(2025, 3, 1 + i, 8, 0), "com.old", "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x$i", listOf("#00"), src)
        }
        val fresh = CrashEvent(CrashType.Crash, LocalDateTime.of(2026, 12, 3, 9, 0), "com.new", "IllegalStateException: boom", listOf("at a"), CrashSource.MainText(0))
        val untimed = CrashEvent(CrashType.Native, LocalDateTime.of(2026, 12, 4, 10, 0), "com.x", "signal 6 (SIGABRT)", emptyList(), src, timed = false)
        val other = CrashEvent(CrashType.Anr, LocalDateTime.of(2026, 11, 1, 9, 0), "com.old", "Input dispatching timed out (x)", emptyList(), src)
        val dtos = crashSummaries(listOf(untimed) + old + fresh + other)
        assertEquals(listOf("com.new", "com.old", "com.old", "com.x"), dtos.map { it.pkg })
        assertEquals(listOf(1, 1, 25, 1), dtos.map { it.count })
        assertEquals("2025-03-25T08:00", dtos[2].at, "a group carries its latest time")
        assertTrue(dtos[2].message.endsWith("0x24"), "and its latest crash's message")
        assertNull(dtos[3].at, "no time is shown as none")
    }

    @Test
    fun statusWhileCollectingWithoutProgressSaysSo(): Unit = runBlocking {
        val h = harness()
        val client = h.connect(h.start(), "claude-code")
        client.call("bugreport_start", "serial" to serial).ok()
        val r = client.call("bugreport_status", "serial" to serial).ok().obj
        assertEquals("collecting", r["state"]!!.jsonPrimitive.content)
        assertNull(r["fraction"])
        assertTrue("no progress yet" in r["message"]!!.jsonPrimitive.content, r.toString())
    }

    @Test
    fun hugeCrashMessagesAreShortenedAsALastResort() {
        val huge = "y".repeat(10_000)
        val crashes = List(20) { CrashDto("Crash", "2026-11-30T11:00:00", huge, huge, emptyList()) }
        val fitted = fitSummary(BugReportSummaryDto("/p.zip", null, null, null, null, null, crashes, emptyList()))
        val size = AgentToolsImpl.json.encodeToString(BugReportSummaryDto.serializer(), fitted).length
        assertTrue(size <= 64 * 1024, "size $size")
        assertTrue(fitted.note != null)
        assertTrue(fitted.crashes.all { it.message.length == 500 })
    }

    @Test
    fun agentReportOpensNoWindowButStillShowsTheSavedNotice(): Unit = runBlocking {
        val finished = MutableSharedFlow<BugReportJob>(extraBufferCapacity = 16)
        val windowScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val settings = AppSettings(root.resolve("settings.json"))
            val windows = BugReportWindows(settings, finished, windowScope, cacheDir = cache)
            val agentJob = BugReportJob(serial, "Galaxy", JobState.Done(fixtureZip("taken.zip")), ReportOrigin.Agent)
            finished.emit(agentJob)
            // A later job from a person opens; once its window is up, the agent's job had its turn and opened none.
            finished.emit(BugReportJob(serial, "Galaxy", JobState.Done(fixtureZip("mine.zip")), ReportOrigin.MainWindow))
            withTimeout(30_000) { windows.open.first { it.isNotEmpty() } }
            delay(200)
            assertEquals(listOf(saveDir.resolve("mine.zip").toAbsolutePath().normalize()), windows.open.value.map { it.zip })
            assertEquals(SAVED_MESSAGE, finishedMessage(agentJob))
        } finally {
            windowScope.cancel()
        }
    }

    @Test
    fun startPassesTheAgentOrigin() {
        assertEquals(StartResult.Started, jobs.start(device, ReportOrigin.Agent))
        assertEquals(ReportOrigin.Agent, jobs.jobs.value.getValue(serial).origin)
    }
}
