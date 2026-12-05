package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.database.RootState

/** The Data tab can open [app]: a debug build, or a phone that is rooted (or has `su` to ask). */
fun canOpenData(app: DeviceApp, root: RootState): Boolean =
    app.debuggable || root == RootState.Rooted || root == RootState.AdbRoot || root == RootState.Available

/** The options sheet's "Data access" value for [app]. */
fun dataAccessText(app: DeviceApp, root: RootState): String = when {
    app.debuggable -> "Debuggable · run-as"
    root == RootState.Rooted -> "Through root (su)"
    root == RootState.AdbRoot -> "Through adb root"
    root == RootState.Available -> "Release build · ask for root"
    else -> "Release build · locked"
}

/** The line under the Databases button; null for a debug build, which needs no explanation. */
fun dataAccessReason(app: DeviceApp, root: RootState): String? = when {
    app.debuggable -> null
    root == RootState.Rooted || root == RootState.AdbRoot -> "Release build. Opens through root."
    root == RootState.Available -> "Release build. Opens through root; your phone may ask first."
    else -> "Release build. Android only shares app data for debug builds or on a rooted phone."
}
