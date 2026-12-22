package com.programmersbox.scrcpyviewer.repro.auto

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.logcat.LineSplitter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull

/** What crashed: a Java crash, a native crash, or an app that stopped responding. */
internal enum class CrashKind { Crash, Native, Anr }

/** An app on the phone crashed or stopped responding. */
internal data class CrashSeen(val pkg: String, val kind: CrashKind)

/**
 * The crash buffer's Java and native crashes and the events buffer's ANRs, from the phone's now on: `-T` with the
 * phone's own time skips everything the buffers already hold (`-T 1` would print their newest entry, which can be an
 * old crash). `$(date …)` runs in the phone's shell.
 */
internal const val CRASH_WATCH_COMMAND = "logcat -b crash -b events -v epoch -T \"\$(date +%s).000\" -s AndroidRuntime:E DEBUG:F am_anr:I"

private val PROCESS = Regex("""^Process: ([^,\s]+)""")
private val NATIVE = Regex(""">>> (\S+) <<<""")
private val ANR = Regex("""^\[\d+,\d+,([^,\]]+),""")

/** Reads [CRASH_WATCH_COMMAND]'s lines one at a time; a Java crash names its process on the line after. */
internal class CrashLineReader {
    private var javaCrash = false

    fun feed(line: String): CrashSeen? {
        val tag = line.substringBefore(':', "").trim().substringAfterLast(' ')
        val message = line.substringAfter(": ", "").trim()
        return when (tag) {
            "AndroidRuntime" -> when {
                message.startsWith("FATAL EXCEPTION") -> { javaCrash = true; null }
                javaCrash -> PROCESS.find(message)?.let { javaCrash = false; CrashSeen(packageOf(it.groupValues[1]), CrashKind.Crash) }
                else -> null
            }
            "DEBUG" -> NATIVE.find(message)?.let { if (looksLikeApp(it.groupValues[1])) CrashSeen(packageOf(it.groupValues[1]), CrashKind.Native) else null }
            "am_anr" -> ANR.find(message)?.let { CrashSeen(packageOf(it.groupValues[1]), CrashKind.Anr) }
            else -> null
        }
    }

    // System binaries crash too (">>> /system/bin/surfaceflinger <<<", "zygote64"): only a package name is an app.
    private fun looksLikeApp(process: String) = '.' in process && !process.startsWith('/')

    // "com.example:remote" is a process of com.example.
    private fun packageOf(process: String) = process.substringBefore(':')
}

/** The crashes in [lines]; ends when they end. */
internal fun crashes(lines: Flow<String>): Flow<CrashSeen> {
    val reader = CrashLineReader()
    return lines.mapNotNull { reader.feed(it) }
}

/** [CRASH_WATCH_COMMAND]'s output on [serial], one line at a time. Cancelling the collector closes the stream. */
fun AdbClient.crashLines(serial: String): Flow<String> = flow {
    val splitter = LineSplitter()
    shellStream(serial, CRASH_WATCH_COMMAND).collect { chunk -> splitter.feed(chunk).forEach { emit(it) } }
    splitter.flush()?.let { emit(it) }
}
