package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Keeps [live] in step with adb's device list: a phone that comes online is probed once (finding a service turned on
 * from the phone), and one that leaves or goes offline is closed. A phone whose adb transport changed was unplugged and
 * plugged back between two updates: it is closed and probed again. A connection lost while the phone stays listed
 * comes back through reads ([LiveLayout.reconnectSoon]).
 */
fun CoroutineScope.followDevices(live: LiveLayout, devices: Flow<List<Device>>): Job = launch {
    // Serial to transport id, for the phones online at the last update.
    var online = emptyMap<String, Long?>()
    devices.collect { list ->
        val now = list.filter { it.state == DeviceState.Device }.associate { it.serial to it.transportId }
        (online.keys - now.keys).forEach(live::close)
        for ((serial, transport) in now) {
            val known = serial in online
            if (known && online[serial] == transport) continue
            if (known) live.close(serial)
            launch { runCatching { live.probe(serial) } }
        }
        online = now
    }
}
