package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BugReportJobsTest {
    private val saveDir: Path = createTempDirectory("bugreport-save").resolve("Bug reports")
    private val adb = FakeBugreportAdb()
    private val scope = AppScope()
    private val telemetry = FakeTelemetry()
    private var now = 1_700_000_000_000L
    private val jobs = BugReportJobs(adb, scope, BugReportSaveDir(saveDir), telemetry, clock = { now })

    private val galaxy = device("R5CX12GDWPZ", "Galaxy A15 5G", sdk = 34)

    @AfterTest
    fun tearDown() = scope.cancel()

    @Test
    fun parsesBugreportzLines() {
        assertEquals(BugreportzLine.Progress(42, 100), parseBugreportzLine("PROGRESS:42/100"))
        assertEquals(BugreportzLine.Ok("/bugreports/x.zip"), parseBugreportzLine("OK:/bugreports/x.zip"))
        assertEquals(BugreportzLine.Fail("dumpstate failed"), parseBugreportzLine("FAIL:dumpstate failed"))
        assertEquals(BugreportzLine.Begin("/bugreports/x.zip"), parseBugreportzLine("BEGIN:/bugreports/x.zip"))
        assertEquals(BugreportzLine.Progress(5, 10), parseBugreportzLine("PROGRESS:5/10\r"))
        assertNull(parseBugreportzLine("junk"))
        assertNull(parseBugreportzLine("PROGRESS:abc"))
    }

    @Test
    fun startedAtIsSetOnceFromTheClock() = runBlocking<Unit> {
        assertEquals(StartResult.Started, jobs.start(galaxy))
        assertEquals(1_700_000_000_000L, jobs.jobs.value.getValue("R5CX12GDWPZ").startedAtMillis)
        now += 90_000
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("PROGRESS:10/100\n")
        awaitState("R5CX12GDWPZ") { it == JobState.Collecting(0.1f) }
        assertEquals(1_700_000_000_000L, jobs.jobs.value.getValue("R5CX12GDWPZ").startedAtMillis)
    }

    @Test
    fun startedAtSurvivesCopyingAndOpening() = runBlocking<Unit> {
        jobs.start(galaxy)
        now += 5_000
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        val copying = awaitState("R5CX12GDWPZ") { it is JobState.Copying }
        assertEquals(1_700_000_000_000L, copying.getValue("R5CX12GDWPZ").startedAtMillis)
        adb.pullGate.complete(Unit)
        val opening = awaitState("R5CX12GDWPZ") { it == JobState.Opening }
        assertEquals(1_700_000_000_000L, opening.getValue("R5CX12GDWPZ").startedAtMillis)
    }

    @Test
    fun progressThenPullThenDone() = runBlocking<Unit> {
        assertEquals(StartResult.Started, jobs.start(galaxy))
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("BEGIN:/bugreports/x.zip\n")
        stream.send("PROGRESS:10/100\n")
        awaitState("R5CX12GDWPZ") { it == JobState.Collecting(0.1f) }
        // A line split across chunks still parses.
        stream.send("PROGRESS:100")
        stream.send("/100\n")
        awaitState("R5CX12GDWPZ") { it == JobState.Collecting(1f) }
        val done = async { jobs.finished.first() }
        yield()
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        awaitState("R5CX12GDWPZ") { it is JobState.Copying }
        adb.pullGate.complete(Unit)
        val finished = withTimeout(5_000) { done.await() }
        assertEquals(JobState.Done(saveDir.resolve("x.zip")), finished.state)
        assertEquals("Galaxy A15 5G", finished.deviceName)
        assertEquals("zip bytes", saveDir.resolve("x.zip").readText())
        assertEquals(listOf("-s", "R5CX12GDWPZ", "pull", "/bugreports/x.zip"), adb.pulls.single().dropLast(1))
        assertTrue(adb.pulls.single().last().endsWith(".part"))
        assertTrue(adb.shells.any { it.first == "R5CX12GDWPZ" && "rm" in it.second && "/bugreports/x.zip" in it.second })
        awaitJobs { "R5CX12GDWPZ" !in it }
        assertEquals("bugreportz -p", adb.streamCommands.single())
    }

    @Test
    fun noProgressLinesIsIndeterminate() = runBlocking<Unit> {
        jobs.start(galaxy)
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("BEGIN:/bugreports/x.zip\n")
        awaitState("R5CX12GDWPZ") { it == JobState.Collecting(null) }
        val done = async { jobs.finished.first() }
        yield()
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        assertIs<JobState.Done>(withTimeout(5_000) { done.await() }.state)
    }

    @Test
    fun secondStartSameDeviceRefused() = runBlocking<Unit> {
        assertEquals(StartResult.Started, jobs.start(galaxy))
        assertEquals(StartResult.Refused("A bug report is already running on Galaxy A15 5G"), jobs.start(galaxy))
        assertEquals(StartResult.Started, jobs.start(device("emulator-5554", "Pixel 9", sdk = 35)))
    }

    @Test
    fun failLine() = runBlocking<Unit> {
        jobs.start(galaxy)
        val done = async { jobs.finished.first() }
        yield()
        adb.stream("R5CX12GDWPZ").send("FAIL:dumpstate failed\n")
        assertEquals(
            JobState.Failed("The phone couldn't make a bug report: dumpstate failed"),
            withTimeout(5_000) { done.await() }.state,
        )
        awaitJobs { "R5CX12GDWPZ" !in it }
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun disconnectStops() = runBlocking<Unit> {
        jobs.start(galaxy)
        val done = async { jobs.finished.first() }
        yield()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("BEGIN:/bugreports/x.zip\n")
        stream.close()
        assertEquals(
            JobState.Failed("Galaxy A15 5G disconnected. The bug report stopped."),
            withTimeout(5_000) { done.await() }.state,
        )
    }

    @Test
    fun streamErrorIsADisconnect() = runBlocking<Unit> {
        jobs.start(galaxy)
        val done = async { jobs.finished.first() }
        yield()
        adb.stream("R5CX12GDWPZ").close(java.io.IOException("connection reset"))
        assertEquals(
            JobState.Failed("Galaxy A15 5G disconnected. The bug report stopped."),
            withTimeout(5_000) { done.await() }.state,
        )
    }

    @Test
    fun pullFailure() = runBlocking<Unit> {
        adb.pullExit = 1
        adb.pullOutput = "adb: error: remote object '/bugreports/x.zip' does not exist\n"
        jobs.start(galaxy)
        val done = async { jobs.finished.first() }
        yield()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        assertEquals(
            JobState.Failed("Couldn't copy the bug report to this computer: adb: error: remote object '/bugreports/x.zip' does not exist"),
            withTimeout(5_000) { done.await() }.state,
        )
        assertTrue(!saveDir.exists() || saveDir.listDirectoryEntries().isEmpty())
        assertTrue(adb.execs.any { it == listOf("-s", "R5CX12GDWPZ", "get-state") })
    }

    @Test
    fun pullFailureAfterDisconnect() = runBlocking<Unit> {
        adb.pullExit = 1
        adb.pullOutput = "adb: error: failed to read copy response\n"
        adb.getState = ProcessResult(1, "", "error: device 'R5CX12GDWPZ' not found\n")
        jobs.start(galaxy)
        val done = async { jobs.finished.first() }
        yield()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        assertEquals(
            JobState.Failed("Galaxy A15 5G disconnected. The bug report stopped."),
            withTimeout(5_000) { done.await() }.state,
        )
        assertTrue(!saveDir.exists() || saveDir.listDirectoryEntries().isEmpty())
    }

    @Test
    fun unwritableSaveDirFails() = runBlocking<Unit> {
        // A regular file where the folder should be.
        val file = Files.createTempFile("not-a-folder", ".txt")
        val blocked = BugReportJobs(adb, scope, BugReportSaveDir(file))
        blocked.start(galaxy)
        val done = async { blocked.finished.first() }
        yield()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        val state = withTimeout(5_000) { done.await() }.state
        assertIs<JobState.Failed>(state)
        assertTrue(state.message.startsWith("Couldn't copy the bug report to this computer: "), state.message)
        withTimeout(5_000) { blocked.jobs.first { it.isEmpty() } }
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun deviceNamesStayInsideTheSaveDir() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        for (path in listOf("/x/..\\..\\evil.zip", "C:\\evil.zip")) {
            adb.resetStream("R5CX12GDWPZ")
            jobs.start(galaxy)
            val done = async { jobs.finished.first() }
            yield()
            val stream = adb.stream("R5CX12GDWPZ")
            stream.send("OK:$path\n")
            stream.close()
            val zip = assertIs<JobState.Done>(withTimeout(5_000) { done.await() }.state).zip
            assertEquals(saveDir.normalize(), zip.normalize().parent, path)
            assertEquals(saveDir.normalize(), Path.of(adb.pulls.last().last()).normalize().parent, path)
            awaitJobs { it.isEmpty() }
        }
    }

    @Test
    fun safeZipNames() {
        val now = java.time.LocalDateTime.of(2026, 11, 30, 13, 5, 9)
        assertEquals("evil.zip", safeZipName("/x/..\\..\\evil.zip", "s", now))
        assertEquals("evil.zip", safeZipName("C:\\evil.zip", "s", now))
        assertEquals("bugreport-a15-2026.zip", safeZipName("/b/bugreport-a15-2026.zip", "s", now))
        assertEquals("bugreport-192.168.1.25555-2026-11-30-13-05-09.zip", safeZipName("/b/..", "192.168.1.2:5555", now))
        assertEquals("bugreport-R5CX12GDWPZ-2026-11-30-13-05-09.zip", safeZipName("/b/", "R5CX12GDWPZ", now))
        assertEquals("bugreport-R5CX12GDWPZ-2026-11-30-13-05-09.zip", safeZipName("/b/:*?", "R5CX12GDWPZ", now))
    }

    @Test
    fun cancelAfterMoveDeletesTheZip() = runBlocking<Unit> {
        val rm = CompletableDeferred<Unit>()
        adb.holdRm = rm
        jobs.start(galaxy)
        val done = async { jobs.finished.first() }
        yield()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        awaitState("R5CX12GDWPZ") { it == JobState.Opening }
        assertTrue(saveDir.resolve("x.zip").exists())
        jobs.cancel("R5CX12GDWPZ")
        rm.complete(Unit)
        withTimeout(5_000) { while (saveDir.listDirectoryEntries().isNotEmpty()) kotlinx.coroutines.delay(10) }
        kotlinx.coroutines.delay(300)
        assertFalse(done.isCompleted, "a cancelled job is not reported")
        done.cancel()
    }

    @Test
    fun openingBeforeDone() = runBlocking<Unit> {
        val rm = CompletableDeferred<Unit>()
        adb.holdRm = rm
        jobs.start(galaxy)
        val done = async { jobs.finished.first() }
        yield()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        awaitState("R5CX12GDWPZ") { it == JobState.Opening }
        assertTrue(saveDir.resolve("x.zip").exists(), "the zip is in place before Opening")
        assertFalse(done.isCompleted, "Done comes after Opening")
        rm.complete(Unit)
        assertEquals(JobState.Done(saveDir.resolve("x.zip")), withTimeout(5_000) { done.await() }.state)
        awaitJobs { "R5CX12GDWPZ" !in it }
    }

    @Test
    fun cancelDeletesPartial() = runBlocking<Unit> {
        jobs.start(galaxy)
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        awaitState("R5CX12GDWPZ") { it is JobState.Copying }
        val process = withTimeout(5_000) { adb.process.await() }
        jobs.cancel("R5CX12GDWPZ")
        assertFalse("R5CX12GDWPZ" in jobs.jobs.value)
        withTimeout(5_000) {
            while (process.isAlive || saveDir.listDirectoryEntries().isNotEmpty()) yield()
        }
        assertTrue(process.destroyed)
        assertEquals(StartResult.Started, jobs.start(galaxy))
    }

    @Test
    fun progressNeverMovesBackWhenThePhonesTotalGrows() = runBlocking<Unit> {
        // A real Samsung raised its PROGRESS total mid-run (5000 -> 7184): the fraction keeps the most it has shown.
        jobs.start(galaxy)
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("PROGRESS:4000/5000\n")
        awaitState("R5CX12GDWPZ") { it == JobState.Collecting(0.8f) }
        val seen = Collections.synchronizedList(mutableListOf<Float?>())
        val watcher = launch(Dispatchers.Unconfined) {
            jobs.jobs.collect { seen += (it["R5CX12GDWPZ"]?.state as? JobState.Collecting)?.fraction }
        }
        stream.send("PROGRESS:4100/7184\n")
        delay(300)
        stream.send("PROGRESS:7000/7184\n")
        awaitState("R5CX12GDWPZ") { (it as? JobState.Collecting)?.fraction?.let { f -> f > 0.9f } == true }
        watcher.cancel()
        assertTrue(seen.filterNotNull().all { it >= 0.8f }, "never below 0.8: $seen")
    }

    @Test
    fun cancelWhileCollectingStopsTheStream() = runBlocking<Unit> {
        jobs.start(galaxy)
        adb.stream("R5CX12GDWPZ").send("PROGRESS:1/100\n")
        awaitState("R5CX12GDWPZ") { it is JobState.Collecting }
        jobs.cancel("R5CX12GDWPZ")
        withTimeout(5_000) { adb.streamCancelled.await() }
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun aSavedReportSendsBugreportTakenWithItsOrigin() = runBlocking<Unit> {
        jobs.start(galaxy, ReportOrigin.MirrorTile)
        val done = async { jobs.finished.first() }
        yield()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        withTimeout(5_000) { done.await() }
        val event = telemetry.events.single()
        assertEquals("bugreport_taken", event.name)
        assertEquals(mapOf("result" to "saved", "origin" to "mirror_tile"), event.props())
    }

    @Test
    fun aFailedReportSendsBugreportTakenFailed() = runBlocking<Unit> {
        jobs.start(galaxy, ReportOrigin.Tray)
        val done = async { jobs.finished.first() }
        yield()
        adb.stream("R5CX12GDWPZ").send("FAIL:dumpstate failed\n")
        withTimeout(5_000) { done.await() }
        // Only the result and where it started: never the reason, the device or the file.
        assertEquals(mapOf("result" to "failed", "origin" to "tray"), telemetry.events.single().props())
    }

    @Test
    fun aCancelledReportSendsBugreportTakenCancelledOnce() = runBlocking<Unit> {
        jobs.start(galaxy)
        adb.stream("R5CX12GDWPZ").send("PROGRESS:1/100\n")
        awaitState("R5CX12GDWPZ") { it is JobState.Collecting }
        jobs.cancel("R5CX12GDWPZ")
        jobs.cancel("R5CX12GDWPZ")
        withTimeout(5_000) { adb.streamCancelled.await() }
        withTimeout(5_000) { while (telemetry.events.isEmpty()) yield() }
        delay(100)
        assertEquals(listOf(mapOf("result" to "cancelled", "origin" to "main_window")), telemetry.events.map { it.props() })
    }

    @Test
    fun aReportStoppedByQuittingSendsNothing() = runBlocking<Unit> {
        jobs.start(galaxy)
        adb.stream("R5CX12GDWPZ").send("PROGRESS:1/100\n")
        awaitState("R5CX12GDWPZ") { it is JobState.Collecting }
        scope.cancel()
        withTimeout(5_000) { adb.streamCancelled.await() }
        delay(100)
        assertTrue(telemetry.events.isEmpty())
    }

    @Test
    fun aRefusedStartSendsNothing() {
        jobs.start(device("old", "Nexus 5", sdk = 23))
        jobs.start(galaxy)
        jobs.start(galaxy)
        assertTrue(telemetry.events.isEmpty())
    }

    @Test
    fun oldDeviceRefused() {
        assertEquals(
            StartResult.Refused("Bug reports need Android 7 or newer."),
            jobs.start(device("old", "Nexus 5", sdk = 23)),
        )
        assertTrue(jobs.jobs.value.isEmpty())
    }

    @Test
    fun unknownSdkAllowed() {
        assertEquals(StartResult.Started, jobs.start(galaxy.copy(info = null)))
    }

    @Test
    fun koinProvidesJobsAndSaveDir() {
        val dir = Files.createTempDirectory("bugreport-koin")
        val koin = com.programmersbox.scrcpyviewer.di.startAppKoin(
            dir,
            adbClientFactory = { com.programmersbox.scrcpyviewer.FakeAdbClient() },
            updateBackend = com.programmersbox.scrcpyviewer.update.FakeUpdateBackend(),
            emulatorEnvironment = com.programmersbox.scrcpyviewer.fakeEmulatorEnvironment(dir),
            telemetryConfig = com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig.Disabled,
        )
        try {
            assertEquals(
                Path.of(System.getProperty("user.home"), "Downloads", "Scrcpy Vwr", "Bug reports"),
                koin.get<BugReportSaveDir>().path,
            )
            assertTrue(koin.get<BugReportJobs>() === koin.get<BugReportJobs>())
        } finally {
            koin.get<AppScope>().cancel()
            org.koin.core.context.stopKoin()
        }
    }

    private suspend fun awaitState(serial: String, match: (JobState) -> Boolean) =
        withTimeout(5_000) { jobs.jobs.first { it[serial]?.state?.let(match) == true } }

    private suspend fun awaitJobs(match: (Map<String, BugReportJob>) -> Boolean) =
        withTimeout(5_000) { jobs.jobs.first(match) }

    private fun device(serial: String, model: String, sdk: Int) = Device(
        serial = serial, state = DeviceState.Device, rawState = "device", model = model.replace(' ', '_'),
        product = null, transportId = 1, isTcp = false, info = DeviceInfo(model, "14", sdk),
    )
}

/** `bugreportz -p` lines come from [stream]; `adb pull` waits for [pullGate] and writes the zip into its `.part` file. */
private class FakeBugreportAdb : AdbClient(adbPath = { error("no real adb in tests") }) {
    private val streams = java.util.concurrent.ConcurrentHashMap<String, Channel<String>>()
    val streamCommands: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val streamCancelled = CompletableDeferred<Unit>()
    val pulls: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    val shells: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
    val pullGate = CompletableDeferred<Unit>()
    val process = CompletableDeferred<FakeProcess>()
    var pullExit = 0
    var pullOutput = ""

    fun stream(serial: String): Channel<String> = streams.computeIfAbsent(serial) { Channel(Channel.UNLIMITED) }

    /** A fresh stream for the next job on [serial]. */
    fun resetStream(serial: String) {
        streams.remove(serial)
    }

    override fun shellStream(serial: String, cmd: String): Flow<String> {
        streamCommands += cmd
        val channel = stream(serial)
        return kotlinx.coroutines.flow.flow {
            try {
                channel.consumeAsFlow().collect { emit(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                streamCancelled.complete(Unit)
                throw e
            }
        }
    }

    /** When set, `rm` on the phone waits for it; a finished pull shows Opening meanwhile. */
    var holdRm: CompletableDeferred<Unit>? = null

    /** What `adb get-state` answers: `device` while connected. */
    var getState = ProcessResult(0, "device\n", "")
    val execs: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())

    override suspend fun shell(serial: String, cmd: String): String {
        shells += serial to cmd
        if (cmd.startsWith("rm ")) holdRm?.await()
        return ""
    }

    override suspend fun exec(vararg args: String): ProcessResult {
        execs += args.toList()
        return if ("get-state" in args) getState else ProcessResult(0, "", "")
    }

    override fun startProcess(output: Path, vararg args: String): Process {
        pulls += args.toList()
        val dest = Path.of(args.last())
        Files.createDirectories(dest.parent)
        dest.writeText(if (pullExit == 0) "zip bytes" else "")
        output.writeText(pullOutput)
        return FakeProcess(pullGate, pullExit).also { process.complete(it) }
    }
}

private class FakeProcess(private val gate: CompletableDeferred<Unit>, private val exit: Int) : Process() {
    @Volatile
    var destroyed = false

    override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
    override fun getInputStream(): InputStream = InputStream.nullInputStream()
    override fun getErrorStream(): InputStream = InputStream.nullInputStream()
    override fun waitFor(): Int {
        while (isAlive) Thread.sleep(10)
        return exitValue()
    }

    override fun exitValue(): Int = if (isAlive) throw IllegalThreadStateException() else if (destroyed) 137 else exit
    override fun isAlive(): Boolean = !destroyed && !gate.isCompleted
    override fun destroy() {
        destroyed = true
    }

    override fun destroyForcibly(): Process = apply { destroy() }
}
