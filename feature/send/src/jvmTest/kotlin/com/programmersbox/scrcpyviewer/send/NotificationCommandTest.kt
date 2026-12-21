package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.apps.DeviceApps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NotificationCommandTest {
    @Test
    fun bigTextCommand() {
        assertEquals(
            "cmd notification post -S bigtext -t 'Order shipped' scrcpyvwr 'On its way.'",
            NotificationRequest("Order shipped", "On its way.").deviceCommand(),
        )
    }

    @Test
    fun defaultOmitsStyle() {
        assertEquals("cmd notification post -t Hi scrcpyvwr there", NotificationRequest("Hi", "there", NotificationStyle.Default).deviceCommand())
    }

    @Test
    fun inboxStyle() {
        assertTrue("-S inbox" in NotificationRequest("a", "b", NotificationStyle.Inbox).deviceCommand())
    }

    @Test
    fun quotesHostileText() {
        val title = "it's \$HOME; rm -rf /"
        val text = "a\"b`c\nd"
        val cmd = NotificationRequest(title, text).deviceCommand()
        assertEquals("cmd notification post -S bigtext -t ${DeviceApps.quote(title)} scrcpyvwr ${DeviceApps.quote(text)}", cmd)
    }

    @Test
    fun previewWrapsForTheLocalShell() {
        val r = NotificationRequest("Order shipped", "On its way.")
        assertEquals("adb -s emulator-5554 shell \"${r.deviceCommand()}\"", previewCommand("emulator-5554", r))
        val hostile = NotificationRequest("\$x", "y")
        assertEquals("adb -s emulator-5554 shell ${DeviceApps.quote(hostile.deviceCommand())}", previewCommand("emulator-5554", hostile))
    }

    @Test
    fun summaryIsTheTitle() {
        assertEquals("Order shipped", NotificationRequest("Order shipped", "x").summary)
    }
}
