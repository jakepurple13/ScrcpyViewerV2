package com.programmersbox.scrcpyviewer.macros.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class FlashMessageTest {
    @Test
    fun clearsFourSecondsAfterTheLastShow() = runTest {
        val m = FlashMessage(backgroundScope)
        m.show("Exported 1 macro")
        advanceTimeBy(3_000)
        m.show("Exported 1 macro") // the same words again: the time starts over
        advanceTimeBy(2_000)
        assertEquals("Exported 1 macro", m.text, "5 s after the first, 2 s after the second")
        advanceTimeBy(2_100)
        assertNull(m.text)
    }
}
