package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.capture.isTrustedControlPeer
import com.programmersbox.scrcpyviewer.remote.DeviceKind
import com.programmersbox.scrcpyviewer.remote.Edition
import com.programmersbox.scrcpyviewer.remote.LocalSetup
import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.remote.REMOTE_PROTOCOL_VERSION
import com.programmersbox.scrcpyviewer.remote.RemoteControl
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalSetupHandlerTest {
    private val dir: File = createTempDirectory("local-setup").toFile()
    private val linked = LinkedComputers(dir)
    private val prefs = RemotePrefs(dir)
    private val deviceId = PeerId("d".repeat(64))
    private val desk = PeerId("a".repeat(64))
    private val deskHello = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Computer, Edition.Desktop, "Studio MacBook")
    private val phone = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel 9")
    private var enabled = 0
    private var disabled = 0
    private var relayChanges = 0
    // The nonce adb passed to RemoteAccessService in its START intent, which needs DUMP: a squatter on the socket can't know it.
    private val handler = LocalSetupHandler(
        deviceId, linked, prefs, { phone }, nonce = { "n1" }, onEnable = { enabled++ }, onDisable = { disabled++ },
        onRelayChanged = { relayChanges++ },
    )

    @AfterTest fun tearDown() { dir.deleteRecursively() }

    @Test fun usbLinkStoresAndEnables() {
        assertEquals(LocalSetup.UsbLinked(phone, deviceId, nonce = "n1"), handler.handle(LocalSetup.UsbLink(deskHello, desk)))
        assertEquals(LinkVia.Usb, linked.find(desk)?.via)
        assertEquals("Studio MacBook", linked.find(desk)?.name)
        assertTrue(prefs.enabled)
        assertEquals(1, enabled)
    }

    @Test fun usbLinkSavesRelay() {
        handler.handle(LocalSetup.UsbLink(deskHello, desk, relayUrls = listOf("https://r.example")))
        assertEquals(listOf("https://r.example"), prefs.relayUrls)
        assertEquals("Studio MacBook", prefs.relaySetBy)
        assertEquals(1, relayChanges)
        handler.handle(LocalSetup.UsbLink(deskHello, desk, relayUrls = listOf("https://r.example")))
        assertEquals(1, relayChanges, "the same relay again doesn't rebind")
        handler.handle(LocalSetup.UsbLink(deskHello, desk)) // an older computer: public
        assertEquals(emptyList(), prefs.relayUrls)
        assertEquals(2, relayChanges)
    }

    @Test fun disableKeepsLink() {
        handler.handle(LocalSetup.UsbLink(deskHello, desk))
        assertEquals(LocalSetup.Done(true, nonce = "n1"), handler.handle(LocalSetup.Disable))
        assertFalse(prefs.enabled)
        assertEquals(1, disabled)
        assertEquals(desk, linked.find(desk)?.id)
    }

    @Test fun forgetRemoves() {
        handler.handle(LocalSetup.UsbLink(deskHello, desk))
        assertEquals(LocalSetup.Done(true, nonce = "n1"), handler.handle(LocalSetup.Forget(desk)))
        assertNull(linked.find(desk))
    }

    @Test fun statusReports() {
        handler.handle(LocalSetup.UsbLink(deskHello, desk))
        assertEquals(LocalSetup.StatusReply(true, deviceId, listOf(desk), nonce = "n1"), handler.handle(LocalSetup.Status))
    }

    @Test fun untrustedUidIsRefused() {
        assertFalse(isTrustedControlPeer(10123))
        assertTrue(isTrustedControlPeer(2000))
        assertTrue(isTrustedControlPeer(0))
    }

    @Test fun doneEchoesNonce() {
        assertEquals(LocalSetup.Done(true, nonce = "n1"), handler.handle(LocalSetup.Disable))
        assertEquals(LocalSetup.Done(true, nonce = "n1"), handler.handle(LocalSetup.Forget(desk)))
    }
}
