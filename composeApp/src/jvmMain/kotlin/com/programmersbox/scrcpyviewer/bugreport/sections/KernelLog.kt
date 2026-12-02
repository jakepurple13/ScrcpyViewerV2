package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.Section

/**
 * The kernel's log for this boot ([thisBoot], `dmesg`) and for the boot before it ([previousBoot], `LAST KMSG`: the
 * console the kernel kept in pstore or `/proc/last_kmsg`), each null when the report lacks it. Dumpstate's own
 * `------ … ------` markers are left out.
 */
data class KernelLog(val thisBoot: List<String>?, val previousBoot: List<String>?)

/** How a kernel log line is colored. */
enum class KernelLevel { Error, Warn, Plain }

/**
 * The KERNEL LOG section, or null when the report has none. Matched on the whole title, so no other section that
 * starts the same way is taken for it.
 */
fun readKernelLog(file: BugReportFile): Section? = file.sectionTitled("KERNEL LOG")

/** The LAST KMSG section (the previous boot's kernel console), or null when the report has none. */
fun readLastKmsg(file: BugReportFile): Section? = file.sectionTitled("LAST KMSG")

/** This boot's and the previous boot's kernel log lines, read once as streams; null when the report has neither. */
fun readKernelLogs(file: BugReportFile): KernelLog? {
    val now = readKernelLog(file)?.let { file.linesOf(it) }
    val before = readLastKmsg(file)?.let { file.linesOf(it) }
    return if (now == null && before == null) null else KernelLog(now, before)
}

private fun BugReportFile.sectionTitled(title: String): Section? = sections.firstOrNull { it.title.equals(title, ignoreCase = true) }

private fun BugReportFile.linesOf(s: Section): List<String> =
    useLines(s) { lines -> lines.filterNot { it.startsWith("------ ") && it.endsWith(" ------") }.toList() }

/** The kernel priority a dmesg line starts with (`<3>`), or null. */
private fun kernelPriority(line: String): Int? =
    if (line.length >= 3 && line[0] == '<' && line[2] == '>') line[1].digitToIntOrNull() else null

private val errorWords = Regex("\\b(?:err|error|errors|fail|failed|failure|fatal|panic|oops)\\b|\\bBUG:", RegexOption.IGNORE_CASE)
private val warnWords = Regex("\\b(?:warn|warning)\\b", RegexOption.IGNORE_CASE)

/**
 * The level [line] is colored by: its `<N>` priority prefix when it has one (0-3 error, 4 warning). Without one and
 * with [words] (the previous boot's console, which keeps no priorities), a level word in the line (`error`, `failed`,
 * `panic`, `warning`…); else plain.
 */
fun kernelLevel(line: String, words: Boolean): KernelLevel {
    when (kernelPriority(line)) {
        null -> Unit
        0, 1, 2, 3 -> return KernelLevel.Error
        4 -> return KernelLevel.Warn
        else -> return KernelLevel.Plain
    }
    if (!words) return KernelLevel.Plain
    return when {
        errorWords.containsMatchIn(line) -> KernelLevel.Error
        warnWords.containsMatchIn(line) -> KernelLevel.Warn
        else -> KernelLevel.Plain
    }
}
