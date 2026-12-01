package com.programmersbox.scrcpyviewer.bugreport.sections

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * Whole months from the security [patch] date (`yyyy-MM-dd`) to the report's [takenAt] date, never negative; null when
 * either is missing or the patch doesn't parse.
 */
fun patchAgeMonths(patch: String?, takenAt: LocalDateTime?): Int? {
    if (patch == null || takenAt == null) return null
    val date = try {
        LocalDate.parse(patch.trim())
    } catch (_: DateTimeParseException) {
        return null
    }
    return ChronoUnit.MONTHS.between(date, takenAt.toLocalDate()).toInt().coerceAtLeast(0)
}

/** "This month", "1 month old", "N months old". */
fun patchAgeLabel(months: Int): String = when (months) {
    0 -> "This month"
    1 -> "1 month old"
    else -> "$months months old"
}
