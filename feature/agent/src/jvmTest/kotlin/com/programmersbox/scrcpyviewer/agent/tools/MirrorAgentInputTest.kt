package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.InputSender
import com.programmersbox.scrcpyviewer.scrcpy.LocalPairLauncher
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import com.programmersbox.scrcpyviewer.ui.mirror.follow.InputFollowing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [MirrorControllerAgentMirror]'s input access: sends through the open session only, and only with control. */
class MirrorAgentInputTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var options = OptionValues(emptyMap())

    private val controller = MirrorController(
        scope, MutableStateFlow(listOf(Device("A", DeviceState.Device, "device", null, null, 1, false))),
        optionsFor = { options },
        newSession = { serial, values -> ScrcpySession(serial, values, LocalPairLauncher(), { _, _ -> null }, { _, _ -> null }, scope) },
        setClipboard = {},
    )
    private val following = InputFollowing(controller.open, scope)
    private val mirror = MirrorControllerAgentMirror(lazyOf(controller), lazyOf(following))

    @AfterTest
    fun tearDown() {
        runBlocking { controller.closeAll() }
        scope.cancel()
    }

    @Test
    fun sendsOnlyThroughAnOpenSessionWithControl() = runBlocking<Unit> {
        assertFalse(mirror.send("A", ControlMessage.ExpandNotificationPanel, InputSender.Agent("T")), "no window open")
        controller.open("A")
        assertTrue(mirror.send("A", ControlMessage.ExpandNotificationPanel, InputSender.Agent("T")))
        assertFalse(mirror.send("B", ControlMessage.ExpandNotificationPanel, InputSender.Agent("T")), "another phone's window isn't open")
        controller.closeAll()
        assertFalse(mirror.send("A", ControlMessage.ExpandNotificationPanel, InputSender.Agent("T")), "the window closed")
    }

    @Test
    fun noControlSendsNothing() = runBlocking<Unit> {
        options = OptionValues(mapOf("no-control" to null))
        controller.open("A")
        assertFalse(mirror.send("A", ControlMessage.ExpandNotificationPanel, InputSender.Agent("T")))
    }
}
