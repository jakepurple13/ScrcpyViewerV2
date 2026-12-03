package com.programmersbox.scrcpyviewer.capture

import kotlin.test.Test
import kotlin.test.assertEquals

class TickTest {
    private var now = 0L
    private var expired = 0
    private val errors = mutableListOf<Throwable>()
    private val dog = Watchdog(timeoutMs = 5_000, now = { now }, onExpire = { expired++ })

    @Test fun throwingWorkDoesNotStopTheWatchdog() {
        val tick = { runTick(dog::check, onError = { errors += it }) { error("notify failed") } }
        now = 1_000
        tick()
        now = 6_000
        tick()
        assertEquals(1, expired)
        assertEquals(2, errors.size)
    }

    @Test fun throwingExpiryStillRunsTheRest() {
        var rest = 0
        val throwingDog = Watchdog(timeoutMs = 5_000, now = { now }, onExpire = { error("teardown failed") })
        now = 6_000
        runTick(throwingDog::check, onError = { errors += it }) { rest++ }
        assertEquals(1, rest)
        assertEquals(1, errors.size)
    }
}
