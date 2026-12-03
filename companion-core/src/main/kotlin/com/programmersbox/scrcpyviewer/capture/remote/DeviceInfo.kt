package com.programmersbox.scrcpyviewer.capture.remote

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.programmersbox.scrcpyviewer.remote.DeviceKind
import com.programmersbox.scrcpyviewer.remote.Edition
import com.programmersbox.scrcpyviewer.remote.REMOTE_PROTOCOL_VERSION
import com.programmersbox.scrcpyviewer.remote.RemoteControl

/** Watch when the system says so; else Tablet from a 600 dp smallest width (Android's own tablet line). */
fun deviceKind(isWatch: Boolean, smallestWidthDp: Int): DeviceKind = when {
    isWatch -> DeviceKind.Watch
    smallestWidthDp >= 600 -> DeviceKind.Tablet
    else -> DeviceKind.Phone
}

/**
 * What this device tells computers about itself. The serial stays null: apps can't read it, and the desktop has it
 * from adb when it links over the cable.
 */
fun deviceHello(context: Context, edition: Edition = Edition.Phone): RemoteControl.Hello {
    val kind = deviceKind(
        isWatch = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH),
        smallestWidthDp = context.resources.configuration.smallestScreenWidthDp,
    )
    val name = runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }
        .getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL
    return RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, kind, edition, name)
}
