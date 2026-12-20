package com.programmersbox.scrcpyviewer.ui.theme

import androidx.compose.ui.graphics.toArgb
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinJson
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.theme.skin.fromSkin
import com.programmersbox.scrcpyviewer.ui.theme.skin.roles
import com.programmersbox.scrcpyviewer.skins.argb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LookToSkinTest {
    private val palettes = listOf(ThemePalette.Teal, ThemePalette.Indigo)

    private fun look(style: ThemeStyle, palette: ThemePalette = ThemePalette.Teal, pureBlack: Boolean = false) =
        AppTheme(palette = palette, style = style, pureBlack = pureBlack)

    private fun roundTrip(theme: AppTheme) =
        (SkinParser.parse(SkinJson.encode(skinFromLook(theme, "Look"))) as SkinParse.Ok)

    private fun resolved(theme: AppTheme, dark: Boolean) =
        (SkinResolver.resolve(roundTrip(theme).file, dark) { null } as SkinResolve.Ok).spec

    private val builtIns = listOf(ThemeStyle.Material, ThemeStyle.Glass, ThemeStyle.Soft, ThemeStyle.Retro)

    private fun argb(c: androidx.compose.ui.graphics.Color) = c.toArgb().toLong() and 0xFFFFFFFFL

    @Test
    fun everyRoleRoundTrips() {
        for (style in builtIns) for (palette in palettes) for (dark in listOf(false, true)) {
            val theme = AppTheme(palette = palette, style = style, retroPalette = palette != ThemePalette.Teal)
            val spec = resolved(theme, dark)
            val got = colorSchemeFor(AppTheme(), dark).fromSkin(spec).roles()
            val want = colorSchemeFor(theme, dark).roles()
            assertEquals(want.keys, got.keys)
            for ((role, color) in want) assertEquals(argb(color), argb(got.getValue(role)), "$style $palette dark=$dark $role")
        }
    }

    @Test
    fun glassSavesWallpaper() {
        for (palette in palettes) for (dark in listOf(false, true)) {
            val theme = look(ThemeStyle.Glass, palette)
            val wallpaper = styleTokens(theme, colorSchemeFor(theme, dark), dark).wallpaper
            val spec = resolved(theme, dark)
            val names = listOf("wallBase", "wallA", "wallB", "wallC")
            assertEquals(wallpaper.map(::argb), names.map { spec.colors.getValue(it) }, "$palette dark=$dark")
            val fill = spec.recipes.getValue(SkinSlot.Window).fill as SkinFill.Gradient
            val used = fill.colors.map { (it as SkinColor.Token).name }
            assertEquals(names.toSet(), used.toSet())
            assertEquals(160f, fill.angle)
        }
    }

    @Test
    fun glassCardAndDialogDropShadowFollowsMode() {
        for (dark in listOf(false, true)) {
            val spec = resolved(look(ThemeStyle.Glass), dark)
            for (slot in listOf(SkinSlot.Card, SkinSlot.Dialog)) {
                val shadow = spec.recipes.getValue(slot).shadow!!.single()
                assertEquals(6f, shadow.y)
                assertEquals(18f, shadow.blur)
                assertEquals(argb(androidx.compose.ui.graphics.Color.Black.copy(alpha = if (dark) 0.35f else 0.12f)), spec.argb(shadow.color), "$slot dark=$dark")
            }
        }
    }

    @Test
    fun everyBuiltInSavesTitleWeight500() {
        for (style in builtIns) assertEquals(500, skinFromLook(look(style), "x").type.titleWeight, "$style")
    }

    @Test
    fun glassKeepsAlpha() {
        val theme = look(ThemeStyle.Glass)
        val scheme = colorSchemeFor(theme, true)
        val spec = resolved(theme, true)
        val alpha = (spec.colors.getValue("surface") ushr 24) and 0xFF
        assertTrue(alpha < 0xFF)
        assertEquals(scheme.surface.toArgb().toLong() and 0xFFFFFFFFL, spec.colors.getValue("surface"))
        for (slot in listOf(SkinSlot.Panel, SkinSlot.Card, SkinSlot.Button, SkinSlot.Field, SkinSlot.Menu, SkinSlot.Dialog)) {
            val border = spec.recipes.getValue(slot).border!!
            assertEquals(BorderKind.Outline, border.kind, "$slot")
            assertEquals(1f, border.widthDp)
        }
    }

    @Test
    fun glassDarkEdgeMatchesBuiltIn() {
        val theme = look(ThemeStyle.Glass)
        val expected = styleTokens(theme, colorSchemeFor(theme, true), true).edge.toArgb().toLong() and 0xFFFFFFFFL
        val spec = resolved(theme, true)
        assertEquals(expected, spec.colors.getValue("edge"))
        assertEquals(expected, spec.argb(spec.recipes.getValue(SkinSlot.Panel).border!!.color!!))
    }

    @Test
    fun retroClassicDarkTitleEndsPlum() {
        val theme = look(ThemeStyle.Retro)
        val spec = resolved(theme, true)
        val gradient = spec.recipes.getValue(SkinSlot.TitleBar).fill as SkinFill.Gradient
        assertEquals(0xFF800080L, spec.argb(gradient.colors[0]))
        assertEquals(0xFF800080L, spec.argb(gradient.colors[1]))
    }

    @Test
    fun softHasRaisedAndPressedBorders() {
        val r = resolved(look(ThemeStyle.Soft), false).recipes
        for (slot in listOf(SkinSlot.Button, SkinSlot.TonalButton, SkinSlot.Card, SkinSlot.Chip)) {
            assertEquals(BorderKind.Soft, r.getValue(slot).border?.kind, "$slot")
        }
        assertEquals(BorderKind.SoftIn, r.getValue(SkinSlot.Field).border?.kind)
        assertEquals(BorderKind.SoftIn, r.getValue(SkinSlot.SwitchTrack).border?.kind)
        assertEquals(BorderKind.SoftIn, r.getValue(SkinSlot.ListRow).states.getValue(SkinState.Selected).border?.kind)
        assertEquals(BorderKind.Soft, r.getValue(SkinSlot.OutlinedButton).border?.kind)
        assertEquals(BorderKind.Soft, r.getValue(SkinSlot.Panel).border?.kind)
        for (slot in listOf(SkinSlot.Button, SkinSlot.TonalButton)) {
            assertEquals(BorderKind.SoftIn, r.getValue(slot).states.getValue(SkinState.Pressed).border?.kind, "$slot")
        }
    }

    @Test
    fun softTonesComeFromTheStyle() {
        val theme = look(ThemeStyle.Soft, ThemePalette.Indigo)
        val scheme = colorSchemeFor(theme, false)
        val tokens = styleTokens(theme, scheme, false)
        val spec = resolved(theme, false)
        assertEquals(tokens.softDark.toArgb().toLong() and 0xFFFFFFFFL, spec.colors.getValue("softDark"))
    }

    @Test
    fun retroHasBevelsAndTitleGradient() {
        for (palette in palettes) for (dark in listOf(false, true)) {
            val theme = AppTheme(palette = palette, style = ThemeStyle.Retro, retroPalette = palette != ThemePalette.Teal)
            val r = resolved(theme, dark).recipes
            for (slot in listOf(
                SkinSlot.Button, SkinSlot.TonalButton, SkinSlot.OutlinedButton, SkinSlot.IconButton,
                SkinSlot.Chip, SkinSlot.Tab, SkinSlot.Scrollbar,
            )) {
                assertEquals(BorderKind.Bevel, r.getValue(slot).border?.kind, "$slot")
                assertEquals(BorderKind.BevelIn, r.getValue(slot).states.getValue(SkinState.Pressed).border?.kind, "$slot")
            }
            assertEquals(BorderKind.BevelIn, r.getValue(SkinSlot.Field).border?.kind)
            assertEquals(BorderKind.BevelIn, r.getValue(SkinSlot.Checkbox).border?.kind)
            assertEquals(BorderKind.BevelIn, r.getValue(SkinSlot.ListRow).states.getValue(SkinState.Selected).border?.kind)
            for (slot in listOf(SkinSlot.Card, SkinSlot.Dialog)) assertEquals(BorderKind.Bevel, r.getValue(slot).border?.kind, "$slot")
            assertEquals(BorderKind.Bevel, r.getValue(SkinSlot.Menu).border?.kind)
            val white = argb(colorSchemeFor(theme, dark).surfaceContainerLowest)
            val spec0 = resolved(theme, dark)
            assertEquals(white, spec0.colors.getValue("field"))
            for (fill in listOf(
                r.getValue(SkinSlot.Field).fill, r.getValue(SkinSlot.Checkbox).fill,
                r.getValue(SkinSlot.ListRow).states.getValue(SkinState.Selected).fill,
            )) assertEquals(white, spec0.argb((fill as SkinFill.Solid).color))
            assertEquals(argb(colorSchemeFor(theme, dark).onSurface), spec0.argb(r.getValue(SkinSlot.Checkbox).text!!))
            val title = r.getValue(SkinSlot.TitleBar)
            val gradient = title.fill as SkinFill.Gradient
            assertEquals(90f, gradient.angle)
            val scheme = colorSchemeFor(theme, dark)
            val tokens = styleTokens(theme, scheme, dark)
            val spec = resolved(theme, dark)
            assertEquals(tokens.titleStart.toArgb().toLong() and 0xFFFFFFFFL, spec.argb(gradient.colors[0]))
            assertEquals(tokens.bevel.shadow.toArgb().toLong() and 0xFFFFFFFFL, spec.colors.getValue("bevelShadow"))
            assertEquals(tokens.onTitle.toArgb().toLong() and 0xFFFFFFFFL, spec.argb(title.text!!))
            assertEquals(tokens.titleEnd.toArgb().toLong() and 0xFFFFFFFFL, spec.argb(gradient.colors[1]))
        }
    }

    @Test
    fun retroFontOnlyWhenInstalled() {
        val theme = look(ThemeStyle.Retro)
        assertEquals("Tahoma", skinFromLook(theme, "x") { true }.type.font)
        assertEquals("Tahoma", skinFromLook(theme, "x") { true }.type.display)
        assertNull(skinFromLook(theme, "x") { false }.type.font)
        assertNull(skinFromLook(theme, "x") { false }.type.display)
        assertNull(skinFromLook(look(ThemeStyle.Glass), "x") { true }.type.font)
    }

    @Test
    fun cornerFollowsStyle() {
        val corners = listOf(ThemeStyle.Material, ThemeStyle.Glass, ThemeStyle.Soft, ThemeStyle.Retro)
            .map { skinFromLook(look(it), "x").corner }
        assertEquals(listOf(12f, 14f, 16f, 0f), corners)
    }

    @Test
    fun pureBlackAndNeonCarry() {
        val black = skinFromLook(look(ThemeStyle.Material, pureBlack = true), "x")
        assertEquals(SkinColor.Hex(0xFF000000), black.darkColors!!.getValue("background"))
        assertEquals("#000000", SkinJson.formatColor(black.darkColors!!.getValue("background")))
        val neon = AppTheme(palette = ThemePalette.Indigo, neon = true)
        val scheme = colorSchemeFor(neon, true)
        assertEquals(
            scheme.primary.toArgb().toLong() and 0xFFFFFFFFL,
            (skinFromLook(neon, "x").darkColors!!.getValue("primary") as SkinColor.Hex).argb,
        )
    }

    @Test
    fun customStyleRefused() {
        assertFailsWith<IllegalArgumentException> { skinFromLook(look(ThemeStyle.Custom), "x") }
    }

    @Test
    fun parsesWithoutNotes() {
        for (style in listOf(ThemeStyle.Material, ThemeStyle.Glass, ThemeStyle.Soft, ThemeStyle.Retro)) {
            for (palette in palettes) {
                val parsed = roundTrip(AppTheme(palette = palette, style = style, retroPalette = true))
                assertEquals(emptyList(), parsed.notes, "$style $palette")
                assertEquals(1, parsed.file.format)
                assertNull(parsed.file.extends)
            }
        }
    }
}
