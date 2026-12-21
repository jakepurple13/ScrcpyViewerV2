package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.send.FakeShell
import com.programmersbox.scrcpyviewer.send.SendRunner
import com.programmersbox.scrcpyviewer.send.SendStore
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SendTabTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val store = SendStore(Files.createTempDirectory("send").resolve("send.json"))

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun state() = SendState("d1", SendRunner(FakeShell { ShellResult(if (it.startsWith("getprop")) "34" else "", 0, 1) }), store, scope)

    private fun scene(state: SendState?, motion: Boolean = false, width: Int = 700): SceneDriver = helpScene(width, 760) {
        CompositionLocalProvider(LocalReduceMotion provides !motion) {
            SendTab(state, motion) { Text("Link or intent") }
        }
    }.also { it.frames(20) }

    @Test
    fun linkIsFirstAndUnchanged() = onEdt {
        val d = scene(state())
        assertNotNull(d.node("Link or intent"), "Link's own content")
        for (s in listOf("Link", "Notification", "Broadcast", "Activity")) assertNotNull(d.node(s), "segment $s")
        d.scene.close()
    }

    @Test
    fun segmentsKeepTheirForms() = onEdt {
        val s = state()
        val d = scene(s)
        d.click("Notification")
        d.frames(30)
        s.edit(NotificationForm(title = "Kept"))
        d.click("Link")
        d.frames(30)
        assertNotNull(d.node("Link or intent"))
        d.click("Notification")
        d.frames(30)
        assertEquals("Kept", s.notification.value.title)
        assertEquals(SendSegment.Notification, s.segment.value)
        d.scene.close()
    }

    @Test
    fun segmentSlidesThenSettles() = onEdt {
        val d = scene(state(), motion = true)
        d.frames(60)
        d.click("Notification")
        d.frames(3)
        assertNotNull(d.node("Link or intent"), "the old segment is still leaving")
        assertNotNull(d.node("Title"), "the new one is arriving")
        d.frames(120)
        assertNull(d.node("Link or intent"), "settled")
        d.scene.close()
    }

    @Test
    fun broadcastKeepsItsExtras() = onEdt {
        val s = state()
        val d = scene(s)
        d.click("Broadcast")
        d.frames(30)
        val extras = listOf(com.programmersbox.scrcpyviewer.links.Extra(com.programmersbox.scrcpyviewer.links.ExtraType.Int, "n", "3"))
        s.edit(BroadcastForm(action = "a.B", extras = extras))
        d.frames(10)
        d.click("Link")
        d.frames(30)
        d.click("Broadcast")
        d.frames(30)
        assertEquals(extras, s.broadcast.value.extras)
        assertNotNull(d.node("Extras"))
        d.scene.close()
    }

    @Test
    fun withoutAdbOnlyLinkShows() = onEdt {
        val d = scene(null)
        assertNotNull(d.node("Link or intent"))
        assertNull(d.node("Notification"))
        d.scene.close()
    }
}
