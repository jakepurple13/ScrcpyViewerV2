package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.DeviceWindows
import com.programmersbox.scrcpyviewer.media.RecordResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * The screen recordings agents started, one at most per phone, for the whole agent server. Each stops after [maxMs],
 * when its agent session ends, or when the agent calls `recording_stop`; the file is kept. When the user stops it from
 * the window (or it fails), the owner is cleared. [windows] shows each one in its mirror window's agent chip.
 */
class AgentRecordings(
    private val mirror: AgentMirror,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    private val maxMs: Long = MAX_MS,
    private val windows: DeviceWindows? = null,
    private val stopWaitMs: Long = STOP_WAIT_MS,
) {
    /** Who started the recording of a phone, into which [file], and when. */
    data class Owner(val tool: String, val sessionId: String, val file: Path, val startedAtMillis: Long)

    sealed interface Result {
        data class Started(val owner: Owner) : Result

        /** A recording runs already (the user's, or an agent's) into [file]. */
        data class AlreadyRecording(val file: Path) : Result

        data object NoWindow : Result
    }

    /** How [stop] went. */
    sealed interface Stop {
        /** The window reported how the recording ended. */
        data class Ended(val result: RecordResult) : Stop

        /** Stopped, but the window didn't report within the wait: [file] is still being written. */
        data class StillSaving(val file: Path) : Stop
    }

    private class Entry(val owner: Owner) {
        /** How the recording ended: its [RecordResult] from the window. */
        val ended = CompletableDeferred<RecordResult>()
        lateinit var jobs: List<Job>

        /** Set once the agent's stop (or the time limit) stops it: any other end is the user's (or a failure). */
        @Volatile
        var stoppedHere = false
    }

    private val lock = Mutex()
    private val entries = ConcurrentHashMap<String, Entry>()

    /** How a session's recording ended when the user stopped it, by session and serial, until that session asks. */
    private val endedByUser = ConcurrentHashMap<Pair<String, String>, RecordResult>()

    fun ownedBy(serial: String): Owner? = entries[serial]?.owner

    /** Starts recording [serial]'s window into [file] for [tool] in [sessionId]. Throws when the window refuses. */
    suspend fun start(serial: String, tool: String, sessionId: String, file: Path): Result = lock.withLock {
        if (!mirror.isOpen(serial)) return Result.NoWindow
        entries[serial]?.let { return Result.AlreadyRecording(it.owner.file) }
        mirror.recording(serial)?.let { return Result.AlreadyRecording(it.file) }
        val entry = Entry(Owner(tool, sessionId, file, clock()))
        // Listening before the start, so a recording that fails at once is still seen.
        val watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = mirror.results(serial).first { it.file == file || it.file == null }
            entry.ended.complete(result)
            if (!entry.stoppedHere) endedByUser[sessionId to serial] = result
            finish(serial, entry)
        }
        val timer = scope.launch(start = CoroutineStart.LAZY) {
            delay(maxMs)
            stopEntry(serial, entry)
        }
        entry.jobs = listOf(watcher, timer)
        entries[serial] = entry
        try {
            withContext(Dispatchers.IO) { mirror.startRecording(serial, file) }
        } catch (e: Exception) {
            entries.remove(serial, entry)
            entry.jobs.forEach { it.cancel() }
            // The user started one (or closed the window) between the checks and the start.
            mirror.recording(serial)?.let { return Result.AlreadyRecording(it.file) }
            if (!mirror.isOpen(serial)) return Result.NoWindow
            throw e
        }
        timer.start()
        windows?.window(serial)?.noteAgentRecording(tool, entry.owner.startedAtMillis)
        // Ended already (failed at once): the chip mustn't keep showing it.
        if (entries[serial] !== entry) windows?.window(serial)?.noteAgentRecording(tool, null)
        Result.Started(entry.owner)
    }

    /**
     * How [sessionId]'s recording of [serial] ended when the user stopped it (or it failed) before the agent did; null
     * otherwise. Answered once.
     */
    fun takeEndedByUser(serial: String, sessionId: String): RecordResult? = endedByUser.remove(sessionId to serial)

    /**
     * Stops [serial]'s recording when [sessionId] started it and waits up to [stopWaitMs] for how it ended. Null when
     * that session holds no recording of [serial].
     */
    suspend fun stop(serial: String, sessionId: String): Stop? {
        val entry = entries[serial]?.takeIf { it.owner.sessionId == sessionId } ?: return null
        return stopEntry(serial, entry)
    }

    /** Stops every recording [sessionId] started, without waiting: its session ended. */
    fun stopAllFor(sessionId: String) {
        endedByUser.keys.removeIf { it.first == sessionId }
        entries.filter { it.value.owner.sessionId == sessionId }.forEach { (serial, entry) ->
            scope.launch { stopEntry(serial, entry) }
        }
    }

    private suspend fun stopEntry(serial: String, entry: Entry): Stop {
        entry.stoppedHere = true
        // Only this recording: never one the user started after it ended.
        if (mirror.recording(serial)?.file == entry.owner.file) mirror.stopRecording(serial)
        val result = withTimeoutOrNull(stopWaitMs) { entry.ended.await() }
        finish(serial, entry)
        return result?.let(Stop::Ended) ?: Stop.StillSaving(entry.owner.file)
    }

    /** The recording ended: it leaves the owners and the chip; its timer and listener stop. Once per recording. */
    private suspend fun finish(serial: String, entry: Entry) {
        if (!entries.remove(serial, entry)) return
        withContext(NonCancellable) { windows?.window(serial)?.noteAgentRecording(entry.owner.tool, null) }
        entry.jobs.forEach { it.cancel() }
    }

    companion object {
        /** A recording an agent started stops by itself after 30 minutes. */
        const val MAX_MS = 30 * 60_000L

        /** How long `recording_stop` waits for the file to be written. */
        const val STOP_WAIT_MS = 10_000L
    }
}
