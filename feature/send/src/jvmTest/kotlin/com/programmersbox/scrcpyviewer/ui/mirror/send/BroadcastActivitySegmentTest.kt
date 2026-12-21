package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.links.Extra
import com.programmersbox.scrcpyviewer.links.ExtraType
import com.programmersbox.scrcpyviewer.send.ActivityFlags
import com.programmersbox.scrcpyviewer.send.BroadcastRequest
import com.programmersbox.scrcpyviewer.send.FakeShell
import com.programmersbox.scrcpyviewer.send.SendEntry
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.send.SendRunner
import com.programmersbox.scrcpyviewer.send.SendStore
import com.programmersbox.scrcpyviewer.send.StoredRequest
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BroadcastActivitySegmentTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val store = SendStore(Files.createTempDirectory("send").resolve("send.json"))

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun shell() = FakeShell {
        when {
            it.startsWith("getprop") -> ShellResult("34", 0, 1)
            it.startsWith("am broadcast") -> ShellResult("Broadcasting: Intent { }\nBroadcast completed: result=0", 0, 1)
            it.startsWith("am start") -> ShellResult("Status: ok\nLaunchState: COLD\nActivity: com.x/.Main\nTotalTime: 300", 0, 1)
            else -> ShellResult("", 0, 1)
        }
    }

    private fun state(sh: FakeShell) = SendState("d1", SendRunner(sh), store, scope, clock = { 1000L })

    private fun broadcastScene(s: SendState) = helpScene(700, 900) {
        CompositionLocalProvider(LocalReduceMotion provides true) { BroadcastSegment(s, motion = false) }
    }.also { it.frames(20) }

    private fun activityScene(s: SendState) = helpScene(700, 900) {
        CompositionLocalProvider(LocalReduceMotion provides true) { ActivitySegment(s, motion = false) }
    }.also { it.frames(20) }

    private fun SceneDriver.sendEnabled(): Boolean =
        assertNotNull(node("Send"), "no Send").config.getOrNull(SemanticsProperties.Disabled) == null

    @Test
    fun broadcastSendsAndRecords() = onEdt {
        val sh = shell()
        val s = state(sh)
        s.edit(BroadcastForm("a.B", extras = listOf(Extra(ExtraType.String, "k", "v"))))
        val d = broadcastScene(s)
        d.click("Send")
        d.frames(20)
        assertTrue("am broadcast -a a.B --es k v" in sh.ran)
        assertNotNull(d.node("Broadcast completed: result=0"))
        assertNotNull(d.nodeContaining("B · 1 extra"))
        d.scene.close()
    }

    @Test
    fun blankActionDisablesSend() = onEdt {
        val d = broadcastScene(state(shell()))
        assertFalse(d.sendEnabled())
        d.scene.close()
    }

    @Test
    fun badExtraDisablesSend() = onEdt {
        val s = state(shell())
        s.edit(BroadcastForm("a.B", extras = listOf(Extra(ExtraType.Int, "n", "x"))))
        val d = broadcastScene(s)
        assertFalse(d.sendEnabled())
        d.scene.close()
    }

    @Test
    fun activitySendsWithFlags() = onEdt {
        val sh = shell()
        val s = state(sh)
        s.edit(ActivityForm("com.x/.Main", flags = ActivityFlags.NewTask))
        val d = activityScene(s)
        d.click("Send")
        d.frames(20)
        assertTrue(sh.ran.any { it.startsWith("am start -W") && "-f 0x10000000" in it && "-n com.x/.Main" in it }, sh.ran.toString())
        assertNotNull(d.nodeContaining("cold start 300 ms"))
        d.scene.close()
    }

    @Test
    fun activityNeedsAComponent() = onEdt {
        val s = state(shell())
        s.edit(ActivityForm("com.x"))
        val d = activityScene(s)
        assertFalse(d.sendEnabled())
        d.scene.close()
    }

    @Test
    fun fillPicksTheSegment() = onEdt {
        val s = state(shell())
        s.fill(SendEntry(SendKind.Broadcast, StoredRequest.of(BroadcastRequest("a.B", "a/.R")), 1L))
        assertEquals(SendSegment.Broadcast, s.segment.value)
        assertEquals(BroadcastForm("a.B", "a/.R"), s.broadcast.value)
    }

    @Test
    fun outcomeStaysInItsSegment() = onEdt {
        val s = state(shell())
        s.edit(BroadcastForm("a.B"))
        s.sendBroadcast()
        val d = activityScene(s)
        assertTrue(d.nodeContaining("Broadcast completed") == null, "a broadcast's result isn't shown under Activity")
        d.scene.close()
    }

    @Test
    fun saveGivesNameAndCommand() = onEdt {
        val s = state(shell())
        s.edit(BroadcastForm("a.DEBUG_PUSH"))
        var saved: Pair<String, String>? = null
        val d = helpScene(700, 900) {
            CompositionLocalProvider(LocalReduceMotion provides true) { BroadcastSegment(s, motion = false, onSave = { n, c -> saved = n to c }) }
        }.also { it.frames(20) }
        d.click("Save as quick action")
        d.frames(5)
        assertEquals("DEBUG_PUSH" to "am broadcast -a a.DEBUG_PUSH", saved)
        d.scene.close()
    }

    @Test
    fun noSaveButtonWithoutOnSave() = onEdt {
        val d = broadcastScene(state(shell()))
        kotlin.test.assertNull(d.node("Save as quick action"))
        d.scene.close()
    }

    @Test
    fun saveNames() {
        assertEquals("Order shipped", com.programmersbox.scrcpyviewer.send.NotificationRequest("Order shipped", "x").name)
        assertEquals("DEBUG_PUSH", BroadcastRequest("a.DEBUG_PUSH").name)
        assertEquals("Main", com.programmersbox.scrcpyviewer.send.ActivityRequest("com.x/.ui.Main").name)
    }
}
