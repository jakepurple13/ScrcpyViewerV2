package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.send.FakeShell
import com.programmersbox.scrcpyviewer.send.NotificationRequest
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.send.SendRunner
import com.programmersbox.scrcpyviewer.send.SendStore
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import com.programmersbox.scrcpyviewer.ui.settings.type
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationSegmentTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val store = SendStore(Files.createTempDirectory("send").resolve("send.json"))

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun shell(sdk: String = "34", post: (String) -> ShellResult = { ShellResult("", 0, 1) }) =
        FakeShell { if (it.startsWith("getprop")) ShellResult(sdk, 0, 1) else post(it) }

    private fun scene(state: SendState, width: Int = 520): SceneDriver = helpScene(width, 760) {
        CompositionLocalProvider(LocalReduceMotion provides true) { NotificationSegment(state, motion = false) }
    }.also { it.frames(20) }

    private fun state(shell: FakeShell) = SendState("d1", SendRunner(shell), store, scope, clock = { 1000L })

    private fun SceneDriver.preview(): String = assertNotNull(
        nodes().firstOrNull { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == "Command" } == true },
        "no command preview",
    ).config.getOrNull(SemanticsProperties.Text)!!.joinToString { it.text }

    private fun SceneDriver.sendEnabled(): Boolean =
        assertNotNull(node("Send"), "no Send").config.getOrNull(SemanticsProperties.Disabled) == null

    @Test
    fun typingUpdatesThePreview() = onEdt {
        val d = scene(state(shell()))
        d.click("Title")
        d.type("Order shipped")
        d.frames(5)
        assertTrue("-t 'Order shipped'" in d.preview(), d.preview())
        d.scene.close()
    }

    @Test
    fun emptyTextDisablesSend() = onEdt {
        val s = state(shell())
        s.edit(NotificationForm(title = "Hi", text = ""))
        val d = scene(s)
        assertFalse(d.sendEnabled())
        assertTrue("cmd notification post" in d.preview())
        s.edit(NotificationForm(title = "Hi", text = "there"))
        d.frames(5)
        assertTrue(d.sendEnabled())
        d.scene.close()
    }

    @Test
    fun sendPostsAndRecords() = onEdt {
        val sh = shell()
        val s = state(sh)
        s.edit(NotificationForm("Order shipped", "On its way."))
        val d = scene(s)
        d.click("Send")
        d.frames(20)
        assertTrue(NotificationRequest("Order shipped", "On its way.").deviceCommand() in sh.ran)
        assertNotNull(d.node("Notification posted"))
        assertEquals("Order shipped", store.recent("d1", SendKind.Notification).single().request.title)
        assertNotNull(d.nodeContaining("Order shipped"), "the Recent row")
        d.scene.close()
    }

    @Test
    fun failureIsNotRecorded() = onEdt {
        val s = state(shell { ShellResult("Error: no such service", 255, 1) })
        s.edit(NotificationForm("a", "b"))
        val d = scene(s)
        d.click("Send")
        d.frames(20)
        assertNotNull(d.node("Error: no such service"))
        assertTrue(store.recent("d1", SendKind.Notification).isEmpty())
        d.scene.close()
    }

    @Test
    fun oldAndroidDisablesTheForm() = onEdt {
        val s = state(shell(sdk = "28"))
        s.edit(NotificationForm("a", "b"))
        val d = scene(s)
        assertNotNull(d.node("Needs Android 10 or newer"))
        assertFalse(d.sendEnabled())
        d.scene.close()
    }

    @Test
    fun recentRowFillsAndSendsAgain() = onEdt {
        val sh = shell()
        val s = state(sh)
        s.edit(NotificationForm("Order shipped", "On its way."))
        s.send()
        s.edit(NotificationForm())
        val d = scene(s)
        d.click("Order shipped")
        d.frames(5)
        assertEquals("Order shipped", s.notification.value.title)
        val before = sh.ran.size
        d.click(assertNotNull(d.nodes().firstOrNull { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { "Send again" in it } == true
        }).boundsInRoot.center)
        d.frames(10)
        assertEquals(before + 1, sh.ran.size)
        assertNull(d.node("Needs Android 10 or newer"))
        d.scene.close()
    }

    @Test
    fun sameOutcomeAgainReplaysTheStrip() = onEdt {
        val s = state(shell())
        s.edit(NotificationForm("a", "b"))
        val d = helpScene(520, 760) {
            CompositionLocalProvider(LocalReduceMotion provides false) { NotificationSegment(s, motion = true) }
        }.also { it.frames(20) }
        d.click("Send")
        d.frames(90)
        assertEquals(1, d.nodes().count { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Notification posted" } == true })
        d.click("Send")
        d.frames(3)
        assertEquals(
            2, d.nodes().count { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Notification posted" } == true },
            "the old line leaves as the new one arrives",
        )
        d.scene.close()
    }
}
