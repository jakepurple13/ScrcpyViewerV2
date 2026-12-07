package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.database.SuStyle

/**
 * How the phone gives root for the system CA install: none, an adb root shell, or `su`. In `:core:device` with
 * CompanionInstaller, which takes it; the Network tab's CaptureSession finds it.
 */
sealed interface RootAccess {
    data object None : RootAccess
    data object AdbRoot : RootAccess
    data class Su(val style: SuStyle) : RootAccess
}
