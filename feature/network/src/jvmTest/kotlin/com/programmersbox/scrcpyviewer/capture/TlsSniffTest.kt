package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TlsSniffTest {
    private fun clientHello(sni: String?): ByteArray {
        val engine = SSLContext.getDefault().createSSLEngine("api.example.com", 443)
        engine.useClientMode = true
        engine.sslParameters = engine.sslParameters.apply {
            serverNames = if (sni != null) listOf(SNIHostName(sni)) else emptyList()
        }
        val out = ByteBuffer.allocate(engine.session.packetBufferSize)
        engine.wrap(ByteBuffer.allocate(0), out)
        out.flip()
        return ByteArray(out.remaining()).also { out.get(it) }
    }

    @Test
    fun readsSniAndKeepsEveryByte() {
        val hello = clientHello("api.example.com")
        val tail = byteArrayOf(1, 2, 3)
        val input = ByteArrayInputStream(hello + tail)
        val read = readClientHello(input)!!
        assertEquals("api.example.com", read.sni)
        assertContentEquals(hello, read.raw)
        assertContentEquals(tail, input.readAllBytes())
    }

    @Test
    fun noSniGivesNull() {
        val read = readClientHello(ByteArrayInputStream(clientHello(null)))!!
        assertNull(read.sni)
    }

    @Test
    fun garbageAfterARecordHeaderGivesRawWithoutSni() {
        val bytes = byteArrayOf(0x16, 3, 1, 0, 4, 9, 9, 9, 9)
        val read = readClientHello(ByteArrayInputStream(bytes))!!
        assertNull(read.sni)
        assertContentEquals(bytes, read.raw)
    }
}
