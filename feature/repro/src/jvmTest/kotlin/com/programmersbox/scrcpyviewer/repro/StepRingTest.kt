package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import kotlin.test.Test
import kotlin.test.assertEquals

class StepRingTest {
    private fun key(code: Int) = ControlMessage.InjectKeycode(0, code, 0, 0)

    @Test
    fun keepsOnlyTheWindow() {
        val ring = StepRing(windowMs = 1_000)
        for (t in 0L..3_000L step 500) ring.push(key(t.toInt()), t)
        assertEquals(listOf(2_000L, 2_500L, 3_000L), ring.snapshot().map { it.atMs })
    }

    @Test
    fun capsTheCount() {
        val ring = StepRing(windowMs = 60_000)
        for (t in 0L until 10_500L) ring.push(key(1), t)
        val kept = ring.snapshot()
        assertEquals(StepRing.MAX_MESSAGES, kept.size)
        assertEquals(500L, kept.first().atMs, "the oldest go first")
    }

    @Test
    fun shorterWindowTrims() {
        val ring = StepRing(windowMs = 60_000)
        for (t in 0L..10_000L step 1_000) ring.push(key(1), t)
        ring.setWindow(2_000)
        assertEquals(listOf(8_000L, 9_000L, 10_000L), ring.snapshot().map { it.atMs })
        ring.clear()
        assertEquals(0, ring.snapshot().size)
    }
}
