package com.programmersbox.scrcpyviewer.ui.window

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The development-run chip ([DevChip]) and window title ([DevLabel.windowTitle]). */
@OptIn(ExperimentalComposeUiApi::class)
class DevLabelTest {
    @Test
    fun `the window title names the dev label only in dev runs`() {
        assertEquals("Scrcpy Vwr", DevLabel.windowTitle("Scrcpy Vwr", label = null))
        assertEquals("Scrcpy Vwr [dev]", DevLabel.windowTitle("Scrcpy Vwr", label = ""))
        assertEquals("Scrcpy Vwr [dev: Logcat export]", DevLabel.windowTitle("Scrcpy Vwr", label = "Logcat export"))
    }

    /**
     * The title-bar slot (window minus the macOS traffic lights and the ⋮ button), with a title that wraps its content
     * (main window) and one that fills the slot (mirror strip, logcat, network): the chip shows in both.
     */
    @Test
    fun `the chip stays inside the title bar at every window width`() = onEdt {
        for (fills in listOf(false, true)) for (window in listOf(360, 520, 700, 1000)) {
            val slot = window - 130
            var title = Rect.Zero
            var all = Rect.Zero
            val d = SceneDriver(ImageComposeScene(1100, 60, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Box(Modifier.width(slot.dp)) {
                        Box(Modifier.onGloballyPositioned { all = it.boundsInRoot() }) {
                        WithDevChip("Network tab: MQTT newest-first with a very long description") {
                            Text(
                                "Scrcpy Vwr (v1.29.1)",
                                (if (fills) Modifier.fillMaxWidth() else Modifier).onGloballyPositioned { title = it.boundsInRoot() },
                                maxLines = 1,
                            )
                        }
                        }
                    }
                }
            })
            try {
                d.frames(5)
                val at = "$window dp window, title fills: $fills"
                assertTrue(all.right <= slot + 0.5f, "title and chip end at ${all.right}, past the $slot dp slot ($at)")
                assertTrue(all.width - title.width >= 40f, "no room for the chip: ${all.width - title.width} ($at)")
                assertTrue(title.right <= slot + 0.5f, "title ends at ${title.right} ($at)")
                assertTrue(title.width >= slot * (1 - DEV_CHIP_MAX_FRACTION) - 8 - 1 || !fills, "title squeezed to ${title.width} ($at)")
            } finally {
                d.scene.close()
            }
        }
    }
}
