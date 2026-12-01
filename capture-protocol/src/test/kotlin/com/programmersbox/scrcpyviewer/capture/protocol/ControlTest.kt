package com.programmersbox.scrcpyviewer.capture.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ControlTest {
    private val all = listOf(
        ControlMessage.Hello("1.2.3"),
        ControlMessage.Start(listOf("a.b", "c.d"), "My Mac", token = "abc123"),
        ControlMessage.Update(listOf("a.b")),
        ControlMessage.Stop,
        ControlMessage.Heartbeat(123456789012L),
        ControlMessage.Status("capturing", listOf("a.b"), mapOf("a.b" to 4)),
        ControlMessage.StoppedOnPhone,
    )

    private fun encode(vararg m: ControlMessage) =
        ByteArrayOutputStream().also { o -> m.forEach { writeControl(o, it) } }.toByteArray()

    @Test
    fun eachRoundTrips() {
        for (m in all) assertEquals(m, readControl(ByteArrayInputStream(encode(m))), m.toString())
    }

    @Test
    fun orderedAndEofNull() {
        val s = ByteArrayInputStream(encode(ControlMessage.Stop, ControlMessage.Heartbeat(1)))
        assertEquals(ControlMessage.Stop, readControl(s))
        assertEquals(ControlMessage.Heartbeat(1), readControl(s))
        assertNull(readControl(s))
    }

    @Test
    fun typeDiscriminatorLine() {
        val line = String(encode(ControlMessage.Start(listOf("p"), "c")), Charsets.UTF_8)
        assertEquals(true, line.startsWith("{\"type\":\"Start\""), line)
        assertEquals(1, line.count { it == '\n' })
    }

    @Test
    fun startCarriesTheRelayToken() {
        val line = String(encode(ControlMessage.Start(listOf("p"), "c", token = "t0k")), Charsets.UTF_8)
        assertEquals(true, "\"token\":\"t0k\"" in line, line)
    }

    @Test
    fun newStartAndStatusFieldsRoundTrip() {
        val s = ControlMessage.Start(listOf("p"), "c", "t", mode = CaptureMode.All, blockQuic = false, ipv6Upstream = true)
        assertEquals(s, readControl(ByteArrayInputStream(encode(s))))
        val st = ControlMessage.Status("capturing", emptyList(), emptyMap(), privateDns = "strict:dns.google", tunnelAvailable = false)
        assertEquals(st, readControl(ByteArrayInputStream(encode(st))))
        val watching = ControlMessage.Status("Watching", listOf("p"), emptyMap(), mode = CaptureMode.All)
        assertEquals(watching, readControl(ByteArrayInputStream(encode(watching))))
    }

    @Test
    fun startAndStatusCarryTheStartSeq() {
        val start = ControlMessage.Start(listOf("p"), "c", "t", mode = CaptureMode.All, seq = 7)
        assertEquals(start, readControl(ByteArrayInputStream(encode(start))))
        val st = ControlMessage.Status("Watching", listOf("p"), emptyMap(), mode = CaptureMode.All, seq = 7)
        assertEquals(st, readControl(ByteArrayInputStream(encode(st))))
        // Without the fields (older peers): null.
        assertNull(ControlMessage.Start(listOf("p"), "c").seq)
        val old = readControl(ByteArrayInputStream("""{"type":"Status","state":"Watching","packages":[],"counts":{},"mode":"All"}
""".toByteArray())) as ControlMessage.Status
        assertNull(old.seq)
        val oldStart = readControl(ByteArrayInputStream("""{"type":"Start","packages":["p"],"computerName":"c"}
""".toByteArray())) as ControlMessage.Start
        assertNull(oldStart.seq)
    }

    @Test
    fun anErrorStatusCarriesItsReason() {
        val st = ControlMessage.Status("Error", emptyList(), emptyMap(), reason = StatusReason.TUNNEL_STOP_TIMEOUT)
        assertEquals(st, readControl(ByteArrayInputStream(encode(st))))
        assertEquals("TunnelStopTimeout", StatusReason.TUNNEL_STOP_TIMEOUT)
        assertEquals("TunnelStartTimeout", StatusReason.TUNNEL_START_TIMEOUT)
    }

    @Test
    fun oldJsonDecodesWithDefaults() {
        val start = readControl(ByteArrayInputStream("""{"type":"Start","packages":["p"],"computerName":"c","token":"t"}
""".toByteArray()))
        assertEquals(ControlMessage.Start(listOf("p"), "c", "t"), start)
        start as ControlMessage.Start
        assertEquals(CaptureMode.Picked, start.mode)
        assertEquals(true, start.blockQuic)
        assertEquals(false, start.ipv6Upstream)
        val st = readControl(ByteArrayInputStream("""{"type":"Status","state":"capturing","packages":[],"counts":{}}
""".toByteArray())) as ControlMessage.Status
        assertNull(st.privateDns)
        assertEquals(true, st.tunnelAvailable)
        assertNull(st.mode)
        assertNull(st.reason)
    }

    @Test
    fun overlongLineThrows() {
        val e = kotlin.test.assertFailsWith<java.io.IOException> {
            readControl(ByteArrayInputStream(ByteArray(MAX_CONTROL_LINE + 1) { 'a'.code.toByte() }))
        }
        assertEquals("control line too long", e.message)
    }

    @Test
    fun constants() {
        assertEquals(8899, RELAY_DEVICE_PORT)
        assertEquals(8898, RELAY_UPSTREAM_PORT)
        assertEquals("scrcpyvwr_capture_control", CONTROL_SOCKET)
        assertEquals(1_000, HEARTBEAT_MS)
        assertEquals(5_000, HEARTBEAT_TIMEOUT_MS)
    }
}
