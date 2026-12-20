package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.stylePane
import com.programmersbox.scrcpyviewer.ui.theme.styleBackdrop
import kotlin.test.Test
import kotlin.test.assertEquals

class SkinDecorTest {
    private fun shot(looks: SkinLooks, content: @Composable () -> Unit): PixelMap {
        val d = SceneDriver(
            ImageComposeScene(200, 100, Density(1f)) {
                ScrcpyViewerTheme(customTheme(looks)) { Box(Modifier.fillMaxSize().background(Color.Magenta)) { content() } }
            },
        )
        return try {
            d.frames(3)
            d.snapshot()
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `selected row uses the selected recipe`() {
        val p = shot(sampleLooks("equalizer")) { Box(Modifier.size(120.dp, 40.dp).listRow(selected = true, RectangleShape)) }
        assertEquals(Color(0xFF0A120C), p[60, 20])
    }

    @Test
    fun `window falls back to background when transparent`() {
        val looks = looksOf("""{"format":1,"name":"X","colors":{"background":"#203040","surface":"#203040"},"components":{"window":{"fill":"transparent"}}}""")
        val p = shot(looks) { Box(Modifier.fillMaxSize().styleBackdrop()) }
        assertEquals(Color(0xFF203040), p[100, 50])
    }

    @Test
    fun `window fill paints the backdrop`() {
        val looks = looksOf("""{"format":1,"name":"X","components":{"window":{"fill":"#112233"}}}""")
        val p = shot(looks) { Box(Modifier.fillMaxSize().styleBackdrop()) }
        assertEquals(Color(0xFF112233), p[100, 50])
    }

    @Test
    fun `pane without fill keeps the surface`() {
        var surface = Color.Unspecified
        val p = shot(sampleLooks("equalizer")) {
            surface = MaterialTheme.colorScheme.surface
            Surface(Modifier.padding(10.dp).size(150.dp, 60.dp).stylePane(RectangleShape)) {}
        }
        assertEquals(surface, p[85, 40])
    }
}
