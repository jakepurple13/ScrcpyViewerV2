package com.programmersbox.scrcpyviewer.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.MaterialBase
import com.programmersbox.scrcpyviewer.skins.Recipe
import com.programmersbox.scrcpyviewer.skins.SkinBorder
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.SkinType

/** The scheme's color for the skin color role [name], or null for a role the scheme has no property for. */
fun ColorScheme.role(name: String): Color? = when (name) {
    "primary" -> primary
    "onPrimary" -> onPrimary
    "primaryContainer" -> primaryContainer
    "onPrimaryContainer" -> onPrimaryContainer
    "secondaryContainer" -> secondaryContainer
    "onSecondaryContainer" -> onSecondaryContainer
    "background" -> background
    "surface" -> surface
    "surfaceContainer" -> surfaceContainer
    "surfaceContainerHigh" -> surfaceContainerHigh
    "onSurface" -> onSurface
    "onSurfaceVariant" -> onSurfaceVariant
    "outline" -> outline
    "outlineVariant" -> outlineVariant
    "error" -> error
    else -> null
}

/**
 * A skin file that approximates [theme]'s current built-in look (Material, Glass, Soft or Retro 95) in both modes.
 * Glass's blur and wallpaper are not saved. Throws [IllegalArgumentException] for [ThemeStyle.Custom].
 *
 * Recipes can't change with the mode, so colors that differ by mode (Glass `edge`, Retro `titleStart`, `titleEnd`,
 * `onTitle`) are extra names in `colors` and `dark.colors`, and recipes refer to them as tokens.
 */
fun skinFromLook(
    theme: AppTheme,
    name: String,
    fontInstalled: (String) -> Boolean = ::fontAvailable,
): SkinFile {
    val style = theme.style
    require(style != ThemeStyle.Custom) { "A custom skin is already a skin file." }
    val light = colorSchemeFor(theme, dark = false)
    val dark = colorSchemeFor(theme, dark = true)
    val lightTokens = styleTokens(theme, light, dark = false)
    val darkTokens = styleTokens(theme, dark, dark = true)
    val corner = shapesFor(style).medium.topStart.toPx(Size(100f, 100f), Density(1f))
    return SkinFile(
        name = name,
        author = "You",
        colors = palette(light, lightTokens, MaterialBase.light),
        darkColors = palette(dark, darkTokens, MaterialBase.dark),
        type = SkinType(font = if (style == ThemeStyle.Retro && fontInstalled("Tahoma")) "Tahoma" else null),
        corner = corner,
        components = components(style),
    )
}

private fun palette(scheme: ColorScheme, tokens: StyleTokens, fallback: Map<String, Long>): Map<String, SkinColor> {
    val extras: Map<String, Color> = when (tokens.style) {
        ThemeStyle.Glass -> mapOf("edge" to tokens.edge)
        ThemeStyle.Retro -> mapOf("titleStart" to tokens.titleStart, "titleEnd" to tokens.titleEnd, "onTitle" to tokens.onTitle)
        else -> emptyMap()
    }
    val tones: Map<String, Color> = when (tokens.style) {
        ThemeStyle.Soft -> mapOf("softLight" to tokens.softLight, "softDark" to tokens.softDark)
        ThemeStyle.Retro -> mapOf(
            "bevelHi" to tokens.bevel.highlight, "bevelLight" to tokens.bevel.light,
            "bevelShadow" to tokens.bevel.shadow, "bevelDark" to tokens.bevel.dark,
        )
        else -> emptyMap()
    }
    val roles = MaterialBase.light.keys.associateWith { role ->
        val color = scheme.role(role) ?: tones[role]
        SkinColor.Hex(color?.skinArgb() ?: fallback.getValue(role))
    }
    return roles + extras.mapValues { (_, c) -> SkinColor.Hex(c.skinArgb()) }
}

private fun Color.skinArgb(): Long = toArgb().toLong() and 0xFFFFFFFFL

private fun token(name: String) = SkinColor.Token(name)

private fun border(kind: BorderKind) = Recipe(border = SkinBorder(kind))

private fun components(style: ThemeStyle): Map<SkinSlot, Recipe> = when (style) {
    ThemeStyle.Glass -> {
        val edge = token("edge")
        val outline = Recipe(border = SkinBorder(BorderKind.Outline, widthDp = 1f, color = edge))
        listOf(SkinSlot.Panel, SkinSlot.Card, SkinSlot.Button, SkinSlot.Field, SkinSlot.Menu, SkinSlot.Dialog)
            .associateWith { outline }
    }
    ThemeStyle.Soft -> buildMap {
        for (slot in listOf(SkinSlot.Button, SkinSlot.TonalButton, SkinSlot.Card, SkinSlot.Chip, SkinSlot.SwitchTrack)) {
            put(slot, border(BorderKind.Soft))
        }
        put(SkinSlot.Field, border(BorderKind.SoftIn))
        put(SkinSlot.SwitchTrack, border(BorderKind.Soft).copy(states = mapOf(SkinState.Checked to border(BorderKind.SoftIn))))
        put(SkinSlot.Button, border(BorderKind.Soft).copy(states = mapOf(SkinState.Pressed to border(BorderKind.SoftIn))))
    }
    ThemeStyle.Retro -> buildMap {
        val raised = border(BorderKind.Bevel).copy(states = mapOf(SkinState.Pressed to border(BorderKind.BevelIn)))
        for (slot in listOf(
            SkinSlot.Button, SkinSlot.TonalButton, SkinSlot.OutlinedButton, SkinSlot.IconButton,
            SkinSlot.Chip, SkinSlot.Tab, SkinSlot.Scrollbar,
        )) put(slot, raised)
        put(SkinSlot.Field, border(BorderKind.BevelIn))
        put(SkinSlot.Checkbox, border(BorderKind.BevelIn))
        put(SkinSlot.ListRow, Recipe(states = mapOf(SkinState.Selected to border(BorderKind.BevelIn))))
        // primaryContainer is the title's start color in every Retro mode; the end and text colors are extra names.
        put(
            SkinSlot.TitleBar,
            Recipe(
                fill = SkinFill.Gradient(listOf(token("primaryContainer"), token("titleEnd")), angle = 90f),
                text = token("onTitle"),
            ),
        )
    }
    ThemeStyle.Material, ThemeStyle.Custom -> emptyMap()
}
