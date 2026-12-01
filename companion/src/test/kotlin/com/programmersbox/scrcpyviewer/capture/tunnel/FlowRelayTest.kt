package com.programmersbox.scrcpyviewer.capture.tunnel

import com.programmersbox.scrcpyviewer.capture.protocol.Proto
import com.programmersbox.scrcpyviewer.capture.protocol.RelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHandshake
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeaderV3
import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import com.programmersbox.scrcpyviewer.capture.protocol.readRelayHandshake
import com.programmersbox.scrcpyviewer.capture.protocol.writeRelayAck
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The SOCKS server and relay against a fake desktop, with this test playing hev. */
class FlowRelayTest {
    private val headers = LinkedBlockingQueue<RelayHeaderV3>()
    @Volatile private var ack = RelayAck.Ok
    private val desktop = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val flows = LinkedBlockingQueue<Int>()
    private val relay = FlowRelay(desktop.localPort, { _, _, _ -> 10149 }, { flows += it }, {})
    private val socks = SocksServer("pw", relay::handle, log = {})

    init {
        thread(isDaemon = true) {
            while (!desktop.isClosed) {
                val s = runCatching { desktop.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    s.use {
                        val h = (readRelayHandshake(it.getInputStream()) as RelayHandshake.V3).header
                        headers += h
                        writeRelayAck(it.getOutputStream(), ack)
                        if (ack == RelayAck.Ok) it.getInputStream().copyTo(it.getOutputStream()) // echo
                    }
                }
            }
        }
        socks.start()
    }

    @AfterTest
    fun close() {
        socks.stopAccepting()
        socks.closeAll()
        relay.closeAll()
        desktop.close()
    }

    private fun hev(user: String, cmd: Int, addr: ByteArray, port: Int): Pair<Socket, Int> {
        val s = Socket("127.0.0.1", socks.port)
        s.soTimeout = 5_000
        val d = DataOutputStream(s.getOutputStream())
        d.write(byteArrayOf(5, 1, 2, 1)); d.writeByte(user.length); d.write(user.toByteArray()); d.writeByte(2); d.write("pw".toByteArray())
        d.write(byteArrayOf(5, cmd.toByte(), 0, 1)); d.write(addr); d.writeShort(port)
        val r = ByteArray(14).also { DataInputStream(s.getInputStream()).readFully(it) }
        return s to r[5].toInt()
    }

    @Test
    fun `a TCP flow is relayed with v3, attributed, and echoed after the ack`() {
        val (s, rep) = hev("tcp|198.18.0.1|40000|10.0.2.2|1883", 1, byteArrayOf(10, 0, 2, 2), 1883)
        assertEquals(SOCKS_SUCCEEDED, rep)
        val h = headers.poll(5, TimeUnit.SECONDS)!!
        assertEquals(10149, h.uid)
        assertEquals(UidReason.Resolved, h.reason)
        assertEquals(Proto.TCP, h.proto)
        assertEquals(1883, h.dst!!.port)
        s.getOutputStream().write("hi".toByteArray())
        assertContentEquals("hi".toByteArray(), ByteArray(2).also { DataInputStream(s.getInputStream()).readFully(it) })
        assertEquals(10149, flows.poll(5, TimeUnit.SECONDS))
        s.close()
    }

    @Test
    fun `a failed ack becomes the matching SOCKS error`() {
        ack = RelayAck.Unreachable
        val (s, rep) = hev("tcp|FD00:5C::1|1|0.0.0.0|0", 1, byteArrayOf(0, 0, 0, 0), 443)
        // A tuple with a wildcard TCP destination is not a flow: general failure, nothing relayed.
        assertEquals(SOCKS_GENERAL_FAILURE, rep)
        s.close()
        val (s2, rep2) = hev("tcp|198.18.0.1|2|1.1.1.1|443", 1, byteArrayOf(1, 1, 1, 1), 443)
        assertEquals(SOCKS_HOST_UNREACHABLE, rep2)
        s2.close()
    }

    @Test
    fun `the Private DNS probe is refused without reaching the desktop`() {
        val (s, rep) = hev("tcp|10.0.2.16|35096|198.18.0.2|853", 1, byteArrayOf(-58, 18, 0, 2), 853)
        assertEquals(SOCKS_CONNECTION_REFUSED, rep)
        assertNull(headers.poll(200, TimeUnit.MILLISECONDS))
        s.close()
    }

    @Test
    fun `UDP to 443 is dropped while QUIC is blocked`() {
        val (s, rep) = hev("udp|198.18.0.1|41000|0.0.0.0|0", 5, byteArrayOf(0, 0, 0, 0), 0)
        assertEquals(SOCKS_SUCCEEDED, rep)
        val h = headers.poll(5, TimeUnit.SECONDS)!!
        assertEquals(Proto.UDP, h.proto)
        assertNull(h.dst)
        fun frame(port: Int, data: String): ByteArray {
            val b = ByteArrayOutputStream()
            DataOutputStream(b).apply { writeShort(data.length); writeByte(3 + 7); writeByte(1); write(byteArrayOf(10, 0, 2, 2)); writeShort(port); write(data.toByteArray()) }
            return b.toByteArray()
        }
        s.getOutputStream().write(frame(443, "quic") + frame(9999, "ping"))
        val echoed = ByteArray(frame(9999, "ping").size).also { DataInputStream(s.getInputStream()).readFully(it) }
        assertContentEquals(frame(9999, "ping"), echoed)
        s.close()
    }
}
