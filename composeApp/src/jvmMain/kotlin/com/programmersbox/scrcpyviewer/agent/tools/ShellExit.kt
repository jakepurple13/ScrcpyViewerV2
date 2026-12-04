package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply

/** Echoed after a command with its exit code: adb's legacy shell service drops the code. */
internal const val EXIT_MARKER = "__svwr_exit="

/** How much of a failed command's output an error shows. */
private const val SHOWN_OUTPUT = 300

/** Runs [cmd] with its exit code echoed after it: the output before the marker, and the code (null when missing). */
internal suspend fun AgentToolsImpl.runWithExit(serial: String, cmd: String): Pair<String, Int?> {
    val raw = phone.adb.shell(serial, "$cmd 2>&1; echo $EXIT_MARKER\$?")
    val at = raw.lastIndexOf(EXIT_MARKER)
    if (at < 0) return raw to null
    return raw.substring(0, at) to raw.substring(at + EXIT_MARKER.length).trim().toIntOrNull()
}

/** The start of a failed command's own words, or what is known when it printed nothing. */
internal fun exitDetail(out: String, exit: Int?): String =
    out.trim().ifEmpty { if (exit == null) "no answer from the phone" else "exit code $exit" }.take(SHOWN_OUTPUT)

/** An error naming [what] with the start of the command's own words, so the agent sees the phone's reason. */
internal fun failed(what: String, out: String, exit: Int?, serial: String): Reply.Error =
    Reply.Error("$what: ${exitDetail(out, exit)}", "$serial · failed")
