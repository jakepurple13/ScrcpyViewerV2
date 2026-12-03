package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolPlatform
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.nio.file.Path

/** Where a report window's built-in trace is. The card under [trace]'s card shows it, with the tool's state. */
sealed interface InAppPhase {
    val trace: TraceFile?

    data object Idle : InAppPhase {
        override val trace: TraceFile? = null
    }

    /**
     * "Open here" was pressed and the trace processor isn't ready: the card asks, or follows the download. [asked] is
     * true once the user asked for the download (or joined one already running), so a failure shows its error card;
     * [startedHere] when this window started it (a joined one says "started in another window").
     */
    data class Waiting(override val trace: TraceFile, val asked: Boolean, val startedHere: Boolean) : InAppPhase

    /** The processor is loading the trace; [loadedBytes] as its progress lines tell, null before the first. */
    data class Reading(override val trace: TraceFile, val loadedBytes: Long?) : InAppPhase

    data class Ready(
        override val trace: TraceFile,
        val version: String,
        val summary: TraceSummary,
        val timeline: TraceTimeline,
        val downloadedHere: Boolean,
    ) : InAppPhase

    data class ReadFailed(override val trace: TraceFile, val message: String) : InAppPhase
}

/** Starts a processor for a trace: binary, the trace's real path, and a callback for its progress lines. */
typealias TraceSessionStarter = suspend (binary: Path, trace: Path, onProgress: (String) -> Unit) -> TraceQueries

/** The toast after Cancel. */
const val DownloadCanceledText = "Download canceled. Nothing was saved."

/**
 * A report window's built-in trace: asks for, follows and joins the app-wide [tool] download, then runs one processor
 * session for the trace that asked ([extract] copies it out of the report). One session per window: opening another
 * trace closes the previous one. [close] cancels a session still starting and stops a running one off the caller's
 * thread.
 */
