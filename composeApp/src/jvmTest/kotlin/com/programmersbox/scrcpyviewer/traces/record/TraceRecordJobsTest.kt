package com.programmersbox.scrcpyviewer.traces.record

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.TracesDir
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TraceRecordJobsTest {
    private val tmp: Path = createTempDirectory("trace-record")
    private val dir: Path = tmp.resolve("Traces")
    private val adb = FakeTraceAdb()
    private val scope = AppScope()
    private val settings = AppSettings(tmp.resolve("settings.json"))

    @Volatile private var now = 1_700_000_000_000L

    @Volatile private var launchable = listOf("com.x")

    @Volatile private var launchFails = false
    private val launches: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val forceStops: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val jobs = TraceRecordJobs(adb, { serial -> FakeApps(adb, serial) }, scope, TracesDir(dir), settings, clock = { now })

    private val pixel = device("R5CX12GDWPZ", "Pixel 8", sdk = 34)

    private inner class FakeApps(adb: AdbClient, serial: String) : DeviceApps(adb, serial, { null }, "5.0") {
        override suspend fun list(): List<DeviceApp> = launchable.map { DeviceApp(it, it, false, null, null) }
        override suspend fun launch(packageName: String) {
            launches += packageName
            if (launchFails) throw IOException("No activities found to run")
        }

        override suspend fun forceStop(packageName: String) {
            forceStops += packageName
        }
    }

    /**
     * Every job ends inside the test: running ones are cancelled, every gate opens so their NonCancellable cleanup can
     * finish, and the scope is joined (bounded) before the temp dir goes, so nothing writes settings.json afterwards.
     */
    @AfterTest
    fun tearDown() {
        jobs.jobs.value.keys.forEach(jobs::cancel)
        adb.holdRm?.complete(Unit)
        adb.perfettoGate?.complete(Unit)
        adb.pullGate.complete(Unit)
        scope.cancel()
        runBlocking { withTimeoutOrNull(5_000) { scope.coroutineContext[Job]!!.join() } }
        tmp.toFile().deleteRecursively()
    }

    @Test
    fun recordsPullsAndCleans() = runBlocking<Unit> {
        val done = awaitFinished()
        assertEquals(TraceRecordJobs.StartResult.Started, jobs.start(pixel, TraceRecordOptions(length = TraceLength.S5)))
        awaitPolling()
        // Held from here (not before: the leftover cleanup removes too), so Opening lasts until the test sees it.
        val rm = CompletableDeferred<Unit>()
        adb.holdRm = rm
        val recording = assertIs<RecordState.Recording>(jobs.jobs.value.getValue(SERIAL).state)
        assertEquals(5_000L, recording.totalMs)
        assertEquals(mapOf(SERIAL to 8754), settings.settings.value.tracePids)
        // The phone's perfetto ends on its own.
        adb.alive = false
        awaitState { it is RecordState.Copying }
        adb.pullGate.complete(Unit)
        awaitState { it == RecordState.Opening }
        rm.complete(Unit)
        val file = assertIs<RecordState.Done>(withTimeout(CEILING_MS) { done.await() }.state).file
        assertEquals(dir.normalize(), file.normalize().parent)
        assertEquals("trace bytes", file.readText())
        val sidecar = Json.decodeFromString(TraceSidecar.serializer(), sidecarPath(file).readText())
        assertEquals(TraceSidecar("Pixel 8", "Scrolling", 5), sidecar.copy(lengthSeconds = 5))
        assertTrue(dir.listDirectoryEntries().none { it.toString().endsWith(".part") })
        val trace = adb.tracePath()
        val config = adb.configPath()
        assertTrue(trace.startsWith("/data/misc/perfetto-traces/scrcpy-vwr-"), trace)
        assertEquals("/data/local/tmp/scrcpy-vwr-trace-1700000000000.pbtx", config)
        assertTrue(adb.shells.any { "rm -f" in it && "'$trace'" in it && "'$config'" in it }, "${adb.shells}")
        assertEquals(config, adb.pushes.single().second)
        assertTrue("duration_ms: 5000" in adb.pushes.single().first)
        assertTrue(adb.shells.any { it == "cat '$config' | perfetto --txt -c - -o '$trace' --background" }, "${adb.shells}")
        awaitJobs { SERIAL !in it }
        assertEquals(emptyMap(), settings.settings.value.tracePids)
        // SELinux lets the shell send perfetto only TERM: signal 0 and KILL are denied.
        assertTrue(adb.shells.none { "kill -0" in it || "kill -KILL" in it || "kill -9" in it }, "${adb.shells}")
    }

    @Test
    fun pullWaitsForTheFileToStopGrowing() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        // perfetto is still flushing after the TERM: it stays up for a while, then its file grows before it settles.
        adb.termEnds = false
        adb.statSizes.addAll(listOf("100\n", "2000\n", "40000\n", "40000\n"))
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions(length = TraceLength.UntilStop))
        awaitPolling()
        jobs.stop(SERIAL)
        withTimeout(CEILING_MS) { while (adb.terms() == 0) delay(10) }
        val polls = adb.polls()
        withTimeout(CEILING_MS) { while (adb.polls() < polls + 2) delay(10) }
        assertEquals(0, adb.stats(), "no size read while perfetto runs: ${adb.shells}")
        adb.alive = false
        val end = assertIs<RecordState.Done>(withTimeout(CEILING_MS) { done.await() }.state)
        assertFalse(end.incomplete)
        // All four sizes were read before the pull: 100, 2000, 40000, then 40000 again.
        assertEquals(0, adb.statSizesLeftAtPull)
        assertEquals(false, readSidecar(end.file)?.incomplete)
    }

    @Test
    fun perfettoThatNeverExitsIsPulledAndMarkedIncomplete() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        adb.termEnds = false
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions(length = TraceLength.UntilStop))
        awaitPolling()
        jobs.stop(SERIAL)
        withTimeout(CEILING_MS) { while (adb.terms() == 0) delay(10) }
        delay(600)
        assertIs<RecordState.Recording>(jobs.jobs.value[SERIAL]?.state, "still waiting for perfetto")
        now += 31_000
        val end = assertIs<RecordState.Done>(withTimeout(CEILING_MS) { done.await() }.state)
        assertTrue(end.incomplete)
        assertEquals(true, readSidecar(end.file)?.incomplete)
        assertEquals(1, adb.terms())
    }

    @Test
    fun fileThatKeepsGrowingIsPulledAndMarkedIncomplete() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        adb.statGrows = true
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions(length = TraceLength.UntilStop))
        awaitPolling()
        adb.alive = false
        withTimeout(CEILING_MS) { while (adb.stats() < 3) delay(10) }
        assertTrue(adb.pulls.isEmpty(), "no pull while the file grows")
        now += 31_000
        val end = assertIs<RecordState.Done>(withTimeout(CEILING_MS) { done.await() }.state)
        assertTrue(end.incomplete)
        assertEquals(true, readSidecar(end.file)?.incomplete)
    }

    @Test
    fun fileNameIsSafeForAnyDeviceName() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        val done = awaitFinished()
        jobs.start(device(SERIAL, "Jacob’s Pixel/8: Pro", sdk = 34), TraceRecordOptions())
        awaitPolling()
        adb.alive = false
        val file = assertIs<RecordState.Done>(withTimeout(CEILING_MS) { done.await() }.state).file
        assertTrue(
            Regex("""\d{4}-\d\d-\d\d_\d\d-\d\d-\d\d_[A-Za-z0-9._-]+\.perfetto-trace""").matches(file.fileName.toString()),
            file.fileName.toString(),
        )
        assertEquals(dir.normalize(), file.normalize().parent)
        val sidecar = Json.decodeFromString(TraceSidecar.serializer(), sidecarPath(file).readText())
        assertEquals("Jacob’s Pixel/8: Pro", sidecar.device)
    }

    @Test
    fun emptyTraceFailsAndKeepsNothing() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        adb.statOutput = "0\n"
        adb.startOutput = "\u001B[31mperfetto_cmd.cc:1 Could not connect to traced\u001B[0m\n8754\n"
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        adb.alive = false
        assertEquals(
            RecordState.Failed(
                "The phone wrote an empty trace. Tracing may be off on this phone; try again. " +
                    "perfetto said: perfetto_cmd.cc:1 Could not connect to traced",
            ),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
        assertTrue(!dir.exists() || dir.listDirectoryEntries().isEmpty(), "nothing kept")
        assertTrue(adb.pulls.isEmpty())
        awaitJobs { SERIAL !in it }
        assertTrue(adb.shells.any { "rm -f" in it && adb.tracePath() in it }, "phone cleaned: ${adb.shells}")
    }

    @Test
    fun emptyPulledFileFailsAndKeepsNothing() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        // stat didn't answer; the pulled file itself is empty.
        adb.statOutput = ""
        adb.pullContent = ""
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        adb.alive = false
        assertEquals(
            RecordState.Failed("The phone wrote an empty trace. Tracing may be off on this phone; try again."),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
        assertTrue(dir.listDirectoryEntries().isEmpty(), "no file, .part or sidecar: ${dir.listDirectoryEntries()}")
    }

    @Test
    fun disconnectFailsAndKeepsNothing() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        adb.getState = ProcessResult(1, "", "error: device 'R5CX12GDWPZ' not found\n")
        assertEquals(RecordState.Failed("Pixel 8 disconnected. The trace stopped."), withTimeout(CEILING_MS) { done.await() }.state)
        assertTrue(!dir.exists() || dir.listDirectoryEntries().isEmpty(), "nothing kept")
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun oneMissedGetStateKeepsRecording() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions(length = TraceLength.UntilStop))
        awaitPolling()
        adb.getStateMisses.set(1)
        withTimeout(CEILING_MS) { while (adb.getStateMisses.get() > 0) delay(10) }
        val polls = adb.polls()
        withTimeout(CEILING_MS) { while (adb.polls() < polls + 2) delay(10) }
        assertIs<RecordState.Recording>(jobs.jobs.value[SERIAL]?.state)
        adb.alive = false
        assertIs<RecordState.Done>(withTimeout(CEILING_MS) { done.await() }.state)
    }

    @Test
    fun stopBeforePidStillStops() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        val gate = CompletableDeferred<Unit>()
        adb.perfettoGate = gate
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions(length = TraceLength.UntilStop))
        withTimeout(CEILING_MS) { adb.perfettoEntered.await() }
        jobs.stop(SERIAL)
        gate.complete(Unit)
        assertIs<RecordState.Done>(withTimeout(CEILING_MS) { done.await() }.state)
        assertEquals(1, adb.terms())
    }

    @Test
    fun stopTwiceIsOneStop() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        adb.termEnds = false
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions(length = TraceLength.UntilStop))
        awaitPolling()
        jobs.stop(SERIAL)
        jobs.stop(SERIAL)
        withTimeout(CEILING_MS) { while (adb.terms() == 0) delay(10) }
        delay(700)
        jobs.stop(SERIAL)
        delay(300)
        assertEquals(1, adb.terms())
        adb.alive = false
        assertIs<RecordState.Done>(withTimeout(CEILING_MS) { done.await() }.state)
        assertEquals(1, adb.terms())
    }

    @Test
    fun coldStartWithoutLauncherFailsBeforeRecording() = runBlocking<Unit> {
        launchable = listOf("com.other")
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions(app = "com.x", coldStart = true))
        assertEquals(RecordState.Failed("com.x can't be launched."), withTimeout(CEILING_MS) { done.await() }.state)
        assertTrue(adb.shells.none { "perfetto" in it }, "${adb.shells}")
        assertTrue(adb.pushes.isEmpty())
        assertTrue(forceStops.isEmpty())
    }

    @Test
    fun coldStartLaunchThatThrowsStopsAndCleans() = runBlocking<Unit> {
        launchFails = true
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions(app = "com.x", coldStart = true))
        assertEquals(RecordState.Failed("com.x can't be launched."), withTimeout(CEILING_MS) { done.await() }.state)
        assertEquals(listOf("com.x"), forceStops)
        assertEquals(listOf("com.x"), launches)
        val trace = adb.tracePath()
        awaitJobs { SERIAL !in it }
        val cleanup = adb.shells.last { "rm -f" in it && trace in it }
        assertTrue("kill -TERM '8754'" in cleanup && adb.configPath() in cleanup, cleanup)
        assertTrue(!dir.exists() || dir.listDirectoryEntries().isEmpty())
    }

    @Test
    fun pullFailsWhileConnected() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        adb.pullExit = 1
        adb.pullOutput = "adb: error: failed to copy '/data/misc/perfetto-traces/x' to 'y': I/O error\n"
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        adb.alive = false
        assertEquals(
            RecordState.Failed("Couldn't copy the trace to this computer: adb: error: failed to copy '/data/misc/perfetto-traces/x' to 'y': I/O error"),
            withTimeout(CEILING_MS) { done.await() }.state,
        )
        assertTrue(dir.listDirectoryEntries().isEmpty(), "${dir.listDirectoryEntries()}")
        awaitJobs { SERIAL !in it }
        assertTrue(adb.shells.any { "rm -f" in it && adb.tracePath() in it }, "phone copy removed: ${adb.shells}")
    }

    @Test
    fun shutdownStopsPerfettoAndCleans() = runBlocking<Unit> {
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        jobs.shutdown()
        val trace = adb.tracePath()
        assertTrue(adb.shells.any { "grep -q scrcpy-vwr- '/proc/8754/cmdline'" in it && "kill -TERM '8754'" in it }, "${adb.shells}")
        assertTrue(adb.shells.any { "rm -f" in it && trace in it && adb.configPath() in it }, "${adb.shells}")
        assertEquals(emptyMap(), settings.settings.value.tracePids)
        assertTrue(jobs.jobs.value.isEmpty())
        delay(300)
        assertFalse(done.isCompleted, "a job stopped by quitting is not reported")
        done.cancel()
    }

    @Test
    fun shutdownWhileAPullRunsDeletesThePartAndCleansThePhone() = runBlocking<Unit> {
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        adb.alive = false
        // A non-null byte count: the job has recorded the pull process and its .part.
        awaitState { it is RecordState.Copying && it.bytes != null }
        val process = adb.lastProcess!!
        assertTrue(dir.listDirectoryEntries().any { it.toString().endsWith(".part") })
        jobs.shutdown()
        assertTrue(process.destroyed, "the pull is killed")
        assertTrue(dir.listDirectoryEntries().isEmpty(), "the .part is deleted: ${dir.listDirectoryEntries()}")
        assertTrue(adb.shells.any { "rm -f" in it && adb.tracePath() in it }, "${adb.shells}")
    }

    @Test
    fun cancelDiscardsEverything() = runBlocking<Unit> {
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        jobs.cancel(SERIAL)
        assertTrue(SERIAL !in jobs.jobs.value)
        val trace = adb.tracePath()
        withTimeout(CEILING_MS) { while (adb.shells.none { "rm -f" in it && trace in it }) delay(10) }
        val cleanup = adb.shells.last { "rm -f" in it && trace in it }
        // perfetto is stopped with the cmdline-guarded TERM, not a bare one.
        assertTrue(cleanup.startsWith("grep -q scrcpy-vwr- '/proc/8754/cmdline' 2>/dev/null && kill -TERM '8754'; "), cleanup)
        assertEquals(0, adb.terms())
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun cancelThenRestartUsesItsOwnConfig() = runBlocking<Unit> {
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        val first = adb.configPath(0)
        jobs.cancel(SERIAL)
        now += 1_000
        assertEquals(TraceRecordJobs.StartResult.Started, jobs.start(pixel, TraceRecordOptions()))
        withTimeout(CEILING_MS) { while (adb.starts().size < 2) delay(10) }
        val second = adb.configPath(1)
        assertNotEquals(first, second)
        assertEquals(listOf(first, second), adb.pushes.map { it.second })
        withTimeout(CEILING_MS) { while (adb.shells.none { "rm -f" in it && "'$first'" in it }) delay(10) }
        // The first job's cleanup names only its own files, so it can't remove the second job's config.
        assertTrue(adb.shells.filter { "'$first'" in it }.none { second in it }, "${adb.shells}")
        assertTrue(adb.shells.none { "rm -f" in it && "'$second'" in it }, "the running job's config stays: ${adb.shells}")
    }

    @Test
    fun leftoversAreCleanedBeforeEachRecording() = runBlocking<Unit> {
        settings.update { it.copy(tracePids = mapOf(SERIAL to 4321)) }
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        val first = adb.shells.indexOfFirst { "4321" in it }
        assertTrue(first >= 0, "${adb.shells}")
        assertEquals(
            "grep -q scrcpy-vwr- '/proc/4321/cmdline' 2>/dev/null && kill -TERM '4321'; " +
                "rm -f '/data/misc/perfetto-traces/scrcpy-vwr-'* '/data/local/tmp/scrcpy-vwr-'*.pbtx",
            adb.shells[first],
        )
        assertTrue(first < adb.shells.indexOfFirst { "perfetto --txt" in it })
    }

    @Test
    fun recordingWaitsForALeftoverCleanInFlight() = runBlocking<Unit> {
        settings.update { it.copy(tracePids = mapOf(SERIAL to 4321)) }
        // Hold the leftover clean's rm open; the job's own rm (later) is not held.
        val rm = CompletableDeferred<Unit>()
        adb.holdRm = rm
        val cleaning = launch(Dispatchers.Default) { jobs.cleanLeftovers(SERIAL) }
        withTimeout(CEILING_MS) { while (adb.shells.none { "rm -f" in it }) delay(10) }
        adb.holdRm = null
        assertEquals(TraceRecordJobs.StartResult.Started, jobs.start(pixel, TraceRecordOptions()))
        delay(500)
        assertTrue(adb.pushes.isEmpty(), "no push while the leftover clean runs: ${adb.pushes}")
        assertTrue(adb.starts().isEmpty(), "no perfetto while the leftover clean runs: ${adb.shells}")
        rm.complete(Unit)
        withTimeout(CEILING_MS) { cleaning.join() }
        awaitPolling()
        val leftoverRm = adb.shells.indexOfFirst { "rm -f" in it && "4321" in it }
        assertEquals(0, leftoverRm, "${adb.shells}")
        assertTrue(adb.shells.indexOfFirst { "perfetto --txt" in it } > leftoverRm)
        assertEquals(1, adb.pushes.size)
    }

    @Test
    fun secondStartOnSamePhoneIsRefused() = runBlocking<Unit> {
        assertEquals(TraceRecordJobs.StartResult.Started, jobs.start(pixel, TraceRecordOptions()))
        assertIs<TraceRecordJobs.StartResult.Refused>(jobs.start(pixel, TraceRecordOptions()))
        assertEquals(TraceRecordJobs.StartResult.Started, jobs.start(device("emulator-5554", "Pixel 9", sdk = 35), TraceRecordOptions()))
    }

    @Test
    fun oldPhoneIsRefused() {
        val result = jobs.start(device("old", "Nexus 5X", sdk = 27), TraceRecordOptions())
        val refused = assertIs<TraceRecordJobs.StartResult.Refused>(result)
        assertTrue("Android 9" in refused.message, refused.message)
        assertTrue(jobs.jobs.value.isEmpty())
    }

    @Test
    fun untilStopEndsAtCeiling() = runBlocking<Unit> {
        adb.pullGate.complete(Unit)
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions(length = TraceLength.UntilStop))
        awaitPolling()
        assertEquals(600_000L, (jobs.jobs.value.getValue(SERIAL).state as RecordState.Recording).totalMs)
        now += 599_000
        awaitState { (it as? RecordState.Recording)?.elapsedMs == 599_000L }
        delay(600)
        assertEquals(0, adb.terms())
        now += 1_000
        assertIs<RecordState.Done>(withTimeout(CEILING_MS) { done.await() }.state)
        assertEquals(1, adb.terms())
    }

    @Test
    fun android9EnablesTracedWhenAsked() = runBlocking<Unit> {
        jobs.start(device(SERIAL, "Pixel 3", sdk = 28), TraceRecordOptions(), enableTraced = true)
        awaitPolling()
        assertTrue(adb.shells.any { it == "setprop persist.traced.enable 1" }, "${adb.shells}")
    }

    @Test
    fun koinProvidesTheJobs() {
        val d = Files.createTempDirectory("trace-koin")
        val koin = com.programmersbox.scrcpyviewer.di.startAppKoin(
            d,
            adbClientFactory = { com.programmersbox.scrcpyviewer.FakeAdbClient() },
            updateBackend = com.programmersbox.scrcpyviewer.update.FakeUpdateBackend(),
            emulatorEnvironment = com.programmersbox.scrcpyviewer.fakeEmulatorEnvironment(d),
            telemetryConfig = com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig.Disabled,
        )
        try {
            assertTrue(koin.get<TraceRecordJobs>() === koin.get<TraceRecordJobs>())
        } finally {
            koin.get<AppScope>().cancel()
            org.koin.core.context.stopKoin()
            d.toFile().deleteRecursively()
        }
    }

    /**
     * Local only: needs `-PtraceProcessor` (like TraceRecordConfigTest) and an attached phone (ANDROID_SERIAL, else the
     * first). Records 3 s into a temp dir with the real adb and checks the phone has no `scrcpy-vwr-` file after.
     */
    @Test
    fun recordsOnARealPhone() = runBlocking<Unit> {
        assumeTrue("no -PtraceProcessor", System.getProperty("scrcpyviewer.traceProcessor") != null)
        val devices = run(listOf("adb", "devices")).lines().drop(1).filter { it.endsWith("\tdevice") }.map { it.substringBefore('\t') }
        assumeTrue("no phone attached", devices.isNotEmpty())
        val serial = System.getenv("ANDROID_SERIAL")?.takeIf { it in devices } ?: devices.first()
        val sdk = run(listOf("adb", "-s", serial, "shell", "getprop", "ro.build.version.sdk")).trim().toInt()
        val real = object : AdbClient(adbPath = { Path.of("adb") }) {
            override suspend fun shell(serial: String, cmd: String): String =
                super.shell(serial, cmd).also { if (!cmd.endsWith("; echo $?")) println("REALSHELL $cmd -> ${it.trim()}") }
        }
        val realJobs = TraceRecordJobs(real, { s -> DeviceApps(real, s, { null }, "5.0") }, scope, TracesDir(dir), settings)
        val done = awaitFinished(realJobs)
        assertEquals(
            TraceRecordJobs.StartResult.Started,
            realJobs.start(device(serial, "Real phone", sdk), TraceRecordOptions(preset = TracePreset.General, length = TraceLength.S5)),
        )
        // Stop after about 3 s: Stop now keeps what was recorded.
        delay(3_000)
        realJobs.stop(serial)
        val end = withTimeout(60_000) { done.await() }.state
        val file = assertIs<RecordState.Done>(end, "$end").file
        val size = Files.size(file)
        println("REALRECORD ${file.fileName} $size bytes")
        assertTrue(size > 1_000, "trace has data: $size")
        assertTrue(sidecarPath(file).exists())
        // linux.system_info: the trace carries the CPUs' info (the processor fills cpu.processor and cluster_id from it).
        val tp = com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession.start(
            Path.of(System.getProperty("scrcpyviewer.traceProcessor")), file,
        )
        try {
            val cpus = tp.query("SELECT COUNT(*), COUNT(processor), COUNT(DISTINCT cluster_id) FROM cpu").rows.single()
            println("REALCPUINFO cpus=${cpus[0]} withInfo=${cpus[1]} clusterIds=${cpus[2]}")
            assertTrue((cpus[1] as Number).toLong() > 0, "the trace has CPU info: $cpus")
        } finally {
            tp.close()
        }
        withTimeout(CEILING_MS) { realJobs.jobs.first { serial !in it } }
        val left = run(listOf("adb", "-s", serial, "shell", "ls /data/misc/perfetto-traces/ /data/local/tmp/"))
        assertFalse("scrcpy-vwr-" in left, left)
        assertEquals(emptyMap(), settings.settings.value.tracePids)
    }

    private fun run(cmd: List<String>): String {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor(60, TimeUnit.SECONDS)
        return text
    }

    /** The job has a pid and polls it. */
    private suspend fun awaitPolling() = withTimeout(CEILING_MS) { while (adb.polls() == 0) delay(10) }

    private suspend fun awaitState(match: (RecordState) -> Boolean) =
        withTimeout(CEILING_MS) { jobs.jobs.first { it[SERIAL]?.state?.let(match) == true } }

    private suspend fun awaitJobs(match: (Map<String, TraceRecordJob>) -> Boolean) = withTimeout(CEILING_MS) { jobs.jobs.first(match) }

    private fun CoroutineScope.awaitFinished(of: TraceRecordJobs = jobs) =
        async(start = CoroutineStart.UNDISPATCHED) { of.finished.first() }

    private fun device(serial: String, model: String, sdk: Int) = Device(
        serial = serial, state = DeviceState.Device, rawState = "device", model = model.replace(' ', '_'),
        product = null, transportId = 1, isTcp = false, info = DeviceInfo(model, "14", sdk),
    )

    private companion object {
        const val SERIAL = "R5CX12GDWPZ"
        const val CEILING_MS = 30_000L
    }
}

