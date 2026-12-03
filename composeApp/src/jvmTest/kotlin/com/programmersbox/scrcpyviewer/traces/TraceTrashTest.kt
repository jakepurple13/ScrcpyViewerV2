package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The trash commands, built without AWT. */
class TraceTrashTest {
    @Test
    fun linuxUsesGioTrash() {
        assertEquals(listOf("gio", "trash", "/home/me/a b.pftrace"), trashCommand("/home/me/a b.pftrace", OpenPlatform.Linux))
    }

    @Test
    fun windowsSendsToTheRecycleBinWithTheQuoteDoubled() {
        val cmd = trashCommand("C:\\Users\\me\\it's.pftrace", OpenPlatform.Windows)
        assertEquals("powershell.exe", cmd.first())
        val script = cmd.last()
        assertTrue("'C:\\Users\\me\\it''s.pftrace'" in script, script)
        assertTrue("SendToRecycleBin" in script, script)
    }
}
