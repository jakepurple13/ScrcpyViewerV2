package com.programmersbox.scrcpyviewer.ui.bugreport

import kotlin.test.Test
import kotlin.test.assertEquals

class ElapsedFormatTest {
    @Test
    fun `formats m ss under an hour`() {
        assertEquals("0:00", formatElapsed(0))
        assertEquals("0:00", formatElapsed(999))
        assertEquals("0:07", formatElapsed(7_000))
        assertEquals("0:59", formatElapsed(59_000))
        assertEquals("1:00", formatElapsed(60_000))
        assertEquals("2:41", formatElapsed(161_000))
        assertEquals("10:38", formatElapsed(638_000))
        assertEquals("59:59", formatElapsed(3_599_999))
    }

    @Test
    fun `formats h mm ss from an hour`() {
        assertEquals("1:00:00", formatElapsed(3_600_000))
        assertEquals("1:02:05", formatElapsed(3_725_000))
    }

    @Test
    fun `negative counts as zero`() {
        assertEquals("0:00", formatElapsed(-5_000))
    }

    @Test
    fun `the next tick lands on the next whole second`() {
        assertEquals(1000L, millisToNextSecond(0))
        assertEquals(1L, millisToNextSecond(999))
        assertEquals(750L, millisToNextSecond(2_250))
        assertEquals(1000L, millisToNextSecond(-1000))
    }
}
