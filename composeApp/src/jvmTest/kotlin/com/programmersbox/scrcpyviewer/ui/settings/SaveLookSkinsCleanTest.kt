package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemePalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.skinFromLook
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import kotlinx.coroutines.CoroutineScope
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

/** A saved look must load as a skin without a single warning (contrast, notes or missing fonts). */
class SaveLookSkinsCleanTest {
    @Test
    fun savedLooksHaveNoWarnings() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val skins = SkinRepository(Files.createTempDirectory("look-skins"), scope, installedFonts = { setOf("Tahoma") })
            for (style in listOf(ThemeStyle.Material, ThemeStyle.Glass, ThemeStyle.Soft, ThemeStyle.Retro)) {
                for (palette in listOf(ThemePalette.Teal, ThemePalette.Indigo)) {
                    val theme = AppTheme(palette = palette, style = style, retroPalette = palette != ThemePalette.Teal)
                    val id = skins.createFrom(skinFromLook(theme, "Look $style $palette", fontInstalled = { true })).getOrThrow()
                    val entry = skins.entries.value.first { it.id == id }
                    assertEquals(null, entry.error, "$style $palette")
                    assertEquals(emptyList(), entry.warnings, "$style $palette")
                }
            }
        } finally {
            scope.cancel()
        }
    }
}
