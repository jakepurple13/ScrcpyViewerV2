package com.programmersbox.scrcpyviewer.remote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class LocalSetupTest {
    private val a = PeerId("a".repeat(64))
    private val b = PeerId("b".repeat(64))
    private val desk = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Computer, Edition.Desktop, "Studio MacBook")
    private val phone = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel 9")

    @Test fun roundTripsEveryMessage() {
        val all = listOf(
            LocalSetup.UsbLink(desk, a),
            LocalSetup.UsbLink(desk, a, relayUrls = listOf("https://relay.example.com")),
            LocalSetup.UsbLinked(phone, b, nonce = "n1"),
            LocalSetup.Status,
            LocalSetup.StatusReply(true, b, listOf(a), nonce = "n1"),
            LocalSetup.Disable,
            LocalSetup.Forget(a),
            LocalSetup.Done(false, "remote access unavailable"),
        )
        val buf = ByteArrayOutputStream().also { out -> all.forEach { writeLocalSetup(out, it) } }
        val input = ByteArrayInputStream(buf.toByteArray())
        assertEquals(all, List(all.size) { readLocalSetup(input) })
        assertNull(readLocalSetup(input))
    }

    @Test fun badLineFails() {
        assertFailsWith<IOException> { readLocalSetup(ByteArrayInputStream("not json\n".toByteArray())) }
    }

    @Test fun usbLinkWithoutRelayDecodes() {
        val line = writeToString(LocalSetup.UsbLink(desk, a)).replace(Regex(",\"relayUrls\":\\[[^\\]]*\\]"), "")
        assertEquals(false, line.contains("relayUrls"))
        val m = readLocalSetup(ByteArrayInputStream(line.toByteArray())) as LocalSetup.UsbLink
        assertEquals(emptyList(), m.relayUrls)
    }

    @Test fun relayUrlsRoundTrip() {
        val m = LocalSetup.UsbLink(desk, a, relayUrls = listOf("https://x.example.com"))
        assertEquals(m, readLocalSetup(ByteArrayInputStream(writeToString(m).toByteArray())))
    }

    private fun writeToString(m: LocalSetup) = ByteArrayOutputStream().also { writeLocalSetup(it, m) }.toString(Charsets.UTF_8.name())
}
