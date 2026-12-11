package com.programmersbox.scrcpyviewer.runmany

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * [PhoneJobs] the test drives: each started job reads the [JobEvent]s that [send] feeds to its serial, until an
 * `Exit` or a `Failure`. Public so later tasks' tests reuse it.
 */
class FakeJobs : PhoneJobs {
    /** Every job started, in order: its serial and task. A retry adds another entry. */
    val started: MutableList<Pair<String, RunTask>> = Collections.synchronizedList(mutableListOf())

    /** Serials whose job was cancelled before it ended. */
    val cancelled: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val channels = ConcurrentHashMap<String, Channel<JobEvent>>()

    val startedSerials: List<String> get() = synchronized(started) { started.map { it.first } }

    /** Feeds [event] to the latest job started on [serial]. */
    fun send(serial: String, event: JobEvent) {
        channels.getValue(serial).trySend(event)
    }

    override fun start(task: RunTask, serial: String): Flow<JobEvent> = flow {
        val channel = Channel<JobEvent>(Channel.UNLIMITED)
        channels[serial] = channel
        started += serial to task
        try {
            for (event in channel) {
                emit(event)
                if (event is JobEvent.Exit || event is JobEvent.Failure) break
            }
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) cancelled += serial // not a collector that stopped early
            throw e
        }
    }
}
