package com.programmersbox.scrcpyviewer.ui.window

import com.programmersbox.scrcpyviewer.Os

private val log = System.getLogger("scrcpyviewer.AppActivation")

/**
 * Makes Scrcpy Vwr the active app on macOS, so a window it raises next shows above the app the user is in (a terminal
 * where an agent asked for it). A window's own `toFront()` raises it only among this app's windows there. Elsewhere it
 * does nothing: raising and focusing a window brings it forward.
 */
fun activateApp() {
    if (!Os.isMac) return
    runCatching {
        ObjC.onMain {
            val app = ObjC.msgPtr(ObjC.cls("NSApplication"), "sharedApplication") ?: return@onMain
            // Deprecated in macOS 14 for the cooperative activate, which may decline when another app is in front.
            ObjC.msgVoid(app, "activateIgnoringOtherApps:", true)
        }
    }.onFailure { log.log(System.Logger.Level.WARNING, "Couldn't activate the app", it) }
}
