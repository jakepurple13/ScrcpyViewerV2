package com.programmersbox.scrcpyviewer.traces.record

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Cleans a phone's trace leftovers ([TraceRecordJobs.cleanLeftovers]) when it connects: once each time a serial
 * becomes ready (`device`) in [devices], not on every emission while it stays. Runs on [io], never the UI thread.
 * [clean] itself skips a phone that is recording.
 */
class TraceLeftovers(
    private val devices: StateFlow<List<Device>>,
    private val clean: suspend (serial: String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Starts watching [devices]; the job ends with [scope]. */
    fun start(): Job = scope.launch(io) {
        var ready = emptySet<String>()
        devices.collect { list ->
            val now = list.filter { it.state == DeviceState.Device }.map { it.serial }.toSet()
            // Each phone on its own: a slow one doesn't hold up the next.
            for (serial in now - ready) launch { clean(serial) }
            ready = now
        }
    }
}
