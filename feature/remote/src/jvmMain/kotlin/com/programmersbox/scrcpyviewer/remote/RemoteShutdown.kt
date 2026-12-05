package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.WirelessAdb
import kotlinx.coroutines.CancellationException

/**
 * Quit's half for remote access: closes the bridge ([closeBridge], [RemoteBridge.close]: its workers stop and the iroh
 * endpoint closes, so the devices see the link end instead of waiting out their heartbeat), then `adb disconnect`s
 * every linked device's serial ([serials], `127.0.0.1:<port>`). The separate adb server outlives the app; without
 * this it keeps listing those serials offline, and retrying them, until `adb kill-server`. The bridge goes first so
 * the connector can't dial a serial again once it is dropped. A failure skips only its own step. Blocks: call it off
 * the UI thread, under a timeout ([com.programmersbox.scrcpyviewer.AppShutdown]).
 */
suspend fun closeRemoteAccess(closeBridge: () -> Unit, serials: List<String>, wireless: WirelessAdb) {
    try {
        closeBridge()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        log.log(System.Logger.Level.WARNING, "Closing the remote bridge failed", t)
    }
    for (serial in serials) {
        try {
            wireless.disconnect(serial)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            log.log(System.Logger.Level.WARNING, "adb disconnect $serial failed", t)
        }
    }
}

private val log = System.getLogger("scrcpyviewer.RemoteShutdown")
