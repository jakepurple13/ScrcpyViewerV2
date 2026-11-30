package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import java.util.concurrent.CopyOnWriteArrayList

/** Every command the fakes saw, in order: `shell: <cmd>` for the runner, `adb <args>` for the adb binary. */
internal class CommandLog {
    val lines = CopyOnWriteArrayList<String>()
    override fun toString() = lines.joinToString("\n")
}

/** A runner that records each command and answers with [answer] (exit 0 and empty output when it returns null). */
internal class FakeShell(
    private val log: CommandLog = CommandLog(),
    private val answer: (String) -> ShellResult? = { null },
) : ShellRunner(FakeAdb(log), "serial") {
    val commands get() = log.lines.filter { it.startsWith("shell: ") }.map { it.removePrefix("shell: ") }

    override suspend fun run(cmd: String, timeoutMs: Long): ShellResult {
        log.lines += "shell: $cmd"
        return answer(cmd) ?: ShellResult("", 0, 0)
    }
}

/** An adb client that never runs adb: it records each `exec` and answers with [answer] (exit 0 when null). */
internal class FakeAdb(
    private val log: CommandLog = CommandLog(),
    private val answer: (List<String>) -> ProcessResult? = { null },
) : AdbClient(adbPath = { error("no adb") }) {
    val execs get() = log.lines.filter { it.startsWith("adb ") }.map { it.removePrefix("adb ") }

    override suspend fun exec(vararg args: String): ProcessResult {
        log.lines += "adb " + args.joinToString(" ")
        return answer(args.toList()) ?: ProcessResult(0, "", "")
    }

    override suspend fun shell(serial: String, cmd: String): String {
        log.lines += "shell: $cmd"
        return ""
    }
}

internal fun ok(output: String = "") = ShellResult(output, 0, 0)

internal fun fixture(name: String): String =
    CommandLog::class.java.getResource("/capture/dumpsys/$name")!!.readText()
