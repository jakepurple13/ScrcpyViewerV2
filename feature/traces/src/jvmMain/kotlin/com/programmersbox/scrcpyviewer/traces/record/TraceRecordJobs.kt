package com.programmersbox.scrcpyviewer.traces.record

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.files.shellQuote
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.TracesDir
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

sealed interface RecordState {
    /** `perfetto` runs on the phone. [bufferFraction] is null when the phone's buffer use isn't read (always, for now). */
    data class Recording(val elapsedMs: Long, val totalMs: Long, val bufferFraction: Float?) : RecordState

    /** `adb pull` copies the trace; [bytes] so far (null before the file appears) of [total] (null when unknown). */
    data class Copying(val bytes: Long?, val total: Long?) : RecordState

    data object Opening : RecordState

    data class Failed(val message: String) : RecordState

    /**
     * The trace is saved as [file]. [incomplete] when `perfetto` hadn't finished writing it within the stop wait (it
     * was still running, or its file still growing): the file was copied anyway and may be cut short.
     */
    data class Done(val file: Path, val incomplete: Boolean = false) : RecordState
}

data class TraceRecordJob(
    val serial: String,
    val deviceName: String,
    val options: TraceRecordOptions,
    val state: RecordState,
    /** When the job started (the jobs' clock, epoch millis); set once. */
    val startedAtMillis: Long,
)

/** Why a phone older than Android 9 can't record a trace: the refusal, and the reason shown in the dialog. */
const val TRACE_RECORD_SDK_REASON = "Recording a trace needs Android 9 or newer."

/**
 * Where the phone keeps a job's config while `perfetto` reads it over stdin: one file per job
 * (`scrcpy-vwr-trace-<start millis>.pbtx`), so a job still cleaning up never removes the next one's.
 */
const val TRACE_CONFIG_PHONE_DIR = "/data/local/tmp"

/** The config file of the job started at [startedAtMillis]. */
fun traceConfigPhonePath(startedAtMillis: Long) = "$TRACE_CONFIG_PHONE_DIR/scrcpy-vwr-trace-$startedAtMillis.pbtx"

/** The folder `perfetto` may write traces into; the app's own files there start with [TRACE_PHONE_PREFIX]. */
const val TRACE_PHONE_DIR = "/data/misc/perfetto-traces"
const val TRACE_PHONE_PREFIX = "scrcpy-vwr-"

/**
 * Records Perfetto traces, at most one per phone: pushes the config, runs `perfetto --background` over stdin, polls it,
 * then pulls the trace into [dir] with a sidecar ([TraceSidecar]) and removes the phone's files. Jobs run on the app
 * scope, so they carry on whatever window is shown. A job that ends is emitted on [finished] (Done or Failed) and then
 * leaves [jobs]; a cancelled one leaves [jobs] at once and is not emitted. Modelled on `BugReportJobs`.
 *
 * Each job's `perfetto` pid is kept in [AppSettings] (`tracePids`) until its phone is cleaned, so a phone that went
 * away mid-trace, or an app that was killed, gets its `perfetto` stopped and its `scrcpy-vwr-` files removed by
 * [cleanLeftovers] later. Only files with the `scrcpy-vwr-` prefix are ever removed.
 */
