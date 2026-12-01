package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Builds MQTT packets for tests. */
internal object Mq {
    fun varint(n: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var v = n
        do {
            var b = v and 0x7f
            v = v ushr 7
            if (v > 0) b = b or 0x80
            out.write(b)
        } while (v > 0)
        return out.toByteArray()
    }

    fun u16(n: Int) = byteArrayOf((n shr 8).toByte(), n.toByte())
    fun u32(n: Long) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    fun str(s: String) = s.toByteArray().let { u16(it.size) + it }
    fun bin(b: ByteArray) = u16(b.size) + b
    fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    fun packet(first: Int, body: ByteArray) = byteArrayOf(first.toByte()) + varint(body.size) + body

    /** A v5 property block: the varint length, then [props]. */
    fun props(vararg props: ByteArray): ByteArray {
        val all = props.fold(ByteArray(0)) { a, b -> a + b }
        return varint(all.size) + all
    }

    fun connect(
        level: Int = 4,
        name: String = if (level == 3) "MQIsdp" else "MQTT",
        clientId: String = "dev-1",
        username: String? = null,
        password: String? = null,
        keepAlive: Int = 60,
        clean: Boolean = true,
        properties: ByteArray = props(),
        will: Triple<String, ByteArray, Int>? = null,
        willRetain: Boolean = false,
        willProperties: ByteArray = props(),
    ): ByteArray {
        var flags = if (clean) 2 else 0
        if (will != null) flags = flags or 4 or (will.third shl 3) or (if (willRetain) 0x20 else 0)
        if (username != null) flags = flags or 0x80
        if (password != null) flags = flags or 0x40
        var body = str(name) + bytes(level, flags) + u16(keepAlive)
        if (level == 5) body += properties
        body += str(clientId)
        if (will != null) {
            if (level == 5) body += willProperties
            body += str(will.first) + bin(will.second)
        }
        if (username != null) body += str(username)
        if (password != null) body += bin(password.toByteArray())
        return packet(0x10, body)
    }

    fun publish(
        topic: String, payload: ByteArray, qos: Int = 0, retain: Boolean = false, dup: Boolean = false,
        packetId: Int = 1, v5: Boolean = false, properties: ByteArray = props(),
    ): ByteArray {
        val first = 0x30 or (if (dup) 8 else 0) or (qos shl 1) or (if (retain) 1 else 0)
        var body = str(topic)
        if (qos > 0) body += u16(packetId)
        if (v5) body += properties
        return packet(first, body + payload)
    }
}

class MqttTest {
    private class Got {
        val packets = mutableListOf<MqttPacket>()
        val notes = mutableListOf<String>()
        val versions = mutableListOf<Int>()
    }

    private fun tap(outgoing: Boolean = true, version: Int = 4, got: Got, payloadCap: Int = MqttTap.MaxPayloadBytes) =
        MqttTap(
            outgoing = outgoing, version = version, clock = { 7L }, payloadCap = payloadCap,
            onVersion = { got.versions += it }, onViolation = { got.notes += it }, onPacket = { got.packets += it },
        )

    private fun MqttTap.feed(b: ByteArray) = feed(b, 0, b.size)

    private fun decode(bytes: ByteArray, outgoing: Boolean = true, version: Int = 4): Got {
        val got = Got()
        tap(outgoing, version, got).feed(bytes)
        return got
    }

    // ---- CONNECT ----

    @Test
    fun connect311WithUsernameAndRedactedPassword() {
        val got = decode(Mq.connect(level = 4, username = "alice", password = "secret", keepAlive = 30))
        val p = got.packets.single()
        assertEquals(MqttType.Connect, p.type)
        assertTrue(p.outgoing)
        assertEquals(7L, p.at)
        val c = assertNotNull(p.connect)
        assertEquals("MQTT", c.protocolName)
        assertEquals(4, c.level)
        assertEquals("dev-1", c.clientId)
        assertEquals("alice", c.username)
        assertEquals("•••", c.password)
        assertEquals(30, c.keepAlive)
        assertTrue(c.cleanStart)
        assertNull(c.willTopic)
        assertFalse(p.toString().contains("secret"), "the password is never kept")
        assertEquals(listOf(4), got.versions)
        assertTrue(got.notes.isEmpty())
    }

    @Test
    fun connect31UsesMqIsdpLevel3() {
        val got = Got()
        val t = tap(got = got)
        t.feed(Mq.connect(level = 3))
        val c = assertNotNull(got.packets.single().connect)
        assertEquals("MQIsdp", c.protocolName)
        assertEquals(3, c.level)
        assertEquals(3, t.version)
        assertNull(c.password)
    }

