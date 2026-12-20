package com.programmersbox.scrcpyviewer.ui.theme

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.skin.customTheme
import com.programmersbox.scrcpyviewer.ui.theme.skin.looksOf
import com.programmersbox.scrcpyviewer.ui.theme.skin.sampleLooks
import kotlin.test.Test
import kotlin.test.assertEquals

/** Changing the style or the skin must keep what the window's content remembers (its screen, scroll, fields). */
class ThemeKeepsStateTest {
    private val plain = looksOf("""{"format":1,"name":"P"}""")
    private val withBar = looksOf("""{"format":1,"name":"B","components":{"scrollbar":{"fill":"#ff0000"}}}""")

    private fun keepsAcross(vararg themes: AppTheme) {
        var theme by mutableStateOf(themes.first())
        val made = mutableListOf<Any>()
        val d = SceneDriver(
            ImageComposeScene(200, 100, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(theme) { made += remember { Any() } }
                }
            },
        )
        try {
            d.frames(2)
            themes.drop(1).forEach {
                theme = it
                d.frames(2)
            }
            assertEquals(1, made.distinct().size, "the content's remembered state was thrown away")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun builtInToCustomAndBack() = keepsAcross(AppTheme(), customTheme(sampleLooks("equalizer")), AppTheme(style = ThemeStyle.Glass))

    @Test
    fun skinWithScrollbarToSkinWithout() = keepsAcross(customTheme(plain), customTheme(withBar), customTheme(plain))

    @Test
    fun betweenBuiltIns() = keepsAcross(
        AppTheme(), AppTheme(style = ThemeStyle.Glass), AppTheme(style = ThemeStyle.Retro), AppTheme(style = ThemeStyle.Soft),
    )
}
