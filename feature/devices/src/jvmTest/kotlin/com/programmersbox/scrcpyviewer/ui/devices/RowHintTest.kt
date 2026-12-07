package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The row's hint line (the adb-off fix, a cable hint) folds in and out on the layout spring; reduce motion snaps. */
class RowHintTest {
    private fun heights(motion: Boolean, block: (SceneDriver, (String?) -> Unit, () -> Int) -> Unit) = onEdt {
        var hint by mutableStateOf<String?>(null)
        var height = 0
        val d = SceneDriver(ImageComposeScene(360, 200, Density(1f)) {
            MaterialTheme {
                Column(Modifier.onSizeChanged { height = it.height }) { RowHint(hint, Color.Red, motion) }
            }
        })
        try {
            d.frames(3)
            block(d, { hint = it }) { height }
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `the hint grows in and folds away on the spring`() = heights(motion = true) { d, set, height ->
        assertEquals(0, height())
        set(ADB_OFF_HINT)
        d.frames(60)
        val full = height()
        assertTrue(full > 0, "settled with the hint")
        set(null)
        d.frames(60)
        assertEquals(0, height(), "settled without it")
        set(ADB_OFF_HINT)
        d.frames(3)
        assertTrue(height() in 1 until full, "mid-way: ${height()} of $full")
        d.frames(60)
        assertEquals(full, height())
        set(null)
        d.frames(3)
        assertTrue(height() in 1 until full, "folding: ${height()} of $full")
        d.frames(60)
        assertEquals(0, height())
    }

    @Test
    fun `reduce motion snaps`() = heights(motion = false) { d, set, height ->
        set(ADB_OFF_HINT)
        d.frames(2)
        val full = height()
        assertTrue(full > 0)
        d.frames(30)
        assertEquals(full, height())
        set(null)
        d.frames(2)
        assertEquals(0, height())
    }
}