class InAppTrace(
    private val tool: TraceTool,
    parentScope: CoroutineScope,
    private val extract: suspend (String) -> Path,
    private val startSession: TraceSessionStarter = { binary, trace, onProgress -> TraceProcessorSession.start(binary, trace, onProgress) },
    private val closeOffThread: (AutoCloseable) -> Unit = { c -> closer.launch { runCatching { c.close() } } },
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val lock = Any()
    private var closed = false
    private var session: TraceQueries? = null
    private var sessionJob: Job? = null

    private val _phase = MutableStateFlow<InAppPhase>(InAppPhase.Idle)
    val phase: StateFlow<InAppPhase> = _phase.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** One-off messages for the window's toast ("Download canceled…"). */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    /** What the card shows. */
    val card: StateFlow<ToolCardView?> = combine(_phase, tool.state, tool.scanned) { p, s, scanned -> cardView(p, s, scanned, tool) }
        .stateIn(scope, SharingStarted.Eagerly, cardView(_phase.value, tool.state.value, tool.scanned.value, tool))

    /** The sidebar ring on Trace: the download's progress while this window follows one, else null. */
    val downloadProgress: StateFlow<Float?> = combine(_phase, tool.state) { p, s ->
        if (p !is InAppPhase.Waiting) return@combine null
        when (s) {
            is ToolState.Downloading -> if (s.total > 0) (s.bytes.toFloat() / s.total).coerceIn(0f, 1f) else 0f
            ToolState.Verifying -> 1f
            else -> null
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        // Whenever the tool turns ready (scan, this window's download or another's) a waiting trace opens.
        scope.launch {
            combine(_phase, tool.state, tool.scanned) { p, s, scanned -> Triple(p, s, scanned) }.collect { (p, s, scanned) ->
                if (p is InAppPhase.Waiting && scanned && s is ToolState.Ready) open(p.trace, s.path, p.asked && p.startedHere)
            }
        }
    }

    /** "Open here" on [trace]: straight to reading when the tool is ready, else the card asks (or joins a download). */
    fun openHere(trace: TraceFile) {
        synchronized(lock) {
            if (closed) return
            val p = _phase.value
            if (p.trace == trace && (p is InAppPhase.Waiting || p is InAppPhase.Reading || p is InAppPhase.Ready)) return
        }
        stopSession()
        _phase.value = InAppPhase.Waiting(trace, asked = tool.state.value.isRunning, startedHere = false)
    }

    /** Download and open, Try again, Update and open: downloads the pinned build, or joins the running download. */
    fun download() {
        val p = _phase.value as? InAppPhase.Waiting ?: return
        val joined = tool.state.value.isRunning
        _phase.value = p.copy(asked = true, startedHere = !joined)
        scope.launch { tool.download() }
    }

    /** Cancel: stops the download (every window's) and goes back to asking. */
    fun cancel() {
        val p = _phase.value as? InAppPhase.Waiting ?: return
        tool.cancel()
        _phase.value = p.copy(asked = false, startedHere = false)
        _notices.tryEmit(DownloadCanceledText)
    }

    /** Back from a download error to the ask card; from a read error, the card closes. */
    fun back() {
        when (val p = _phase.value) {
            is InAppPhase.Waiting -> _phase.value = p.copy(asked = false, startedHere = false)
            is InAppPhase.ReadFailed -> _phase.value = InAppPhase.Idle
            else -> Unit
        }
    }

    /** Opens the trace with the older processor that is installed, instead of updating. */
    fun keepInstalled() {
        val p = _phase.value as? InAppPhase.Waiting ?: return
        val update = tool.state.value as? ToolState.UpdateAvailable ?: return
        open(p.trace, update.installed.path, downloadedHere = false)
    }

    /** Try again after the trace couldn't be read. */
    fun retryRead() {
        val p = _phase.value as? InAppPhase.ReadFailed ?: return
        _phase.value = InAppPhase.Waiting(p.trace, asked = false, startedHere = false)
    }

    /** Closes the card (and its session): "Open in Perfetto UI instead". */
    fun dismiss() {
        stopSession()
        _phase.value = InAppPhase.Idle
    }

    private fun open(trace: TraceFile, binary: Path, downloadedHere: Boolean) {
        synchronized(lock) {
            if (closed) return
        }
        stopSession()
        _phase.value = InAppPhase.Reading(trace, null)
        // Lazy, so it is the current job before its first line runs.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val me = currentCoroutineContext()[Job]
            val next = try {
                load(trace, binary, downloadedHere)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A processor that started but couldn't answer stops too.
                synchronized(lock) { session.takeIf { sessionJob === me }.also { if (it != null) session = null } }
                    ?.let(closeOffThread)
                InAppPhase.ReadFailed(trace, e.message ?: e.toString())
            }
            synchronized(lock) { if (sessionJob === me) _phase.value = next }
        }
        synchronized(lock) { sessionJob = job }
        job.start()
    }

    private suspend fun load(trace: TraceFile, binary: Path, downloadedHere: Boolean): InAppPhase {
        val path = try {
            extract(trace.entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return InAppPhase.ReadFailed(trace, "Couldn't copy ${trace.name} out of the report: ${e.message}")
        }
        val started = startSession(binary, path.toRealPath()) { line ->
            val loaded = loadedBytes(line) ?: return@startSession
            _phase.update { if (it is InAppPhase.Reading && it.trace == trace) it.copy(loadedBytes = loaded) else it }
        }
        val me = currentCoroutineContext()[Job]
        // Kept only by the job still current: one superseded or closed while it started stops its processor.
        val kept = synchronized(lock) {
            (!closed && me?.isActive == true && sessionJob === me).also { if (it) session = started }
        }
        if (!kept) {
            closeOffThread(started)
            throw CancellationException("Trace closed while it opened")
        }
        val timeline = TraceTimeline(started::query)
        val summary = coroutineScope {
            val bounds = async { timeline.bounds() }
            val cpus = async { timeline.cpus() }
            val tracks = async { timeline.tracks() }
            val t = tracks.await()
            TraceSummary(
                durationNs = bounds.await().let { it.end - it.start },
                cpus = cpus.await().size,
                threads = t.size,
                processes = t.mapNotNull { it.upid }.distinct().size,
            )
        }
        return InAppPhase.Ready(trace, started.version ?: tool.build?.version.orEmpty(), summary, timeline, downloadedHere)
    }

    /** Cancels a session still starting ([cancel]) and closes the running one, off this thread. */
    private fun stopSession(cancel: Boolean = true) {
        val (job, s) = synchronized(lock) {
            val pair = sessionJob to session
            if (cancel) sessionJob = null
            session = null
            pair
        }
        if (cancel) job?.cancel()
        s?.let(closeOffThread)
    }

    /** Cancels a starting session and stops the running one off the caller's thread; nothing opens afterwards. */
    fun close() {
        synchronized(lock) { closed = true }
        stopSession()
        scope.coroutineContext[Job]?.cancel()
    }

    private companion object {
        /** Closes sessions (blocking up to 3 s each) away from the window's thread. */
        val closer = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

private val ToolState.isRunning get() = this is ToolState.Downloading || this is ToolState.Verifying

/** The card for [phase] given the tool's [state]; null when there is none. */
internal fun cardView(phase: InAppPhase, state: ToolState, scanned: Boolean, tool: TraceTool): ToolCardView? = when (phase) {
    InAppPhase.Idle -> null
    is InAppPhase.Reading -> ToolCardView.Reading(phase.loadedBytes, phase.trace.bytes)
    is InAppPhase.Ready -> ToolCardView.Ready(phase.version, phase.summary, phase.downloadedHere)
    is InAppPhase.ReadFailed -> ToolCardView.ReadFailed(phase.message)
    is InAppPhase.Waiting -> {
        val build = tool.build
        when {
            build == null || (state as? ToolState.Failed)?.reason == ToolFailure.Unsupported ->
                ToolCardView.DownloadFailed(ToolFailure.Unsupported, 0)
            !scanned -> ToolCardView.Checking
            state is ToolState.Downloading -> ToolCardView.Downloading(state.bytes, state.total, state.bytesPerSecond, joined = !phase.startedHere)
            state == ToolState.Verifying -> ToolCardView.Verifying(build.version)
            // About to open: the collector starts the session in the same turn.
            state is ToolState.Ready -> ToolCardView.Reading(null, phase.trace.bytes)
            state is ToolState.UpdateAvailable -> ToolCardView.Update(state.installed.version, build.version, build.bytes)
            state is ToolState.Failed && phase.asked -> ToolCardView.DownloadFailed(state.reason, build.bytes)
            else -> ToolCardView.Ask(build.bytes, platformLabel(build.platform))
        }
    }
}

private val LoadingLine = Regex("""(?:Loading trace|Trace loaded):?\s*([\d.]+)\s*MB""")

/** Bytes loaded so far from a trace_processor_shell progress line ("Loading trace: 12.34 MB"), or null. */
internal fun loadedBytes(line: String): Long? =
    LoadingLine.find(line)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1e6).toLong() }

/** How the card names this computer's platform. */
internal fun platformLabel(platform: ToolPlatform): String = when (platform) {
    ToolPlatform.MacArm64 -> "macOS arm64"
    ToolPlatform.MacAmd64 -> "macOS x86-64"
    ToolPlatform.WindowsAmd64 -> "Windows x86-64"
    ToolPlatform.LinuxAmd64 -> "Linux x86-64"
    ToolPlatform.LinuxArm64 -> "Linux arm64"
}
