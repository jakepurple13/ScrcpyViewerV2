package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.files.shellQuote
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

sealed interface JobState {
    /** `bugreportz` is running on the phone; [fraction] is null until it reports progress. */
    data class Collecting(val fraction: Float?) : JobState

    /** `adb pull` is copying the zip; [bytes] copied so far, null before the file appears. */
    data class Copying(val bytes: Long?) : JobState

    data object Opening : JobState

    data class Failed(val message: String) : JobState

    data class Done(val zip: Path) : JobState
}

/** Where a job was started: each place says a failure of its own jobs, so it is said once. */
enum class ReportOrigin {
    /** The main window (device detail, title bar menu, Reports screen): its snackbar. */
    MainWindow,

    /** A mirror window's Bug report tile: that window's toast and tile. */
    MirrorTile,

    /** The tray popup, which works with the main window closed: its device row. */
    Tray,

    /** An AI agent's `bugreport_start`: the agent reads the result itself, so no report window opens. */
    Agent,
}

data class BugReportJob(
    val serial: String,
    val deviceName: String,
    val state: JobState,
    val origin: ReportOrigin = ReportOrigin.MainWindow,
    /** When the job started (the jobs' clock, epoch millis); set once, so a timer counting from it stays right. */
    val startedAtMillis: Long = 0L,
)

/** `bugreportz` arrived in Android 7 (SDK 24). */
const val BUG_REPORT_MIN_SDK = 24

/** Why a phone older than Android 7 can't take a bug report: the refusal, and the tooltip of every entry point. */
const val BUG_REPORT_SDK_REASON = "Bug reports need Android 7 or newer."

/** [sdk] is too old for a bug report. An unknown SDK (null) is allowed. */
fun bugReportSdkTooOld(sdk: Int?): Boolean = sdk != null && sdk < BUG_REPORT_MIN_SDK

sealed interface StartResult {
    data object Started : StartResult

    data class Refused(val message: String) : StartResult
}

/**
 * Takes bug reports, at most one per device: `bugreportz -p` on the phone, then `adb pull` into [saveDir]. Jobs run
 * on the app scope, so they carry on whatever screen is shown. A job that ends is emitted on [finished] (Done or
 * Failed) and then leaves [jobs]; a cancelled one leaves [jobs] at once and is not emitted. Each job that ends
 * sends one `bugreport_taken` (saved, failed or cancelled, and its [ReportOrigin]); one stopped by the app quitting
 * sends none.
 */
