package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.files.shellQuote
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

sealed interface JobState {
    /** `bugreportz` is running on the phone; [fraction] is null until it reports progress. */
    data class Collecting(val fraction: Float?) : JobState

    /** `adb pull` is copying the zip; [bytes] copied so far, null before the file appears. */
    data class Copying(val bytes: Long?) : JobState

    data object Opening : JobState

    data class Failed(val message: String) : JobState

    data class Done(val zip: Path) : JobState
}

data class BugReportJob(val serial: String, val deviceName: String, val state: JobState)

sealed interface StartResult {
    data object Started : StartResult

    data class Refused(val message: String) : StartResult
}

/**
 * Takes bug reports, at most one per device: `bugreportz -p` on the phone, then `adb pull` into [saveDir]. Jobs run
 * on the app scope, so they carry on whatever screen is shown. A job that ends is emitted on [finished] (Done or
 * Failed) and then leaves [jobs]; a cancelled one leaves [jobs] at once and is not emitted.
 */
class BugReportJobs(
    private val adb: AdbClient,
    private val scope: AppScope,
    private val saveDir: BugReportSaveDir,
) {
    private val lock = Any()
    private val running = mutableMapOf<String, Job>()

    private val _jobs = MutableStateFlow<Map<String, BugReportJob>>(emptyMap())
    val jobs: StateFlow<Map<String, BugReportJob>> = _jobs.asStateFlow()

    // A busy collector must not make a job drop its result, so the buffer holds a few.
    private val _finished = MutableSharedFlow<BugReportJob>(replay = 0, extraBufferCapacity = 16)
    val finished: SharedFlow<BugReportJob> = _finished.asSharedFlow()

    fun start(device: Device): StartResult {
        val name = deviceTitle(device)
        // bugreportz arrived in Android 7 (SDK 24). An unknown SDK is allowed.
        val sdk = device.info?.sdk
        if (sdk != null && sdk < MIN_SDK) return StartResult.Refused("Bug reports need Android 7 or newer.")
        val serial = device.serial
        synchronized(lock) {
            if (serial in running) return StartResult.Refused("A bug report is already running on $name")
            val job = scope.launch(start = CoroutineStart.LAZY) { run(serial, name) }
            running[serial] = job
            _jobs.update { it + (serial to BugReportJob(serial, name, JobState.Collecting(null))) }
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

    private suspend fun run(serial: String, name: String) {
        val end = capture(serial, name)
        val job = BugReportJob(serial, name, end)
        // A Done job shows Opening in [jobs] until it leaves; Done itself only goes to [finished].
        if (end !is JobState.Done) setState(serial, end)
        // A cancel that lands as the job ends must not report it.
        currentCoroutineContext().ensureActive()
        _finished.emit(job)
    }

    private suspend fun capture(serial: String, name: String): JobState {
        val last = try {
            adb.shellStream(serial, "bugreportz -p")
                .bugreportzLines()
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
                pull(serial, name, last.path)
            } finally {
                // The phone's copy is not needed once the pull ends (or is cancelled); a lost phone just fails the rm.
                withContext(NonCancellable) {
                    withTimeoutOrNull(RM_TIMEOUT_MS) { runCatching { adb.shell(serial, "rm -f ${shellQuote(last.path)}") } }
                }
            }
            is BugreportzLine.Fail -> JobState.Failed("The phone couldn't make a bug report: ${last.reason}")
            else -> disconnected(name)
        }
    }

    private fun disconnected(name: String) = JobState.Failed("$name disconnected. The bug report stopped.")

    /** Whether adb still lists [serial] as ready (`adb get-state` answers `device`). */
    private suspend fun stillConnected(serial: String): Boolean = withTimeoutOrNull(GET_STATE_TIMEOUT_MS) {
        runCatching { adb.exec("-s", serial, "get-state") }
            .getOrNull()?.let { it.exitCode == 0 && it.stdout.trim() == "device" }
    } ?: false

    private suspend fun pull(serial: String, name: String, devicePath: String): JobState {
        setState(serial, JobState.Copying(null))
        val dir = saveDir.path
        // NonCancellable: a cancel landing as the process starts must not lose it; the finally below kills it.
        val (dest, output, started) = withContext(NonCancellable + Dispatchers.IO) {
            val output = Files.createTempFile("adb-pull", ".txt")
            val dest = runCatching {
                Files.createDirectories(dir)
                freeName(dir, devicePath.substringAfterLast('/').ifBlank { "bugreport.zip" })
            }
            Triple(dest, output, dest.mapCatching { adb.startProcess(output, "-s", serial, "pull", devicePath, partOf(it).toString()) })
        }
        val process = started.getOrNull()
        try {
            currentCoroutineContext().ensureActive()
            if (process == null) {
                val e = started.exceptionOrNull()
                return JobState.Failed("Couldn't copy the bug report to this computer: ${e?.message ?: e?.javaClass?.simpleName}")
            }
            val zip = dest.getOrThrow()
            val part = partOf(zip)
            while (process.isAlive) {
                setState(serial, JobState.Copying(withContext(Dispatchers.IO) { runCatching { Files.size(part) }.getOrNull() }))
                delay(POLL_MS)
            }
            val exit = process.exitValue()
            if (exit != 0) {
                if (!stillConnected(serial)) return disconnected(name)
                val reason = withContext(Dispatchers.IO) { runCatching { Files.readString(output) }.getOrDefault("") }
                    .lines().lastOrNull { it.isNotBlank() }?.trim() ?: "adb exited with code $exit"
                return JobState.Failed("Couldn't copy the bug report to this computer: $reason")
            }
            withContext(Dispatchers.IO) { Files.move(part, zip, StandardCopyOption.ATOMIC_MOVE) }
            setState(serial, JobState.Opening)
            return JobState.Done(zip)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                if (process != null && process.isAlive) {
                    process.destroyForcibly()
                    // Windows can't delete a file still open by the dying process.
                    runCatching { process.waitFor(2, TimeUnit.SECONDS) }
                }
                dest.getOrNull()?.let { runCatching { Files.deleteIfExists(partOf(it)) } }
                runCatching { Files.deleteIfExists(output) }
            }
        }
    }

    private fun partOf(zip: Path): Path = zip.resolveSibling(zip.fileName.toString() + ".part")

    /** Updates the job on [serial], only while the calling job is still the one registered for it. */
    private suspend fun setState(serial: String, state: JobState) {
        val me = currentCoroutineContext()[Job]
        synchronized(lock) {
            if (running[serial] !== me) return
            _jobs.update { jobs -> jobs[serial]?.let { jobs + (serial to it.copy(state = state)) } ?: jobs }
        }
    }

    private companion object {
        const val MIN_SDK = 24
        const val POLL_MS = 250L
        const val RM_TIMEOUT_MS = 10_000L
        const val GET_STATE_TIMEOUT_MS = 5_000L
    }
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