    @Test
    fun connect5WithPropertiesAndWill() {
        val props = Mq.props(
            Mq.bytes(0x11) + Mq.u32(3600),
            Mq.bytes(0x21) + Mq.u16(20),
            Mq.bytes(0x26) + Mq.str("app") + Mq.str("demo"),
        )
        val willProps = Mq.props(Mq.bytes(0x18) + Mq.u32(5), Mq.bytes(0x03) + Mq.str("text/plain"))
        val got = Got()
        val t = tap(got = got)
        t.feed(
            Mq.connect(
                level = 5, username = "bob", password = "hunter2", properties = props,
                will = Triple("status/dev-1", "offline".toByteArray(), 1), willRetain = true, willProperties = willProps,
            ),
        )
        val p = got.packets.single()
        assertEquals(5, t.version)
        assertEquals(listOf(5), got.versions)
        assertEquals("3600", p.properties["Session Expiry Interval"])
        assertEquals("20", p.properties["Receive Maximum"])
        assertEquals("demo", p.properties["User Property: app"])
        val c = assertNotNull(p.connect)
        assertEquals("bob", c.username)
        assertEquals("•••", c.password)
        assertEquals("status/dev-1", c.willTopic)
        assertEquals("offline", String(c.willPayload!!.bytes))
        assertEquals(1, c.willQos)
        assertEquals(true, c.willRetain)
        assertEquals("5", c.willProperties["Will Delay Interval"])
        assertEquals("text/plain", c.willProperties["Content Type"])
        assertFalse(p.toString().contains("hunter2"))
    }

    @Test
    fun unknownProtocolNameIsAViolation() {
        val got = decode(Mq.connect(level = 4, name = "HTTP"))
        assertTrue(got.packets.isEmpty())
        assertEquals(1, got.notes.size)
    }

    // ---- CONNACK, PUBLISH, acks ----

    @Test
    fun connack5WithProperties() {
        val body = Mq.bytes(1, 0) + Mq.props(Mq.bytes(0x12) + Mq.str("auto-1"), Mq.bytes(0x22) + Mq.u16(10))
        val p = decode(Mq.packet(0x20, body), outgoing = false, version = 5).packets.single()
        assertEquals(MqttType.Connack, p.type)
        assertFalse(p.outgoing)
        assertEquals(true, p.sessionPresent)
        assertEquals(0, p.reasonCode)
        assertEquals("auto-1", p.properties["Assigned Client Identifier"])
        assertEquals("10", p.properties["Topic Alias Maximum"])
    }

    @Test
    fun connack311ReturnCode() {
        val p = decode(Mq.packet(0x20, Mq.bytes(0, 5)), outgoing = false).packets.single()
        assertEquals(false, p.sessionPresent)
        assertEquals(5, p.reasonCode)
    }

    @Test
    fun publishQos0Retained() {
        val p = decode(Mq.publish("a/b", "hi".toByteArray(), qos = 0, retain = true)).packets.single()
        assertEquals(MqttType.Publish, p.type)
        assertEquals("a/b", p.topic)
        assertEquals(0, p.qos)
        assertEquals(true, p.retain)
        assertNull(p.packetId)
        assertEquals("hi", String(p.payload!!.bytes))
        assertEquals(2L, p.payload!!.total)
    }

    @Test
    fun publishQos1AndQos2WithDup() {
        val got = decode(
            Mq.publish("q/1", "one".toByteArray(), qos = 1, packetId = 7) +
                Mq.publish("q/2", "two".toByteArray(), qos = 2, packetId = 8, dup = true),
        )
        val (a, b) = got.packets
        assertEquals(1, a.qos)
        assertEquals(7, a.packetId)
        assertEquals(false, a.retain)
        assertEquals("one", String(a.payload!!.bytes))
        assertEquals(2, b.qos)
        assertEquals(8, b.packetId)
        assertTrue(b.dup)
        assertEquals("two", String(b.payload!!.bytes))
    }

    @Test
    fun publish5PropertiesAndTopicAlias() {
        val first = Mq.publish(
            "t/x", "1".toByteArray(), qos = 1, v5 = true,
            properties = Mq.props(Mq.bytes(0x23) + Mq.u16(3), Mq.bytes(0x03) + Mq.str("application/json"), Mq.bytes(0x02) + Mq.u32(60)),
        )
        val second = Mq.publish("", "2".toByteArray(), v5 = true, properties = Mq.props(Mq.bytes(0x23) + Mq.u16(3)))
        val got = decode(first + second, version = 5)
        val (a, b) = got.packets
        assertEquals("t/x", a.topic)
        assertEquals("application/json", a.properties["Content Type"])
        assertEquals("60", a.properties["Message Expiry Interval"])
        assertEquals("3", a.properties["Topic Alias"])
        assertEquals("t/x", b.topic, "an empty topic with an alias shows the aliased topic")
        assertEquals("2", String(b.payload!!.bytes))
    }

