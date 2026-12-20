package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.DialogSurface
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.skinFillOr
import com.programmersbox.scrcpyviewer.ui.theme.styleRaised
import com.programmersbox.scrcpyviewer.ui.theme.stylePane
import kotlin.test.Test
import kotlin.test.assertEquals

class SkinSurfacesTest {
    private fun shot(theme: AppTheme, content: @Composable () -> Unit): PixelMap {
        val d = SceneDriver(
            ImageComposeScene(120, 80, Density(1f)) {
                ScrcpyViewerTheme(theme) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Box(Modifier.fillMaxSize().background(Color.White)) { content() }
                    }
                }
            },
        )
        return try {
            d.frames(4)
            d.snapshot()
        } finally {
            d.scene.close()
        }
    }

    private fun skin(components: String) =
        customTheme(looksOf("""{"format":1,"name":"X","components":{$components}}"""))

    @Test
    fun `dialog surface draws recipe`() {
        val p = shot(skin(""""dialog":{"fill":"#ff0000","corner":0}""")) {
            DialogSurface(Modifier.fillMaxSize()) { Box(Modifier.size(1.dp)) }
        }
        assertEquals(Color(0xFFFF0000), p[60, 40])
        assertEquals(Color(0xFFFF0000), p[0, 0])
    }

    @Test
    fun `dialog surface in Retro unchanged`() {
        val theme = AppTheme(mode = ThemeMode.Light, style = ThemeStyle.Retro)
        val now = shot(theme) { DialogSurface(Modifier.fillMaxSize()) { Box(Modifier.size(1.dp)) } }
        val before = shot(theme) {
            // HelpDialog's surface as it was inline before DialogSurface.
            Surface(
                Modifier.fillMaxSize().styleRaised(RectangleShape),
                shape = RectangleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 0.dp,
            ) { Box(Modifier.size(1.dp)) }
        }
        for (x in 0 until 120 step 3) for (y in 0 until 80 step 3) assertEquals(before[x, y], now[x, y], "($x,$y)")
    }

    @Test
    fun `dialog surface in Material unchanged`() {
        val theme = AppTheme(mode = ThemeMode.Light, style = ThemeStyle.Material)
        val now = shot(theme) { Box(Modifier.size(100.dp, 60.dp)) { DialogSurface(Modifier.fillMaxSize()) {} } }
        val before = shot(theme) {
            Box(Modifier.size(100.dp, 60.dp)) {
                Surface(
                    Modifier.fillMaxSize(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 6.dp,
                ) {}
            }
        }
        for (x in 0 until 120 step 3) for (y in 0 until 80 step 3) assertEquals(before[x, y], now[x, y], "($x,$y)")
    }


    @Test
    fun `skinFillOr is transparent only for a card recipe with fill`() {
        var withFill = Color.Red
        var borderOnly = Color.Red
        var material = Color.Red
        shot(skin(""""card":{"fill":"#00ff00"}""")) { withFill = skinFillOr(SkinSlot.Card, Color.Magenta) }
        shot(skin(""""card":{"border":{"kind":"outline","color":"#000000"}}""")) { borderOnly = skinFillOr(SkinSlot.Card, Color.Magenta) }
        shot(AppTheme(mode = ThemeMode.Light, style = ThemeStyle.Material)) { material = skinFillOr(SkinSlot.Card, Color.Magenta) }
        assertEquals(Color.Transparent, withFill)
        assertEquals(Color.Magenta, borderOnly)
        assertEquals(Color.Magenta, material)
    }

    @Test
    fun `pane recipe fill shows through`() {
        val p = shot(skin(""""panel":{"fill":"#0000ff"}""")) {
            Surface(
                Modifier.fillMaxSize().stylePane(RectangleShape),
                color = skinFillOr(SkinSlot.Panel, Color.White),
                shape = RectangleShape,
            ) {}
        }
        assertEquals(Color(0xFF0000FF), p[60, 40])
    }
}