class TraceRecordJobs(
    private val adb: AdbClient,
    /** The phone's apps, for cold start: the launchable list, force stop and launch. */
    private val apps: (serial: String) -> DeviceApps,
    private val scope: AppScope,
    private val dir: TracesDir,
    private val settings: AppSettings,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    sealed interface StartResult {
        data object Started : StartResult

        data class Refused(val message: String) : StartResult
    }

    private val lock = Any()
    private val running = mutableMapOf<String, Job>()

    // By job, not serial: a cancelled job may still be cleaning up when the next one on its phone starts.
    private val live = ConcurrentHashMap<Job, Live>()

    // Leftover cleans in flight, by serial: a job started meanwhile waits for its phone's clean before touching it.
    private val cleaning = mutableMapOf<String, Deferred<Unit>>()

    @Volatile
    private var shuttingDown = false

    private val _jobs = MutableStateFlow<Map<String, TraceRecordJob>>(emptyMap())
    val jobs: StateFlow<Map<String, TraceRecordJob>> = _jobs.asStateFlow()

    // A busy collector must not make a job drop its result, so the buffer holds a few.
    private val _finished = MutableSharedFlow<TraceRecordJob>(replay = 0, extraBufferCapacity = 16)
    val finished: SharedFlow<TraceRecordJob> = _finished.asSharedFlow()

    /**
     * Starts recording on [device]. [enableTraced] turns on `traced` first on Android 9, where it may be off (the
     * dialog asks). A phone older than Android 9, or one already recording, is refused.
     */
    fun start(device: Device, options: TraceRecordOptions, enableTraced: Boolean = false): StartResult {
        val name = deviceTitle(device)
        val sdk = device.info?.sdk
        if (sdk != null && sdk < TRACE_RECORD_MIN_SDK) return StartResult.Refused(TRACE_RECORD_SDK_REASON)
        val serial = device.serial
        synchronized(lock) {
            if (shuttingDown) return StartResult.Refused("The app is quitting.")
            if (serial in running) return StartResult.Refused("A trace is already recording on $name.")
            val startedAt = clock()
            val clean = cleaning[serial]
            val job = scope.launch(start = CoroutineStart.LAZY) { run(serial, name, options, sdk, enableTraced, startedAt, clean) }
            running[serial] = job
            live[job] = Live(serial)
            _jobs.update {
                it + (serial to TraceRecordJob(serial, name, options, RecordState.Recording(0, totalMs(options), null), startedAt))
            }
            job.invokeOnCompletion {
                synchronized(lock) {
                    live.remove(job)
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

    /** [serial]'s launchable apps, for the record dialog's app picker. Throws when the phone can't list them. */
    suspend fun listApps(serial: String): List<DeviceApp> = apps(serial).list()

    /**
     * Stop now: ends the recording on [serial] with `kill -TERM` and keeps what was recorded. Pressed before `perfetto`
     * has given its pid, the stop is sent as soon as it does. Only the first call sends anything.
     */
    fun stop(serial: String) {
        synchronized(lock) { running[serial]?.let { live[it] } }?.stopRequested?.complete(Unit)
    }

    /** Discards the job on [serial]: stops `perfetto`, kills a running pull, deletes everything here and on the phone. */
    fun cancel(serial: String) {
        synchronized(lock) {
            running.remove(serial)?.cancel()
            _jobs.update { it - serial }
        }
    }

    /**
     * Stops a `perfetto` the app started on [serial] earlier (its pid kept in settings, checked to still be `perfetto`)
     * and removes the app's `scrcpy-vwr-` files there. Does nothing while a job records on [serial] (or another clean
     * runs there); a phone that doesn't answer keeps its leftovers for next time. A job started on [serial] while this
     * runs waits for it before touching the phone, so this never removes that job's files or stops its `perfetto`.
     */
    suspend fun cleanLeftovers(serial: String) {
        val done = CompletableDeferred<Unit>()
        synchronized(lock) {
            if (serial in running || serial in cleaning) return
            cleaning[serial] = done
        }
        try {
            withTimeoutOrNull(RM_TIMEOUT_MS) { cleanPhone(serial) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            synchronized(lock) { if (cleaning[serial] === done) cleaning.remove(serial) }
            done.complete(Unit)
        }
    }

    /**
     * The app is quitting: stops every job at once, on the calling thread (the app ends through `System.exit`, so no
     * job's `finally` runs). Each pull is killed and its `.part` deleted; each phone's `perfetto` is stopped and its
     * `scrcpy-vwr-` files removed best effort, all in parallel and cut off after [SHUTDOWN_RM_TIMEOUT_MS]. A pid whose
     * phone didn't answer stays in settings for [cleanLeftovers]. Jobs stopped here are not reported on [finished].
     * Only the first call does anything.
     */
    fun shutdown() {
        val stopping = synchronized(lock) {
            if (shuttingDown) return
            shuttingDown = true
            val snapshot = live.values.toList()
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
        val onPhone = stopping.filter { it.tracePath != null }
        if (onPhone.isEmpty()) return
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(SHUTDOWN_RM_TIMEOUT_MS) {
                onPhone.map { job ->
                    async {
                        runCatching {
                            val pid = job.pid
                            adb.shell(job.serial, discardCommand(pid.takeIf { !job.ended }, job.tracePath!!, job.configPath!!))
                            if (pid != null) clearPid(job.serial, pid)
                        }
                    }
                }.awaitAll()
            }
        }
    }

    /** Runs [shutdown] when the JVM ends another way (SIGTERM, logout). */
    fun installShutdownHook() {
        Runtime.getRuntime().addShutdownHook(Thread(::shutdown, "trace-record-cleanup"))
    }

    /** What [stop] and [shutdown] reach of one running job; written by the job as it goes. */
    private class Live(val serial: String) {
        val stopRequested = CompletableDeferred<Unit>()

        /** The phone's `perfetto`, once it printed its pid. */
        @Volatile var pid: Int? = null

        /** `perfetto` was seen gone, so its pid is never signalled again. */
        @Volatile var ended = false

        /** The phone's trace file, once the job may have touched the phone. */
        @Volatile var tracePath: String? = null

        /** The phone's config file; set with [tracePath]. */
        @Volatile var configPath: String? = null

        @Volatile var process: Process? = null

        @Volatile var part: Path? = null
    }

    private suspend fun run(
        serial: String,
        name: String,
        options: TraceRecordOptions,
        sdk: Int?,
        enableTraced: Boolean,
        startedAt: Long,
        clean: Deferred<Unit>?,
    ) {
        // The trace once it is (being) moved into the folder: a cancel from then on deletes it and its sidecar.
        val moved = AtomicReference<Path?>(null)
        val me = currentCoroutineContext()[Job]!!
        val state = live[me] ?: return
        val end = try {
            record(serial, name, options, sdk, enableTraced, startedAt, state, moved, clean).also {
                // A Done job shows Opening in [jobs] until it leaves; Done itself only goes to [finished].
                if (it !is RecordState.Done) setState(serial, it)
                currentCoroutineContext().ensureActive()
            }
        } catch (e: CancellationException) {
            // A quit keeps a trace that is already whole in the folder.
            if (!shuttingDown) {
                moved.get()?.let { file ->
                    withContext(NonCancellable + Dispatchers.IO) {
                        runCatching { Files.deleteIfExists(file) }
                        runCatching { Files.deleteIfExists(sidecarPath(file)) }
                    }
                }
            }
            throw e
        }
        _finished.emit(TraceRecordJob(serial, name, options, end, startedAt))
    }

    private suspend fun record(
        serial: String,
        name: String,
        options: TraceRecordOptions,
        knownSdk: Int?,
        enableTraced: Boolean,
        startedAt: Long,
        state: Live,
        moved: AtomicReference<Path?>,
        clean: Deferred<Unit>?,
    ): RecordState {
        val app = options.app?.takeIf { it.isNotBlank() }
        val coldApp = app?.takeIf { options.coldStart }
        // Before anything touches the phone: an app with no launcher activity can't be cold started.
        if (coldApp != null) {
            val listed = try {
                apps(serial).list()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // Unknown: the launch below still catches it.
            }
            if (listed != null && listed.none { it.packageName == coldApp }) return cantLaunch(coldApp)
        }
        val tracePath = "$TRACE_PHONE_DIR/$TRACE_PHONE_PREFIX$startedAt.perfetto-trace"
        val configPath = traceConfigPhonePath(startedAt)
        state.configPath = configPath
        state.tracePath = tracePath
        try {
            return try {
                recordOnPhone(serial, name, options, knownSdk, enableTraced, startedAt, state, moved, coldApp, tracePath, configPath, clean)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!stillConnected(serial)) disconnected(name) else RecordState.Failed("The trace stopped: ${e.message ?: e.javaClass.simpleName}")
            }
        } finally {
            // On quit, shutdown() cleans the phone instead (this may never run).
            if (!shuttingDown) {
                withContext(NonCancellable) {
                    withTimeoutOrNull(RM_TIMEOUT_MS) {
                        runCatching {
                            val pid = state.pid
                            adb.shell(serial, discardCommand(pid.takeIf { !state.ended }, tracePath, configPath))
                            if (pid != null) clearPid(serial, pid)
                        }
                    }
                }
            }
        }
    }

    private suspend fun recordOnPhone(
        serial: String,
        name: String,
        options: TraceRecordOptions,
        knownSdk: Int?,
        enableTraced: Boolean,
        startedAt: Long,
        state: Live,
        moved: AtomicReference<Path?>,
        coldApp: String?,
        tracePath: String,
        configPath: String,
        clean: Deferred<Unit>?,
    ): RecordState {
        // A leftover clean still running on this phone would remove this job's files: it ends first (it is bounded).
        if (clean != null) withTimeoutOrNull(RM_TIMEOUT_MS + GET_STATE_TIMEOUT_MS) { clean.await() }
        cleanPhone(serial)
        val sdk = knownSdk ?: adb.shell(serial, "getprop ro.build.version.sdk").trim().toIntOrNull()
            ?: return if (stillConnected(serial)) RecordState.Failed("Couldn't read the phone's Android version.") else disconnected(name)
        if (sdk < TRACE_RECORD_MIN_SDK) return RecordState.Failed(TRACE_RECORD_SDK_REASON)
        if (sdk == TRACE_RECORD_MIN_SDK && enableTraced) adb.shell(serial, "setprop persist.traced.enable 1")
        if (coldApp != null) {
            try {
                apps(serial).forceStop(coldApp)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not running, or not stoppable: the launch below still starts it.
            }
        }
        pushConfig(serial, buildTraceConfig(options, sdk), configPath)?.let { reason ->
            return if (stillConnected(serial)) RecordState.Failed("Couldn't send the trace settings to the phone: $reason") else disconnected(name)
        }
        // NonCancellable: a cancel or quit landing while perfetto starts must still learn its pid, so it can be
        // stopped. The pid goes into settings before anything else can throw.
        val lines = withContext(NonCancellable) {
            val out = adb.shell(serial, "cat ${shellQuote(configPath)} | perfetto --txt -c - -o ${shellQuote(tracePath)} --background")
            val lines = out.lines().map { it.replace(ANSI_COLOR, "").trim() }.filter { it.isNotEmpty() }
            lines.lastOrNull { line -> line.all { it.isDigit() } }?.toIntOrNull()?.let { pid ->
                state.pid = pid
                settings.update { it.copy(tracePids = it.tracePids + (serial to pid)) }
            }
            lines
        }
        // What perfetto said besides its pid (a config warning, traced not running): shown if the trace comes out empty.
        val startError = lines.firstOrNull { line -> !line.all { it.isDigit() } }
        val pid = state.pid ?: return RecordState.Failed("The phone couldn't start the trace: ${lines.lastOrNull() ?: "perfetto said nothing"}")
        currentCoroutineContext().ensureActive()
        val recStart = clock()
        val total = totalMs(options)
        if (coldApp != null && !state.stopRequested.isCompleted) {
            try {
                apps(serial).launch(coldApp)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return if (stillConnected(serial)) cantLaunch(coldApp) else disconnected(name)
            }
        }
        var termAt: Long? = null
        var endedAt = recStart
        // A single missed get-state is a busy adb server, not a lost phone: two in a row end the recording.
        var missed = 0
        // Once perfetto is gone: when it went (or was stopped), and the last size read of its file.
        var finishingSince: Long? = null
        var lastSize: Long? = null
        var sizeReads = 0
        var incomplete = false
        while (true) {
            if (termAt == null && !state.ended) withTimeoutOrNull(POLL_MS) { state.stopRequested.await() } else delay(POLL_MS)
            if (!stillConnected(serial)) {
                if (++missed >= DISCONNECT_MISSES) return disconnected(name)
                continue
            }
            missed = 0
            val now = clock()
            if (!state.ended) {
                endedAt = now
                if (termAt == null && (state.stopRequested.isCompleted || now - recStart >= total)) {
                    termAt = now
                    adb.shell(serial, "kill -TERM ${shellQuote(pid.toString())}")
                }
                val alive = adb.shell(serial, "${isPerfetto(pid)}; echo $?").lines().lastOrNull { it.isNotBlank() }?.trim() == "0"
                if (alive) {
                    // perfetto still flushing long after the stop: copy what it wrote, marked; the cleanup stops it.
                    if (termAt != null && now - termAt > STOP_WAIT_MS) {
                        incomplete = true
                        break
                    }
                    setState(serial, RecordState.Recording((now - recStart).coerceIn(0, total), total, null))
                    continue
                }
                state.ended = true
                finishingSince = termAt ?: now
            }
            // perfetto is gone, but its last writes may still be landing: copy once two size reads in a row agree.
            val size = adb.shell(serial, "stat -c %s ${shellQuote(tracePath)}").trim().toLongOrNull()
            if (sizeReads > 0 && size == lastSize) break
            lastSize = size
            sizeReads++
            if (now - finishingSince!! > STOP_WAIT_MS) {
                incomplete = true
                break
            }
        }
        val recordedSeconds = (((endedAt - recStart).coerceIn(0, total) + 500) / 1000).toInt().coerceAtLeast(1)
        // The enum name, not the label: the list maps it to today's label.
        val sidecar = TraceSidecar(name, options.preset.name, recordedSeconds, options.app?.takeIf { it.isNotBlank() }, incomplete)
        return pull(serial, name, tracePath, startedAt, sidecar, moved, state, startError)
    }

    /** Pushes [config] to [phonePath]; null when it worked, else why not. */
    private suspend fun pushConfig(serial: String, config: String, phonePath: String): String? {
        val local = withContext(Dispatchers.IO) { Files.createTempFile("scrcpy-vwr-trace", ".pbtx").also { Files.writeString(it, config) } }
        try {
            val result = withTimeoutOrNull(PUSH_TIMEOUT_MS) { adb.exec("-s", serial, "push", local.toString(), phonePath) }
                ?: return "adb push timed out"
            if (result.exitCode != 0) {
                return (result.stderr + result.stdout).lines().lastOrNull { it.isNotBlank() }?.trim() ?: "adb exited with code ${result.exitCode}"
            }
            return null
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { Files.deleteIfExists(local) } }
        }
    }

    /** Stops the `perfetto` kept in settings for [serial] (if it still is one) and removes the app's phone files. */
    private suspend fun cleanPhone(serial: String) {
        val pid = settings.settings.value.tracePids[serial]
        // Only the quoted prefix is literal; the trailing glob stays outside the quotes.
        val traces = shellQuote("$TRACE_PHONE_DIR/$TRACE_PHONE_PREFIX") + "*"
        val configs = shellQuote("$TRACE_CONFIG_PHONE_DIR/$TRACE_PHONE_PREFIX") + "*.pbtx"
        adb.shell(serial, "${stopIfPerfetto(pid)}rm -f $traces $configs")
        if (pid != null) clearPid(serial, pid)
    }

    /** Stops [pid] (when still running) and removes [tracePath] and [configPath]. */
    private fun discardCommand(pid: Int?, tracePath: String, configPath: String): String =
        "${stopIfPerfetto(pid)}rm -f ${shellQuote(tracePath)} ${shellQuote(configPath)}"

    /**
     * Whether [pid] is still the app's `perfetto` (exit status 0), read from `/proc`: its command line holds the
     * `scrcpy-vwr-` output path, so another `perfetto` (Android Studio's profiler) that reused the pid is never
     * signalled. Not `kill -0`: SELinux lets the shell send `perfetto` a TERM but denies signal 0 and KILL (seen on a
     * Galaxy A15, Android 16).
     */
    private fun isPerfetto(pid: Int) = "grep -q $TRACE_PHONE_PREFIX ${shellQuote("/proc/$pid/cmdline")} 2>/dev/null"

    /** TERM to [pid] when it is still a `perfetto`, as a command prefix; empty without a pid. TERM is all shell may send. */
    private fun stopIfPerfetto(pid: Int?) = pid?.let { "${isPerfetto(it)} && kill -TERM ${shellQuote(it.toString())}; " } ?: ""

    private fun clearPid(serial: String, pid: Int) = settings.update {
        if (it.tracePids[serial] == pid) it.copy(tracePids = it.tracePids - serial) else it
    }

    private suspend fun pull(
        serial: String,
        name: String,
        devicePath: String,
        startedAt: Long,
        sidecar: TraceSidecar,
        moved: AtomicReference<Path?>,
        state: Live,
        startError: String?,
    ): RecordState {
        setState(serial, RecordState.Copying(null, null))
        val total = adb.shell(serial, "stat -c %s ${shellQuote(devicePath)}").trim().toLongOrNull()
        // perfetto creates its output file before it talks to traced, so a trace that never ran is an empty file.
        if (total == 0L) return emptyTrace(startError)
        setState(serial, RecordState.Copying(null, total))
        val folder = dir.path
        var dest: Path? = null
        var output: Path? = null
        var started: Process? = null
        try {
            // NonCancellable: a cancel landing as the process starts must not lose it; the finally still cleans up.
            val setupFailure = withContext(NonCancellable + Dispatchers.IO) {
                runCatching {
                    Files.createDirectories(folder)
                    val file = freeName(folder, traceFileName(startedAt, sidecar.device))
                    check(file.normalize().startsWith(folder.normalize())) { "Unsafe file name: ${file.fileName}" }
                    dest = file
                    val out = Files.createTempFile("adb-pull", ".txt")
                    output = out
                    state.part = partOf(file)
                    started = adb.startProcess(out, "-s", serial, "pull", devicePath, partOf(file).toString())
                    state.process = started
                }.exceptionOrNull()
            }
            val process = started
            currentCoroutineContext().ensureActive()
            if (setupFailure != null || process == null) return copyFailed(setupFailure?.message ?: setupFailure?.javaClass?.simpleName)
            val file = dest!!
            val part = partOf(file)
            while (process.isAlive) {
                setState(serial, RecordState.Copying(withContext(Dispatchers.IO) { runCatching { Files.size(part) }.getOrNull() }, total))
                delay(POLL_MS)
            }
            val exit = process.exitValue()
            if (exit != 0) {
                if (!stillConnected(serial)) return disconnected(name)
                val reason = withContext(Dispatchers.IO) { runCatching { Files.readString(output!!) }.getOrDefault("") }
                    .lines().lastOrNull { it.isNotBlank() }?.trim() ?: "adb exited with code $exit"
                return copyFailed(reason)
            }
            // stat may not have answered: check what arrived. The finally deletes the empty .part.
            if (withContext(Dispatchers.IO) { runCatching { Files.size(part) }.getOrDefault(0L) } == 0L) return emptyTrace(startError)
            try {
                // Set first: the move can finish and its resume still throw for a cancel.
                moved.set(file)
                withContext(Dispatchers.IO) {
                    Files.move(part, file, StandardCopyOption.ATOMIC_MOVE)
                    // The list falls back to the file name without it, so a failed write doesn't lose the trace.
                    runCatching { writeSidecar(file, sidecar) }
                }
            } catch (e: IOException) {
                return copyFailed(e.message ?: e.javaClass.simpleName)
            }
            setState(serial, RecordState.Opening)
            return RecordState.Done(file, sidecar.incomplete)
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

    private fun copyFailed(reason: String?) =
        RecordState.Failed("Couldn't copy the trace to this computer: ${reason ?: "unknown error"}")

    /** perfetto ran but recorded nothing (traced off, a config it rejected, or it died at once). Nothing is kept. */
    private fun emptyTrace(startError: String?) = RecordState.Failed(
        "The phone wrote an empty trace. Tracing may be off on this phone; try again." +
            (startError?.let { " perfetto said: $it" } ?: ""),
    )

    private fun cantLaunch(app: String) = RecordState.Failed("$app can't be launched.")

    private fun disconnected(name: String) = RecordState.Failed("$name disconnected. The trace stopped.")

    private fun partOf(file: Path): Path = file.resolveSibling(file.fileName.toString() + ".part")

    /** Whether adb still lists [serial] as ready (`adb get-state` answers `device`). */
    private suspend fun stillConnected(serial: String): Boolean = withTimeoutOrNull(GET_STATE_TIMEOUT_MS) {
        try {
            adb.exec("-s", serial, "get-state").let { it.exitCode == 0 && it.stdout.trim() == "device" }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    } ?: false

    /** Updates the job on [serial], only while the calling job is still the one registered for it. */
    private suspend fun setState(serial: String, state: RecordState) {
        val me = currentCoroutineContext()[Job]
        synchronized(lock) {
            if (running[serial] !== me) return
            _jobs.update { jobs -> jobs[serial]?.let { jobs + (serial to it.copy(state = state)) } ?: jobs }
        }
    }

    private companion object {
        const val POLL_MS = 250L

        /** Missed `get-state` answers in a row that mean the phone is gone. */
        const val DISCONNECT_MISSES = 2

        /** perfetto colours its messages on a terminal; the codes are dropped from what is shown. */
        val ANSI_COLOR = Regex("\u001B\\[[0-9;]*m")
        const val RM_TIMEOUT_MS = 10_000L
        const val GET_STATE_TIMEOUT_MS = 5_000L
        const val PUSH_TIMEOUT_MS = 30_000L

        /**
         * How long a stopped `perfetto` may take to exit and its file to stop growing before what it wrote is copied
         * anyway, marked as possibly incomplete.
         */
        const val STOP_WAIT_MS = 30_000L

        /** How long [shutdown] waits for a killed pull to go, so its `.part` file can be deleted. */
        const val KILL_WAIT_MS = 500L

        /** How long [shutdown] tries to clean phones: quitting never waits on a phone for longer. */
        const val SHUTDOWN_RM_TIMEOUT_MS = 1_500L
    }
}

/** The whole recording time of [options] in ms: its length, or the "Until I stop" ceiling. */
internal fun totalMs(options: TraceRecordOptions): Long = (options.length.seconds ?: UNTIL_STOP_CEILING_SECONDS) * 1000L

private val FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
private val UNSAFE_RUN = Regex("[^A-Za-z0-9._-]+")

/**
 * `<yyyy-MM-dd_HH-mm-ss>_<device>.perfetto-trace`, safe on every OS: each run of characters outside `[A-Za-z0-9._-]`
 * in [device] becomes one `-`, leading and trailing `-` and `.` go, and an empty name becomes `phone`.
 */
internal fun traceFileName(startedAtMillis: Long, device: String): String {
    val time = LocalDateTime.ofInstant(Instant.ofEpochMilli(startedAtMillis), ZoneId.systemDefault()).format(FILE_TIME)
    val safe = device.replace(UNSAFE_RUN, "-").trim('-', '.').ifEmpty { "phone" }
    return "${time}_$safe.perfetto-trace"
}

/** [name] in [dir], or `name-2.perfetto-trace`, `name-3...` when taken (by a file, its `.part` or its sidecar). */
private fun freeName(dir: Path, name: String): Path {
    fun free(p: Path) = listOf(p, p.resolveSibling(p.fileName.toString() + ".part"), sidecarPath(p)).none { Files.exists(it) }
    val first = dir.resolve(name)
    if (free(first)) return first
    val base = name.removeSuffix(".perfetto-trace")
    return generateSequence(2) { it + 1 }.map { dir.resolve("$base-$it.perfetto-trace") }.first(::free)
}
