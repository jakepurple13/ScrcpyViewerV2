package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.Badge
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.LinearProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.SnackbarHost
import com.programmersbox.scrcpyviewer.ui.theme.skinScrollbarStyle
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkinFeedbackTest {
    private fun shot(theme: AppTheme, w: Int, h: Int, content: @Composable () -> Unit): PixelMap {
        val d = SceneDriver(
            ImageComposeScene(w, h, Density(1f)) {
                ScrcpyViewerTheme(theme) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Box(Modifier.fillMaxSize().background(Color.White)) { content() }
                    }
                }
            },
        )
        return try {
            d.frames(30)
            d.snapshot()
        } finally {
            d.scene.close()
        }
    }

    private fun skin(components: String) =
        customTheme(looksOf("""{"format":1,"name":"X","components":{$components}}"""))

    @Test
    fun `linear progress track and indicator`() {
        val theme = skin(""""progress":{"fill":"#000000","text":"#00ff00","corner":0}""")
        val p = shot(theme, 200, 8) {
            LinearProgressIndicator(progress = { 0.5f }, modifier = Modifier.width(200.dp).height(8.dp))
        }
        assertEquals(Color(0xFF00FF00), p[50, 4])
        assertEquals(Color(0xFF000000), p[150, 4])
        assertEquals(Color(0xFF000000), p[0, 0])
    }

    @Test
    fun `outline border sits around the indicator, not over it`() {
        val theme = skin(""""progress":{"fill":"#000000","text":"#00ff00","corner":0,"border":{"kind":"outline","width":2,"color":"#0000ff"}}""")
        val p = shot(theme, 200, 8) { LinearProgressIndicator(progress = { 0.6f }, modifier = Modifier.width(200.dp)) }
        assertEquals(Color(0xFF00FF00), p[60, 4], "indicator at 30% mid-height")
        assertEquals(Color(0xFF0000FF), p[60, 0], "outline above it")
        assertEquals(Color(0xFF000000), p[150, 4], "track past the indicator")
    }

    @Test
    fun `bevel border sits around the indicator`() {
        val theme = skin(""""progress":{"fill":"#000000","text":"#00ff00","corner":0,"border":{"kind":"bevelIn"}}""")
        val p = shot(theme, 200, 12) { LinearProgressIndicator(progress = { 0.6f }, modifier = Modifier.width(200.dp)) }
        assertEquals(Color(0xFF00FF00), p[60, 4], "indicator at 30% mid-height")
    }

    @Test
    fun `text-only recipe keeps the track and colors the indicator`() {
        val theme = skin(""""progress":{"text":"#00ff00"}""")
        val p = shot(theme, 200, 8) { LinearProgressIndicator(progress = { 0.5f }, modifier = Modifier.width(200.dp)) }
        assertEquals(Color(0xFF00FF00), p[50, 2])
        assertTrue(p[150, 2] != Color(0xFF00FF00) && p[150, 2] != Color.White, "track drawn: ${p[150, 2]}")
    }

    @Test
    fun `indeterminate bar under a bordered recipe keeps the border around the track`() {
        val theme = skin(""""progress":{"fill":"#000000","text":"#00ff00","corner":0,"border":{"kind":"outline","width":2,"color":"#0000ff"}}""")
        val p = shot(theme, 200, 8) { LinearProgressIndicator(modifier = Modifier.width(200.dp)) }
        assertEquals(Color(0xFF0000FF), p[100, 0], "outline above the track")
        assertEquals(Color(0xFF0000FF), p[0, 4], "outline left of the track")
    }

    @Test
    fun `circular progress uses text`() {
        val theme = skin(""""progress":{"text":"#ff0000"}""")
        val p = shot(theme, 48, 48) {
            CircularProgressIndicator(progress = { 1f }, modifier = Modifier.size(48.dp))
        }
        var red = 0
        for (x in 0 until 48) for (y in 0 until 48) if (p[x, y] == Color(0xFFFF0000)) red++
        assertTrue(red > 20, "ring pixels red: $red")
    }

    @Test
    fun `progress without recipe is Material`() {
        val content: @Composable () -> Unit = {
            LinearProgressIndicator(progress = { 0.5f }, modifier = Modifier.width(100.dp))
        }
        val skinned = shot(skin(""""button":{"fill":"#336699"}"""), 120, 8, content)
        val material = shot(AppTheme(mode = ThemeMode.Light), 120, 8, content)
        for (x in 0 until material.width) for (y in 0 until material.height) {
            assertEquals(material[x, y], skinned[x, y], "pixel $x,$y")
        }
    }

    @Test
    fun `scrollbar style from skin`() {
        val looks = looksOf(
            """{"format":1,"name":"X","components":{"scrollbar":{"fill":{"gradient":["#ff0000","#0000ff"]},"corner":0,
               "states":{"hover":{"fill":"#00ff00"}}}}}""",
        )
        val base = ScrollbarStyle(
            minimalHeight = 16.dp, thickness = 8.dp, shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
            hoverDurationMillis = 300, unhoverColor = Color.Gray, hoverColor = Color.DarkGray,
        )
        val style = assertNotNull(skinScrollbarStyle(ResolvedSkin(looks.light), base))
        assertEquals(Color.Red, style.unhoverColor)
        assertEquals(Color.Green, style.hoverColor)
        assertEquals(RectangleShape, style.shape)
        assertEquals(8.dp, style.thickness)
        assertNull(skinScrollbarStyle(ResolvedSkin(looksOf("""{"format":1,"name":"X","components":{}}""").light), base))
    }

    @Test
    fun `scrollbar copy keeps skin colors`() {
        var seen: ScrollbarStyle? = null
        val theme = skin(""""scrollbar":{"fill":"#ff0000","corner":0}""")
        shot(theme, 20, 20) { seen = LocalScrollbarStyle.current.copy(thickness = 12.dp) }
        assertEquals(Color.Red, seen!!.unhoverColor)
        assertEquals(12.dp, seen.thickness)
    }

    @Test
    fun `badge and snackbar draw recipe`() {
        val badge = shot(skin(""""badge":{"fill":"#0000ff","corner":0}"""), 60, 40) {
            Badge(Modifier.size(20.dp)) { }
        }
        assertEquals(Color(0xFF0000FF), badge[10, 10])
        val snack = shot(skin(""""snackbar":{"fill":"#ff00ff","corner":0}"""), 300, 100) {
            val host = remember { SnackbarHostState() }
            LaunchedEffect(Unit) { host.showSnackbar("hello") }
            Box(Modifier.fillMaxSize()) { SnackbarHost(host, Modifier.width(300.dp)) }
        }
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var magenta = 0
        for (x in 0 until 300) for (y in 0 until 100) if (snack[x, y] == Color(0xFFFF00FF)) {
            magenta++
            if (x < minX) minX = x
            if (y < minY) minY = y
        }
        assertTrue(magenta > 1000, "snackbar magenta pixels: $magenta")
        // corner: 0 means the rect's corner pixel is filled; no Material shadow 2 px outside it.
        assertEquals(Color(0xFFFF00FF), snack[minX, minY])
        assertEquals(Color.White, snack[minX - 2, minY - 2])
        assertEquals(Color.White, snack[minX - 2, minY + 10])
        assertEquals(Color.White, snack[minX + 10, minY - 2])
    }
}
