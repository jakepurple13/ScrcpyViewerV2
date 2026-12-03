package com.programmersbox.scrcpyviewer.capture.remote

import android.content.Context
import android.os.Build
import com.programmersbox.scrcpyviewer.remote.IrohTransport
import com.programmersbox.scrcpyviewer.remote.RemoteTransport
import computer.iroh.IrohAndroid

/** iroh on Android needs the app context installed once before the first endpoint binds. */
object AndroidIroh {
    @Volatile private var installed = false

    /** ABIs the APK carries iroh for (companion/build.gradle.kts packaging); elsewhere remote access is unavailable. */
    val ABIS = setOf("arm64-v8a", "x86_64")

    /** Android installs the libraries of the device's first supported ABI that the APK has. */
    val available: Boolean get() = Build.SUPPORTED_ABIS.firstOrNull() in ABIS

    fun transport(context: Context): RemoteTransport {
        check(available) { "remote access needs one of $ABIS" }
        if (!installed) {
            synchronized(this) {
                if (!installed) {
                    IrohAndroid.installAndroidContext(context.applicationContext)
                    installed = true
                }
            }
        }
        return IrohTransport()
    }
}
