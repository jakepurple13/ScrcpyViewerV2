package com.programmersbox.scrcpyviewer.capture.layout

import com.programmersbox.scrcpyviewer.capture.protocol.LAYOUT_OFF_DELAY_MS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OffOnDisconnectTest {
    private class Store(override var offOnDisconnect: Boolean = false) : FlagStore

    private class Scheduler {
        val pending = mutableListOf<Pair<Long, () -> Unit>>()
        var cancelled = 0
        fun schedule(delay: Long, action: () -> Unit): Cancel {
            val entry = delay to action
            pending += entry
            return Cancel { if (pending.remove(entry)) cancelled++ }
        }
        fun runAll() = pending.toList().also { pending.clear() }.forEach { it.second() }
    }

    private val store = Store()
    private val scheduler = Scheduler()
    private var turnedOff = 0
    private var connected = false
    private val off = OffOnDisconnect(store, scheduler::schedule, isConnected = { connected }) { turnedOff++ }

    @Test
    fun goneWithTheFlagTurnsOffAfter10s() {
        off.onClientConnected()
        off.onHello(offOnDisconnect = true)
        off.onClientGone()
        assertEquals(listOf(LAYOUT_OFF_DELAY_MS), scheduler.pending.map { it.first })
        scheduler.runAll()
        assertEquals(1, turnedOff)
    }

    @Test
    fun goneWithoutTheFlagStaysOn() {
        off.onClientConnected()
        off.onHello(offOnDisconnect = false)
        off.onClientGone()
        assertTrue(scheduler.pending.isEmpty())
        assertEquals(0, turnedOff)
    }

    @Test
    fun aClientInTimeCancelsTheTurnOff() {
        off.onHello(offOnDisconnect = true)
        off.onClientGone()
        off.onClientConnected()
        assertTrue(scheduler.pending.isEmpty())
        assertEquals(1, scheduler.cancelled)
        assertEquals(0, turnedOff)
    }

    @Test
    fun afterARebootTheTimerArmsWhenTheFlagWasStored() {
        store.offOnDisconnect = true
        off.onServiceConnected()
        assertEquals(listOf(LAYOUT_OFF_DELAY_MS), scheduler.pending.map { it.first })
        off.onClientConnected()
        assertTrue(scheduler.pending.isEmpty(), "a desktop reconnecting in time keeps it on")
    }

    @Test
    fun afterARebootWithoutTheFlagNothingArms() {
        off.onServiceConnected()
        assertTrue(scheduler.pending.isEmpty())
    }

    @Test
    fun helloFalseClearsTheStoredFlag() {
        store.offOnDisconnect = true
        off.onHello(offOnDisconnect = false)
        assertFalse(store.offOnDisconnect)
    }

    @Test
    fun aClientThatSlippedInBeforeTheOldOneWasReportedGoneKeepsItOn() {
        // B connects between A's socket closing and A's onClientGone: nothing was pending to cancel.
        off.onHello(offOnDisconnect = true)
        off.onClientConnected()
        connected = true
        off.onClientGone()
        scheduler.runAll()
        assertEquals(0, turnedOff)
    }

    @Test
    fun goingTwiceArmsOnce() {
        off.onHello(offOnDisconnect = true)
        off.onClientGone()
        off.onClientGone()
        assertEquals(1, scheduler.pending.size)
    }
}
