package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.BuildInfo

/**
 * One installed package: its uids (one per user it is installed for), whether it came with the system image, and
 * whether it is a debug build (`DEBUGGABLE` in `dumpsys package`'s pkgFlags; `run-as` reaches its data).
 */
data class InstalledPackage(val name: String, val uids: List<Int>, val system: Boolean, val debuggable: Boolean = false)

/** The capture companion's package on the phone. */
const val COMPANION_PACKAGE = BuildInfo.COMPANION_PACKAGE