    @Test
    fun emptyPayloadPublish() {
        val p = decode(Mq.publish("gone", ByteArray(0), retain = true)).packets.single()
        assertEquals(0L, p.payload!!.total)
        assertEquals(0, p.payload!!.bytes.size)
    }

    @Test
    fun acksKeepPacketIdAndReasonCodes() {
        val v3 = decode(Mq.packet(0x40, Mq.u16(7)), outgoing = false).packets.single()
        assertEquals(MqttType.Puback, v3.type)
        assertEquals(7, v3.packetId)
        assertNull(v3.reasonCode)

        val got = decode(
            Mq.packet(0x40, Mq.u16(7)) +
                Mq.packet(0x50, Mq.u16(8) + Mq.bytes(0x10)) +
                Mq.packet(0x62, Mq.u16(8) + Mq.bytes(0x92) + Mq.props(Mq.bytes(0x1F) + Mq.str("gone"))) +
                Mq.packet(0x70, Mq.u16(8)),
            version = 5,
        )
        assertEquals(listOf(MqttType.Puback, MqttType.Pubrec, MqttType.Pubrel, MqttType.Pubcomp), got.packets.map { it.type })
        assertEquals(listOf(0, 0x10, 0x92, 0), got.packets.map { it.reasonCode })
        assertEquals("gone", got.packets[2].properties["Reason String"])
    }

    // ---- SUBSCRIBE, UNSUBSCRIBE ----

    @Test
    fun subscribeAndSuback311() {
        val got = decode(
            Mq.packet(0x82, Mq.u16(1) + Mq.str("a/#") + Mq.bytes(1) + Mq.str("b") + Mq.bytes(0)) +
                Mq.packet(0x90, Mq.u16(1) + Mq.bytes(1, 0x80)),
        )
        val (s, a) = got.packets
        assertEquals(MqttType.Subscribe, s.type)
        assertEquals(1, s.packetId)
        assertEquals(listOf(MqttSubscription("a/#", 1, 1), MqttSubscription("b", 0, 0)), s.subscriptions)
        assertEquals(MqttType.Suback, a.type)
        assertEquals(listOf(1, 0x80), a.reasonCodes)
    }

    @Test
    fun subscribeAndSuback5() {
        val got = decode(
            Mq.packet(0x82, Mq.u16(2) + Mq.props(Mq.bytes(0x0B) + Mq.varint(300)) + Mq.str("x/+") + Mq.bytes(0x2D)) +
                Mq.packet(0x90, Mq.u16(2) + Mq.props(Mq.bytes(0x1F) + Mq.str("ok")) + Mq.bytes(1, 0x87)),
            version = 5,
        )
        val (s, a) = got.packets
        assertEquals("300", s.properties["Subscription Identifier"])
        assertEquals(listOf(MqttSubscription("x/+", 1, 0x2D)), s.subscriptions)
        assertEquals("ok", a.properties["Reason String"])
        assertEquals(listOf(1, 0x87), a.reasonCodes)
    }

    @Test
    fun unsubscribeAndUnsuback5() {
        val got = decode(
            Mq.packet(0xA2, Mq.u16(3) + Mq.props() + Mq.str("a/#") + Mq.str("b")) +
                Mq.packet(0xB0, Mq.u16(3) + Mq.props() + Mq.bytes(0, 0x11)),
            version = 5,
        )
        val (u, a) = got.packets
        assertEquals(MqttType.Unsubscribe, u.type)
        assertEquals(3, u.packetId)
        assertEquals(listOf("a/#", "b"), u.subscriptions.map { it.filter })
        assertEquals(MqttType.Unsuback, a.type)
        assertEquals(listOf(0, 0x11), a.reasonCodes)
    }

    // ---- PING, DISCONNECT, AUTH ----

    @Test
    fun pingRequestAndResponse() {
        val got = decode(Mq.bytes(0xC0, 0, 0xD0, 0))
        assertEquals(listOf(MqttType.Pingreq, MqttType.Pingresp), got.packets.map { it.type })
        assertEquals(listOf(2L, 2L), got.packets.map { it.size })
    }

