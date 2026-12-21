package com.programmersbox.scrcpyviewer.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.actions.macros.FakeTree
import com.programmersbox.scrcpyviewer.actions.macros.Tap
import com.programmersbox.scrcpyviewer.actions.macros.screen
import com.programmersbox.scrcpyviewer.actions.macros.xmlNode
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.Position
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MacroRecordingTest {
    private val sent = MutableSharedFlow<ControlMessage>(extraBufferCapacity = 64)
    private var signature: Long? = 1L
    private var frame: IntSize? = IntSize(540, 1170)
    private var displayCalls = 0
    private val tree = FakeTree(screen(xmlNode("[0,1800][1080,1900]", id = "com.x:id/add", text = "Add")))

    private fun source(uhidMouse: Boolean = false, uhidKeyboard: Boolean = false) = RecordSource(
        sent = sent, signature = { signature }, frameSize = { frame },
        display = { displayCalls++; IntSize(1080, 2340) }, tree = tree, serial = "s",
        uhidMouse = uhidMouse, uhidKeyboard = uhidKeyboard,
    )

    private fun TestScope.recording() = MacroRecording(source(), backgroundScope) { testScheduler.currentTime }

    /** A tap at the middle of "Add" (frame 540x1170: y 925 is 1850 on the 2340 display). */
    private suspend fun tapAdd() {
        sent.emit(ControlMessage.InjectTouch(0, -1, Position(270, 925, 540, 1170), 1f, 0, 0))
        sent.emit(ControlMessage.InjectTouch(1, -1, Position(270, 925, 540, 1170), 0f, 0, 0))
    }

    @Test
    fun readsAtMostOncePerSecond() = runTest {
        val r = recording()
        val changing = launch { repeat(50) { signature = 100L + it; delay(100) } }
        advanceTimeBy(5_000)
        changing.join()
        assertTrue(tree.reads <= 6, "${tree.reads} reads in 5 s")
        r.stop()
    }

    @Test
    fun tapAfterQuietScreenHasTarget() = runTest {
        val r = recording()
        advanceTimeBy(100); signature = 2L
        advanceTimeBy(2_900)
        tapAdd(); runCurrent()
        assertEquals("com.x:id/add", assertIs<Tap>(r.steps.value.single()).target?.resourceId)
        r.stop()
    }

    @Test
    fun tapRightAfterChangeIsPositionOnly() = runTest {
        val r = recording()
        advanceTimeBy(1_500)
        signature = 2L
        advanceTimeBy(150)
        tapAdd(); runCurrent()
        assertNull(assertIs<Tap>(r.steps.value.single()).target)
        r.stop()
    }

    @Test
    fun playbackNotRecorded() = runTest {
        val r = recording()
        advanceTimeBy(1_100)
        r.playing.value = true
        tapAdd(); runCurrent()
        assertEquals(emptyList(), r.steps.value)
        r.stop()
    }

    @Test
    fun rotationRereadsDisplay() = runTest {
        val r = recording()
        advanceTimeBy(500)
        val before = displayCalls
        frame = IntSize(1170, 540)
        advanceTimeBy(300)
        assertTrue(displayCalls > before, "display read again after the turn")
        r.stop()
    }

    @Test
    fun uhidMouseCantRecord() {
        assertEquals(
            "This window's mouse works as a hardware (uhid) mouse, so taps can't be recorded. Turn it off in the device's options to record.",
            cantRecord(source(uhidMouse = true)),
        )
        assertNull(cantRecord(source()))
    }

    @Test
    fun uhidKeyboardNote() {
        assertEquals("Typing isn't recorded: this window's keyboard works as a hardware (uhid) keyboard.", typingNote(source(uhidKeyboard = true)))
        assertNull(typingNote(source()))
    }

    @Test
    fun stopEndsEverything() = runTest {
        val r = recording()
        advanceTimeBy(1_100)
        val steps = r.stop()
        val reads = tree.reads
        signature = 9L
        tapAdd()
        advanceTimeBy(3_000)
        assertEquals(reads, tree.reads)
        assertEquals(steps, r.steps.value)
        assertNotNull(steps)
    }

    @Test
    fun adbErrorsDoNotEndTheRecording() = runTest {
        var displayFails = true
        val broken = object : TreeSource {
            override suspend fun read(serial: String): ScreenTree {
                delay(200)
                throw java.io.IOException("device offline")
            }
        }
        val src = RecordSource(
            sent, { signature }, { frame }, { delay(50); if (displayFails) throw IllegalStateException("no display") else IntSize(1080, 2340) },
            broken, "s", false, false,
        )
        val r = MacroRecording(src, backgroundScope) { testScheduler.currentTime }
        advanceTimeBy(1_500)
        displayFails = false
        frame = IntSize(1170, 540) // turn: display read again
        signature = 5L
        advanceTimeBy(2_500)
        tapAdd(); runCurrent()
        assertEquals(1, r.steps.value.size)
        r.stop()
    }

    @Test
    fun tapsRightAfterRecordAreKept() = runTest {
        val src = RecordSource(sent, { signature }, { frame }, { delay(3_000); IntSize(1080, 2340) }, tree, "s", false, false)
        val r = MacroRecording(src, backgroundScope) { testScheduler.currentTime }
        advanceTimeBy(100)
        tapAdd(); runCurrent()
        assertEquals(1, r.steps.value.size)
        r.stop()
    }

    @Test
    fun scrollNoteSaysWheelIsNotRecorded() {
        assertEquals("Wheel scrolling isn't recorded. Drag to scroll instead.", SCROLL_NOTE)
    }

    @Test
    fun viewOnlyAndCameraCantRecord() {
        fun src(control: Boolean, camera: Boolean) = RecordSource(
            sent, { 1L }, { frame }, { IntSize(1080, 2340) }, tree, "s", false, false, controlEnabled = control, camera = camera,
        )
        assertEquals("This window is view only, so there's nothing to record.", cantRecord(src(false, false)))
        assertEquals("This window shows a camera, not the phone's screen, so taps can't be recorded.", cantRecord(src(true, true)))
    }

    @Test
    fun rotationReadsDisplayBeforeNewGeneration() = runTest {
        // A strip along the top of the turned (landscape) screen.
        val wide = FakeTree(
            com.programmersbox.scrcpyviewer.inspect.parseScreenTree(
                "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"1\">" +
                    xmlNode("[0,0][2340,1080]", cls = "android.widget.FrameLayout", children = xmlNode("[0,0][2340,200]", id = "com.x:id/wide", text = "Wide")) +
                    "</hierarchy>",
            ),
        )
        val src = RecordSource(
            sent, { signature }, { frame },
            { delay(300); if (frame!!.width > frame!!.height) IntSize(2340, 1080) else IntSize(1080, 2340) },
            wide, "s", false, false,
        )
        val r = MacroRecording(src, backgroundScope) { testScheduler.currentTime }
        advanceTimeBy(1_500)
        frame = IntSize(1170, 540); signature = 7L
        advanceTimeBy(3_000)
        sent.emit(ControlMessage.InjectTouch(0, -1, Position(585, 50, 1170, 540), 1f, 0, 0))
        sent.emit(ControlMessage.InjectTouch(1, -1, Position(585, 50, 1170, 540), 0f, 0, 0))
        runCurrent()
        assertEquals("Wide", assertIs<Tap>(r.steps.value.single()).target?.text)
        r.stop()
    }
}
