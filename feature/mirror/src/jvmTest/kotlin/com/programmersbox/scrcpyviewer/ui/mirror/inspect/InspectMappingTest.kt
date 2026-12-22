package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.ui.mirror.InputMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class InspectMappingTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private val node = ScreenNode("android.widget.Button", "p:id/x", null, null, Bounds(0, 0, 540, 1200), "p", true, false, false, false, false, true, false, emptyList())

    /** The one size the frame has now: the overlay and the mapper both read it, so they can't disagree after a rotation. */
    @Test
    fun boxesFollowTheSameFrameSizeAsTheMapper() = runBlocking {
        var frame = IntSize(540, 1200)
        val state = InspectState("s", object : TreeSource {
            override suspend fun read(serial: String) = ScreenTree(listOf(node))
        }, scope, shell = { if (it == "wm density") "Physical density: 160" else "Physical size: 540x1200" })
        state.setOn(InspectTool.Layout, true)
        kotlinx.coroutines.withTimeout(5_000) { while (state.layout.value !is LayoutRead.Ready) kotlinx.coroutines.delay(10) }
        val view = Rect(0f, 0f, 540f, 1200f)
        val mapper = InputMapper(frameSize = { frame }, viewRect = { view })
        val mapping = InspectMapping(state, mapper) { frame }
        val portrait = mapping.viewRect(node.bounds)
        assertEquals(0f, portrait!!.left, 0.5f)
        assertEquals(539f, portrait.right, 1f)
        // The frame turns landscape: the same call answers for the new frame, with no size passed in.
        frame = IntSize(1200, 540)
        val landscape = mapping.viewRect(node.bounds)!!
        assertNotEquals(portrait, landscape)
        assertEquals(InspectMapping(state, mapper) { IntSize(1200, 540) }.viewRect(node.bounds), landscape)
    }
}
