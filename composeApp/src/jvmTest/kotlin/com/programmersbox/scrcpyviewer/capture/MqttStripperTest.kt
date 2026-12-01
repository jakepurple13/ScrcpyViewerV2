package com.programmersbox.scrcpyviewer.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MqttStripperTest {
    private fun tap(n: Int) = BodyTap().also { it.append(ByteArray(n), 0, n) }

    private fun pub(i: Int) = MqttPacket(
        MqttType.Publish, outgoing = i % 2 == 0, at = i.toLong(), topic = "t/$i", qos = 1, retain = false, packetId = i,
        payload = tap(1_000), properties = mapOf("User Property: k" to "v".repeat(1_000)), size = 1_010,
    )

    @Test
    fun keepsMetadataAndDropsPayloads() {
        val s = MqttStripper()
        val out = s.strip(List(3, ::pub), 0)
        assertEquals(0L, out.dropped)
        assertEquals(listOf("t/0", "t/1", "t/2"), out.packets.map { it.topic })
        assertEquals(listOf(0L, 1L, 2L), out.packets.map { it.at })
        assertEquals(listOf(0, 1, 2), out.packets.map { it.packetId })
        assertEquals(1_010, out.packets[0].size)
        out.packets.forEach {
            assertNull(it.payload)
            assertTrue(it.properties.isEmpty())
            assertTrue(it.heldBytes < 200, "${it.heldBytes}")
        }
    }

    @Test
    fun followsASlidingWindowWithoutRedoingOldPackets() {
        val s = MqttStripper()
        val all = List(10, ::pub)
        val first = s.strip(all.subList(0, 4), 0)
        val second = s.strip(all.subList(2, 7), 2) // two dropped from the front, three appended
        assertEquals(listOf("t/2", "t/3", "t/4", "t/5", "t/6"), second.packets.map { it.topic })
        assertEquals(2L, second.dropped)
        assertTrue(first.packets[2] === second.packets[0], "earlier packets are reused, not stripped again")
        assertEquals(listOf("t/0", "t/1", "t/2", "t/3"), first.packets.map { it.topic }, "earlier results do not change")
        val third = s.strip(all.subList(9, 10), 9) // jumped past everything kept
        assertEquals(listOf("t/9"), third.packets.map { it.topic })
        assertEquals(listOf("t/2", "t/3", "t/4", "t/5", "t/6"), second.packets.map { it.topic })
    }

    @Test
    fun keepsOnlyTheLastPacketsAndCountsTheRestAsDropped() {
        val s = MqttStripper()
        val long = "x".repeat(2_000)
        val subs = List(100) { MqttSubscription(long, 1, 1) } // shared: 5,000 copies would not fit the test heap
        val codes = List(100) { 0 }
        fun big(i: Int) = pub(i).copy(topic = "t/$i/$long", subscriptions = subs, reasonCodes = codes)
        val all = List(MaxMqttPackets + 10, ::big)
        val out = s.strip(all.subList(10, all.size), 10) // the recorder already dropped 10
        assertEquals(MqttStripper.MaxKept, out.packets.size)
        assertEquals(MaxMqttPackets + 10L - MqttStripper.MaxKept, out.dropped)
        assertTrue(out.packets.first().topic!!.startsWith("t/${MaxMqttPackets + 10 - MqttStripper.MaxKept}/"))
        assertTrue(out.packets.last().topic!!.startsWith("t/${MaxMqttPackets + 9}/"))
        val held = out.packets.sumOf { it.heldBytes }
        assertTrue(held <= MqttStripper.MaxKept * 4L * 1024, "$held")
        // The next report (one more packet) slides the kept window by one.
        val next = s.strip(all.subList(11, all.size) + big(MaxMqttPackets + 10), 11)
        assertEquals(MqttStripper.MaxKept, next.packets.size)
        assertEquals(out.dropped + 1, next.dropped)
        assertTrue(out.packets[1] === next.packets[0])
    }

    @Test
    fun longStringsAreCut() {
        val p = MqttPacket(
            MqttType.Subscribe, outgoing = true, at = 0, packetId = 1,
            subscriptions = List(100) { MqttSubscription("f".repeat(10_000), 1, 1) },
            reasonCodes = List(100) { 0 },
        )
        val out = MqttStripper().strip(listOf(p.copy(), p.copy(type = MqttType.Publish, topic = "x".repeat(10_000), subscriptions = emptyList())), 0)
        assertTrue(out.packets.all { it.heldBytes < 4 * 1024 }, out.packets.map { it.heldBytes }.toString())
        assertEquals(MqttStripper.MaxChars, out.packets[1].topic!!.length)
        assertEquals(MqttStripper.MaxItems, out.packets[0].subscriptions.size)
    }
}
