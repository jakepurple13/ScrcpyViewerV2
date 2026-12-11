package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import com.programmersbox.scrcpyviewer.runmany.PhoneRun
import com.programmersbox.scrcpyviewer.runmany.PhoneStatus
import com.programmersbox.scrcpyviewer.runmany.RunOrder
import com.programmersbox.scrcpyviewer.runmany.RunState
import com.programmersbox.scrcpyviewer.runmany.RunTask
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import com.programmersbox.scrcpyviewer.ui.onEdt
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Run on many screen's behavior, offscreen at 1000 dp. Motion is passed explicitly: CI reports reduce motion on. */
@OptIn(ExperimentalComposeUiApi::class)
class RunManyScreenTest {
    private fun scene(
        start: RunManyUiState,
        reduceMotion: Boolean = false,
        width: Int = 1000,
        onEvent: RunManyScene.(RunManyEvent) -> Unit = {},
        block: RunManyScene.() -> Unit,
    ) = onEdt {
        val scene = runManyScene(width, start, reduceMotion, onEvent = onEvent)
        try {
            scene.driver.frames(90)
            scene.block()
        } finally {
            scene.close()
        }
    }

    /** A finished shell run on the four phones; [failed] of them failed, the rest answered "15". */
    private fun run(state: RunManyUiState, failed: Int): RunState {
        val phones = state.phones.mapIndexed { i, p ->
            val status = if (i < failed) PhoneStatus.Failed("error: device offline") else PhoneStatus.Ok
            PhoneRun(p.key, p.primary.serial, p.primary.info!!.model, status, if (i < failed) emptyList() else listOf("15"), dropped = false, millis = 40)
        }
        return RunState(1, RunTask.Shell("getprop ro.build.version.release"), "adb shell getprop ro.build.version.release", RunOrder.AllAtOnce, phones)
    }

    private fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.03f && abs(a.green - b.green) < 0.03f && abs(a.blue - b.blue) < 0.03f

    @Test
    fun findAppearsOnlyPastEight() {
        scene(pickedState(5)) { assertTrue(text("Find a phone or serial").isEmpty(), "no find box with 5 phones") }
        scene(pickedState(24)) { assertTrue(text("Find a phone or serial").isNotEmpty(), "a find box with 24 phones") }
    }

    @Test
    fun riskyTurnsRunRed() {
        scene(pickedState().copy(shellText = "rm -rf /sdcard/Download/old")) {
            val button = tagged(RunButtonTag).boundsInRoot
            val color = driver.pixel(button.left.toInt() + 6, button.center.y.toInt())
            assertTrue(near(color, error), "risky Run is the error color: $color, error $error")
        }
        scene(pickedState().copy(shellText = "getprop ro.build.version.release")) {
            val button = tagged(RunButtonTag).boundsInRoot
            val color = driver.pixel(button.left.toInt() + 6, button.center.y.toInt())
            assertTrue(near(color, primary), "a plain Run is the primary color: $color, primary $primary")
        }
    }

    @Test
    fun statusFilterHidesZeroChips() {
        val picked = pickedState()
        scene(picked.copy(run = run(picked, failed = 0))) {
            assertTrue(text("Failed").isEmpty(), "no Failed chip with nothing failed")
            assertTrue(text("OK").isNotEmpty(), "an OK chip")
        }
        scene(picked.copy(run = run(picked, failed = 2))) {
            val chips = mergedNodes().map { texts(it).joinToString(" ") }
            assertTrue("Failed 2" in chips, "a Failed 2 chip: $chips")
        }
    }

    @Test
    fun reduceMotionSnaps() = scene(pickedState(), reduceMotion = true, onEvent = { e ->
        if (e is RunManyEvent.SetMode) state.value = state.value.copy(mode = e.mode)
    }) {
        assertTrue(text("adb shell").isNotEmpty(), "the Shell body first")
        click("Install")
        driver.frame()
        assertTrue(text("Choose an APK").isNotEmpty(), "the Install body on the next frame")
        assertTrue(text("adb shell").isEmpty(), "the Shell body gone on the next frame")
    }

    @Test
    fun tabSwitchAnimates() = scene(pickedState(), onEvent = { e ->
        if (e is RunManyEvent.SetMode) state.value = state.value.copy(mode = e.mode)
    }) {
        fun x() = tagged(ModeIndicatorTag).boundsInRoot.left
        val from = x()
        click("Push")
        driver.frames(6)
        val mid = x()
        driver.frames(120)
        val to = x()
        assertEquals(RunMode.Push, state.value.mode)
        assertTrue(to > from + 100f, "the indicator moved to Push: $from → $to")
        assertTrue(mid > from + 1f && mid < to - 1f, "mid-way strictly between: $from < $mid < $to")
    }
}
