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
        assertEquals(listOf("t/0", "t/1", "t/2"), out.map { it.topic })
        assertEquals(listOf(0L, 1L, 2L), out.map { it.at })
        assertEquals(listOf(0, 1, 2), out.map { it.packetId })
        assertEquals(1_010, out[0].size)
        out.forEach {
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
        assertEquals(listOf("t/2", "t/3", "t/4", "t/5", "t/6"), second.map { it.topic })
        assertTrue(first[2] === second[0], "earlier packets are reused, not stripped again")
        assertEquals(listOf("t/0", "t/1", "t/2", "t/3"), first.map { it.topic }, "earlier results do not change")
        val third = s.strip(all.subList(9, 10), 9) // jumped past everything kept
        assertEquals(listOf("t/9"), third.map { it.topic })
        assertEquals(listOf("t/2", "t/3", "t/4", "t/5", "t/6"), second.map { it.topic })
    }

    @Test
    fun longStringsAreCut() {
        val p = MqttPacket(
            MqttType.Subscribe, outgoing = true, at = 0, packetId = 1,
            subscriptions = List(100) { MqttSubscription("f".repeat(10_000), 1, 1) },
            reasonCodes = List(100) { 0 },
        )
        val out = MqttStripper().strip(listOf(p.copy(), p.copy(type = MqttType.Publish, topic = "x".repeat(10_000), subscriptions = emptyList())), 0)
        assertTrue(out.all { it.heldBytes < 16 * 1024 }, out.map { it.heldBytes }.toString())
        assertEquals(MqttStripper.MaxChars, out[1].topic!!.length)
    }
}
