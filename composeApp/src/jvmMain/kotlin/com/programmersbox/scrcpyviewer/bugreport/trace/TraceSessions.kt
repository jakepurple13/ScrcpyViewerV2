package com.programmersbox.scrcpyviewer.bugreport.trace

import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

/** Starts a processor for a trace: binary, the trace's real path, and a callback for its progress lines. */
typealias TraceSessionStarter = suspend (binary: Path, trace: Path, onProgress: (String) -> Unit) -> TraceQueries

private val LoadingLine = Regex("""(?:Loading trace|Trace loaded):?\s*([\d.]+)\s*MB""")

/** Bytes loaded so far from a trace_processor_shell progress line ("Loading trace: 12.34 MB"), or null. */
internal fun loadedBytes(line: String): Long? =
    LoadingLine.find(line)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1e6).toLong() }

/** Which trace a session holds: a file on disk, or an entry of a report's zip. */
sealed interface TraceKey {
    /** [path] is absolute and normalized. */
    data class File(val path: Path) : TraceKey

    data class InReport(val zip: Path, val entry: String) : TraceKey
}

/** A trace the processor has read: the open processor behind [queries] and the summary queries' answers. */
data class LoadedTrace(
    val queries: TraceQueries,
    val timeline: TraceTimeline,
    val bounds: TraceBounds,
    val cpus: List<CpuTrack>,
    val tracks: List<ThreadTrack>,
    val hasJank: Boolean,
    val summary: TraceSummary,
    val version: String,
)

/** Where a shared trace is: waiting for the processor tool, reading, usable or failed. */
sealed interface TraceLoad {
    data object WaitingForTool : TraceLoad

    /** The processor is loading the trace; [loadedBytes] as its progress lines tell, null before the first. */
    data class Reading(val loadedBytes: Long?) : TraceLoad

    data class Ready(val trace: LoadedTrace) : TraceLoad

    data class Failed(val message: String) : TraceLoad
}

/** One holder's claim on a shared trace. [release] lets go of it, and is safe to call twice. */
interface TraceHandle {
    val key: TraceKey
    val state: StateFlow<TraceLoad>

    /**
     * While the tool has an older processor installed and an update is offered, reads the trace with the installed one
     * instead of waiting for the update; the shared load then goes ahead for every holder. Otherwise does nothing.
     */
    fun keepInstalled()

    fun release()
}

/** How long the summary queries after the load may take. */
internal val SummaryTimeout = 60.seconds

private data class SummaryParts(val bounds: TraceBounds, val cpus: List<CpuTrack>, val tracks: List<ThreadTrack>, val hasJank: Boolean)

/**
 * Asks the open processor for the trace's bounds, CPUs, threads and jank, one after another (the processor answers one
 * query at a time anyway). A wedged processor ends in an [IOException] after [SummaryTimeout], not a card that reads
 * forever. [version] stands in when the processor reports none.
 */
suspend fun summarizeTrace(queries: TraceQueries, version: String): LoadedTrace {
    val timeline = TraceTimeline(queries::query)
    val (bounds, cpus, tracks, hasJank) = try {
        withTimeout(SummaryTimeout) {
            val bounds = timeline.bounds()
            val cpus = timeline.cpus()
            val tracks = timeline.tracks()
            SummaryParts(bounds, cpus, tracks, timeline.hasJank())
        }
    } catch (e: TimeoutCancellationException) {
        throw IOException("The trace processor didn't answer within ${SummaryTimeout.inWholeSeconds} seconds", e)
    }
    val summary = TraceSummary(
        durationNs = bounds.end - bounds.start,
        cpus = cpus.size,
        threads = tracks.size,
        processes = tracks.mapNotNull { it.upid }.distinct().size,
    )
    return LoadedTrace(queries, timeline, bounds, cpus, tracks, hasJank, summary, queries.version ?: version)
}

