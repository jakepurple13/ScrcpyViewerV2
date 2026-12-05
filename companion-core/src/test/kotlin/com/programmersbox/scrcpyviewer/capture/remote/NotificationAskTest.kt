package com.programmersbox.scrcpyviewer.capture.remote

import kotlin.test.Test
import kotlin.test.assertEquals

class NotificationAskTest {
    private val done = mutableListOf<String>()

    @Test fun runsAtOnceWhenNothingToAsk() {
        var asked = 0
        val ask = NotificationAsk(needed = { false }, ask = { asked++ })
        ask.then { done += "turn on" }
        assertEquals(listOf("turn on"), done)
        assertEquals(0, asked)
    }

    @Test fun asksFirstThenRunsWhateverTheAnswer() {
        var asked = 0
        val ask = NotificationAsk(needed = { true }, ask = { asked++ })
        ask.then { done += "link" }
        assertEquals(1, asked)
        assertEquals(emptyList(), done)
        // Denied still goes ahead: the card then says notifications are off.
        ask.answered()
        assertEquals(listOf("link"), done)
        ask.answered()
        assertEquals(listOf("link"), done, "an answer runs the waiting action once")
    }

    @Test fun aSecondTapWhileAskingReplacesTheFirst() {
        val ask = NotificationAsk(needed = { true }, ask = {})
        ask.then { done += "turn on" }
        ask.then { done += "link" }
        ask.answered()
        assertEquals(listOf("link"), done)
    }
}
