package com.programmersbox.scrcpyviewer.ui.bugreport

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** [logcatMarks] buckets the shown rows' errors and warnings into strip rows; [markNear] finds one from a click. */
class LogcatMarksTest {
    /** Log index [i] is an error when in [errors], a warning when in [warns]. */
    private fun kinds(errors: Set<Int> = emptySet(), warns: Set<Int> = emptySet()): (Int) -> MarkKind? = { i ->
        when (i) {
            in errors -> MarkKind.Error
            in warns -> MarkKind.Warn
            else -> null
        }
    }

    @Test
    fun checkRunsEvery4096Rows() {
        var calls = 0
        val marks = logcatMarks(IntArray(10_000) { it }, 100, kinds(errors = setOf(9_999)), check = { calls++ })
        assertEquals(2, calls, "at rows 4096 and 8192")
        assertEquals(1, marks.size)
    }

    @Test
    fun aThrowingCheckStopsThePass() {
        val stop = CancellationException("stale")
        var looked = 0
        val thrown = runCatching {
            logcatMarks(IntArray(10_000) { it }, 100, kindOf = { looked++; null }, check = { throw stop })
        }.exceptionOrNull()
        assertSame(stop, thrown)
        assertEquals(MarksCheckEvery, looked, "stopped at the first check")
    }

    @Test
    fun emptyShownGivesNoMarks() {
        assertTrue(logcatMarks(IntArray(0), 100, kinds(errors = setOf(0))).isEmpty())
    }

    @Test
    fun zeroBucketsGivesNoMarks() {
        assertTrue(logcatMarks(intArrayOf(0, 1, 2), 0, kinds(errors = setOf(1))).isEmpty())
        assertTrue(logcatMarks(intArrayOf(0, 1, 2), -3, kinds(errors = setOf(1))).isEmpty())
    }

    @Test
    fun oneLineOneMark() {
        assertEquals(listOf(LogcatMark(0, MarkKind.Error, 0)), logcatMarks(intArrayOf(42), 100, kinds(errors = setOf(42))))
        assertTrue(logcatMarks(intArrayOf(42), 100, kinds()).isEmpty(), "a plain line has no mark")
    }

    @Test
    fun errorBeatsWarnInBucket() {
        // 10 rows, 2 buckets: rows 0..4 in bucket 0. Warn at row 1, error at row 3 (log indexes are 100 + row).
        val shown = IntArray(10) { 100 + it }
        val marks = logcatMarks(shown, 2, kinds(errors = setOf(103), warns = setOf(101, 107)))
        assertEquals(listOf(LogcatMark(0, MarkKind.Error, 3), LogcatMark(1, MarkKind.Warn, 7)), marks)
    }

    @Test
    fun firstRowIsTheFirstOfTheWinningKind() {
        val shown = IntArray(10) { it }
        val marks = logcatMarks(shown, 1, kinds(errors = setOf(4, 6), warns = setOf(0, 2)))
        assertEquals(listOf(LogcatMark(0, MarkKind.Error, 4)), marks)
    }

    @Test
    fun bucketsSpreadAcrossHeight() {
        val shown = IntArray(1_000) { it }
        val marks = logcatMarks(shown, 100, kinds(errors = setOf(0, 999)))
        assertEquals(listOf(0, 99), marks.map { it.bucket })
        assertEquals(listOf(0, 999), marks.map { it.firstRow })
    }

    @Test
    fun moreBucketsThanRowsSpreadsRows() {
        val marks = logcatMarks(intArrayOf(5, 6), 100, kinds(errors = setOf(5), warns = setOf(6)))
        assertEquals(listOf(LogcatMark(0, MarkKind.Error, 0), LogcatMark(50, MarkKind.Warn, 1)), marks)
    }

    @Test
    fun marksForAnOldShownAreNotClickable() {
        val old = IntArray(500) { it }
        val marks = logcatMarks(old, 100, kinds(errors = setOf(400)))
        assertEquals(marks, clickableMarks(old, marks, old), "marks for the shown lines are clickable")
        // A new filter's lines arrived before the marks were redone: the old rows would scroll to the wrong line.
        val now = intArrayOf(400)
        assertTrue(clickableMarks(old, marks, now).isEmpty(), "stale marks are not clickable")
        assertTrue(clickableMarks(old.copyOf(), marks, old).isEmpty(), "an equal but different array is still stale")
        assertTrue(clickableMarks(null, marks, old).isEmpty())
    }

    @Test
    fun markNearFindsTheClosestWithinReach() {
        val marks = listOf(LogcatMark(10, MarkKind.Warn, 3), LogcatMark(14, MarkKind.Error, 9))
        assertEquals(marks[0], markNear(marks, 10, reach = 2))
        assertEquals(marks[0], markNear(marks, 12, reach = 2), "a tie goes to the earlier mark")
        assertEquals(marks[1], markNear(marks, 13, reach = 2))
        assertNull(markNear(marks, 20, reach = 2))
        assertNull(markNear(emptyList(), 0, reach = 2))
    }
}
