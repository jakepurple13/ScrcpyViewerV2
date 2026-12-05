package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BUFFER_MARK
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.parseReportLine
import com.programmersbox.scrcpyviewer.logcat.FoldResult
import com.programmersbox.scrcpyviewer.logcat.LogcatEntry
import com.programmersbox.scrcpyviewer.logcat.TraceFolder
import java.time.LocalDateTime

enum class CrashType { Crash, Anr, Native }

/** Where a crash came from, so "Open in raw text" can land on it. */
sealed interface CrashSource {
    /** [byteOffset] is where the crash's head line starts in the extracted main text. */
    data class MainText(val byteOffset: Long) : CrashSource

    data class ZipEntry(val name: String) : CrashSource
}

data class CrashEvent(
    val type: CrashType,
    val at: LocalDateTime,
    val pkg: String,
    val message: String,
    val trace: List<String>,
    val source: CrashSource,
    /** False when the crash named no time of its own and [at] is the report's time (or the year's start) instead. */
    val timed: Boolean = true,
)

/** True when a trace line is a frame of a class inside package [pkg]. Accepts `at a.b.C.m(F.kt:1)` or a bare `a.b.C.m`. */
fun isOwnLine(line: String, pkg: String): Boolean {
    val at = line.trim().removePrefix("at ").trim().substringBefore('(')
    return pkg.isNotEmpty() && (at == pkg || at.startsWith("$pkg."))
}

/**
 * Crashes from the crash log buffer, ANRs and tombstones in the zip, newest first. A protobuf tombstone
 * (`tombstone_05.pb`) is decoded only when its text twin (`tombstone_05`) is missing or unreadable, so each native
 * crash shows once.
 */
fun readCrashes(file: BugReportFile, year: Int): List<CrashEvent> {
    val out = mutableListOf<CrashEvent>()
    out += readLogCrashes(file, year, file.header.takenAt)
    val fallback = file.header.takenAt ?: LocalDateTime.of(year, 1, 1, 0, 0)
    val readText = mutableSetOf<String>()
    val protos = mutableListOf<String>()
    for (item in file.items) {
        val n = item.name
        val base = n.substringAfterLast('/')
        when {
            n.startsWith(ANR_DIR) && base.isNotEmpty() ->
                file.entryText(n)?.let { parseAnr(n, it, fallback) }?.let(out::add)
            n.startsWith(TOMBSTONE_DIR) && base.startsWith("tombstone_") && n.endsWith(".pb") -> protos += n
            n.startsWith(TOMBSTONE_DIR) && base.startsWith("tombstone_") ->
                file.entryText(n)?.let { parseTombstone(n, it, fallback) }?.let { out += it; readText += n }
        }
    }
    for (n in protos) {
        if (n.removeSuffix(".pb") in readText) continue
        readProtoTombstone(file, n, fallback)?.let(out::add)
    }
    return out.sortedByDescending { it.at }
}

private const val ANR_DIR = "FS/data/anr/"
private const val TOMBSTONE_DIR = "FS/data/tombstones/"

/** [takenAt] rolls a log line's year back: a report taken in January can hold December lines from the year before. */
private fun readLogCrashes(file: BugReportFile, year: Int, takenAt: LocalDateTime?): List<CrashEvent> {
    val log = file.section("SYSTEM LOG") ?: return emptyList()
    val result = mutableListOf<CrashEvent>()
    file.useOffsetLines(log) { lines ->
        val folder = TraceFolder()
        var inCrash = false
        var seq = 0L
        var cur: LogcatEntry? = null
        var curOffset = 0L

        fun flush() {
            cur?.takeIf { it.isCrash }?.let { e -> toCrash(e, curOffset, year, takenAt)?.let(result::add) }
            cur = null
        }

        for ((start, raw) in lines) {
            if (raw.startsWith(BUFFER_MARK)) {
                flush()
                inCrash = raw.removePrefix(BUFFER_MARK).trim() == "crash"
                continue
            }
            if (!inCrash) continue
            val line = parseReportLine(raw) ?: continue
            when (val r = folder.add(line, seq++, 0L)) {
                is FoldResult.New -> {
                    flush()
                    cur = r.entry
                    curOffset = start
                }
                is FoldResult.Appended -> cur = r.entry
            }
        }
        flush()
    }
    return result
}

private val processLine = Regex("""^Process: ([^,\s]+)""")

