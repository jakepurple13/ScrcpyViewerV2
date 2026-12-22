package com.programmersbox.scrcpyviewer.inspect

/**
 * A phone's screen as `uiautomator dump` writes it, or the phone's own words when it couldn't read it (a secure screen,
 * "null root node…"). Every layout read in the app goes through the one the app binds, so a faster source (the
 * companion's live layout) reaches all of them at once.
 */
fun interface ScreenDumper {
    suspend fun dump(serial: String): String
}

/** Reads with `uiautomator dump` through [shell]. No timeout of its own: callers keep theirs. */
class UiAutomatorDumper(private val shell: suspend (serial: String, cmd: String) -> String) : ScreenDumper {
    override suspend fun dump(serial: String): String = shell(serial, uiDumpCommand())
}
