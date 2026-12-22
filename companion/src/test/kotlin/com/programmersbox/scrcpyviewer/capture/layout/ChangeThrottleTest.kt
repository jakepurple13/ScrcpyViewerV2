package com.programmersbox.scrcpyviewer.capture.layout

import kotlin.test.Test
import kotlin.test.assertEquals

class ChangeThrottleTest {
    @Test
    fun atMostOnePer100Ms() {
        var now = 0L
        val t = ChangeThrottle(now = { now })
        val got = listOf(0L, 50, 99, 100, 250).map { now = it; t.shouldSend() }
        assertEquals(listOf(true, false, false, true, true), got)
    }
}
