package com.programmersbox.scrcpyviewer.bugreport.sections

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PatchAgeTest {
    private val taken = LocalDateTime.of(2026, 11, 30, 14, 20)

    @Test
    fun wholeMonthsBetweenPatchAndReport() {
        assertEquals(1, patchAgeMonths("2026-10-01", taken))
        assertEquals(0, patchAgeMonths("2026-11-15", taken))
        assertEquals(12, patchAgeMonths("2025-11-30", taken))
    }

    @Test
    fun aPatchAfterTheReportIsZeroMonths() {
        assertEquals(0, patchAgeMonths("2026-12-05", taken))
    }

    @Test
    fun unknownDatesGiveNoAge() {
        assertNull(patchAgeMonths("garbage", taken))
        assertNull(patchAgeMonths(null, taken))
        assertNull(patchAgeMonths("2026-10-01", null))
    }

    @Test
    fun labels() {
        assertEquals("This month", patchAgeLabel(0))
        assertEquals("1 month old", patchAgeLabel(1))
        assertEquals("7 months old", patchAgeLabel(7))
    }
}
