package com.programmersbox.scrcpyviewer.capture

import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShaperTest {
    /** A fake clock that sleeping moves forward. */
    private class Time {
        var now = 1_000L
        val sleeps = mutableListOf<Long>()
        fun shaper(random: () -> Double = { 1.0 }, onSleep: (Long) -> Unit = {}) =
            Shaper(clock = { now }, sleep = { ms -> sleeps += ms; now += ms; onSleep(ms) }, random = random)
    }

    @Test
    fun presetsHaveTheSpecNumbers() {
        assertEquals(NetworkCondition(ConditionPreset.Slow3G, 400, 400, 400, 0), NetworkCondition.of(ConditionPreset.Slow3G))
        assertEquals(NetworkCondition(ConditionPreset.Fast3G, 150, 1600, 750, 0), NetworkCondition.of(ConditionPreset.Fast3G))
        assertEquals(NetworkCondition(ConditionPreset.LossyWifi, 40, 20000, 10000, 8), NetworkCondition.of(ConditionPreset.LossyWifi))
        assertEquals(NetworkCondition(ConditionPreset.Custom, 250, 1000, 500, 2), NetworkCondition.of(ConditionPreset.Custom))
        assertEquals(NetworkCondition(ConditionPreset.Custom, 2000, 50, 20000, 50), NetworkCondition.custom(5000, 10, 99999, 90))
        assertTrue(NetworkCondition.Normal.isNormal)
        assertTrue(NetworkCondition.of(ConditionPreset.Offline).isOffline)
    }

    @Test
    fun normalAddsNothing() {
        val t = Time()
        val s = t.shaper()
        val f = s.flow()
        f.connect()
        assertTrue(f.down(16384))
        assertTrue(f.up(16384))
        assertEquals(emptyList(), t.sleeps)
        assertEquals(0L, f.addedMs)
        assertFalse(s.active)
    }

    @Test
    fun latencyDelaysConnectOnceAndHalvesPerDirection() {
        val t = Time()
        val s = t.shaper().apply { condition = NetworkCondition(ConditionPreset.Custom, 400, null, null, 0) }
        val f = s.flow()
        f.connect()
        assertEquals(400L, f.addedMs)
        f.down(1)
        assertEquals(600L, f.addedMs)
        // Data right behind the first chunk isn't charged again.
        f.down(1)
        assertEquals(600L, f.addedMs)
    }

    @Test
    fun bucketLimitsRate() {
        val t = Time()
        val s = t.shaper().apply { condition = NetworkCondition(ConditionPreset.Custom, 0, 400, null, 0) }
        val f = s.flow()
        f.down(50_000)
        // 50 000 B at 400 kbps (50 000 B/s): about a second.
        assertTrue(f.addedMs in 950..1050, "${f.addedMs}")
    }

    @Test
    fun bucketIsSharedAcrossFlows() {
        val t = Time()
        val s = t.shaper().apply { condition = NetworkCondition(ConditionPreset.Custom, 0, 400, null, 0) }
        val a = s.flow()
        val b = s.flow()
        a.down(25_000)
        b.down(25_000)
        assertTrue(t.now - 1_000 in 950..1050, "${t.now - 1_000}")
    }

    @Test
    fun lossStallsAndResetsAfterThree() {
        val t = Time()
        val s = t.shaper(random = { 0.0 }).apply { condition = NetworkCondition(ConditionPreset.Custom, 0, null, null, 10) }
        val f = s.flow()
        assertTrue(f.down(10))
        assertTrue(f.down(10))
        assertFalse(f.down(10), "the third stall in a row resets the flow")
        assertEquals(600L, f.addedMs)
    }

    @Test
    fun lowLossStallsButNeverResets() {
        val t = Time()
        val s = t.shaper(random = { 0.0 }).apply { condition = NetworkCondition(ConditionPreset.Custom, 0, null, null, 2) }
        val f = s.flow()
        repeat(5) { assertTrue(f.down(10)) }
    }

    @Test
    fun aChangeWakesWaiters() {
        val t = Time()
        lateinit var s: Shaper
        val slept = AtomicInteger()
        s = t.shaper(onSleep = { if (slept.incrementAndGet() == 2) s.condition = NetworkCondition.Normal })
        s.condition = NetworkCondition(ConditionPreset.Custom, 0, 50, null, 0)
        val f = s.flow()
        f.down(16_000)
        // 16 000 B at 50 kbps is 2.5 s; Normal after the second slice ends the wait.
        assertTrue(t.now - 1_000 <= 100, "${t.now - 1_000}")
    }

    @Test
    fun offlineClosesTrackedFlowsAndRefusesNew() {
        val s = Time().shaper()
        var closed = 0
        s.flow().track { closed++ }
        assertFalse(s.refuseNew())
        s.condition = NetworkCondition.of(ConditionPreset.Offline)
        assertEquals(1, closed)
        assertTrue(s.refuseNew())
        s.condition = NetworkCondition.Normal
        assertFalse(s.refuseNew())
    }

    @Test
    fun datagramsDropOnLossAndOffline() {
        val s = Time().shaper(random = { 0.0 })
        assertTrue(s.datagram(Direction.Down, 100))
        s.condition = NetworkCondition(ConditionPreset.Custom, 0, null, null, 1)
        assertFalse(s.datagram(Direction.Down, 100))
        s.condition = NetworkCondition.of(ConditionPreset.Offline)
        assertFalse(s.datagram(Direction.Up, 100))
    }

    @Test
    fun summaryText() {
        assertEquals("400 ms · 400 kbps down · 400 kbps up", NetworkCondition.of(ConditionPreset.Slow3G).summary())
        assertEquals("150 ms · 1.6 Mbps down · 750 kbps up", NetworkCondition.of(ConditionPreset.Fast3G).summary())
        assertEquals("40 ms · 20 Mbps down · 10 Mbps up · 8% loss", NetworkCondition.of(ConditionPreset.LossyWifi).summary())
        assertEquals("No connection", NetworkCondition.of(ConditionPreset.Offline).summary())
    }

    @Test
    fun aFlowsFirstExchangeCountsItsConnect() {
        val t = Time()
        val s = t.shaper().apply { condition = NetworkCondition.of(ConditionPreset.Slow3G) }
        val f = s.flow()
        f.connect()
        assertEquals(400L, f.addedMs)
        assertEquals(0L, f.claimBase(), "the first exchange counts the connect")
        assertEquals(400L, f.claimBase(), "a reused flow counts from now")
    }

    @Test
    fun smallPiecesLoseNoMoreThanBigOnes() {
        val t = Time()
        val s = t.shaper(random = { 0.05 }).apply { condition = NetworkCondition.custom(0, 20000, 20000, 8) }
        val f = s.flow()
        assertTrue(f.down(1024), "a 1 KB piece rolls 1/16 of the loss")
        val stalled = t.sleeps.any { it >= Shaper.RETRANSMIT_MS }
        assertFalse(stalled, "no loss stall for a small piece: ${t.sleeps}")
        f.down(Shaper.CHUNK)
        assertTrue(t.sleeps.sum() >= Shaper.RETRANSMIT_MS, "a whole chunk can be lost: ${t.sleeps}")
    }

    @Test
    fun offlinePassesNothingOnAnOpenFlow() {
        val t = Time()
        val s = t.shaper()
        val f = s.flow()
        s.condition = NetworkCondition.of(ConditionPreset.Offline)
        assertFalse(f.down(10))
        assertFalse(f.up(10))
    }

    @Test
    fun datagramDelayAnswersWithoutSleeping() {
        val t = Time()
        val s = t.shaper().apply { condition = NetworkCondition.custom(400, 20000, 20000, 0) }
        assertEquals(200L, s.datagramDelay(Direction.Up, 100))
        assertEquals(emptyList(), t.sleeps)
        s.condition = NetworkCondition.of(ConditionPreset.Offline)
        assertEquals(-1L, s.datagramDelay(Direction.Up, 100))
    }
}
