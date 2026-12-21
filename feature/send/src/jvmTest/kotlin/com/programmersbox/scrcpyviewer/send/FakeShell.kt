package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.adb.ShellRunner

/** A shell that answers each command with [answer] and keeps what it ran. */
class FakeShell(var answer: suspend (String) -> ShellResult = { ShellResult("", 0, 1) }) :
    ShellRunner(object : AdbClient(adbPath = { error("no adb") }) {}, "s") {
    val ran = mutableListOf<String>()

    override suspend fun run(cmd: String, timeoutMs: Long): ShellResult {
        ran += cmd
        return answer(cmd)
    }
}
