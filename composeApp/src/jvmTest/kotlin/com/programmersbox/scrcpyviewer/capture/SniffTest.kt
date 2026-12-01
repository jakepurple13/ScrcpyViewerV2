package com.programmersbox.scrcpyviewer.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SniffTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    private fun sniffAll(b: ByteArray, timedOut: Boolean = false) = sniff(b, b.size, timedOut)

    /** An MQTT CONNECT's first bytes: type, remaining length, then protocol name and level. */
    private fun mqttConnect(name: String, level: Int, remaining: IntArray = intArrayOf(0x20)): ByteArray =
        bytes(0x10, *remaining) + bytes(0, name.length) + name.toByteArray(Charsets.US_ASCII) + bytes(level, 0x02, 0, 60)

    @Test
    fun tlsClientHelloIsTls() {
        // Record: handshake, TLS 1.0 legacy version, length; then ClientHello (type 1), length, client version 3.3.
        val hello = bytes(0x16, 3, 1, 0x02, 0x00, 0x01, 0x00, 0x01, 0xfc, 0x03, 0x03, 1, 2, 3, 4, 5)
        assertEquals(Sniffed.Tls, sniffAll(hello))
        for (minor in 0..4) assertEquals(Sniffed.Tls, sniffAll(bytes(0x16, 3, minor, 0, 5, 1)), "3.$minor")
    }

    @Test
    fun aTlsRecordThatIsNotAClientHelloIsRaw() {
        assertEquals(Sniffed.Raw, sniffAll(bytes(0x16, 3, 3, 0, 5, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)))
        assertEquals(Sniffed.Raw, sniffAll(bytes(0x16, 3, 9, 0, 5, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)))
    }

    @Test
    fun everyHttpMethodIsHttp() {
        for (m in listOf("GET", "POST", "PUT", "HEAD", "DELETE", "OPTIONS", "PATCH", "CONNECT", "TRACE")) {
            assertEquals(Sniffed.Http, sniffAll("$m /path HTTP/1.1\r\n".toByteArray().copyOf(16)), m)
        }
    }

    @Test
    fun aMethodWithoutItsSpaceIsNotHttp() {
        assertEquals(Sniffed.Raw, sniffAll("GETX /x HTTP/1.1".toByteArray()))
        assertEquals(Sniffed.Raw, sniffAll("get / HTTP/1.1\r\n".toByteArray()))
    }

    @Test
    fun h2PriorKnowledgeIsRaw() {
        assertEquals(Sniffed.Raw, sniffAll("PRI * HTTP/2.0\r\n".toByteArray()))
        assertTrue(sniffDecided("PRI * HTTP/2.0".toByteArray(), 14), "known without waiting")
    }

    @Test
    fun mqttConnectOfEachVersionIsMqtt() {
        assertEquals(Sniffed.Mqtt, sniffAll(mqttConnect("MQIsdp", 3).copyOf(16)), "3.1")
        assertEquals(Sniffed.Mqtt, sniffAll(mqttConnect("MQTT", 4).copyOf(16)), "3.1.1")
        assertEquals(Sniffed.Mqtt, sniffAll(mqttConnect("MQTT", 5).copyOf(16)), "5.0")
        // Remaining length in more than one byte (a CONNECT with a long client id or properties).
        assertEquals(Sniffed.Mqtt, sniffAll(mqttConnect("MQTT", 5, intArrayOf(0x80 or 0x10, 0x02)).copyOf(16)), "2-byte length")
        assertEquals(Sniffed.Mqtt, sniffAll(mqttConnect("MQTT", 4, intArrayOf(0x81, 0x80, 0x01)).copyOf(16)), "3-byte length")
    }

    @Test
    fun mqttWithAnUnknownLevelOrNameIsRaw() {
        assertEquals(Sniffed.Raw, sniffAll(mqttConnect("MQTT", 6).copyOf(16)))
        assertEquals(Sniffed.Raw, sniffAll(mqttConnect("MQIsdp", 4).copyOf(16)))
        assertEquals(Sniffed.Raw, sniffAll(mqttConnect("MQTX", 4).copyOf(16)))
        // CONNECT's flags must be 0.
        val flagged = mqttConnect("MQTT", 4).copyOf(16).also { it[0] = 0x12 }
        assertEquals(Sniffed.Raw, sniffAll(flagged))
    }

    @Test
    fun nothingBeforeTheTimeoutIsServerFirst() {
        assertEquals(Sniffed.ServerFirst, sniff(ByteArray(16), 0, timedOut = true))
    }

    @Test
    fun aFewBytesThenTheTimeoutIsRaw() {
        // A client-first protocol whose first message is short.
        assertEquals(Sniffed.Raw, sniff(bytes(0x16, 3, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), 3, timedOut = true))
        assertEquals(Sniffed.Raw, sniff("GE".toByteArray().copyOf(16), 2, timedOut = true))
    }

    @Test
    fun randomBytesAreRaw() {
        val rnd = java.util.Random(42)
        repeat(200) {
            val b = ByteArray(16).also(rnd::nextBytes)
            // Keep clear of the signatures' first bytes, so every sample is truly "something else".
            if (b[0].toInt() == 0x16 || b[0].toInt() == 0x10 || b[0] in 'A'.code.toByte()..'Z'.code.toByte()) b[0] = 0x7f
            assertEquals(Sniffed.Raw, sniffAll(b))
        }
        assertEquals(Sniffed.Raw, sniffAll("SSH-2.0-OpenSSH_9".toByteArray().copyOf(16)))
    }

    @Test
    fun prefixesWaitForMoreBytes() {
        assertFalse(sniffDecided("GE".toByteArray(), 2))
        assertFalse(sniffDecided(bytes(0x16, 3), 2))
        assertFalse(sniffDecided(bytes(0x10, 0x20, 0, 4, 'M'.code), 5))
        assertTrue(sniffDecided("GET ".toByteArray(), 4))
        assertTrue(sniffDecided(bytes(0x16, 3, 3, 0, 5, 1), 6))
        assertTrue(sniffDecided(bytes(0x00, 0x01), 2), "no signature starts like this")
        assertTrue(sniffDecided(ByteArray(16) { 'A'.code.toByte() }, 16), "16 bytes is the most read")
    }
}
