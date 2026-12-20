package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.FilledIconButton
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.IconToggleButton
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkinIconButtonTest {
    private fun scene(theme: AppTheme, content: @Composable () -> Unit): SceneDriver = SceneDriver(
        ImageComposeScene(120, 80, Density(1f)) {
            ScrcpyViewerTheme(theme) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Box(Modifier.fillMaxSize().background(Color.White).padding(10.dp)) { content() }
                }
            }
        },
    )

    private fun shot(theme: AppTheme, content: @Composable () -> Unit): PixelMap {
        val d = scene(theme, content)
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
    fun `icon button draws its recipe`() {
        val p = shot(skin(""""iconButton":{"fill":"#ff0000","corner":0}""")) {
            IconButton(onClick = {}) { Box(Modifier.size(1.dp)) }
        }
        assertEquals(Color(0xFFFF0000), p[12, 12])
    }

    @Test
    fun `no recipe draws Material`() {
        val content: @Composable () -> Unit = {
            Box(Modifier.size(48.dp)) { IconButton(onClick = {}) { Text("x") } }
        }
        val skinned = shot(skin(""""button":{"fill":"#336699"}"""), content)
        val material = shot(AppTheme(mode = ThemeMode.Light), content)
        for (x in 0 until material.width) for (y in 0 until material.height) {
            assertEquals(material[x, y], skinned[x, y], "pixel $x,$y")
        }
    }

    @Test
    fun `filled icon button keeps its container and content colors under a recipe fill`() {
        var ink = Color.Unspecified
        var primary = Color.Unspecified
        var onPrimary = Color.Unspecified
        val p = shot(skin(""""iconButton":{"fill":"#ffffff","corner":0,"border":{"kind":"outline","width":2,"color":"#0000ff"}}""")) {
            primary = androidx.compose.material3.MaterialTheme.colorScheme.primary
            onPrimary = androidx.compose.material3.MaterialTheme.colorScheme.onPrimary
            FilledIconButton(onClick = {}) { ink = LocalContentColor.current }
        }
        assertEquals(primary, p[30, 30], "container stays primary, not the recipe's white")
        assertEquals(onPrimary, ink)
        assertEquals(Color(0xFF0000FF), p[10, 30], "recipe border still drawn")
    }

    @Test
    fun `caller content color wins`() {
        var c = Color.Unspecified
        shot(skin(""""iconButton":{"fill":"#ff0000","text":"#00ff00"}""")) {
            IconButton(onClick = {}, colors = IconButtonDefaults.iconButtonColors(contentColor = Color.Red)) {
                c = LocalContentColor.current
            }
        }
        assertEquals(Color.Red, c)
    }

    @Test
    fun `recipe text colors the icon without caller colors`() {
        var c = Color.Unspecified
        shot(skin(""""iconButton":{"fill":"#ff0000","text":"#00ff00"}""")) {
            IconButton(onClick = {}) { c = LocalContentColor.current }
        }
        assertEquals(Color(0xFF00FF00), c)
    }

    @Test
    fun `disabled without a disabled state dims`() {
        var c = Color.Unspecified
        shot(skin(""""iconButton":{"fill":"#336699","text":"#ffffff"}""")) {
            IconButton(onClick = {}, enabled = false) { c = LocalContentColor.current }
        }
        assertEquals(0.38f, c.alpha, 0.01f)
    }

    @Test
    fun `pressed offset keeps layout`() {
        val source = MutableInteractionSource()
        var bounds = Rect.Zero
        val d = scene(skin(""""iconButton":{"fill":"#ff0000","corner":0,"states":{"pressed":{"offset":[2,2]}}}""")) {
            IconButton(onClick = {}, Modifier.onGloballyPositioned { bounds = it.boundsInRoot() }, interactionSource = source) {
                Box(Modifier.size(1.dp))
            }
        }
        try {
            d.frames(3)
            val before = bounds
            val pixel = d.pixel(10, 10)
            kotlinx.coroutines.runBlocking { source.emit(PressInteraction.Press(Offset(5f, 5f))) }
            d.frames(3)
            assertEquals(before, bounds)
            assertEquals(Color(0xFFFF0000), pixel)
            assertTrue(d.pixel(10, 10) != pixel, "the offset moves the drawn part")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `toggle checked uses pressed`() {
        val p = shot(skin(""""iconButton":{"fill":"#ff0000","states":{"pressed":{"fill":"#0000ff"}}}""")) {
            IconToggleButton(checked = true, onCheckedChange = {}) { Box(Modifier.size(1.dp)) }
        }
        assertEquals(Color(0xFF0000FF), p[12, 30])
    }

    @Test
    fun `filled icon button defaults to primary`() {
        var primary = Color.Unspecified
        val p = shot(skin(""""iconButton":{"corner":0}""")) {
            primary = androidx.compose.material3.MaterialTheme.colorScheme.primary
            FilledIconButton(onClick = {}) { Box(Modifier.size(1.dp)) }
        }
        assertEquals(primary, p[12, 12])
    }
}
