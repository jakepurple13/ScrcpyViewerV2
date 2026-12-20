package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.MaterialBase
import com.programmersbox.scrcpyviewer.skins.Recipe
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.colorSchemeFor
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ResolvedSkinTest {
    @Test
    fun `MaterialBase matches the app's Teal scheme`() {
        for (dark in listOf(false, true)) {
            val scheme = colorSchemeFor(AppTheme(), dark).roles()
            val base = if (dark) MaterialBase.dark else MaterialBase.light
            val wrong = base.filterKeys { it in scheme }.filter { (k, v) -> scheme[k] != Color(v) }
                .map { (k, v) -> "$k: base ${Color(v)} app ${scheme[k]}" }
            assertEquals(emptyList(), wrong, "dark=$dark")
        }
    }

    @Test
    fun `scheme takes the skin's roles and fills the families it leaves out`() {
        val scheme = colorSchemeFor(AppTheme(), false).fromSkin(sampleLooks("equalizer").light)
        assertEquals(Color(0xFF5DFF86), scheme.primary)
        assertEquals(Color(0xFF23252D), scheme.surface)
        assertEquals(colorSchemeFor(AppTheme(), false).error, scheme.error)
        assertEquals(scheme.surface, scheme.surfaceContainerLowest)
        assertEquals(scheme.surfaceContainerHigh, scheme.surfaceContainerHighest)
        assertEquals(scheme.onSurface, scheme.onBackground)
    }

    @Test
    fun `pill and square corners`() {
        assertEquals(RoundedCornerShape(50), skinShape(999.dp))
        assertEquals(RectangleShape, skinShape(0.dp))
        assertEquals(RoundedCornerShape(6.dp), skinShape(6.dp))
    }

    @Test
    fun `look merges states`() {
        val skin = ResolvedSkin(sampleLooks("equalizer").light) { false }
        val pressed = skin.look(SkinSlot.Button, setOf(SkinState.Pressed))!!
        assertEquals(DpOffset(1.dp, 1.dp), pressed.offset)
        assertEquals(BorderKind.BevelIn, pressed.border!!.kind)
        assertNull(skin.look(SkinSlot.Window, emptySet()))
        assertEquals(0.dp, skin.corner)
    }

    @Test
    fun `typography scales and uses fonts`() {
        val candy = ResolvedSkin(sampleLooks("candy").light) { false }
        val type = skinTypography(candy)
        assertEquals(14.sp * 1.04f, type.bodyMedium.fontSize)
        assertEquals(FontFamily.Default, type.bodyMedium.fontFamily)
        assertEquals(FontFamily.Default, candy.display)
        assertEquals(800, type.titleLarge.fontWeight!!.weight)
    }

    @Test
    fun `theme follows style switches`() {
        var theme by mutableStateOf(AppTheme(mode = ThemeMode.Light))
        var primary = Color.Unspecified
        var style: ThemeStyle? = null
        val scene = ImageComposeScene(50, 50, Density(1f)) {
            ScrcpyViewerTheme(theme) {
                primary = MaterialTheme.colorScheme.primary
                style = currentStyle
                Box {}
            }
        }
        fun check(t: AppTheme, expectStyle: ThemeStyle, expectPrimary: Color) {
            theme = t
            scene.render()
            scene.render()
            assertEquals(expectStyle, style, t.style.name)
            assertEquals(expectPrimary, primary, t.style.name)
        }
        try {
            val teal = colorSchemeFor(AppTheme(mode = ThemeMode.Light), false).primary
            check(AppTheme(mode = ThemeMode.Light), ThemeStyle.Material, teal)
            check(customTheme(sampleLooks("equalizer")), ThemeStyle.Custom, Color(0xFF5DFF86))
            check(AppTheme(mode = ThemeMode.Light, style = ThemeStyle.Retro), ThemeStyle.Retro, colorSchemeFor(AppTheme(mode = ThemeMode.Light, style = ThemeStyle.Retro), false).primary)
            check(customTheme(sampleLooks("candy")), ThemeStyle.Custom, Color(0xFFC81D63))
            check(customTheme(null), ThemeStyle.Material, teal)
        } finally {
            scene.close()
        }
    }

    private fun imageSkin(base: String?) = looksOf(
        SkinFile(
            name = "I",
            components = mapOf(
                SkinSlot.Panel to Recipe(fill = SkinFill.Image("images/l.png", dark = "images/d.png", base = base, stamp = 3, pixelated = true)),
            ),
        ),
    )

    @Test
    fun `image fill picks the dark file in a dark skin under its base`() {
        val looks = imageSkin("/skins/x")
        val light = ResolvedSkin(looks.light).look(SkinSlot.Panel, emptySet())!!.fill as PartFill.Image
        val dark = ResolvedSkin(looks.dark).look(SkinSlot.Panel, emptySet())!!.fill as PartFill.Image
        assertEquals(java.nio.file.Path.of("/skins/x/images/l.png"), light.file)
        assertEquals(java.nio.file.Path.of("/skins/x/images/d.png"), dark.file)
        assertEquals(3L, dark.stamp)
        assertEquals(true, dark.pixelated)
    }

    @Test
    fun `image fill without a base is no fill`() {
        assertNull(ResolvedSkin(imageSkin(null).light).look(SkinSlot.Panel, emptySet())!!.fill)
    }
}
