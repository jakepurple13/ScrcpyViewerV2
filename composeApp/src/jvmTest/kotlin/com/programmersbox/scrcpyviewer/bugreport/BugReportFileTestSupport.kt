package com.programmersbox.scrcpyviewer.bugreport

/** All lines of [s], read through [BugReportFile.useLines] (which closes its stream). */
internal fun BugReportFile.linesOf(s: Section): List<String> = useLines(s) { it.toList() }

/** [s] as one string, its lines joined with `\n`. */
internal fun BugReportFile.textOf(s: Section): String = useLines(s) { it.joinToString("\n") }
