package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PacketRingTest {
    private fun pkt(ms: Long, key: Boolean = false, config: Boolean = false, size: Int = 1_000) =
        MediaPacket(ptsUs = ms * 1000, isConfig = config, isKeyFrame = key, data = ByteArray(size))

    /** A packet every 100 ms from [fromMs] to [toMs], a key frame every 2 s. */
    private fun PacketRing.feed(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) {
            push(pkt(t, key = t % 2_000 == 0L), t)
            t += 100
        }
    }

    @Test
    fun audioConfigChangesAreAlwaysApplied() {
        val ring = PacketRing(windowMs = 5_000, video = false)
        ring.push(pkt(0, config = true, size = 1), 0)
        ring.push(pkt(10), 10)
        ring.push(MediaPacket(0, true, false, ByteArray(2)), 20)
        assertEquals(2, ring.snapshot()!!.config!!.data.size, "second config applied")
        ring.push(MediaPacket(0, true, false, ByteArray(3)), 30)
        assertEquals(3, ring.snapshot()!!.config!!.data.size, "and the third")
    }

    @Test
    fun trimsToTheWindowFromAKeyFrame() {
        val ring = PacketRing(windowMs = 5_000, video = true)
        ring.push(pkt(0, config = true, size = 30), 0)
        ring.feed(0, 20_000)
        val s = assertNotNull(ring.snapshot())
        val first = s.packets.first()
        assertTrue(first.packet.isKeyFrame, "starts on a key frame")
        assertTrue(s.startMs <= 20_000 - 5_000, "covers the window: ${s.startMs}")
        // The newest key frame at or before the cut: 14 s (15 s is the cut, key frames every 2 s).
        assertEquals(14_000, s.startMs)
        assertEquals(20_000, s.endMs)
    }

    @Test
    fun youngStreamKeepsAll() {
        val ring = PacketRing(windowMs = 60_000, video = true)
        ring.feed(0, 3_000)
        assertEquals(31, assertNotNull(ring.snapshot()).packets.size)
    }

    @Test
    fun noKeyFrameYetIsNull() {
        val ring = PacketRing(windowMs = 5_000, video = true)
        ring.push(pkt(100), 100)
        ring.push(pkt(200), 200)
        assertNull(ring.snapshot())
    }

    @Test
    fun configIsHeldNotListed() {
        val ring = PacketRing(windowMs = 5_000, video = true)
        ring.push(pkt(0, config = true, size = 30), 0)
        ring.feed(0, 1_000)
        val s = assertNotNull(ring.snapshot())
        assertEquals(30, s.config?.data?.size)
        assertTrue(s.packets.none { it.packet.isConfig })
    }

    @Test
    fun sizeChangeStartsAfterTheNextKeyFrame() {
        val ring = PacketRing(windowMs = 60_000, video = true)
        ring.push(pkt(0, config = true, size = 30), 0)
        ring.feed(0, 5_000)
        ring.sizeChanged()
        ring.push(pkt(5_050, config = true, size = 40), 5_050)
        ring.push(pkt(5_100), 5_100) // a delta frame still of the old size
        ring.push(pkt(5_200, key = true), 5_200)
        ring.push(pkt(5_300), 5_300)
        val s = assertNotNull(ring.snapshot())
        assertEquals(5_200, s.startMs, "one size: from the first key frame after the change")
        assertEquals(40, s.config?.data?.size)
        assertEquals(2, s.packets.size)
    }

    @Test
    fun shorterWindowTrimsAtOnce() {
        val ring = PacketRing(windowMs = 120_000, video = true)
        ring.feed(0, 60_000)
        val before = ring.bytes
        ring.setWindow(5_000)
        assertTrue(ring.bytes < before / 5, "${ring.bytes} of $before")
        assertEquals(54_000, assertNotNull(ring.snapshot()).startMs)
    }

    @Test
    fun audioTrimsByTime() {
        val ring = PacketRing(windowMs = 1_000, video = false)
        for (t in 0L..5_000L step 100) ring.push(pkt(t), t)
        val s = assertNotNull(ring.snapshot())
        assertEquals(4_000, s.startMs)
        assertEquals(11, s.packets.size)
    }

    @Test
    fun bytesCountsPayloads() {
        val ring = PacketRing(windowMs = 60_000, video = true)
        ring.push(pkt(0, config = true, size = 30), 0)
        ring.feed(0, 900)
        assertEquals(10 * 1_000L + 30, ring.bytes)
        ring.clear()
        assertEquals(0, ring.bytes)
        assertNull(ring.snapshot())
    }

    @Test
    fun aSnapshotBetweenSizeChangeAndKeyFrameHasOneSize() {
        val ring = PacketRing(60_000, video = true)
        ring.push(MediaPacket(0, true, false, byteArrayOf(1)), 0)
        ring.push(MediaPacket(0, false, true, ByteArray(10)), 0)
        ring.push(MediaPacket(0, false, false, ByteArray(10)), 10)
        ring.sizeChanged()
        ring.push(MediaPacket(0, true, false, byteArrayOf(2)), 20)
        ring.push(MediaPacket(0, false, false, ByteArray(10)), 30)
        val s = assertNotNull(ring.snapshot())
        assertEquals(listOf(0L, 10L), s.packets.map { it.atMs }, "the new size's delta frames wait for its key frame")
        assertContentEquals(byteArrayOf(1), s.config!!.data)
    }
}
