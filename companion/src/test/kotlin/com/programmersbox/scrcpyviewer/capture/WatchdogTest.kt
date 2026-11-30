package com.programmersbox.scrcpyviewer.capture

import kotlin.test.Test
import kotlin.test.assertEquals

class WatchdogTest {
    private var now = 0L
    private var expired = 0
    private val dog = Watchdog(timeoutMs = 5_000, now = { now }, onExpire = { expired++ })

    @Test fun expiresAfterTimeoutWithoutBeat() {
        now = 5_000
        dog.check()
        assertEquals(0, expired)
        now = 5_001
        dog.check()
        assertEquals(1, expired)
    }

    @Test fun beatKeepsItAlive() {
        now = 4_000
        dog.beat()
        now = 8_000
        dog.check()
        assertEquals(0, expired)
    }

    @Test fun expiresOnlyOnce() {
        now = 6_000
        dog.check()
        now = 7_000
        dog.check()
        dog.beat()
        now = 20_000
        dog.check()
        assertEquals(1, expired)
    }
}
