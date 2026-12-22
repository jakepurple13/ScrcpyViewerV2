package com.programmersbox.scrcpyviewer.inspect

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.UUID

/** Where a screen's element tree comes from: a [ScreenDumper], `uiautomator` or the companion's live layout. */
interface TreeSource {
    /** [serial]'s current screen; throws [TreeReadException] when it can't be read. */
    suspend fun read(serial: String): ScreenTree
}

/**
 * A file of its own per call, so two reads at once never share a dump. With no file (a secure screen, "ERROR: null
 * root node…") it prints uiautomator's own words instead, for the reason the user sees.
 */
fun uiDumpCommand(): String {
    val file = "/data/local/tmp/svwr_ui_${UUID.randomUUID().toString().replace("-", "").take(12)}.xml"
    return "uiautomator dump $file >$file.log 2>&1; cat $file 2>/dev/null || cat $file.log; rm -f $file $file.log"
}

/** Reads the tree through [dumper]; gives up after [timeoutMs]. */
class DumperSource(
    private val dumper: ScreenDumper,
    private val timeoutMs: Long = 10_000,
) : TreeSource {
    override suspend fun read(serial: String): ScreenTree {
        val out = try {
            withTimeout(timeoutMs) { dumper.dump(serial) }
        } catch (_: TimeoutCancellationException) {
            throw TreeReadException("The phone didn't finish reading the screen in 10 s")
        }
        return parseScreenTree(out)
    }
}

/** Reads the tree with `uiautomator dump` through [shell]; gives up after [timeoutMs]. */
@Suppress("FunctionName")
fun UiAutomatorSource(
    shell: suspend (serial: String, cmd: String) -> String,
    timeoutMs: Long = 10_000,
): TreeSource = DumperSource(UiAutomatorDumper(shell), timeoutMs)
