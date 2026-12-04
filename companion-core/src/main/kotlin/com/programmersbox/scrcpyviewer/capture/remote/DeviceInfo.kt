package com.programmersbox.scrcpyviewer.capture.remote

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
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

/** The manifest meta-data naming the app's edition: "Wear" in the Wear OS app, "Phone" in the phone & tablet one. */
const val EDITION_META = "com.programmersbox.scrcpyviewer.EDITION"

/** The edition an app's [EDITION_META] value names; the phone & tablet edition when it names none. */
fun editionOf(meta: String?): Edition = if (meta == "Wear") Edition.Wear else Edition.Phone

/** This app's edition, from its manifest. */
fun appEdition(context: Context): Edition = editionOf(
    runCatching {
        context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData?.getString(EDITION_META)
    }.getOrNull(),
)

/**
 * What this device tells computers about itself. The serial stays null: apps can't read it, and the desktop has it
 * from adb when it links over the cable.
 */
fun deviceHello(context: Context, edition: Edition = appEdition(context)): RemoteControl.Hello {
    val kind = deviceKind(
        isWatch = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH),
        smallestWidthDp = context.resources.configuration.smallestScreenWidthDp,
    )
    val name = runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }
        .getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL
    return RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, kind, edition, name, adbReady = adbListening())
}

/**
 * Whether adbd listens on 5555 (legacy network mode, `adb tcpip 5555`): without it a linked computer can't reach adb.
 * Opens and closes one loopback connection; call it off the main thread.
 */
fun adbListening(connect: () -> Socket = { Socket().apply { connect(InetSocketAddress("127.0.0.1", 5555), 500) } }): Boolean =
    try {
        connect().close()
        true
    } catch (_: IOException) {
        false
    }