private fun toCrash(e: LogcatEntry, offset: Long, year: Int, takenAt: LocalDateTime?): CrashEvent? {
    val at = timeOf(e.line.date, e.line.time, year, takenAt) ?: return null
    val pkg = e.trace.firstNotNullOfOrNull { processLine.find(it)?.groupValues?.get(1) } ?: ownFramePackage(e.trace)
    val exception = e.trace.firstOrNull { !it.startsWith("Process:") && !it.trimStart().startsWith("at ") }
        ?: e.line.message
    return CrashEvent(CrashType.Crash, at, pkg, simplifyException(exception), e.trace, CrashSource.MainText(offset))
}

// No Process line: guess the app package from the first frame outside the platform namespaces.
private fun ownFramePackage(trace: List<String>): String {
    val platform = listOf("java.", "javax.", "android.", "androidx.", "com.android.", "kotlin.", "kotlinx.", "dalvik.", "libcore.", "org.json.")
    val cls = trace.asSequence().map { it.trim() }.filter { it.startsWith("at ") }
        .map { it.removePrefix("at ").substringBefore('(').trim() }
        .firstOrNull { f -> platform.none { f.startsWith(it) } } ?: return "unknown"
    val parts = cls.split('.')
    return if (parts.size >= 3) parts.take(3).joinToString(".") else "unknown"
}

/** `java.lang.IllegalStateException: msg` to `IllegalStateException: msg`. */
private fun simplifyException(line: String): String {
    val head = line.substringBefore(':')
    return if (head.contains(' ')) line else head.substringAfterLast('.') + line.substring(head.length)
}

/** As `ReportLog`'s line times: a month after [takenAt]'s is from the year before [year]. */
private fun timeOf(date: String, time: String, year: Int, takenAt: LocalDateTime?): LocalDateTime? {
    val md = date.split('-')
    val hms = time.substringBefore('.').split(':')
    val month = md.getOrNull(0)?.toIntOrNull() ?: return null
    val day = md.getOrNull(1)?.toIntOrNull() ?: return null
    val h = hms.getOrNull(0)?.toIntOrNull() ?: return null
    val m = hms.getOrNull(1)?.toIntOrNull() ?: return null
    val s = hms.getOrNull(2)?.toIntOrNull() ?: return null
    val ms = time.substringAfter('.', "").toIntOrNull() ?: 0
    val y = if (takenAt != null && month > takenAt.monthValue) year - 1 else year
    return runCatching { LocalDateTime.of(y, month, day, h, m, s, ms * 1_000_000) }.getOrNull()
}

private val stamp = Regex("""(\d{4})-(\d\d)-(\d\d)[ T-](\d\d)[:-](\d\d)[:-](\d\d)(?:[.-](\d+))?""")

internal fun parseStamp(text: String): LocalDateTime? {
    val g = stamp.find(text)?.groupValues ?: return null
    val n = g.subList(1, 7).map { it.toIntOrNull() ?: return null }
    val frac = g[7].take(9).padEnd(9, '0').toIntOrNull() ?: 0
    return runCatching { LocalDateTime.of(n[0], n[1], n[2], n[3], n[4], n[5], frac) }.getOrNull()
}

private fun parseAnr(name: String, text: String, fallback: LocalDateTime): CrashEvent? {
    val lines = text.lines()
    val pkg = lines.firstOrNull { it.startsWith("Cmd line:") }?.substringAfter(':')?.trim() ?: return null
    val message = lines.firstOrNull { it.startsWith("Subject:") }?.substringAfter(':')?.trim()
        ?: "Application not responding"
    val at = lines.firstOrNull { it.startsWith("----- pid ") }?.let(::parseStamp)
        ?: parseStamp(name.substringAfterLast('/'))
    val trace = lines.dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }
    return CrashEvent(CrashType.Anr, at ?: fallback, pkg, message, trace, CrashSource.ZipEntry(name), timed = at != null)
}

private val tombstoneProcess = Regex(""">>> (\S+) <<<""")
private val signalLine = Regex("""^signal \d+ \(.*""")

private fun parseTombstone(name: String, text: String, fallback: LocalDateTime): CrashEvent? {
    val lines = text.lines()
    val message = lines.firstOrNull { signalLine.matches(it) } ?: return null
    val pkg = tombstoneProcess.find(text)?.groupValues?.get(1)
        ?: lines.firstOrNull { it.startsWith("Cmd line:") || it.startsWith("Cmdline:") }?.substringAfter(':')?.trim()
        ?: "unknown"
    val at = lines.firstOrNull { it.startsWith("Timestamp:") }?.let(::parseStamp)
    val trace = lines.filter { it.trimStart().startsWith("#") }
    return CrashEvent(CrashType.Native, at ?: fallback, pkg, message, trace, CrashSource.ZipEntry(name), timed = at != null)
}