    @Test
    fun disconnect311And5() {
        assertNull(decode(Mq.bytes(0xE0, 0)).packets.single().reasonCode)
        val p = decode(Mq.packet(0xE0, Mq.bytes(0x04) + Mq.props(Mq.bytes(0x1F) + Mq.str("bye"))), version = 5).packets.single()
        assertEquals(MqttType.Disconnect, p.type)
        assertEquals(4, p.reasonCode)
        assertEquals("bye", p.properties["Reason String"])
        assertEquals(0, decode(Mq.bytes(0xE0, 0), version = 5).packets.single().reasonCode)
    }

    @Test
    fun auth5RedactsAuthenticationData() {
        val p = decode(
            Mq.packet(0xF0, Mq.bytes(0x18) + Mq.props(Mq.bytes(0x15) + Mq.str("SCRAM-SHA-1"), Mq.bytes(0x16) + Mq.bin("n,,n=user".toByteArray()))),
            version = 5,
        ).packets.single()
        assertEquals(MqttType.Auth, p.type)
        assertEquals(0x18, p.reasonCode)
        assertEquals("SCRAM-SHA-1", p.properties["Authentication Method"])
        assertFalse(p.toString().contains("user"))
        assertTrue(p.properties.getValue("Authentication Data").startsWith("•••"))
    }

    @Test
    fun authBefore5IsAViolation() {
        val got = decode(Mq.bytes(0xF0, 0, 0xC0, 0))
        assertTrue(got.packets.isEmpty())
        assertEquals(1, got.notes.size)
    }

    @Test
    fun unknownPropertyIsShownByHexIdAndEndsTheBlock() {
        val p = decode(Mq.packet(0xE0, Mq.bytes(0) + Mq.props(Mq.bytes(0x1F) + Mq.str("r"), Mq.bytes(0x7E, 0xAB, 0xCD))), version = 5)
            .packets.single()
        assertEquals("r", p.properties["Reason String"])
        assertEquals("abcd", p.properties["0x7e"])
    }

    // ---- framing ----

    private fun conversation5(): ByteArray =
        Mq.connect(level = 5, username = "u", password = "p", properties = Mq.props(Mq.bytes(0x11) + Mq.u32(10))) +
            Mq.packet(0x82, Mq.u16(1) + Mq.props() + Mq.str("a/#") + Mq.bytes(1)) +
            Mq.publish("a/b", ByteArray(300) { it.toByte() }, qos = 1, retain = true, v5 = true, properties = Mq.props(Mq.bytes(0x03) + Mq.str("x"))) +
            Mq.bytes(0xC0, 0) +
            Mq.packet(0xA2, Mq.u16(2) + Mq.props() + Mq.str("a/#")) +
            Mq.packet(0xE0, Mq.bytes(0) + Mq.props())

    /** Packets as comparable values: payload taps (identity-equal) replaced by their bytes. */
    private fun MqttPacket.comparable() = listOf(
        copy(payload = null, connect = connect?.copy(willPayload = null)),
        payload?.bytes?.toList(), payload?.total,
    )

    @Test
    fun splitAtEveryByteBoundaryDecodesTheSame() {
        val bytes = conversation5()
        val whole = decode(bytes).packets.map { it.comparable() }
        assertEquals(6, whole.size)
        for (k in 0..bytes.size) {
            val got = Got()
            val t = tap(got = got)
            t.feed(bytes, 0, k)
            t.feed(bytes, k, bytes.size - k)
            assertEquals(whole, got.packets.map { it.comparable() }, "split at $k")
            assertTrue(got.notes.isEmpty())
        }
        val got = Got()
        val t = tap(got = got)
        for (i in bytes.indices) t.feed(bytes, i, 1)
        assertEquals(whole, got.packets.map { it.comparable() }, "one byte at a time")
    }

    @Test
    fun fourByteRemainingLengthAndPayloadCap() {
        val payload = ByteArray(3 * 1024 * 1024) { (it % 253).toByte() }
        val packet = Mq.publish("big", payload)
        assertEquals(4, packet.size - 1 - (2 + 3 + payload.size), "the remaining length takes 4 bytes")
        val got = Got()
        val t = tap(got = got)
        var i = 0
        while (i < packet.size) {
            val n = minOf(16 * 1024, packet.size - i)
            t.feed(packet, i, n)
            i += n
        }
        t.feed(Mq.bytes(0xC0, 0))
        val p = got.packets.first()
        assertEquals("big", p.topic)
        assertEquals(MqttTap.MaxPayloadBytes, p.payload!!.bytes.size)
        assertEquals(payload.size.toLong(), p.payload!!.total)
        assertTrue(p.payload!!.truncated)
        assertContentEquals(payload.copyOf(MqttTap.MaxPayloadBytes), p.payload!!.bytes)
        assertEquals(MqttType.Pingreq, got.packets[1].type, "framing continues after a big packet")
    }

