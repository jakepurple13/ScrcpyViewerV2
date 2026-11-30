package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.nio.file.Path

/** One line of `bugreportz -p` output. */
sealed interface BugreportzLine {
    /** The report started; [path] is where it will be written on the device. */
    data class Begin(val path: String) : BugreportzLine

    data class Progress(val done: Int, val total: Int) : BugreportzLine

    /** The report is ready at [path] on the device. */
    data class Ok(val path: String) : BugreportzLine

    data class Fail(val reason: String) : BugreportzLine
}

/** Parses one `bugreportz -p` line (`BEGIN:`, `PROGRESS:done/total`, `OK:`, `FAIL:`); null for anything else. */
fun parseBugreportzLine(line: String): BugreportzLine? {
    val text = line.trim()
    val key = text.substringBefore(':', missingDelimiterValue = "")
    val value = text.substringAfter(':', missingDelimiterValue = "").trim()
    return when (key) {
        "BEGIN" -> BugreportzLine.Begin(value).takeIf { value.isNotEmpty() }
        "OK" -> BugreportzLine.Ok(value).takeIf { value.isNotEmpty() }
        "FAIL" -> BugreportzLine.Fail(value)
        "PROGRESS" -> {
            val done = value.substringBefore('/').toIntOrNull()
            val total = value.substringAfter('/', missingDelimiterValue = "").toIntOrNull()
            if (done != null && total != null) BugreportzLine.Progress(done, total) else null
        }
        else -> null
    }
}

/** Splits shell output chunks into `bugreportz` lines; a line split across chunks is joined first. */
internal fun Flow<String>.bugreportzLines(): Flow<BugreportzLine> = flow {
    val pending = StringBuilder()
    collect { chunk ->
        pending.append(chunk)
        while (true) {
            val end = pending.indexOf("\n")
            if (end < 0) break
            val line = pending.substring(0, end)
            pending.delete(0, end + 1)
            parseBugreportzLine(line)?.let { emit(it) }
        }
    }
    parseBugreportzLine(pending.toString())?.let { emit(it) }
}

/** Where taken bug reports are saved: `~/Downloads/Scrcpy Vwr/Bug reports`. */
@JvmInline
value class BugReportSaveDir(val path: Path)
