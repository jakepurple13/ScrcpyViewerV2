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
