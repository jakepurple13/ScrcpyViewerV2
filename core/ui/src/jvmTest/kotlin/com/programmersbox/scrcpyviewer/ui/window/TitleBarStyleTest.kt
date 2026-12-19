package com.programmersbox.scrcpyviewer.ui.window

import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemePalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.colorSchemeFor
import com.programmersbox.scrcpyviewer.ui.theme.styleTokens
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.ui.theme.skin.ResolvedSkin
import com.programmersbox.scrcpyviewer.ui.theme.skin.fromSkin
import com.programmersbox.scrcpyviewer.ui.theme.skin.sampleLooks
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinTokens
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Nucleus' AWT window sets the frame's background to the title-bar style's background from a LaunchedEffect. AWT
 * throws for a see-through background on a decorated frame, and that failure cancels the window's Recomposer (the
 * window stops updating). Every style AppWindow can hand Nucleus must therefore be opaque, Glass with blur included.
 */
class TitleBarStyleTest {
    @Test
    fun `the title-bar style given to Nucleus is opaque for every style, mode and blur`() {
        for (style in ThemeStyle.entries) for (dark in listOf(false, true)) for (blur in listOf(false, true))
            for (palette in listOf(ThemePalette.Teal, ThemePalette.Ocean)) for (pureBlack in listOf(false, true)) {
                val theme = AppTheme(style = style, desktopBlur = blur, palette = palette, pureBlack = pureBlack)
                val scheme = colorSchemeFor(theme, dark)
                val bar = barColors(scheme, styleTokens(theme, scheme, dark), desktopBlur = blur)
                val colors = nucleusTitleBarStyle(bar, 38.dp).colors
                val what = "$style dark=$dark blur=$blur $palette pureBlack=$pureBlack"
                assertEquals(1f, colors.background.alpha, "background, $what")
                assertEquals(1f, colors.inactiveBackground.alpha, "inactive background, $what")
            }
    }

    @Test
    fun `custom skins give an opaque bar, and a one-look skin the same bar in dark`() {
        for (slug in listOf("equalizer", "brutal", "candy", "mainframe")) for (dark in listOf(false, true)) {
            val looks = sampleLooks(slug)
            val bar = customBar(looks, dark)
            val colors = nucleusTitleBarStyle(bar, 38.dp).colors
            assertEquals(1f, colors.background.alpha, "$slug dark=$dark")
            assertEquals(1f, colors.inactiveBackground.alpha, "$slug dark=$dark")
        }
        val eq = customBar(sampleLooks("equalizer"), false)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF545B6C), eq.background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFE9ECF2), eq.content)
        val mainframe = sampleLooks("mainframe")
        assertEquals(customBar(mainframe, false), customBar(mainframe, true))
    }

    /** The bar AppWindow builds under Custom with [looks]: the skin's tokens over its scheme. */
    private fun customBar(looks: SkinLooks, dark: Boolean): BarColors {
        val skinDark = dark && !looks.dark.oneLook
        val skin = ResolvedSkin(if (skinDark) looks.dark else looks.light) { false }
        val scheme = colorSchemeFor(AppTheme(), skinDark).fromSkin(skin.spec)
        return barColors(scheme, skinTokens(skin, scheme, dark))
    }
}
