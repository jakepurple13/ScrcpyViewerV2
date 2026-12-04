package com.programmersbox.scrcpyviewer.capture.remote

import android.content.Context
import android.content.Intent
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import java.io.File

/** Where the remote-access stores live, for the service and the Link screens alike. */
fun remoteDir(context: Context): File = File(context.filesDir, "remote")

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
    val dir = remoteDir(app)
    val transport = AndroidIroh.transport(app)
    val id = transport.peerIdOf(IdentityStore(dir).loadOrCreate())
    return CodeLinker(
        transport, RelayConfig.Public, id, sharedLinkedComputers(dir), RemotePrefs(dir), { deviceHello(app) },
        onLinked = { startRemoteAccess(app) },
    )
}

/** The message for a device that can't use remote access, as the setup socket words it. */
const val REMOTE_UNAVAILABLE = "Remote access isn't available on this device: it needs a 64-bit ARM or x86_64 CPU."
