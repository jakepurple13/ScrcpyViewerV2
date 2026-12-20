package com.programmersbox.scrcpyviewer.skins

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** The text a skin must keep readable, where, and the WCAG ratio it [needed]. */
enum class ContrastCheck(val label: String, val slot: SkinSlot, val state: SkinState?, val needed: Double) {
    PaneText("Body text on panes", SkinSlot.Panel, null, 4.5),
    ButtonText("Filled button text", SkinSlot.Button, null, 3.0),
    SelectedRow("Selected row text", SkinSlot.ListRow, SkinState.Selected, 4.5),
    FieldText("Text field text", SkinSlot.Field, null, 4.5),
    TitleBar("Title bar text", SkinSlot.TitleBar, null, 3.0),
}

data class ContrastWarning(val check: ContrastCheck, val ratio: Double)

/** The WCAG contrast ratio of two `0xAARRGGBB` colors, 1..21; alpha is ignored. */
fun contrastRatio(a: Long, b: Long): Double {
    val la = luminance(a)
    val lb = luminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

/**
 * The checks [spec] fails. A part without its own fill or text falls back to what the Material control draws; a
 * transparent fill shows the pane behind it. A gradient counts by its first stop, a pattern by its color, an image by [imageColor] (its middle average, the dark image in a dark spec; null skips the check). A check
 * whose colors include a token at under 100% opacity, or a token the skin doesn't define, is skipped.
 */
fun contrastWarnings(spec: ResolvedSkinSpec, imageColor: (SkinFill.Image) -> Long? = { null }): List<ContrastWarning> {
    val c = spec.colors
    val pane = fillColor(spec, imageColor, spec.recipes[SkinSlot.Panel]?.fill, null) ?: Color(c.getValue("surface"))
    return ContrastCheck.entries.mapNotNull { check ->
        val recipe = spec.recipes[check.slot]?.forState(check.state) ?: Recipe()
        val (fillRole, textRole) = when (check) {
            ContrastCheck.PaneText -> "surface" to "onSurface"
            ContrastCheck.ButtonText -> "primary" to "onPrimary"
            ContrastCheck.SelectedRow -> "secondaryContainer" to "onSecondaryContainer"
            ContrastCheck.FieldText -> null to "onSurface"
            ContrastCheck.TitleBar -> "surfaceContainer" to "onSurface"
        }
        val fill = fillColor(spec, imageColor, recipe.fill, pane)
            ?: fillRole?.let { Color(c.getValue(it)) }
            ?: pane
        val text = recipe.text?.let { color(spec, it, null) } ?: Color(c.getValue(textRole))
        if (fill.skip || text.skip) return@mapNotNull null
        val ratio = contrastRatio(fill.argb, text.argb)
        if (ratio < check.needed) ContrastWarning(check, ratio) else null
    }
}

/** [skip] marks a color the check can't judge. */
private data class Color(val argb: Long, val skip: Boolean = false)

private fun fillColor(spec: ResolvedSkinSpec, imageColor: (SkinFill.Image) -> Long?, fill: SkinFill?, pane: Color?): Color? = when (fill) {
    null -> null
    is SkinFill.Solid -> color(spec, fill.color, pane)
    is SkinFill.Gradient -> color(spec, fill.colors.first(), pane)
    is SkinFill.Pattern -> color(spec, fill.color, pane)
    is SkinFill.Image -> {
        val shown = if (spec.dark && fill.dark != null) fill.copy(path = fill.dark, dark = null) else fill
        imageColor(shown)?.let { Color(it) } ?: Color(0, skip = true)
    }
}

private fun color(spec: ResolvedSkinSpec, color: SkinColor, pane: Color?): Color = when (color) {
    SkinColor.Transparent -> pane ?: Color(0, skip = true)
    is SkinColor.Token -> {
        val argb = spec.argb(color)
        if (argb == null || (color.alphaPercent ?: 100) < 100) Color(0, skip = true) else Color(argb)
    }
    is SkinColor.Hex -> Color(color.argb)
}

private fun luminance(argb: Long): Double {
    fun channel(shift: Int): Double {
        val v = ((argb shr shift) and 0xFF) / 255.0
        return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
}
