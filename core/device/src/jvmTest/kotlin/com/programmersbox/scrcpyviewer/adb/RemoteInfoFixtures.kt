package com.programmersbox.scrcpyviewer.adb

import com.programmersbox.scrcpyviewer.remote.DeviceKind
import com.programmersbox.scrcpyviewer.remote.LinkPath
import com.programmersbox.scrcpyviewer.remote.PeerId

/** A linked device's [RemoteInfo] for tests; other modules' tests reach it through `:core:device`'s testOutput. */
fun remoteInfo(
    hardwareSerial: String = "3A28",
    reachable: Boolean = true,
    enabled: Boolean = true,
    lastSeen: Long? = null,
    adbReady: Boolean = true,
) = RemoteInfo(
    peer = PeerId("a".repeat(64)), name = "Pixel 8", hardwareSerial = hardwareSerial, kind = DeviceKind.Phone,
    enabled = enabled, reachable = reachable, lastSeen = lastSeen, path = if (reachable) LinkPath.Direct else null,
    adbReady = adbReady,
)
