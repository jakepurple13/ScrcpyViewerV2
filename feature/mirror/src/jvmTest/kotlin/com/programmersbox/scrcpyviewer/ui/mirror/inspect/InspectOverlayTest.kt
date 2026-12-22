package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InspectOverlayTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun n(b: Bounds) = ScreenNode("android.widget.Button", "p:id/x", null, null, b, "p", true, false, false, false, false, true, false, emptyList())

    private val a = n(Bounds(0, 0, 100, 100))
    private val b = n(Bounds(200, 300, 300, 400))
    private val state = InspectState("s", object : TreeSource {
        override suspend fun read(serial: String) = ScreenTree(listOf(a, b))
    }, scope, shell = { "" })

    private fun hoverLeft(motion: Boolean): List<Float> {
        state.hovered.value = a
        val d = helpScene(600, 600) {
            Box(Modifier.fillMaxSize()) {
                InspectOverlay(state, rectOf = { Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }, motion = motion)
            }
        }
        d.frames(5)
        fun left() = d.nodes().first { it.config.toString().contains(INSPECT_HOVER_TAG) }.boundsInRoot.left
        val lefts = mutableListOf(left())
        state.hovered.value = b
        repeat(40) {
            d.frames(1)
            lefts += left()
        }
        return lefts
    }

    @Test
    fun overlayBoxFollowsHoverWithSpring() {
        val lefts = hoverLeft(motion = true)
        assertEquals(0f, lefts.first())
        assertTrue(lefts.any { it > 0f && it < 200f }, "strictly between: $lefts")
        assertEquals(200f, lefts.last(), 0.5f)
    }

    @Test
    fun overlaySnapsWithoutMotion() {
        val lefts = hoverLeft(motion = false)
        assertEquals(200f, lefts[2], 0.5f)
    }

    @Test
    fun theAccessibilityBoxIsNotLayoutsPickedPink() {
        var a11y: androidx.compose.ui.graphics.Color? = null
        helpScene(100, 100) { a11y = a11yBoxColor() }.frames(2)
        assertTrue(a11y != null && a11y != PICKED, "a11y box $a11y vs picked $PICKED")
    }
}
