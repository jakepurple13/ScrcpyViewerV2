package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.links.Extra
import com.programmersbox.scrcpyviewer.links.ExtraType
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BroadcastActivityCommandTest {
    @Test
    fun broadcastCommand() {
        assertEquals(
            "am broadcast -a com.x.DEBUG_PUSH -n com.x/.Rx --es k v",
            BroadcastRequest("com.x.DEBUG_PUSH", "com.x/.Rx", listOf(Extra(ExtraType.String, "k", "v"))).deviceCommand(),
        )
        assertEquals("am broadcast -a com.x.DEBUG_PUSH", BroadcastRequest("com.x.DEBUG_PUSH").deviceCommand())
    }

    @Test
    fun activityCommand() {
        assertEquals(
            "am start -W -a android.intent.action.VIEW -d 'https://a.b/c?x=1&y=2' -f 0x14000000 -n com.x/.Main --ez b true",
            ActivityRequest(
                "com.x/.Main", data = "https://a.b/c?x=1&y=2", flags = ActivityFlags.NewTaskClearTop,
                extras = listOf(Extra(ExtraType.Bool, "b", "true")),
            ).deviceCommand(),
        )
        assertEquals("am start -W -n com.x/.Main", ActivityRequest("com.x/.Main", action = "").deviceCommand())
    }

    @Test
    fun summaryCountsExtras() {
        val e = Extra(ExtraType.String, "k", "v")
        assertEquals("DEBUG_PUSH · 2 extras", BroadcastRequest("com.x.DEBUG_PUSH", extras = listOf(e, e)).summary)
        assertEquals("DEBUG_PUSH · 1 extra", BroadcastRequest("com.x.DEBUG_PUSH", extras = listOf(e)).summary)
        assertEquals("DEBUG_PUSH", BroadcastRequest("com.x.DEBUG_PUSH").summary)
        assertEquals("Main", ActivityRequest("com.x/.ui.Main").summary)
    }

    @Test
    fun broadcastHeadline() = runTest {
        val o = SendRunner(FakeShell { ShellResult("Broadcasting: Intent { act=a }\nBroadcast completed: result=0", 0, 1) })
            .send(BroadcastRequest("a"))
        assertTrue(o.ok)
        assertEquals("Broadcast completed: result=0", o.headline)
    }

    @Test
    fun activityOkUsesLaunchSummary() = runTest {
        val o = SendRunner(FakeShell { ShellResult("Status: ok\nLaunchState: COLD\nActivity: com.x/.Main\nTotalTime: 412", 0, 1) })
            .send(ActivityRequest("com.x/.Main")) { if (it == "com.x") "X" else it }
        assertTrue(o.ok)
        assertEquals("Opened in X · cold start 412 ms", o.headline)
    }

    @Test
    fun activityErrorWithExit0Fails() = runTest {
        val line = "Error: Activity class {com.x/com.x.Nope} does not exist."
        val o = SendRunner(FakeShell { ShellResult("Starting: Intent { cmp=com.x/.Nope }\nError type 3\n$line", 0, 1) }).send(ActivityRequest("com.x/.Nope"))
        assertFalse(o.ok)
        assertEquals(line, o.headline)
    }

    @Test
    fun storeRoundTripsAllKinds() {
        val file = Files.createTempDirectory("send").resolve("send.json")
        val extras = listOf(Extra(ExtraType.Long, "l", "9"), Extra(ExtraType.Float, "f", "1.5"))
        val requests = listOf(
            SendKind.Notification to NotificationRequest("t", "x", NotificationStyle.Inbox),
            SendKind.Broadcast to BroadcastRequest("a.B", "a/.R", extras),
            SendKind.Activity to ActivityRequest("a/.M", "act", "d://x", ActivityFlags.NewTask, extras),
        )
        SendStore(file).also { s -> requests.forEachIndexed { i, (k, r) -> s.record("d1", SendEntry(k, StoredRequest.of(r), i.toLong())) } }
        val again = SendStore(file)
        for ((k, r) in requests) assertEquals(r, again.recent("d1", k).single().request.toRequest(k))
    }
}