/**
 * Loaded traces shared by every holder: the Traces panel and a trace window showing the same [TraceKey] hold one
 * processor. [acquire] starts a session for a new key (waiting for the [tool] first) or joins the live one; the
 * session stops, off the caller's thread, when its last handle is released, and a session still starting is cancelled.
 */
class TraceSessions(
    private val tool: TraceTool,
    parentScope: CoroutineScope,
    private val startSession: TraceSessionStarter = { binary, trace, onProgress -> TraceProcessorSession.start(binary, trace, onProgress) },
    private val closeOffThread: (AutoCloseable) -> Unit = { c -> closer.launch { runCatching { c.close() } } },
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val lock = Any()
    private val entries = HashMap<TraceKey, Entry>()

    private val _loaded = MutableStateFlow<Set<TraceKey>>(emptySet())

    /** Keys with a session, whether still starting or ready. */
    val loaded: StateFlow<Set<TraceKey>> = _loaded.asStateFlow()

    /** [resolve] is the first holder's, used again by [retry]. */
    private class Entry(val key: TraceKey, val resolve: suspend () -> Path) {
        val state = MutableStateFlow<TraceLoad>(TraceLoad.WaitingForTool)
        var holders = 0
        var job: Job? = null
        var session: TraceQueries? = null

        /** The older installed processor (path, version) a holder chose over the update, or null. */
        val installed = MutableStateFlow<Pair<Path, String>?>(null)
    }

    /** A handle on [key]'s trace; [resolve] gives its file on disk, called only when no session exists yet. */
    fun acquire(rawKey: TraceKey, resolve: suspend () -> Path): TraceHandle {
        val key = rawKey.normalized()
        var starting = false
        val entry = synchronized(lock) {
            val e = entries[key] ?: Entry(key, resolve).also { entries[key] = it; starting = true }
            e.holders++
            _loaded.value = entries.keys.toSet()
            e
        }
        if (starting) start(entry)
        return object : TraceHandle {
            override val key: TraceKey = entry.key
            override val state: StateFlow<TraceLoad> = entry.state.asStateFlow()
            private val released = AtomicBoolean(false)

            override fun keepInstalled() = this@TraceSessions.keepInstalled(entry.key)

            override fun release() {
                if (released.compareAndSet(false, true)) release(entry)
            }
        }
    }

    /**
     * When [key]'s load failed, starts it again in the same shared entry, so every holder (the Traces panel and a
     * trace window alike) sees the new load. Otherwise does nothing.
     */
    fun retry(key: TraceKey) = restart(key) { it is TraceLoad.Failed }

    /**
     * Stops [key]'s processor and reads the trace again in the same shared entry, for every holder, when [stuck] is
     * still its session (a query that wouldn't stop, see the SQL tab). A later call for a session already replaced, or
     * while the new one loads, does nothing, so several views asking at once restart it once.
     */
    fun reload(key: TraceKey, stuck: TraceQueries) = restart(key) { (it as? TraceLoad.Ready)?.trace?.queries === stuck }

    /**
     * [reload] for the trace whose session [stuck] is, whichever trace the asking view shows now: a view that moved to
     * another trace while its probe waited still restarts the one that got stuck (another holder may keep it).
     */
    fun reload(stuck: TraceQueries) {
        val key = synchronized(lock) {
            entries.values.firstOrNull { (it.state.value as? TraceLoad.Ready)?.trace?.queries === stuck }?.key
        } ?: return
        reload(key, stuck)
    }

    /** Restarts [key]'s load in its entry when [now] holds for the entry's state; the old processor is closed. */
    private inline fun restart(key: TraceKey, now: (TraceLoad) -> Boolean) {
        val (entry, old) = synchronized(lock) {
            val e = entries[key.normalized()] ?: return
            if (!now(e.state.value)) return
            val old = e.job to e.session
            e.job = null
            e.session = null
            e.state.value = TraceLoad.WaitingForTool
            e to old
        }
        old.first?.cancel()
        old.second?.let(closeOffThread)
        start(entry)
    }

    private fun start(entry: Entry) {
        val resolve = entry.resolve
        // Lazy, so the job is recorded before its first line runs.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val me = currentCoroutineContext()[Job]
            try {
                load(entry, me, resolve)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A processor that started but couldn't answer stops too.
                synchronized(lock) { entry.session.also { entry.session = null } }?.let(closeOffThread)
                val message = when (e) {
                    is NoSuchFileException -> "File not found: ${entry.key.displayName()}"
                    else -> e.message ?: e.toString()
                }
                publish(entry, me, TraceLoad.Failed(message))
            }
        }
        // A release that came first dropped the entry: the job must not start, or nothing would stop it.
        val recorded = synchronized(lock) { (entries[entry.key] === entry).also { if (it) entry.job = job } }
        if (recorded) job.start() else job.cancel()
    }

    /** Reads [key]'s trace with the older installed processor when an update is on offer; else does nothing. */
    fun keepInstalled(key: TraceKey) {
        val entry = synchronized(lock) { entries[key.normalized()] } ?: return
        val update = tool.state.value as? ToolState.UpdateAvailable ?: return
        entry.installed.value = update.installed.path to update.installed.version
    }

    private suspend fun load(entry: Entry, me: Job?, resolve: suspend () -> Path) {
        // The tool once scanned and ready, or the older processor a holder chose over the update.
        val (binary, version) = combine(tool.state, tool.scanned, entry.installed) { s, scanned, installed ->
            if (scanned && s is ToolState.Ready) s.path to s.version else installed
        }.filterNotNull().first()
        publish(entry, me, TraceLoad.Reading(null))
        val path = resolve().toRealPath()
        val started = startSession(binary, path) { line ->
            val bytes = loadedBytes(line) ?: return@startSession
            publish(entry, me, TraceLoad.Reading(bytes))
        }
        // Kept only while the entry is current: one released meanwhile stops its processor.
        val kept = synchronized(lock) {
            (me?.isActive == true && entries[entry.key] === entry && entry.job === me).also { if (it) entry.session = started }
        }
        if (!kept) {
            closeOffThread(started)
            throw CancellationException("Trace released while it opened")
        }
        val trace = summarizeTrace(started, version)
        publish(entry, me, TraceLoad.Ready(trace))
    }

    /** Sets [entry]'s state, unless the entry was released (its job dropped) meanwhile. */
    private fun publish(entry: Entry, me: Job?, next: TraceLoad) {
        synchronized(lock) {
            if (entries[entry.key] === entry && entry.job === me) entry.state.value = next
        }
    }

    private fun release(entry: Entry) {
        val (job, session) = synchronized(lock) {
            if (entries[entry.key] !== entry || --entry.holders > 0) return
            entries.remove(entry.key)
            _loaded.value = entries.keys.toSet()
            val pair = entry.job to entry.session
            entry.job = null
            entry.session = null
            pair
        }
        job?.cancel()
        session?.let(closeOffThread)
    }

    private companion object {
        /** Closes sessions (blocking up to 3 s each) away from the caller's thread. */
        val closer = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

private fun TraceKey.displayName(): String = when (this) {
    is TraceKey.File -> path.fileName?.toString() ?: path.toString()
    is TraceKey.InReport -> entry.substringAfterLast('/')
}

/**
 * The one spelling of [this] key that [TraceSessions], trace windows and the Traces list all use, so one trace reached
 * by two spellings shares one processor: a file by its absolute, normalized path; a report's zip by [reportZipPath].
 */
internal fun TraceKey.normalized(): TraceKey = when (this) {
    is TraceKey.File -> TraceKey.File(path.toAbsolutePath().normalize())
    is TraceKey.InReport -> TraceKey.InReport(reportZipPath(zip), entry)
}

/**
 * A report zip's path as keys name it: its real path when it exists (symlinks resolved, so `/var` and `/private/var`
 * on macOS agree), else absolute and normalized.
 */
internal fun reportZipPath(zip: Path): Path =
    try {
        zip.toRealPath()
    } catch (_: IOException) {
        zip.toAbsolutePath().normalize()
    }
