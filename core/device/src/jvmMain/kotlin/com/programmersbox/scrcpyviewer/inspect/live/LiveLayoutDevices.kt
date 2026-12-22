package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Keeps [live] in step with adb's device list: a phone that comes online is probed once (finding a service turned on
 * from the phone), and one that leaves or goes offline is closed. Nothing retries while a phone stays listed.
 */
fun CoroutineScope.followDevices(live: LiveLayout, devices: Flow<List<Device>>): Job = launch {
    var online = emptySet<String>()
    devices.collect { list ->
        val now = list.filter { it.state == DeviceState.Device }.map { it.serial }.toSet()
        (online - now).forEach(live::close)
        (now - online).forEach { serial -> launch { runCatching { live.probe(serial) } } }
        online = now
    }
}
