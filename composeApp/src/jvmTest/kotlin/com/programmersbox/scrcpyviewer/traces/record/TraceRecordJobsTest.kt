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
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.TimeUnit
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
import kotlin.test.assertTrue

class TraceRecordJobsTest {
    private val tmp: Path = createTempDirectory("trace-record")
    private val dir: Path = tmp.resolve("Traces")
    private val adb = FakeTraceAdb()
    private val scope = AppScope()
    private val settings = AppSettings(tmp.resolve("settings.json"))
    private var now = 1_700_000_000_000L
    private var launchable = listOf("com.x")
    private var launchFails = false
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

    @AfterTest
    fun tearDown() = scope.cancel()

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
        assertEquals(TraceSidecar("Pixel 8", "Scrolling and frames", 5), sidecar.copy(lengthSeconds = 5))
        assertTrue(dir.listDirectoryEntries().none { it.toString().endsWith(".part") })
        val trace = adb.tracePath()
        assertTrue(trace.startsWith("/data/misc/perfetto-traces/scrcpy-vwr-"), trace)
        assertTrue(adb.shells.any { "rm -f" in it && trace in it && CONFIG in it }, "${adb.shells}")
        assertTrue(adb.pushes.single().second == CONFIG)
        assertTrue("duration_ms: 5000" in adb.pushes.single().first)
        assertTrue(adb.shells.any { it.startsWith("cat $CONFIG | perfetto --txt -c - -o $trace --background") }, "${adb.shells}")
        awaitJobs { SERIAL !in it }
        assertEquals(emptyMap(), settings.settings.value.tracePids)
        // SELinux lets the shell send perfetto only TERM: signal 0 and KILL are denied.
        assertTrue(adb.shells.none { "kill -0" in it || "kill -KILL" in it || "kill -9" in it }, "${adb.shells}")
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
        val cleanup = adb.shells.last { "rm -f" in it && trace in it }
        assertTrue("kill" in cleanup && "8754" in cleanup && CONFIG in cleanup, cleanup)
        assertTrue(!dir.exists() || dir.listDirectoryEntries().isEmpty())
    }

    @Test
    fun shutdownStopsPerfettoAndCleans() = runBlocking<Unit> {
        val done = awaitFinished()
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        jobs.shutdown()
        val trace = adb.tracePath()
        assertTrue(adb.shells.any { "kill" in it && "8754" in it }, "${adb.shells}")
        assertTrue(adb.shells.any { "rm -f" in it && trace in it && CONFIG in it }, "${adb.shells}")
        assertEquals(emptyMap(), settings.settings.value.tracePids)
        assertTrue(jobs.jobs.value.isEmpty())
        delay(300)
        assertFalse(done.isCompleted, "a job stopped by quitting is not reported")
        done.cancel()
    }

    @Test
    fun cancelDiscardsEverything() = runBlocking<Unit> {
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        jobs.cancel(SERIAL)
        assertTrue(SERIAL !in jobs.jobs.value)
        val trace = adb.tracePath()
        withTimeout(CEILING_MS) { while (adb.shells.none { "rm -f" in it && trace in it }) delay(10) }
        assertEquals(0, adb.terms())
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun leftoversAreCleanedBeforeEachRecording() = runBlocking<Unit> {
        settings.update { it.copy(tracePids = mapOf(SERIAL to 4321)) }
        jobs.start(pixel, TraceRecordOptions())
        awaitPolling()
        val first = adb.shells.indexOfFirst { "4321" in it }
        assertTrue(first >= 0, "${adb.shells}")
        assertTrue("grep -q perfetto /proc/4321/cmdline" in adb.shells[first], adb.shells[first])
        assertTrue("/data/misc/perfetto-traces/scrcpy-vwr-*" in adb.shells[first], adb.shells[first])
        assertTrue(first < adb.shells.indexOfFirst { "perfetto --txt" in it })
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
    private suspend fun awaitPolling() = withTimeout(CEILING_MS) { while (adb.shells.none(adb::isPoll)) delay(10) }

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
        const val CONFIG = "/data/local/tmp/scrcpy-vwr-trace.pbtx"
        const val CEILING_MS = 30_000L
    }
}

/** A phone running `perfetto`: it prints pid 8754, `kill -0` answers while [alive], `kill -TERM` ends it. */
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
    var holdRm: CompletableDeferred<Unit>? = null
    var perfettoGate: CompletableDeferred<Unit>? = null
    val perfettoEntered = CompletableDeferred<Unit>()

    /** The job's liveness check of its `perfetto` (a `/proc` read; SELinux denies `kill -0`). */
    fun isPoll(cmd: String) = cmd.startsWith("grep -q perfetto /proc/") && cmd.endsWith("; echo $?")

    fun terms() =synchronized(shells) { shells.count { it.startsWith("kill -TERM") } }

    fun tracePath(): String = synchronized(shells) { shells.first { "perfetto --txt" in it } }
        .substringAfter(" -o ").substringBefore(' ')

    override suspend fun shell(serial: String, cmd: String): String {
        shells += cmd
        return when {
            "perfetto --txt" in cmd -> {
                perfettoEntered.complete(Unit)
                perfettoGate?.await()
                alive = true
                "8754\n"
            }
            isPoll(cmd) -> if (alive) "0\n" else "1\n"
            cmd.startsWith("kill -TERM") -> {
                if (termEnds) alive = false
                ""
            }
            cmd.startsWith("stat -c %s") -> "11\n"
            "rm -f" in cmd -> {
                holdRm?.await()
                ""
            }
            cmd.startsWith("getprop") -> "34\n"
            else -> ""
        }
    }

    override suspend fun exec(vararg args: String): ProcessResult {
        execs += args.toList()
        if ("get-state" in args) return getState
        if ("push" in args) pushes += Path.of(args[args.size - 2]).readText() to args.last()
        return ProcessResult(0, "", "")
    }

    override fun startProcess(output: Path, vararg args: String): Process {
        pulls += args.toList()
        val dest = Path.of(args.last())
        Files.createDirectories(dest.parent)
        dest.writeText("trace bytes")
        output.writeText("")
        return GatedProcess(pullGate)
    }
}

internal class GatedProcess(private val gate: CompletableDeferred<Unit>) : Process() {
    @Volatile var destroyed = false
    override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
    override fun getInputStream(): InputStream = InputStream.nullInputStream()
    override fun getErrorStream(): InputStream = InputStream.nullInputStream()
    override fun waitFor(): Int {
        while (isAlive) Thread.sleep(10)
        return exitValue()
    }

    override fun exitValue(): Int = if (isAlive) throw IllegalThreadStateException() else if (destroyed) 137 else 0
    override fun isAlive(): Boolean = !destroyed && !gate.isCompleted
    override fun destroy() {
        destroyed = true
    }

    override fun destroyForcibly(): Process = apply { destroy() }
}
