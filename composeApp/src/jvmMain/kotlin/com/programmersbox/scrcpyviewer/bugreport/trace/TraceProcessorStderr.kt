package com.programmersbox.scrcpyviewer.bugreport.trace

import java.io.IOException
import kotlin.concurrent.thread

/** Whether trace_processor_shell's HTTP server got its port, as its stderr tells. */
internal enum class ListenState { Unknown, Listening, BindFailed }

/**
 * Drains a trace_processor_shell's stderr on a daemon thread, keeping its last lines for error messages. Progress
 * output ends lines with `\r` as well as `\n`; both split lines. Lines go to [onProgress] until [loaded].
 *
 * It also reads the listen outcome. In Perfetto v59.1 a failed bind doesn't stop the shell
 * (https://github.com/google/perfetto/blob/v59.1/src/base/http/http_server.cc, `ListenOnIpV4`): it logs
 * `[HTTP] Starting HTTP server on 127.0.0.1:N`, then either `Failed to listen on IPv4 socket: …` or, on success, the
 * next line (the `[HTTP] This server can be used…` hint from httpd.cc), and keeps running either way.
 */
internal class StderrTail(process: Process, onProgress: (String) -> Unit) {
    private val lines = ArrayDeque<String>()

    @Volatile
    private var reporting = true

    @Volatile
    var listen: ListenState = ListenState.Unknown
        private set

    private var afterStart = false

    private val reader = thread(isDaemon = true, name = "trace-processor-stderr") {
        val line = StringBuilder()
        fun flush() {
            val text = line.toString().trim()
            line.clear()
            if (text.isEmpty()) return
            readListenState(text)
            synchronized(lines) {
                lines.addLast(text)
                if (lines.size > TAIL_LINES) lines.removeFirst()
            }
            if (reporting) runCatching { onProgress(text) }
        }
        try {
            process.errorStream.bufferedReader().use { reader ->
                while (true) {
                    val c = reader.read()
                    if (c == -1) break
                    if (c == '\n'.code || c == '\r'.code) flush() else line.append(c.toChar())
                }
            }
        } catch (_: IOException) {
            // The stream closes when the process is killed.
        }
        flush()
    }

    private fun readListenState(text: String) {
        when {
            "Failed to listen" in text -> listen = ListenState.BindFailed
            afterStart && listen == ListenState.Unknown -> listen = ListenState.Listening
        }
        afterStart = "Starting HTTP server" in text
    }

    fun loaded() {
        reporting = false
    }

    /** Waits up to a second for the last stderr output of a process that has exited. Blocks. */
    fun awaitEnd() = reader.join(1_000)

    /** ":" and the last stderr lines, one per line, or "" when there were none. */
    fun describe(): String {
        val tail = synchronized(lines) { lines.toList() }
        return if (tail.isEmpty()) "" else ":\n" + tail.joinToString("\n")
    }

    private companion object {
        const val TAIL_LINES = 20
    }
}
