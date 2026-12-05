package com.programmersbox.scrcpyviewer.remote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class RemoteControlTest {
    @Test fun roundTripsEveryMessage() {
        val all = listOf(
            RemoteControl.Hello(1, DeviceKind.Watch, Edition.Wear, "Pixel Watch 3", "R5CX12GDWPZ"),
            RemoteControl.Ping(1796304762109),
            RemoteControl.EndSession("owner"),
            RemoteControl.SessionInfo("LTE", 1796304762109),
            RemoteControl.Busy("Studio MacBook"),
            RemoteControl.Disable,
            RemoteControl.Forget,
        )
        val buf = ByteArrayOutputStream().also { out -> all.forEach { writeRemoteControl(out, it) } }
        val input = ByteArrayInputStream(buf.toByteArray())
        assertEquals(all, List(all.size) { readRemoteControl(input) })
        assertNull(readRemoteControl(input))
    }

    @Test fun unknownTypeIsSkippedNotFatal() {
        val input = ByteArrayInputStream("{\"type\":\"Teleport\",\"to\":\"mars\"}\n{\"type\":\"Ping\",\"at\":5}\n".toByteArray())
        assertEquals(RemoteControl.Unknown("Teleport"), readRemoteControl(input))
        assertEquals(RemoteControl.Ping(5), readRemoteControl(input))
    }

    @Test fun setRelayRoundTrips() {
        val all = listOf(RemoteControl.SetRelay(emptyList()), RemoteControl.SetRelay(listOf("https://relay.example.com")))
        val buf = ByteArrayOutputStream().also { out -> all.forEach { writeRemoteControl(out, it) } }
        val input = ByteArrayInputStream(buf.toByteArray())
        assertEquals(all, List(all.size) { readRemoteControl(input) })
    }

    @Test fun olderPeerSkipsSetRelay() {
        val buf = ByteArrayOutputStream().also {
            writeRemoteControl(it, RemoteControl.SetRelay(listOf("https://r.example.com")))
            writeRemoteControl(it, RemoteControl.Ping(5))
        }
        val input = ByteArrayInputStream(buf.toByteArray())
        val older = setOf("Hello", "Ping", "EndSession", "SessionInfo", "Busy", "Disable", "Forget")
        assertEquals(RemoteControl.Unknown("SetRelay"), readRemoteControl(input, older))
        assertEquals(RemoteControl.Ping(5), readRemoteControl(input, older))
    }

    @Test fun relayConfigMapsToUrlsAndBack() {
        assertEquals(emptyList(), RelayConfig.Public.toUrls())
        assertEquals(RelayConfig.Public, relayOf(emptyList()))
        val custom = RelayConfig.Custom(listOf("https://a.example.com", "https://b.example.com"))
        assertEquals(custom.urls, custom.toUrls())
        assertEquals(custom, relayOf(custom.urls))
    }

    @Test fun unknownKindAndEditionAreNotFatal() {
        val line = "{\"type\":\"Hello\",\"version\":1,\"kind\":\"TV\",\"edition\":\"Auto\",\"name\":\"Den TV\"}\n"
        val m = readRemoteControl(ByteArrayInputStream(line.toByteArray()))
        assertEquals(RemoteControl.Hello(1, DeviceKind.Unknown, Edition.Unknown, "Den TV"), m)
    }

    @Test fun unknownFieldsIgnored() {
        val input = ByteArrayInputStream("{\"type\":\"Ping\",\"at\":5,\"extra\":true}\n".toByteArray())
        assertEquals(RemoteControl.Ping(5), readRemoteControl(input))
    }

    @Test fun overlongLineFails() {
        val line = "{\"type\":\"EndSession\",\"reason\":\"" + "x".repeat(70_000) + "\"}\n"
        assertFailsWith<IOException> { readRemoteControl(ByteArrayInputStream(line.toByteArray())) }
    }

    @Test fun malformedJsonFails() {
        assertFailsWith<IOException> { readRemoteControl(ByteArrayInputStream("not json\n".toByteArray())) }
    }

    @Test fun lastLineWithoutNewlineIsRead() {
        assertEquals(RemoteControl.Disable, readRemoteControl(ByteArrayInputStream("{\"type\":\"Disable\"}".toByteArray())))
    }

    @Test fun helloWithoutAdbReadyDecodesTrue() {
        // A companion from before adbReady existed says nothing: assume remote debugging is on.
        val line = "{\"type\":\"Hello\",\"version\":1,\"kind\":\"Phone\",\"edition\":\"Phone\",\"name\":\"Pixel 8\"}\n"
        val m = readRemoteControl(ByteArrayInputStream(line.toByteArray()))
        assertEquals(true, (m as RemoteControl.Hello).adbReady)
    }
}