class BugReportJobs(
    private val adb: AdbClient,
    private val scope: AppScope,
    private val saveDir: BugReportSaveDir,
    private val telemetry: Telemetry = Telemetry.Noop,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val running = mutableMapOf<String, Job>()

    private val _jobs = MutableStateFlow<Map<String, BugReportJob>>(emptyMap())
    val jobs: StateFlow<Map<String, BugReportJob>> = _jobs.asStateFlow()

    // A busy collector must not make a job drop its result, so the buffer holds a few.
    private val _finished = MutableSharedFlow<BugReportJob>(replay = 0, extraBufferCapacity = 16)
    val finished: SharedFlow<BugReportJob> = _finished.asSharedFlow()

    private val _lastAgent = MutableStateFlow<Map<String, BugReportJob>>(emptyMap())

    /** Each serial's most recent finished [ReportOrigin.Agent] job (Done or Failed), so an agent can still read how it ended; a newer start on that serial clears it. */
    val lastAgentFinished: StateFlow<Map<String, BugReportJob>> = _lastAgent.asStateFlow()

    fun start(device: Device, origin: ReportOrigin = ReportOrigin.MainWindow): StartResult {
        val name = deviceTitle(device)
        if (bugReportSdkTooOld(device.info?.sdk)) return StartResult.Refused(BUG_REPORT_SDK_REASON)
        val serial = device.serial
        synchronized(lock) {
            if (serial in running) return StartResult.Refused("A bug report is already running on $name")
            val job = scope.launch(start = CoroutineStart.LAZY) { run(serial, name, origin) }
            running[serial] = job
            _lastAgent.update { it - serial }
            _jobs.update { it + (serial to BugReportJob(serial, name, JobState.Collecting(null), origin, clock())) }
            job.invokeOnCompletion {
                synchronized(lock) {
                    if (running[serial] === job) {
                        running.remove(serial)
                        _jobs.update { it - serial }
                    }
                }
            }
            job.start()
        }
        return StartResult.Started
    }

    /** Stops the job on [serial]: the `bugreportz` stream is closed, a running pull killed and its partial file deleted. */
    fun cancel(serial: String) {
        synchronized(lock) {
            running.remove(serial)?.cancel()
            _jobs.update { it - serial }
        }
    }

    /**
     * The app is quitting: stops every job at once, on the calling thread, before the process exits (the app ends
     * through `System.exit`, so the app scope is never cancelled and no job's `finally` runs). Each `bugreportz` stream
     * is closed and each running pull killed with its `.part` file deleted. A phone copy whose `OK:` was already seen
     * is removed best effort, all in parallel and cut off after [SHUTDOWN_RM_TIMEOUT_MS], so quitting waits about 2 s
     * at most. Jobs stopped here are neither reported on [finished] nor sent as `bugreport_taken`. Only the first call
     * does anything ([installShutdownHook] calls it again as the JVM ends).
     */
    fun shutdown() {
        val stopping = synchronized(lock) {
            if (shuttingDown) return
            shuttingDown = true
            val snapshot = live.values.toList()
            // Cancelling closes each bugreportz socket at once, on this thread (closingOnCancel).
            val toCancel = running.values.toList()
            running.clear()
            toCancel.forEach { it.cancel() }
            _jobs.value = emptyMap()
            snapshot
        }
        for (job in stopping) job.process?.let { p -> runCatching { p.destroyForcibly() } }
        // Windows can't delete a file still open by the dying process.
        for (job in stopping) job.process?.let { p -> runCatching { p.waitFor(KILL_WAIT_MS, TimeUnit.MILLISECONDS) } }
        for (job in stopping) job.part?.let { runCatching { Files.deleteIfExists(it) } }
        val onPhone = stopping.mapNotNull { job -> job.phonePath?.takeIf { !job.keepOnPhone }?.let { job.serial to it } }
        if (onPhone.isEmpty()) return
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(SHUTDOWN_RM_TIMEOUT_MS) {
                onPhone.map { (serial, path) ->
                    async { runCatching { adb.shell(serial, "rm -f ${shellQuote(path)}") } }
                }.awaitAll()
            }
        }
    }

    /** Runs [shutdown] when the JVM ends another way (SIGTERM, logout), as `FfmpegRuns.installShutdownHook` does. */
    fun installShutdownHook() {
        Runtime.getRuntime().addShutdownHook(Thread(::shutdown, "bugreport-cleanup"))
    }

    /** What [shutdown] must clean up for one running job; written by the job as it goes. */
    private class Live(val serial: String) {
        /** The phone's zip, once `OK:` named it, until it is removed. */
        @Volatile var phonePath: String? = null

        /** The pull failed with the phone still connected: its copy stays for the user. */
        @Volatile var keepOnPhone = false

        @Volatile var process: Process? = null

        @Volatile var part: Path? = null
    }

    @Volatile
    private var shuttingDown = false

    // By job, not serial: a cancelled job may still be cleaning up when the next one on its device starts.
    private val live = ConcurrentHashMap<Job, Live>()

    private suspend fun run(serial: String, name: String, origin: ReportOrigin) {
        // The zip once it is (being) moved into the save folder. A cancel from then on deletes it: no Done, no file.
        // Any resume after a cancel can throw (even out of a NonCancellable withContext), so this is caught here.
        val moved = AtomicReference<Path?>(null)
        val me = currentCoroutineContext()[Job]!!
        val state = Live(serial)
        live[me] = state
        val end = try {
            capture(serial, name, moved, state).also {
                // A Done job shows Opening in [jobs] until it leaves; Done itself only goes to [finished].
                if (it !is JobState.Done) setState(serial, it)
                // A cancel that lands as the job ends must not report it.
                currentCoroutineContext().ensureActive()
            }
        } catch (e: CancellationException) {
            // A quit keeps a zip that is already whole in the save folder.
            if (!shuttingDown) {
                moved.get()?.let { zip -> withContext(NonCancellable + Dispatchers.IO) { runCatching { Files.deleteIfExists(zip) } } }
            }
            // Cancel (the user) rather than the app quitting.
            if (scope.isActive && !shuttingDown) taken("cancelled", origin)
            throw e
        } finally {
            live.remove(me)
        }
        taken(if (end is JobState.Done) "saved" else "failed", origin)
        val finished = BugReportJob(serial, name, end, origin)
        if (origin == ReportOrigin.Agent) _lastAgent.update { it + (serial to finished) }
        _finished.emit(finished)
    }

    private suspend fun capture(serial: String, name: String, moved: AtomicReference<Path?>, state: Live): JobState {
        // The last line bugreportz printed that wasn't BEGIN, PROGRESS, OK or FAIL: why it stopped, if it said.
        var said: String? = null
        val last = try {
            adb.shellStream(serial, "bugreportz -p")
                .bugreportzLines(onOther = { said = it })
                .onEach { line ->
                    if (line is BugreportzLine.Progress && line.total > 0) {
                        setState(serial, JobState.Collecting((line.done.toFloat() / line.total).coerceIn(0f, 1f)))
                    }
                }
                .firstOrNull { it is BugreportzLine.Ok || it is BugreportzLine.Fail }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return when (last) {
            is BugreportzLine.Ok -> try {
                state.phonePath = last.path
                pull(serial, name, last.path, moved, state)
            } finally {
                // The phone's copy is not needed once the pull ends (or is cancelled); a lost phone just fails the rm.
                // A pull that failed with the phone still there keeps it, so the report isn't lost. On quit,
                // shutdown() removes it instead (this may never run).
                if (!state.keepOnPhone && !shuttingDown) {
                    withContext(NonCancellable) {
                        withTimeoutOrNull(RM_TIMEOUT_MS) { runCatching { adb.shell(serial, "rm -f ${shellQuote(last.path)}") } }
                    }
                }
                if (!shuttingDown) state.phonePath = null
            }
            is BugreportzLine.Fail -> JobState.Failed("The phone couldn't make a bug report: ${last.reason}")
            // The stream ended without an answer: a lost phone, or bugreportz itself gave up.
            else -> if (stillConnected(serial)) {
                JobState.Failed("The phone couldn't make a bug report: ${said ?: "it stopped without saying why"}")
            } else {
                disconnected(name)
            }
        }
    }

    private fun taken(result: String, origin: ReportOrigin) =
        telemetry.track(TelemetryEvent.BugReportTaken(result, origin.name))

    private fun disconnected(name: String) = JobState.Failed("$name disconnected. The bug report stopped.")

    /** Whether adb still lists [serial] as ready (`adb get-state` answers `device`). */
    private suspend fun stillConnected(serial: String): Boolean = withTimeoutOrNull(GET_STATE_TIMEOUT_MS) {
        runCatching { adb.exec("-s", serial, "get-state") }
            .getOrNull()?.let { it.exitCode == 0 && it.stdout.trim() == "device" }
    } ?: false

    private suspend fun pull(serial: String, name: String, devicePath: String, moved: AtomicReference<Path?>, state: Live): JobState {
        setState(serial, JobState.Copying(null))
        val dir = saveDir.path
        var dest: Path? = null
        var output: Path? = null
        var started: Process? = null
        try {
            // NonCancellable: a cancel landing as the process starts must not lose it. The setup sits inside the
            // try because withContext throws a pending cancel as it returns, and the finally below must still kill
            // the process and delete the partial file.
            val setupFailure = withContext(NonCancellable + Dispatchers.IO) {
                runCatching {
                    Files.createDirectories(dir)
                    val zip = freeName(dir, safeZipName(devicePath, serial, LocalDateTime.now()))
                    check(zip.normalize().startsWith(dir.normalize())) { "Unsafe file name: ${zip.fileName}" }
                    dest = zip
                    val out = Files.createTempFile("adb-pull", ".txt")
                    output = out
                    state.part = partOf(zip)
                    started = adb.startProcess(out, "-s", serial, "pull", devicePath, partOf(zip).toString())
                    state.process = started
                }.exceptionOrNull()
            }
            val process = started
            currentCoroutineContext().ensureActive()
            if (setupFailure != null || process == null) return copyFailed(setupFailure)
            val zip = dest!!
            val part = partOf(zip)
            while (process.isAlive) {
                setState(serial, JobState.Copying(withContext(Dispatchers.IO) { runCatching { Files.size(part) }.getOrNull() }))
                delay(POLL_MS)
            }
            val exit = process.exitValue()
            if (exit != 0) {
                if (!stillConnected(serial)) return disconnected(name)
                val reason = withContext(Dispatchers.IO) { runCatching { Files.readString(output!!) }.getOrDefault("") }
                    .lines().lastOrNull { it.isNotBlank() }?.trim() ?: "adb exited with code $exit"
                state.keepOnPhone = true
                return JobState.Failed("Couldn't copy the bug report to this computer: ${sentence(reason)} The report is still on the phone.")
            }
            try {
                // Set first: the move can finish and its resume still throw for a cancel. freeName made [zip] new.
                moved.set(zip)
                withContext(Dispatchers.IO) { Files.move(part, zip, StandardCopyOption.ATOMIC_MOVE) }
            } catch (e: IOException) {
                return copyFailed(e)
            }
            setState(serial, JobState.Opening)
            return JobState.Done(zip)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                val process = started
                if (process != null && process.isAlive) {
                    process.destroyForcibly()
                    // Windows can't delete a file still open by the dying process.
                    runCatching { process.waitFor(2, TimeUnit.SECONDS) }
                }
                dest?.let { runCatching { Files.deleteIfExists(partOf(it)) } }
                output?.let { runCatching { Files.deleteIfExists(it) } }
                state.process = null
                state.part = null
            }
        }
    }

    /** [text] ending as a sentence, so another can follow it. */
    private fun sentence(text: String) = if (text.endsWith('.') || text.endsWith('!') || text.endsWith('?')) text else "$text."

    private fun copyFailed(e: Throwable?) =
        JobState.Failed("Couldn't copy the bug report to this computer: ${e?.message ?: e?.javaClass?.simpleName ?: "unknown error"}")

    private fun partOf(zip: Path): Path = zip.resolveSibling(zip.fileName.toString() + ".part")

    /** Updates the job on [serial], only while the calling job is still the one registered for it. */
    private suspend fun setState(serial: String, state: JobState) {
        val me = currentCoroutineContext()[Job]
        synchronized(lock) {
            if (running[serial] !== me) return
            _jobs.update { jobs -> jobs[serial]?.let { jobs + (serial to it.copy(state = state.notBehind(it.state))) } ?: jobs }
        }
    }

    /**
     * Collecting never moves back: the phone can raise its PROGRESS total mid-run (a Samsung went 5000 -> 7184), which
     * would drop the fraction. Each job keeps the most it has shown, so every bar, ring and tile only moves forward.
     */
    private fun JobState.notBehind(shown: JobState): JobState {
        if (this !is JobState.Collecting || shown !is JobState.Collecting) return this
        val before = shown.fraction ?: return this
        return if (fraction == null || fraction < before) shown else this
    }

    private companion object {
        const val POLL_MS = 250L
        const val RM_TIMEOUT_MS = 10_000L
        const val GET_STATE_TIMEOUT_MS = 5_000L

        /** How long [shutdown] waits for a killed pull to go, so its `.part` file can be deleted. */
        const val KILL_WAIT_MS = 500L

        /** How long [shutdown] tries to remove phone copies: quitting never waits on a phone for longer. */
        const val SHUTDOWN_RM_TIMEOUT_MS = 1_500L
    }
}

