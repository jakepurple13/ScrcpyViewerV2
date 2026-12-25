package com.programmersbox.scrcpyviewer.emulator

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull

internal const val PROCESSOR_MS = 5_000L

private val processorValue = Regex("""PROCESSOR_ARCHITECTURE\s+REG_\w+\s+(\S+)""")

/**
 * The processor of a computer with Windows in the [windows] folder, such as "AMD64" or "ARM64". The app is made for x64,
 * and on ARM Windows tells it, and Java's `os.arch`, that this is one too: only the registry says what it really is. Null
 * when that can't be read, or takes longer than [PROCESSOR_MS]. [output] runs a command and gives what it says.
 */
internal suspend fun windowsProcessor(windows: String, output: suspend (List<String>) -> String): String? = try {
    withTimeoutOrNull(PROCESSOR_MS) {
        output(
            listOf(
                "$windows\\System32\\reg.exe", "query",
                """HKLM\SYSTEM\CurrentControlSet\Control\Session Manager\Environment""", "/v", "PROCESSOR_ARCHITECTURE",
            ),
        )
    }?.let(processorValue::find)?.groupValues?.get(1)
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** Runs [command], which must say so little that it never waits for it to be read. A cancel ends it. */
internal suspend fun outputOf(command: List<String>): String {
    val process = ProcessBuilder(command).redirectErrorStream(true).start()
    try {
        process.outputStream.close()
        process.onExit().await()
        return process.inputStream.use { it.readBytes() }.decodeToString()
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
}
