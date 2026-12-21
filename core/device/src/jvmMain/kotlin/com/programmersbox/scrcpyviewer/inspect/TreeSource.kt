package com.programmersbox.scrcpyviewer.inspect

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.UUID

/** Where a screen's element tree comes from. `uiautomator` today; a companion accessibility service could plug in. */
interface TreeSource {
    /** [serial]'s current screen; throws [TreeReadException] when it can't be read. */
    suspend fun read(serial: String): ScreenTree
}

/** A file of its own per call, so two reads at once never share a dump. */
fun uiDumpCommand(): String {
    val file = "/data/local/tmp/svwr_ui_${UUID.randomUUID().toString().replace("-", "").take(12)}.xml"
    return "uiautomator dump $file >/dev/null 2>&1; cat $file; rm -f $file"
}

/** Reads the tree with `uiautomator dump` through [shell]; gives up after [timeoutMs]. */
class UiAutomatorSource(
    private val shell: suspend (serial: String, cmd: String) -> String,
    private val timeoutMs: Long = 10_000,
) : TreeSource {
    override suspend fun read(serial: String): ScreenTree {
        val out = try {
            withTimeout(timeoutMs) { shell(serial, uiDumpCommand()) }
        } catch (_: TimeoutCancellationException) {
            throw TreeReadException("The phone didn't finish reading the screen in 10 s")
        }
        return parseScreenTree(out)
    }
}
