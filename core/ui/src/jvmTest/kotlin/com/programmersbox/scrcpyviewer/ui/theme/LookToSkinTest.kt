package com.programmersbox.scrcpyviewer.ui.theme

import androidx.compose.ui.graphics.toArgb
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.MaterialBase
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinJson
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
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

    @Test
    fun materialRoundTripsColors() {
        for (palette in palettes) for (dark in listOf(false, true)) {
            val theme = look(ThemeStyle.Material, palette)
            val scheme = colorSchemeFor(theme, dark)
            val spec = resolved(theme, dark)
            for (role in MaterialBase.light.keys) {
                val expected = scheme.role(role)?.toArgb()?.toLong()?.and(0xFFFFFFFFL) ?: continue
                assertEquals(expected, spec.colors.getValue(role), "$palette dark=$dark $role")
            }
        }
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
        for (slot in listOf(SkinSlot.Button, SkinSlot.TonalButton, SkinSlot.Card, SkinSlot.Chip, SkinSlot.SwitchTrack)) {
            assertEquals(BorderKind.Soft, r.getValue(slot).border?.kind, "$slot")
        }
        assertEquals(BorderKind.SoftIn, r.getValue(SkinSlot.Field).border?.kind)
        assertEquals(BorderKind.SoftIn, r.getValue(SkinSlot.SwitchTrack).states.getValue(SkinState.Checked).border?.kind)
        assertEquals(BorderKind.SoftIn, r.getValue(SkinSlot.Button).states.getValue(SkinState.Pressed).border?.kind)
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
        assertNull(skinFromLook(theme, "x") { false }.type.font)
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
