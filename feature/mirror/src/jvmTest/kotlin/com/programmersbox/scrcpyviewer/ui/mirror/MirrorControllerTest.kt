package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.RECORDER_START_MILLIS
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.scrcpy.LocalPairLauncher
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.media.VideoFrame
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.DataOutputStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MirrorControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val devices = MutableStateFlow(listOf(device("A"), device("B")))
    private val launchers = HashMap<String, MutableList<LocalPairLauncher>>()
    private val clipboard = ArrayList<String>()
    @Volatile private var options = OptionValues(emptyMap())

    private fun device(serial: String, state: DeviceState = DeviceState.Device) =
        Device(serial, state, state.name.lowercase(), null, null, 1, false)

    private val controller = MirrorController(
        scope, devices,
        optionsFor = { options },
        newSession = { serial, values ->
            val launcher = LocalPairLauncher()
            launchers.getOrPut(serial) { ArrayList() } += launcher
            ScrcpySession(serial, values, launcher, { _, _ -> null }, { _, _ -> null }, scope)
        },
        setClipboard = { synchronized(clipboard) { clipboard += it } },
    )

    @AfterTest
    fun tearDown() {
        runBlocking { controller.closeAll() }
        scope.cancel()
    }

    @Test
    fun `open twice keeps one session and asks for focus`() = runBlocking<Unit> {
        val focus = scope.async { withTimeout(5_000) { controller.focusRequests.first() } }
        controller.open("A")
        val first = controller.open.value.getValue("A")
        delay(50) // let the focus collector subscribe
        controller.open("A")
        assertSame(first, controller.open.value.getValue("A"))
        assertEquals("A", focus.await())
    }

    @Test
    fun `focus asks an open window forward and never opens one`() = runBlocking<Unit> {
        val focus = scope.async { withTimeout(5_000) { controller.focusRequests.first() } }
        delay(50) // let the focus collector subscribe
        controller.focus("B")
        assertTrue("B" !in controller.open.value)
        controller.open("A")
        controller.focus("A")
        assertEquals("A", focus.await())
    }

    @Test
    fun `screenshot request for open mirror is emitted`() = runBlocking<Unit> {
        controller.open("A")
        val shot = scope.async { withTimeout(5_000) { controller.screenshotRequests.first() } }
        delay(50) // let the collector subscribe
        controller.requestScreenshot("A")
        assertEquals("A", shot.await())
    }

    @Test
    fun `screenshot request for closed serial is dropped`() = runBlocking<Unit> {
        val shot = scope.async { withTimeout(5_000) { controller.screenshotRequests.first() } }
        delay(50) // let the collector subscribe
        controller.requestScreenshot("B")
        controller.open("A")
        controller.requestScreenshot("A")
        assertEquals("A", shot.await())
        assertTrue("B" !in controller.open.value)
    }

    @Test
    fun `close request for open mirror is emitted and leaves the session to the window`() = runBlocking<Unit> {
        controller.open("A")
        val req = scope.async { withTimeout(5_000) { controller.closeRequests.first() } }
        delay(50) // let the collector subscribe
        controller.requestClose("A")
        assertEquals("A", req.await())
        // The window closes it (prompt, exports, animation); the request alone closes nothing.
        assertTrue("A" in controller.open.value)
    }

    @Test
    fun `close request for closed serial is dropped`() = runBlocking<Unit> {
        val req = scope.async { withTimeout(5_000) { controller.closeRequests.first() } }
        delay(50) // let the collector subscribe
        controller.requestClose("B")
        controller.open("A")
        controller.requestClose("A")
        assertEquals("A", req.await())
    }

    @Test
    fun `close removes the session and closes it`() = runBlocking<Unit> {
        controller.open("A")
        controller.open("B")
        val a = controller.open.value.getValue("A")
        controller.close("A")
        assertEquals(setOf("B"), controller.open.value.keys)
        withTimeout(5_000) { a.status.first { it == SessionStatus.Disconnected } }
        val b = controller.open.value.getValue("B")
        withTimeout(5_000) { b.status.first { it == SessionStatus.Running } }
    }

    /** A frame the way a decoder publishes one; the session keeps it after it ends, for the Disconnected scrim. */
    private fun ScrcpySession.publishTestFrame(): VideoFrame {
        val bitmap = Bitmap().apply { allocPixels(ImageInfo(4, 4, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)) }
        return VideoFrame.of(bitmap).also(::publishFrame)
    }

    @Test
    fun `closing a window releases its session's last frame`() = runBlocking<Unit> {
        controller.open("A")
        val a = controller.open.value.getValue("A")
        val frame = a.publishTestFrame()
        controller.close("A")
        withTimeout(5_000) { while (!frame.isReleased) delay(10) }
        assertNull(a.frames.value)
    }

    @Test
    fun `reconnect is enabled when the device is back and replaces the session`() = runBlocking<Unit> {
        controller.open("A")
        val old = controller.open.value.getValue("A")
        withTimeout(5_000) { old.status.first { it == SessionStatus.Running } }
        val lastFrame = old.publishTestFrame()
        devices.value = listOf(device("B"))
        launchers.getValue("A").single().device.await().video!!.close() // the device side goes away
        withTimeout(5_000) { old.status.first { it == SessionStatus.Disconnected } }
        // Still shown under the Disconnected scrim.
        assertTrue(!lastFrame.isReleased)
        assertTrue("A" !in controller.reconnectable.value)
        controller.reconnect("A") // ignored: device not back yet
        assertSame(old, controller.open.value.getValue("A"))

        devices.value = listOf(device("A"), device("B"))
        withTimeout(5_000) { controller.reconnectable.first { "A" in it } }
        controller.reconnect("A")
        val fresh = controller.open.value.getValue("A")
        assertNotSame(old, fresh)
        withTimeout(5_000) { fresh.status.first { it == SessionStatus.Running } }
        // The new session replaced it in the window: the old last frame is released.
        withTimeout(5_000) { while (!lastFrame.isReleased) delay(10) }
    }

    @Test
    fun `device clipboard goes to the system clipboard`() = runBlocking<Unit> {
        controller.open("A")
        val ends = launchers.getValue("A").single().device.await()
        DataOutputStream(ends.control!!.getOutputStream()).apply {
            writeByte(0); val b = "hello".toByteArray(); writeInt(b.size); write(b); flush()
        }
        withTimeout(5_000) {
            while (synchronized(clipboard) { clipboard.isEmpty() }) delay(10)
        }
        assertEquals(listOf("hello"), synchronized(clipboard) { clipboard.toList() })
    }

    @Test
    fun `a following window's device clipboard never reaches the system clipboard`() = runBlocking<Unit> {
        val following = setOf("A")
        val muted = MirrorController(
            scope, devices,
            optionsFor = { options },
            newSession = { serial, values ->
                val launcher = LocalPairLauncher()
                launchers.getOrPut(serial) { ArrayList() } += launcher
                ScrcpySession(serial, values, launcher, { _, _ -> null }, { _, _ -> null }, scope)
            },
            setClipboard = { synchronized(clipboard) { clipboard += it } },
            clipboardMuted = { it in following },
        )
        try {
            muted.open("A")
            muted.open("B")
            fun sendClipboard(serial: String, text: String) {
                val ends = runBlocking { launchers.getValue(serial).single().device.await() }
                DataOutputStream(ends.control!!.getOutputStream()).apply {
                    writeByte(0); val b = text.toByteArray(); writeInt(b.size); write(b); flush()
                }
            }
            sendClipboard("A", "from follower")
            sendClipboard("B", "from leader")
            withTimeout(5_000) {
                while (synchronized(clipboard) { clipboard.isEmpty() }) delay(10)
            }
            delay(300) // the follower's message had as long to arrive
            assertEquals(listOf("from leader"), synchronized(clipboard) { clipboard.toList() })
        } finally {
            muted.closeAll()
        }
    }

    @Test
    fun `open without a window is background`() = runBlocking<Unit> {
        controller.open("A", window = false)
        assertTrue("A" in controller.open.value)
        assertEquals(setOf("A"), controller.background.value)
        assertTrue("no-audio-playback" in controller.open.value.getValue("A").values.entries)
    }

    @Test
    fun `show window keeps the session`() = runBlocking<Unit> {
        controller.open("A", window = false)
        val session = controller.open.value.getValue("A")
        controller.showWindow("A")
        assertEquals(emptySet(), controller.background.value)
        assertSame(session, controller.open.value.getValue("A"))
    }

    /** Background goes {} to {A} and back to {}: equal values, so only [MirrorController.changes] tells a follower. */
    @Test
    fun `every open, show window and close bumps changes`() = runBlocking<Unit> {
        val start = controller.changes.value
        controller.open("A", window = false)
        val opened = controller.changes.value
        assertTrue(opened > start)
        controller.showWindow("A")
        val shown = controller.changes.value
        assertTrue(shown > opened)
        controller.close("A")
        assertTrue(controller.changes.value > shown)
    }

    @Test
    fun `open with a window while background shows it`() = runBlocking<Unit> {
        controller.open("A", window = false)
        val session = controller.open.value.getValue("A")
        controller.open("A")
        assertEquals(emptySet(), controller.background.value)
        assertSame(session, controller.open.value.getValue("A"))
        assertEquals(1, launchers.getValue("A").size) // no new session started
    }

    @Test
    fun `show window asks the new window to the front once`() = runBlocking<Unit> {
        controller.open("A", window = false)
        assertFalse(controller.takeFrontRequest("A"))
        controller.showWindow("A")
        assertTrue(controller.takeFrontRequest("A"))
        assertFalse(controller.takeFrontRequest("A")) // read and cleared
    }

    @Test
    fun `open with a window while background asks the new window to the front`() = runBlocking<Unit> {
        controller.open("A", window = false)
        controller.open("A")
        assertTrue(controller.takeFrontRequest("A"))
    }

    @Test
    fun `a window opened as a window has no pending front request`() = runBlocking<Unit> {
        controller.open("A")
        assertFalse(controller.takeFrontRequest("A"))
    }

    @Test
    fun `show window on a session with a window focuses it`() = runBlocking<Unit> {
        controller.open("A")
        val focus = scope.async { withTimeout(5_000) { controller.focusRequests.first() } }
        delay(50) // let the focus collector subscribe
        controller.showWindow("A")
        assertEquals("A", focus.await())
        assertFalse(controller.takeFrontRequest("A"))
    }

    @Test
    fun `closing a background session drops its front request`() = runBlocking<Unit> {
        controller.open("A", window = false)
        controller.showWindow("A")
        controller.close("A")
        assertFalse(controller.takeFrontRequest("A"))
    }

    @Test
    fun closingAShownWindowReturnsToTheBackground() = runBlocking<Unit> {
        controller.open("A", window = false)
        val session = controller.open.value.getValue("A")
        controller.showWindow("A")
        controller.closeWindow("A")
        assertEquals(setOf("A"), controller.background.value)
        assertSame(session, controller.open.value.getValue("A")) // no restart
        assertEquals(1, launchers.getValue("A").size)
        // Shown again later: a window again, brought to the front.
        controller.showWindow("A")
        assertEquals(emptySet(), controller.background.value)
        assertTrue(controller.takeFrontRequest("A"))
        assertSame(session, controller.open.value.getValue("A"))
    }

    @Test
    fun `closing a shown window saves the user's recording and keeps the session in the background`() = runBlocking<Unit> {
        val file = Files.createTempFile("controller-user", ".mp4")
        controller.open("A", window = false)
        val session = controller.open.value.getValue("A")
        withTimeout(RECORDER_START_MILLIS) { session.status.first { it == SessionStatus.Running } }
        controller.showWindow("A")
        session.startRecording(file) // the window's record button
        val event = scope.async { withTimeout(RECORDER_START_MILLIS + 10_000) { controller.recordingResults.first() } }
        delay(50) // let the collector subscribe
        controller.closeWindow("A")
        val e = event.await()
        assertEquals("A", e.serial)
        assertEquals(file, e.result.file)
        assertTrue(e.windowClosed) // the main window shows its save notice
        assertNull(session.recording.value)
        assertEquals(setOf("A"), controller.background.value)
        assertSame(session, controller.open.value.getValue("A"))
        Files.deleteIfExists(file)
    }

    @Test
    fun `closing a shown window leaves an agent's recording running`() = runBlocking<Unit> {
        val file = Files.createTempFile("controller-agent", ".mp4")
        controller.open("A", window = false)
        val session = controller.open.value.getValue("A")
        withTimeout(RECORDER_START_MILLIS) { session.status.first { it == SessionStatus.Running } }
        controller.startAgentRecording("A", file)
        controller.showWindow("A")
        controller.closeWindow("A")
        delay(100)
        assertEquals(file, session.recording.value?.file)
        assertEquals(setOf("A"), controller.background.value)
        session.stopRecording()
        Files.deleteIfExists(file)
    }

    @Test
    fun `a window shown from the background is listed until it closes or its session ends`() = runBlocking<Unit> {
        controller.open("A", window = false)
        controller.open("B")
        assertEquals(emptySet(), controller.shownFromBackground.value, "nothing shown yet; B opened as a window")
        controller.showWindow("A")
        assertEquals(setOf("A"), controller.shownFromBackground.value)
        controller.closeWindow("A")
        assertEquals(emptySet(), controller.shownFromBackground.value, "back in the background")
        controller.showWindow("A")
        controller.close("A")
        assertEquals(emptySet(), controller.shownFromBackground.value, "its session ended")
    }

    @Test
    fun `closing a window opened as a window ends its session`() = runBlocking<Unit> {
        controller.open("A")
        controller.closeWindow("A")
        assertTrue("A" !in controller.open.value)
        assertEquals(emptySet(), controller.background.value)
    }

    @Test
    fun `a session back in the background still ends when its device leaves`() = runBlocking<Unit> {
        controller.open("A", window = false)
        controller.showWindow("A")
        controller.closeWindow("A")
        devices.value = listOf(device("B"))
        withTimeout(5_000) { controller.open.first { "A" !in it } }
        assertEquals(emptySet(), controller.background.value)
    }

    @Test
    fun `a window session never has no-audio-playback added`() = runBlocking<Unit> {
        controller.open("A")
        assertEquals(emptySet(), controller.background.value)
        assertTrue("no-audio-playback" !in controller.open.value.getValue("A").values.entries)
    }

    @Test
    fun `close ends a background session`() = runBlocking<Unit> {
        controller.open("A", window = false)
        val session = controller.open.value.getValue("A")
        controller.close("A")
        assertTrue("A" !in controller.open.value)
        assertEquals(emptySet(), controller.background.value)
        withTimeout(5_000) { session.status.first { it == SessionStatus.Disconnected } }
    }

    @Test
    fun `a background session that ends is closed`() = runBlocking<Unit> {
        controller.open("A", window = false)
        val session = controller.open.value.getValue("A")
        withTimeout(5_000) { session.status.first { it == SessionStatus.Running } }
        launchers.getValue("A").single().device.await().video!!.close() // the device side goes away
        withTimeout(5_000) { controller.background.first { it.isEmpty() } }
        withTimeout(5_000) { controller.open.first { "A" !in it } }
    }

    @Test
    fun `a background session whose device leaves is closed`() = runBlocking<Unit> {
        controller.open("A", window = false)
        controller.open("B", window = false)
        devices.value = listOf(device("B"))
        withTimeout(5_000) { controller.background.first { it == setOf("B") } }
        withTimeout(5_000) { controller.open.first { "A" !in it } }
        assertTrue("B" in controller.open.value)
    }

    @Test
    fun `close all stops background recordings`() = runBlocking<Unit> {
        val file = Files.createTempFile("controller-bg", ".mp4")
        options = OptionValues(mapOf("record" to file.toString()))
        val event = scope.async { withTimeout(RECORDER_START_MILLIS + 10_000) { controller.recordingResults.first() } }
        delay(50) // let the collector subscribe
        controller.open("A", window = false)
        val session = controller.open.value.getValue("A")
        withTimeout(RECORDER_START_MILLIS) { session.status.first { it == SessionStatus.Running } }
        assertTrue(session.hasUnfinishedRecording)
        controller.closeAll()
        assertEquals("A", event.await().serial)
        assertEquals(emptySet(), controller.background.value)
        assertTrue(controller.open.value.isEmpty())
        Files.deleteIfExists(file)
    }

    @Test
    fun `a recording that ends after its window closed is still reported`() = runBlocking<Unit> {
        val file = Files.createTempFile("controller", ".mp4")
        options = OptionValues(mapOf("record" to file.toString()))
        val event = scope.async { withTimeout(RECORDER_START_MILLIS + 10_000) { controller.recordingResults.first() } }
        delay(50) // let the collector subscribe
        controller.open("A")
        val session = controller.open.value.getValue("A")
        withTimeout(RECORDER_START_MILLIS) { session.status.first { it == SessionStatus.Running } }
        assertTrue(session.hasUnfinishedRecording)
        controller.close("A") // no video was sent: the recording ends during teardown, after the window is gone
        val e = event.await()
        assertEquals("A", e.serial)
        assertIs<RecordResult.Failed>(e.result)
        Files.deleteIfExists(file)
    }

    @Test
    fun `opening a mirror sends mirror_started, then first_frame_time once`() = runBlocking<Unit> {
        val telemetry = FakeTelemetry()
        devices.value = listOf(device("A"), Device("192.168.1.31:5555", DeviceState.Device, "device", null, null, 2, true))
        options = OptionValues(mapOf("max-size" to "1024", "no-audio" to null))
        val tracked = MirrorController(
            scope, devices,
            optionsFor = { options },
            newSession = { serial, values -> ScrcpySession(serial, values, LocalPairLauncher(), { _, _ -> null }, { _, _ -> null }, scope) },
            telemetry = telemetry,
            usesPreset = { it == "A" },
            advancedOptions = { true },
        )
        try {
            tracked.open("A")
            tracked.open("192.168.1.31:5555")
            assertEquals(
                listOf<TelemetryEvent>(
                    TelemetryEvent.MirrorStarted("usb", usedPreset = true, advancedOptions = true, optionCount = 2, audio = false),
                    TelemetryEvent.MirrorStarted("wifi", usedPreset = false, advancedOptions = true, optionCount = 2, audio = false),
                ),
                telemetry.events.toList(),
            )
            val a = tracked.open.value.getValue("A")
            a.publishTestFrame()
            a.publishTestFrame()
            withTimeout(5_000) { while (telemetry.events.none { it is TelemetryEvent.FirstFrameTime }) delay(10) }
            delay(100)
            val first = telemetry.events.filterIsInstance<TelemetryEvent.FirstFrameTime>().single()
            assertEquals("usb", first.connection)
            assertTrue(first.ms >= 0)
        } finally {
            tracked.closeAll()
        }
    }
}
