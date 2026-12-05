package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.LocalSetup
import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.remote.RemoteControl

/** Answers one setup request from the desktop over the cable (spec 5.3 step 2). */
class LocalSetupHandler(
    private val deviceId: PeerId,
    private val linked: LinkedComputers,
    private val prefs: RemotePrefs,
    private val hello: () -> RemoteControl.Hello,
    /** The nonce from the last START intent (LocalSetup's doc); empty when none came. */
    private val nonce: () -> String,
    private val onEnable: () -> Unit,
    private val onDisable: () -> Unit,
    /** The computer sent a different relay: rebind if remote access is running. */
    private val onRelayChanged: () -> Unit = {},
) {
    fun handle(m: LocalSetup): LocalSetup = when (m) {
        is LocalSetup.UsbLink -> {
            linked.add(m.desktopId, m.desktop.name, LinkVia.Usb)
            val relayChanged = prefs.setRelay(m.relayUrls, m.desktop.name)
            prefs.enabled = true
            if (relayChanged) onRelayChanged()
            onEnable()
            LocalSetup.UsbLinked(hello(), deviceId, nonce())
        }
        LocalSetup.Disable -> {
            prefs.enabled = false
            onDisable()
            LocalSetup.Done(true, nonce = nonce())
        }
        is LocalSetup.Forget -> {
            linked.remove(m.desktopId)
            LocalSetup.Done(true, nonce = nonce())
        }
        LocalSetup.Status -> LocalSetup.StatusReply(prefs.enabled, deviceId, linked.all.value.map { it.id }, nonce())
        is LocalSetup.UsbLinked, is LocalSetup.StatusReply, is LocalSetup.Done -> LocalSetup.Done(false, "not a request")
    }
}
