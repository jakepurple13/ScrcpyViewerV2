package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.ui.geometry.Offset
import com.programmersbox.scrcpyviewer.inspect.Bounds
import kotlin.test.Test
import kotlin.test.assertEquals

class PickGateTest {
    private val gate = PickGate<String>()

    @Test
    fun clickPicks() {
        assertEquals(PickDecision.Hold, gate.onEvent(PickInput.Press(primary = true), Offset(10f, 10f), "press"))
        assertEquals(PickDecision.Hold, gate.onEvent(PickInput.Move(pressed = true), Offset(13f, 12f), "jitter"))
        assertEquals(PickDecision.Pick(Offset(13f, 12f)), gate.onEvent(PickInput.Release, Offset(13f, 12f), "release"))
    }

    @Test
    fun dragForwardsFromPressPoint() {
        gate.onEvent(PickInput.Press(primary = true), Offset(10f, 10f), "press@10,10")
        assertEquals(PickDecision.Forward(listOf("press@10,10", "move@30,10")), gate.onEvent(PickInput.Move(pressed = true), Offset(30f, 10f), "move@30,10"))
        assertEquals(PickDecision.Forward(listOf("move@40,10")), gate.onEvent(PickInput.Move(pressed = true), Offset(40f, 10f), "move@40,10"))
        assertEquals(PickDecision.Forward(listOf("release")), gate.onEvent(PickInput.Release, Offset(40f, 10f), "release"))
        // The next click picks again.
        gate.onEvent(PickInput.Press(primary = true), Offset(5f, 5f), "p")
        assertEquals(PickDecision.Pick(Offset(5f, 5f)), gate.onEvent(PickInput.Release, Offset(5f, 5f), "r"))
    }

    @Test
    fun wheelAlwaysForwards() {
        assertEquals(PickDecision.Forward(listOf("wheel")), gate.onEvent(PickInput.Other, Offset(1f, 1f), "wheel"))
    }

    @Test
    fun secondaryButtonForwards() {
        assertEquals(PickDecision.Forward(listOf("right")), gate.onEvent(PickInput.Press(primary = false), Offset(1f, 1f), "right"))
        assertEquals(PickDecision.Forward(listOf("right-up")), gate.onEvent(PickInput.Release, Offset(1f, 1f), "right-up"))
    }

    @Test
    fun moveWithoutPressHovers() {
        assertEquals(PickDecision.Hover(Offset(7f, 8f)), gate.onEvent(PickInput.Move(pressed = false), Offset(7f, 8f), "move"))
    }

    @Test
    fun resetDropsAHeldPress() {
        gate.onEvent(PickInput.Press(primary = true), Offset(10f, 10f), "press")
        gate.reset()
        assertEquals(PickDecision.Hover(Offset(80f, 80f)), gate.onEvent(PickInput.Move(pressed = false), Offset(80f, 80f), "hover"))
        gate.onEvent(PickInput.Press(primary = true), Offset(5f, 5f), "p")
        assertEquals(PickDecision.Pick(Offset(5f, 5f)), gate.onEvent(PickInput.Release, Offset(5f, 5f), "r"))
    }

    @Test
    fun aMoveWithNothingPressedDropsAStaleHold() {
        gate.onEvent(PickInput.Press(primary = true), Offset(10f, 10f), "press")
        // The release went elsewhere: the next plain move must not replay the old press.
        assertEquals(PickDecision.Hover(Offset(80f, 80f)), gate.onEvent(PickInput.Move(pressed = false), Offset(80f, 80f), "hover"))
    }

    @Test
    fun treeToFrameScales() {
        assertEquals(Bounds(0, 0, 540, 60), treeToFrame(Bounds(0, 0, 1080, 120), 1080, 2340, 540, 1170))
        // Landscape frame of a portrait-natural screen: the screen's sides swap.
        assertEquals(Bounds(0, 0, 1170, 270), treeToFrame(Bounds(0, 0, 2340, 540), 1080, 2340, 1170, 540))
        assertEquals(1080 to 120, frameToTree(540, 60, 1080, 2340, 540, 1170))
    }
}
