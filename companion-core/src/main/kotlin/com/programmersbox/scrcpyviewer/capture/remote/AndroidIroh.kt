package com.programmersbox.scrcpyviewer.capture.remote

import android.content.Context
import android.os.Build
import com.programmersbox.scrcpyviewer.remote.IrohTransport
import com.programmersbox.scrcpyviewer.remote.RemoteTransport
import computer.iroh.IrohAndroid

/** iroh on Android needs the app context installed once before the first endpoint binds. */
object AndroidIroh {
    @Volatile private var installed = false

    /**
     * ABIs the APK carries iroh for: every one the iroh-android AAR has (the editions' build.gradle.kts packaging).
     * 32-bit ARM matters: many watches run a 32-bit userspace on a 64-bit CPU. Only old ARM (armeabi) and MIPS lack it.
     */
    val ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    /** Android installs the libraries of the device's first supported ABI that the APK has. */
    val available: Boolean get() = availableOn(Build.SUPPORTED_ABIS)

    /** Whether a device whose supported ABIs are [abis] (most preferred first) gets iroh. */
    fun availableOn(abis: Array<String>): Boolean = abis.firstOrNull() in ABIS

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
