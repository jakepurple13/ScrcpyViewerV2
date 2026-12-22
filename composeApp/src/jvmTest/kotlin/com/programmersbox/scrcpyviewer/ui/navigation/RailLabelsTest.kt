package com.programmersbox.scrcpyviewer.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.Rail
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class RailLabelsTest {
    @Test
    fun `labels show from 540 dp`() {
        assertFalse(railShowsLabels(539.dp))
        assertTrue(railShowsLabels(540.dp))
    }

    @Test
    fun `narrow rail is 60 wide with no labels and its Devices icon still clicks`() {
        val navigator = TopLevelNavigator(TopLevelRoute.Settings)
        var railWidth = 0
        onEdt {
            val driver = SceneDriver(ImageComposeScene(500, 600, Density(1f)) {
                ScrcpyViewerTheme {
                    Box(Modifier.onSizeChanged { railWidth = it.width }) {
                        Rail(navigator, settingsBadge = false, windowWidth = 500.dp)
                    }
                }
            })
            try {
                driver.frames(60)
                assertEquals(60, railWidth)
                // Without labels the items are centered in the rail; the first (Devices) sits at the top.
                val point = Offset(30f, 30f)
                driver.scene.sendPointerEvent(PointerEventType.Move, point, type = PointerType.Mouse)
                driver.frame()
                driver.scene.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Mouse, button = PointerButton.Primary)
                driver.frame()
                driver.scene.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Mouse, button = PointerButton.Primary)
                driver.frames(5)
                assertEquals(TopLevelRoute.Devices, navigator.current)
            } finally {
                driver.scene.close()
            }
        }
    }

    @Test
    fun `wide rail is 80 wide`() {
        val navigator = TopLevelNavigator()
        var railWidth = 0
        onEdt {
            val driver = SceneDriver(ImageComposeScene(700, 600, Density(1f)) {
                ScrcpyViewerTheme {
                    Box(Modifier.onSizeChanged { railWidth = it.width }) {
                        Rail(navigator, settingsBadge = false, windowWidth = 700.dp)
                    }
                }
            })
            try {
                driver.frames(60)
                assertEquals(80, railWidth)
            } finally {
                driver.scene.close()
            }
        }
    }

    @Test
    fun `a short window scrolls the rail to reach Settings`() {
        // Nine items with labels need about 650 dp; a short window must still reach the last one.
        val navigator = TopLevelNavigator()
        onEdt {
            val driver = SceneDriver(ImageComposeScene(700, 320, Density(1f)) {
                ScrcpyViewerTheme {
                    androidx.compose.runtime.CompositionLocalProvider(com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion provides true) {
                        Rail(navigator, settingsBadge = false, windowWidth = 700.dp)
                    }
                }
            })
            try {
                driver.frames(30)
                fun settings() = driver.scene.semanticsOwners.flatMap { o ->
                    val out = mutableListOf<androidx.compose.ui.semantics.SemanticsNode>()
                    fun walk(n: androidx.compose.ui.semantics.SemanticsNode) { out += n; n.children.forEach(::walk) }
                    walk(o.unmergedRootSemanticsNode); out
                }.first {
                    androidx.compose.ui.semantics.SemanticsProperties.ContentDescription in it.config && it.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].contains("Settings")
                }.boundsInRoot
                settings().let { assertTrue(it.height == 0f || it.bottom > 320f, "Settings starts out of a 320 px window: $it") }
                repeat(20) {
                    driver.scene.sendPointerEvent(PointerEventType.Scroll, Offset(40f, 160f), scrollDelta = Offset(0f, 10f), type = PointerType.Mouse)
                    driver.frame()
                }
                driver.frames(30)
                val b = settings()
                assertTrue(b.height > 0f && b.bottom <= 320f && b.top >= 0f, "Settings scrolled into the window: $b")
                val point = b.center
                driver.scene.sendPointerEvent(PointerEventType.Move, point, type = PointerType.Mouse)
                driver.frame()
                driver.scene.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Mouse, button = PointerButton.Primary)
                driver.frame()
                driver.scene.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Mouse, button = PointerButton.Primary)
                driver.frames(5)
                assertEquals(TopLevelRoute.Settings, navigator.current)
            } finally {
                driver.scene.close()
            }
        }
    }
}
