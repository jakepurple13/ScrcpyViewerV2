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
import com.programmersbox.scrcpyviewer.skins.SkinShadow
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.SkinType
import com.programmersbox.scrcpyviewer.ui.theme.skin.roles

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
 * Glass's blur is not saved; its wallpaper is, as the `window` recipe. Throws [IllegalArgumentException] for
 * [ThemeStyle.Custom].
 *
 * Recipes can't change with the mode, so colors that differ by mode (Glass `edge`, wallpaper stops and shadow, Retro
 * `titleStart`, `titleEnd`, `onTitle` and `field`) are extra names in `colors` and `dark.colors`, and recipes refer
 * to them as tokens.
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
    val retroFont = if (style == ThemeStyle.Retro && fontInstalled("Tahoma")) "Tahoma" else null
    return SkinFile(
        name = name,
        author = "You",
        colors = palette(light, lightTokens, MaterialBase.light),
        darkColors = palette(dark, darkTokens, MaterialBase.dark),
        // Material's titles are weight 500; a skin's default would be 600.
        type = SkinType(font = retroFont, display = retroFont, titleWeight = 500),
        corner = corner,
        components = components(style),
    )
}

private fun palette(scheme: ColorScheme, tokens: StyleTokens, fallback: Map<String, Long>): Map<String, SkinColor> {
    val extras: Map<String, Color> = when (tokens.style) {
        ThemeStyle.Glass -> buildMap {
            put("edge", tokens.edge)
            put("glassShadow", Color.Black.copy(alpha = if (tokens.dark) 0.35f else 0.12f))
            tokens.wallpaper.forEachIndexed { i, c -> put(WallpaperNames[i], c) }
        }
        ThemeStyle.Retro -> mapOf(
            "titleStart" to tokens.titleStart, "titleEnd" to tokens.titleEnd, "onTitle" to tokens.onTitle,
            "field" to scheme.surfaceContainerLowest,
        )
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
    // Every role the scheme has, then the names the scheme has no role for (bevel and soft tones, `ok`).
    val roles = scheme.roles().mapValues { (_, c) -> SkinColor.Hex(c.skinArgb()) }
    val others = fallback.keys.filter { it !in roles }.associateWith { role ->
        SkinColor.Hex(tones[role]?.skinArgb() ?: fallback.getValue(role))
    }
    return roles + others + extras.mapValues { (_, c) -> SkinColor.Hex(c.skinArgb()) }
}

/** The Glass wallpaper's stops in [StyleTokens.wallpaper] order: the base tone, then the three blobs. */
private val WallpaperNames = listOf("wallBase", "wallA", "wallB", "wallC")

private fun Color.skinArgb(): Long = toArgb().toLong() and 0xFFFFFFFFL

private fun token(name: String) = SkinColor.Token(name)

private fun border(kind: BorderKind) = Recipe(border = SkinBorder(kind))

private fun components(style: ThemeStyle): Map<SkinSlot, Recipe> = when (style) {
    ThemeStyle.Glass -> {
        val edge = token("edge")
        val outline = Recipe(border = SkinBorder(BorderKind.Outline, widthDp = 1f, color = edge))
        val lifted = outline.copy(shadow = listOf(SkinShadow(y = 6f, blur = 18f, color = token("glassShadow"))))
        buildMap {
            for (slot in listOf(SkinSlot.Panel, SkinSlot.Button, SkinSlot.Field, SkinSlot.Menu)) put(slot, outline)
            put(SkinSlot.Card, lifted)
            put(SkinSlot.Dialog, lifted)
            // The wallpaper the built-in Glass paints behind its translucent panes; a skin's window isn't see-through.
            put(
                SkinSlot.Window,
                Recipe(
                    fill = SkinFill.Gradient(
                        listOf(token("wallA"), token("wallB"), token("wallBase"), token("wallC")),
                        angle = 160f,
                    ),
                ),
            )
        }
    }
    ThemeStyle.Soft -> buildMap {
        val raised = border(BorderKind.Soft)
        val pressedIn = mapOf(SkinState.Pressed to border(BorderKind.SoftIn))
        // A card has no pressed state in the format, so it stays raised.
        for (slot in listOf(SkinSlot.OutlinedButton, SkinSlot.Chip, SkinSlot.Panel, SkinSlot.Card)) put(slot, raised)
        for (slot in listOf(SkinSlot.Button, SkinSlot.TonalButton)) put(slot, raised.copy(states = pressedIn))
        put(SkinSlot.Field, border(BorderKind.SoftIn))
        // Built-in Soft presses the selected row into the surface; without this it would fall back to Material's
        // secondary-container highlight, whose text is under 4.5:1 in Soft's colors.
        put(
            SkinSlot.ListRow,
            Recipe(states = mapOf(SkinState.Selected to border(BorderKind.SoftIn).copy(fill = SkinFill.Solid(token("surface")), text = token("onSurface")))),
        )
        // Built-in Soft's switch track is always sunken, checked or not.
        put(SkinSlot.SwitchTrack, border(BorderKind.SoftIn))
    }
    ThemeStyle.Retro -> buildMap {
        val raised = border(BorderKind.Bevel).copy(states = mapOf(SkinState.Pressed to border(BorderKind.BevelIn)))
        for (slot in listOf(
            SkinSlot.Button, SkinSlot.TonalButton, SkinSlot.OutlinedButton, SkinSlot.IconButton,
            SkinSlot.Chip, SkinSlot.Tab, SkinSlot.Scrollbar,
        )) put(slot, raised)
        // These have no pressed state in the format.
        for (slot in listOf(SkinSlot.Card, SkinSlot.Dialog, SkinSlot.Menu)) put(slot, border(BorderKind.Bevel))
        // Fields, boxes and the selected row are white (surfaceContainerLowest) in built-in Retro.
        val field = SkinFill.Solid(token("field"))
        put(SkinSlot.Field, border(BorderKind.BevelIn).copy(fill = field))
        put(SkinSlot.Checkbox, border(BorderKind.BevelIn).copy(fill = field, text = token("onSurface")))
        put(
            SkinSlot.ListRow,
            Recipe(states = mapOf(SkinState.Selected to border(BorderKind.BevelIn).copy(fill = field, text = token("onSurface")))),
        )
        put(
            SkinSlot.TitleBar,
            Recipe(
                fill = SkinFill.Gradient(listOf(token("titleStart"), token("titleEnd")), angle = 90f),
                text = token("onTitle"),
            ),
        )
    }
    ThemeStyle.Material, ThemeStyle.Custom -> emptyMap()
}
