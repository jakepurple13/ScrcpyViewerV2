package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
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
        // Opening lasts only until the phone copy is removed; holding the rm keeps it in [jobs] long enough to see.
        val rm = CompletableDeferred<Unit>()
        adb.holdRm = rm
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
        rm.complete(Unit)
        awaitJobs { "R5CX12GDWPZ" !in it }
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
        val done = awaitFinished()
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        awaitState("R5CX12GDWPZ") { it is JobState.Copying }
        adb.pullGate.complete(Unit)
        val finished = withTimeout(CEILING_MS) { done.await() }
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
        val done = awaitFinished()
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        assertIs<JobState.Done>(withTimeout(CEILING_MS) { done.await() }.state)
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
        val done = awaitFinished()
        adb.stream("R5CX12GDWPZ").send("FAIL:dumpstate failed\n")
        assertEquals(
            JobState.Failed("The phone couldn't make a bug report: dumpstate failed"),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
        awaitJobs { "R5CX12GDWPZ" !in it }
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun disconnectStops() = runBlocking<Unit> {
        adb.getState = ProcessResult(1, "", "error: device 'R5CX12GDWPZ' not found\n")
        jobs.start(galaxy)
        val done = awaitFinished()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("BEGIN:/bugreports/x.zip\n")
        stream.close()
        assertEquals(
            JobState.Failed("Galaxy A15 5G disconnected. The bug report stopped."),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
    }

    @Test
    fun streamErrorIsADisconnect() = runBlocking<Unit> {
        adb.getState = ProcessResult(1, "", "error: device 'R5CX12GDWPZ' not found\n")
        jobs.start(galaxy)
        val done = awaitFinished()
        adb.stream("R5CX12GDWPZ").close(java.io.IOException("connection reset"))
        assertEquals(
            JobState.Failed("Galaxy A15 5G disconnected. The bug report stopped."),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
    }

    @Test
    fun pullFailure() = runBlocking<Unit> {
        adb.pullExit = 1
        adb.pullOutput = "adb: error: remote object '/bugreports/x.zip' does not exist\n"
        jobs.start(galaxy)
        val done = awaitFinished()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        assertEquals(
            JobState.Failed(
                "Couldn't copy the bug report to this computer: adb: error: remote object '/bugreports/x.zip' does not exist. " +
                    "The report is still on the phone.",
            ),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
        assertTrue(!saveDir.exists() || saveDir.listDirectoryEntries().isEmpty())
        assertTrue(adb.execs.any { it == listOf("-s", "R5CX12GDWPZ", "get-state") })
        // Still connected: the phone keeps its copy, so the user can pull it by hand.
        assertTrue(adb.shells.none { it.second.startsWith("rm ") }, "no rm: ${adb.shells}")
    }

    @Test
    fun pullFailureAfterDisconnect() = runBlocking<Unit> {
        adb.pullExit = 1
        adb.pullOutput = "adb: error: failed to read copy response\n"
        adb.getState = ProcessResult(1, "", "error: device 'R5CX12GDWPZ' not found\n")
        jobs.start(galaxy)
        val done = awaitFinished()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        assertEquals(
            JobState.Failed("Galaxy A15 5G disconnected. The bug report stopped."),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
        assertTrue(!saveDir.exists() || saveDir.listDirectoryEntries().isEmpty())
    }

    @Test
    fun unwritableSaveDirFails() = runBlocking<Unit> {
        // A regular file where the folder should be.
        val file = Files.createTempFile("not-a-folder", ".txt")
        val blocked = BugReportJobs(adb, scope, BugReportSaveDir(file))
        blocked.start(galaxy)
        val done = awaitFinished(blocked)
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        val state = withTimeout(CEILING_MS) { done.await() }.state
        assertIs<JobState.Failed>(state)
        assertTrue(state.message.startsWith("Couldn't copy the bug report to this computer: "), state.message)
        withTimeout(CEILING_MS) { blocked.jobs.first { it.isEmpty() } }
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun deviceNamesStayInsideTheSaveDir() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        for (path in listOf("/x/..\\..\\evil.zip", "C:\\evil.zip")) {
            adb.resetStream("R5CX12GDWPZ")
            jobs.start(galaxy)
            val done = awaitFinished()
            val stream = adb.stream("R5CX12GDWPZ")
            stream.send("OK:$path\n")
            stream.close()
            val zip = assertIs<JobState.Done>(withTimeout(CEILING_MS) { done.await() }.state).zip
            assertEquals(saveDir.normalize(), zip.normalize().parent, path)
            assertEquals(saveDir.normalize(), Path.of(adb.pulls.last().last()).normalize().parent, path)
            awaitJobs { it.isEmpty() }
        }
    }

    @Test
    fun streamEndsWithoutAnAnswerWhileConnectedIsThePhones() = runBlocking<Unit> {
        jobs.start(galaxy)
        val done = awaitFinished()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("BEGIN:/bugreports/x.zip\n")
        stream.send("PROGRESS:5/100\n")
        stream.close()
        assertEquals(
            JobState.Failed("The phone couldn't make a bug report: it stopped without saying why"),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
        assertTrue(adb.execs.any { it == listOf("-s", "R5CX12GDWPZ", "get-state") })
    }

    @Test
    fun streamEndsWithoutAnAnswerSaysItsLastLine() = runBlocking<Unit> {
        jobs.start(galaxy)
        val done = awaitFinished()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("BEGIN:/bugreports/x.zip\n")
        stream.send("dumpstate: something went wrong\r\n")
        stream.send("PROGRESS:5/100\n")
        stream.close()
        assertEquals(
            JobState.Failed("The phone couldn't make a bug report: dumpstate: something went wrong"),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
    }

    @Test
    fun shutdownKillsThePullDeletesThePartAndRemovesThePhoneCopy() = runBlocking<Unit> {
        jobs.start(galaxy)
        val done = awaitFinished()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        val process = awaitPullTracked()
        assertTrue(saveDir.resolve("x.zip.part").exists(), "the pull is writing its part file")
        jobs.shutdown()
        // Synchronous: done by the time it returns, with the app scope still alive (System.exit never cancels it).
        assertTrue(process.destroyed, "the pull is killed")
        assertFalse(saveDir.resolve("x.zip.part").exists(), "the part file is deleted")
        assertTrue(adb.shells.any { it.first == "R5CX12GDWPZ" && it.second == "rm -f '/bugreports/x.zip'" }, "${adb.shells}")
        delay(300)
        assertFalse(done.isCompleted, "a job stopped by quitting is not reported")
        assertTrue(telemetry.events.isEmpty(), "quitting sends nothing: ${telemetry.events}")
        done.cancel()
    }

    @Test
    fun shutdownWhileCollectingClosesTheStreamAndLeavesThePhoneAlone() = runBlocking<Unit> {
        jobs.start(galaxy)
        adb.stream("R5CX12GDWPZ").send("PROGRESS:1/100\n")
        awaitStreamCollecting()
        jobs.shutdown()
        withTimeout(CEILING_MS) { adb.streamCancelled.await() }
        delay(100)
        assertTrue(adb.pulls.isEmpty())
        assertTrue(adb.shells.isEmpty(), "no OK yet, nothing to remove: ${adb.shells}")
        assertTrue(telemetry.events.isEmpty())
    }

    @Test
    fun shutdownIsBoundedWhenThePhoneDoesNotAnswer() = runBlocking<Unit> {
        adb.holdRm = CompletableDeferred() // never completes
        jobs.start(galaxy)
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        awaitPullTracked()
        val took = kotlin.system.measureTimeMillis { jobs.shutdown() }
        // The product bound is about 2 s (1.5 s rm cutoff plus the kill wait); slack for slow CI runners.
        assertTrue(took < 5_000, "shutdown took $took ms")
        assertFalse(saveDir.resolve("x.zip.part").exists())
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
        val done = awaitFinished()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        awaitState("R5CX12GDWPZ") { it == JobState.Opening }
        assertTrue(saveDir.resolve("x.zip").exists())
        jobs.cancel("R5CX12GDWPZ")
        rm.complete(Unit)
        withTimeout(CEILING_MS) { while (saveDir.listDirectoryEntries().isNotEmpty()) kotlinx.coroutines.delay(10) }
        kotlinx.coroutines.delay(300)
        assertFalse(done.isCompleted, "a cancelled job is not reported")
        done.cancel()
    }

    @Test
    fun openingBeforeDone() = runBlocking<Unit> {
        val rm = CompletableDeferred<Unit>()
        adb.holdRm = rm
        jobs.start(galaxy)
        val done = awaitFinished()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        awaitState("R5CX12GDWPZ") { it == JobState.Opening }
        assertTrue(saveDir.resolve("x.zip").exists(), "the zip is in place before Opening")
        assertFalse(done.isCompleted, "Done comes after Opening")
        rm.complete(Unit)
        assertEquals(JobState.Done(saveDir.resolve("x.zip")), withTimeout(CEILING_MS) { done.await() }.state)
        awaitJobs { "R5CX12GDWPZ" !in it }
    }

    @Test
    fun cancelDeletesPartial() = runBlocking<Unit> {
        jobs.start(galaxy)
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        awaitState("R5CX12GDWPZ") { it is JobState.Copying }
        val process = withTimeout(CEILING_MS) { adb.process.await() }
        jobs.cancel("R5CX12GDWPZ")
        assertFalse("R5CX12GDWPZ" in jobs.jobs.value)
        withTimeout(CEILING_MS) {
            while (process.isAlive || saveDir.listDirectoryEntries().isNotEmpty()) delay(10)
        }
        assertTrue(process.destroyed)
        assertEquals(StartResult.Started, jobs.start(galaxy))
    }

    @Test
    fun cancelWhileThePullStartsStillKillsItAndDeletesThePartial() = runBlocking<Unit> {
        // The cancel lands while adb pull is starting: the start finishes, then the cleanup must still run.
        val hold = java.util.concurrent.CountDownLatch(1)
        adb.holdStart = hold
        jobs.start(galaxy)
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        withTimeout(CEILING_MS) { adb.startEntered.await() }
        jobs.cancel("R5CX12GDWPZ")
        hold.countDown()
        val process = withTimeout(CEILING_MS) { adb.process.await() }
        withTimeout(CEILING_MS) {
            while (process.isAlive || saveDir.listDirectoryEntries().isNotEmpty()) delay(10)
        }
        assertTrue(process.destroyed)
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
        awaitStreamCollecting()
        jobs.cancel("R5CX12GDWPZ")
        withTimeout(CEILING_MS) { adb.streamCancelled.await() }
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun aSavedReportSendsBugreportTakenWithItsOrigin() = runBlocking<Unit> {
        jobs.start(galaxy, ReportOrigin.MirrorTile)
        val done = awaitFinished()
        val stream = adb.stream("R5CX12GDWPZ")
        stream.send("OK:/bugreports/x.zip\n")
        stream.close()
        adb.pullGate.complete(Unit)
        withTimeout(CEILING_MS) { done.await() }
        val event = telemetry.events.single()
        assertEquals("bugreport_taken", event.name)
        assertEquals(mapOf("result" to "saved", "origin" to "mirror_tile"), event.props())
    }

    @Test
    fun aFailedReportSendsBugreportTakenFailed() = runBlocking<Unit> {
        jobs.start(galaxy, ReportOrigin.Tray)
        val done = awaitFinished()
        adb.stream("R5CX12GDWPZ").send("FAIL:dumpstate failed\n")
        withTimeout(CEILING_MS) { done.await() }
        // Only the result and where it started: never the reason, the device or the file.
        assertEquals(mapOf("result" to "failed", "origin" to "tray"), telemetry.events.single().props())
    }

    @Test
    fun aCancelledReportSendsBugreportTakenCancelledOnce() = runBlocking<Unit> {
        jobs.start(galaxy)
        adb.stream("R5CX12GDWPZ").send("PROGRESS:1/100\n")
        awaitStreamCollecting()
        jobs.cancel("R5CX12GDWPZ")
        jobs.cancel("R5CX12GDWPZ")
        withTimeout(CEILING_MS) { adb.streamCancelled.await() }
        withTimeout(CEILING_MS) { while (telemetry.events.isEmpty()) delay(10) }
        delay(100)
        assertEquals(listOf(mapOf("result" to "cancelled", "origin" to "main_window")), telemetry.events.map { it.props() })
    }

    @Test
    fun aReportStoppedByQuittingSendsNothing() = runBlocking<Unit> {
        jobs.start(galaxy)
        adb.stream("R5CX12GDWPZ").send("PROGRESS:1/100\n")
        awaitStreamCollecting()
        scope.cancel()
        withTimeout(CEILING_MS) { adb.streamCancelled.await() }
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

    // Waits only wait on states that stay until the test moves on (a gate holds each transient one), so the conflating
    // StateFlow can't skip them. The ceiling only matters when something is stuck, so it is generous for slow CI.
    private suspend fun awaitState(serial: String, match: (JobState) -> Boolean) =
        withTimeout(CEILING_MS) { jobs.jobs.first { it[serial]?.state?.let(match) == true } }

    private suspend fun awaitJobs(match: (Map<String, BugReportJob>) -> Boolean) =
        withTimeout(CEILING_MS) { jobs.jobs.first(match) }

    /**
     * The job is reading the `bugreportz` stream: it has shown the stream's `PROGRESS:1/100`. Not just
     * `is Collecting`: [BugReportJobs.start] sets `Collecting(null)` before the job runs, so a cancel right after that
     * can stop the job before it ever opens the stream.
     */
    private suspend fun awaitStreamCollecting() = awaitState("R5CX12GDWPZ") { it == JobState.Collecting(0.01f) }

    /**
     * The pull runs and [BugReportJobs.shutdown] can see it. Not just `is Copying` or [FakeBugreportAdb.process]: the
     * fake completes that from inside `startProcess`, before the job records the process and its `.part` file, so a
     * shutdown right then finds nothing to kill or delete. The job polls the part file's size (a non-null
     * [JobState.Copying.bytes]) only after it has recorded both.
     */
    private suspend fun awaitPullTracked(): FakeProcess {
        awaitState("R5CX12GDWPZ") { it is JobState.Copying && it.bytes != null }
        return withTimeout(CEILING_MS) { adb.process.await() }
    }

    /** Subscribes to [BugReportJobs.finished] before returning (it has no replay), then waits for the first job. */
    private fun CoroutineScope.awaitFinished(of: BugReportJobs = jobs) =
        async(start = CoroutineStart.UNDISPATCHED) { of.finished.first() }

    private fun device(serial: String, model: String, sdk: Int) = Device(
        serial = serial, state = DeviceState.Device, rawState = "device", model = model.replace(' ', '_'),
        product = null, transportId = 1, isTcp = false, info = DeviceInfo(model, "14", sdk),
    )

    private companion object {
        const val CEILING_MS = 30_000L
    }
}
