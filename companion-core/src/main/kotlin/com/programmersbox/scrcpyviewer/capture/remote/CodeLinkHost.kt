package com.programmersbox.scrcpyviewer.capture.remote

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import java.io.File

/** Where the remote-access stores live, for the service and the Link screens alike. */
fun remoteDir(context: Context): File = File(context.filesDir, "remote")

/** The relay this device binds with: the one a computer set, but always the public one in debug builds. Reads a file. */
fun deviceRelay(context: Context, prefs: RemotePrefs): RelayConfig = relayInUse(prefs, debuggable(context))

/** Whether this is a debug build of the app, as CaptureVpnService checks it. */
fun debuggable(context: Context): Boolean = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

/** Starts (or wakes) [RemoteAccessService]; it turns remote access on when [RemotePrefs.enabled]. */
fun startRemoteAccess(context: Context) {
    context.startForegroundService(Intent(ACTION_START).setClass(context, RemoteAccessService::class.java))
}

/**
 * A [CodeLinker] for this device, or null where iroh isn't bundled (see [AndroidIroh.available]). On link it starts
 * the service, which then takes links from the new computer.
 */
fun codeLinker(context: Context): CodeLinker? {
    if (!AndroidIroh.available) return null
    val app = context.applicationContext
    // Built cheaply here (often on the main thread); the identity, native transport and stores load when the codes start.
    return CodeLinker(
        deps = {
            val dir = remoteDir(app)
            val transport = AndroidIroh.transport(app)
            CodeLinkDeps(transport, transport.peerIdOf(IdentityStore(dir).loadOrCreate()), sharedLinkedComputers(dir), RemotePrefs(dir))
        },
        relay = { deviceRelay(app, RemotePrefs(remoteDir(app))) }, hello = { deviceHello(app) },
        onLinked = { startRemoteAccess(app) },
    )
}

/** The message for a device that can't use remote access, as the setup socket words it. */
const val REMOTE_UNAVAILABLE = "Remote access isn't available on this device: older ARM (armeabi), 32-bit x86 and MIPS processors aren't supported."
