package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.inspect.ScreenDumper

/**
 * Reads live when [live] is on for the phone, else (and whenever live fails) with [fallback]. A live answer is used
 * only when it looks like a uiautomator document: any app on the phone could own the socket name, so nothing else is
 * trusted. A read that can't use live asks [LiveLayout.reconnectSoon], once its snapshot is done, to bring a lost
 * connection back, without waiting for it.
 */
class PreferLiveDumper(private val live: LiveLayout, private val fallback: ScreenDumper) : ScreenDumper {
    override suspend fun dump(serial: String): String {
        if (live.state(serial) is LiveState.On) {
            live.dump(serial)?.takeIf(::looksLikeADump)?.let { return it }
        }
        // Snapshot first: uiautomator suppresses accessibility services, so a probe during it would be undone.
        try {
            return fallback.dump(serial)
        } finally {
            live.reconnectSoon(serial)
        }
    }
}

internal fun looksLikeADump(xml: String): Boolean = xml.trimStart().startsWith("<?xml") && "<hierarchy" in xml
