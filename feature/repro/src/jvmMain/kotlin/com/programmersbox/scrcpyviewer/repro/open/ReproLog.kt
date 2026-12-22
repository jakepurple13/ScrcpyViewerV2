package com.programmersbox.scrcpyviewer.repro.open

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val EPOCH_LINE = Regex("""^\s*(\d+)\.(\d{3})(\s.*)$""")
private val THREADTIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")

/**
 * A repro's `-v epoch` log as threadtime text, each time moved from the phone's clock to the computer's (less
 * [phoneOffsetMs]) and written in [zone], so the bug report log reader reads it. Other lines pass through.
 */
fun epochLogToThreadtime(epochLog: String, phoneOffsetMs: Long, zone: ZoneId): String = epochLog.lineSequence().joinToString("\n") { line ->
    val m = EPOCH_LINE.matchEntire(line) ?: return@joinToString line
    val ms = m.groupValues[1].toLong() * 1000 + m.groupValues[2].toLong() - phoneOffsetMs
    THREADTIME.format(Instant.ofEpochMilli(ms).atZone(zone)) + m.groupValues[3]
}