/** A phone running `perfetto`: it prints [startOutput], the poll answers while [alive], `kill -TERM` ends it. */
internal class FakeTraceAdb : AdbClient(adbPath = { error("no real adb in tests") }) {
    val shells: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val execs: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())

    /** (config text, phone path) of each `adb push`. */
    val pushes: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
    val pulls: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    val pullGate = CompletableDeferred<Unit>()

    @Volatile var alive = false

    /** `kill -TERM` ends perfetto at once. */
    @Volatile var termEnds = true

    @Volatile var getState = ProcessResult(0, "device\n", "")

    /** The next this many `get-state` calls fail, then [getState] answers again. */
    val getStateMisses = AtomicInteger(0)

    @Volatile var startOutput = "8754\n"

    @Volatile var statOutput = "11\n"

    /** Answers for the next `stat` calls, in order, before [statOutput] (or [statGrows]) takes over. */
    val statSizes = ConcurrentLinkedQueue<String>()

    /** Every `stat` answers a bigger size than the last: a file that never stops growing. */
    @Volatile var statGrows = false
    private val grown = AtomicLong(0)

    /** How many [statSizes] answers were still unread when the pull started; -1 before it. */
    @Volatile var statSizesLeftAtPull = -1

    fun stats() = synchronized(shells) { shells.count { it.startsWith("stat -c %s") } }

    @Volatile var pullExit = 0

    @Volatile var pullOutput = ""

    @Volatile var pullContent = "trace bytes"

    @Volatile var lastProcess: GatedProcess? = null

    @Volatile var holdRm: CompletableDeferred<Unit>? = null

    @Volatile var perfettoGate: CompletableDeferred<Unit>? = null
    val perfettoEntered = CompletableDeferred<Unit>()

    /** The job's liveness check of its `perfetto` (a `/proc` read; SELinux denies `kill -0`). */
    fun isPoll(cmd: String) = cmd.startsWith("grep -q scrcpy-vwr- '/proc/") && cmd.endsWith("; echo $?")

    fun polls() = synchronized(shells) { shells.count(::isPoll) }

    fun terms() = synchronized(shells) { shells.count { it.startsWith("kill -TERM") } }

    fun starts(): List<String> = synchronized(shells) { shells.filter { "perfetto --txt" in it } }

    fun tracePath(index: Int = 0): String = starts()[index].substringAfter(" -o '").substringBefore('\'')

    fun configPath(index: Int = 0): String = starts()[index].substringAfter("cat '").substringBefore('\'')

    override suspend fun shell(serial: String, cmd: String): String {
        // Read the hold before the command shows in [shells]: a test that clears holdRm once it sees the rm must
        // not race this call out of its hold.
        val hold = holdRm
        shells += cmd
        return when {
            "perfetto --txt" in cmd -> {
                perfettoEntered.complete(Unit)
                perfettoGate?.await()
                alive = true
                startOutput
            }
            isPoll(cmd) -> if (alive) "0\n" else "1\n"
            cmd.startsWith("kill -TERM") -> {
                if (termEnds) alive = false
                ""
            }
            cmd.startsWith("stat -c %s") -> statSizes.poll() ?: if (statGrows) "${grown.addAndGet(100)}\n" else statOutput
            "rm -f" in cmd -> {
                hold?.await()
                ""
            }
            cmd.startsWith("getprop") -> "34\n"
            else -> ""
        }
    }

    override suspend fun exec(vararg args: String): ProcessResult {
        execs += args.toList()
        if ("get-state" in args) {
            if (getStateMisses.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) return ProcessResult(1, "", "error: closed\n")
            return getState
        }
        if ("push" in args) pushes += Path.of(args[args.size - 2]).readText() to args.last()
        return ProcessResult(0, "", "")
    }

    override fun startProcess(output: Path, vararg args: String): Process {
        statSizesLeftAtPull = statSizes.size
        pulls += args.toList()
        val dest = Path.of(args.last())
        Files.createDirectories(dest.parent)
        dest.writeText(if (pullExit == 0) pullContent else "")
        output.writeText(pullOutput)
        return GatedProcess(pullGate, pullExit).also { lastProcess = it }
    }
}

internal class GatedProcess(private val gate: CompletableDeferred<Unit>, private val exit: Int = 0) : Process() {
    @Volatile var destroyed = false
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