    @Test
    fun oneMegabytePayloadIsCappedAndTotalCounted() {
        val payload = ByteArray(1024 * 1024) { 1 }
        val got = Got()
        tap(got = got, payloadCap = 64 * 1024).feed(Mq.publish("m", payload))
        val p = got.packets.single()
        assertEquals(64 * 1024, p.payload!!.bytes.size)
        assertEquals(1024L * 1024, p.payload!!.total)

        val full = decode(Mq.publish("m", payload)).packets.single()
        assertEquals(1024 * 1024, full.payload!!.bytes.size)
        assertFalse(full.payload!!.truncated)
    }

    @Test
    fun malformedVarintGoesInertWithOneNote() {
        val got = Got()
        val t = tap(got = got)
        t.feed(Mq.bytes(0x30, 0xFF, 0xFF, 0xFF, 0xFF, 0x01))
        t.feed(Mq.bytes(0xC0, 0))
        assertTrue(t.inert)
        assertTrue(got.packets.isEmpty())
        assertEquals(1, got.notes.size)
    }

    @Test
    fun reservedTypeAndBadFlagsAreViolations() {
        assertEquals(1, decode(Mq.bytes(0x00, 0)).notes.size)
        assertEquals(1, decode(Mq.packet(0x80, Mq.u16(1) + Mq.str("a") + Mq.bytes(0))).notes.size)
        assertEquals(1, decode(Mq.packet(0x36, Mq.str("a") + Mq.u16(1))).notes.size, "QoS 3")
    }

    @Test
    fun stringPastTheEndIsAViolation() {
        val got = decode(Mq.packet(0x82, Mq.u16(1) + Mq.u16(50) + "a".toByteArray()) + Mq.bytes(0xC0, 0))
        assertTrue(got.packets.isEmpty())
        assertEquals(1, got.notes.size)
    }

    @Test
    fun hugeControlPacketIsKeptUndecodedAndFramingContinues() {
        val filters = ByteArrayOutputStream()
        repeat(4_000) { filters.write(Mq.str("topic/filter/number/$it")); filters.write(1) }
        val got = decode(Mq.packet(0x82, Mq.u16(1) + filters.toByteArray()) + Mq.bytes(0xC0, 0))
        assertEquals(listOf(MqttType.Subscribe, MqttType.Pingreq), got.packets.map { it.type })
        assertTrue(got.packets[0].undecoded)
        assertTrue(got.notes.isEmpty())
    }

    @Test
    fun garbageNeverThrows() {
        val rnd = Random(1234)
        repeat(500) {
            val got = Got()
            val t = tap(got = got, version = if (it % 2 == 0) 4 else 5)
            val b = ByteArray(rnd.nextInt(1, 400)).also(rnd::nextBytes)
            var i = 0
            while (i < b.size) {
                val n = rnd.nextInt(1, 30).coerceAtMost(b.size - i)
                t.feed(b, i, n)
                i += n
            }
            assertTrue(got.notes.size <= 1)
        }
    }

    // ---- both directions ----

    @Test
    fun serverBytesBeforeTheConnectWaitForItsVersion() {
        val got = mutableListOf<MqttPacket>()
        val conv = MqttConversation(clock = { 1L }, onViolation = {}, onPacket = { got += it })
        val connack = Mq.packet(0x20, Mq.bytes(0, 0) + Mq.props(Mq.bytes(0x12) + Mq.str("auto-1")))
        conv.feedDown(connack, 0, connack.size)
        assertTrue(got.isEmpty())
        val connect = Mq.connect(level = 5)
        conv.feedUp(connect, 0, connect.size)
        assertEquals(listOf(MqttType.Connect, MqttType.Connack), got.map { it.type })
        assertEquals("auto-1", got[1].properties["Assigned Client Identifier"])
    }

    @Test
    fun aBrokenStreamStopsItsDirectionWithItsReason() {
        val got = mutableListOf<MqttPacket>()
        val notes = mutableListOf<String>()
        val conv = MqttConversation(clock = { 1L }, onViolation = { notes += it }, onPacket = { got += it })
        val connect = Mq.connect(level = 4)
        conv.feedUp(connect, 0, connect.size)
        conv.breakDown("Websocket compression failed")
        val ping = Mq.bytes(0xD0, 0)
        conv.feedDown(ping, 0, ping.size)
        val req = Mq.bytes(0xC0, 0)
        conv.feedUp(req, 0, req.size)
        assertEquals(listOf("Websocket compression failed"), notes)
        assertEquals(listOf(MqttType.Connect, MqttType.Pingreq), got.map { it.type })
    }
}