private val SAFE_NAME_CHAR = Regex("[A-Za-z0-9._ -]")
private val FALLBACK_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss")

/**
 * A file name for the zip from the phone's [devicePath], safe on every OS: the last segment after `/` or `\`, only
 * `[A-Za-z0-9._ -]` kept. Empty, `.` or `..` falls back to `bugreport-<serial>-<time>.zip`.
 */
internal fun safeZipName(devicePath: String, serial: String, now: LocalDateTime): String {
    fun clean(s: String) = s.filter { SAFE_NAME_CHAR.matches(it.toString()) }.trim()
    val name = clean(devicePath.substringAfterLast('/').substringAfterLast('\\'))
    if (name.isNotEmpty() && name != "." && name != "..") return name
    return "bugreport-${clean(serial).ifEmpty { "device" }}-${now.format(FALLBACK_TIME)}.zip"
}

/** [name] in [dir], or `name (2).zip`, `name (3).zip`... when taken. */
private fun freeName(dir: Path, name: String): Path {
    val first = dir.resolve(name)
    if (!Files.exists(first) && !Files.exists(dir.resolve("$name.part"))) return first
    val base = name.substringBeforeLast('.')
    val ext = name.substringAfterLast('.', missingDelimiterValue = "").let { if (it.isEmpty()) "" else ".$it" }
    return generateSequence(2) { it + 1 }
        .map { dir.resolve("$base ($it)$ext") }
        .first { !Files.exists(it) && !Files.exists(it.resolveSibling(it.fileName.toString() + ".part")) }
}
