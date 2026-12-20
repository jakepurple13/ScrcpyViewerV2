package com.programmersbox.scrcpyviewer.skins.editor

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.programmersbox.scrcpyviewer.skins.MaterialBase
import com.programmersbox.scrcpyviewer.skins.Recipe
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.SkinType
import com.programmersbox.scrcpyviewer.skins.overlay
import com.programmersbox.scrcpyviewer.ui.theme.PaletteSeed
import com.programmersbox.scrcpyviewer.ui.theme.generateScheme

/** The fields of a [Recipe] the inspector can reset on their own. */
enum class RecipeField { Fill, Text, Border, Corner, Shadow, Offset, Brightness, Font }

/** The skin's own layer for [slot] (or its [state] variant): empty when unset. Nothing inherited. */
fun SkinFile.recipeAt(slot: SkinSlot, state: SkinState?): Recipe {
    val own = components[slot] ?: return Recipe()
    return if (state == null) own else own.states[state] ?: Recipe()
}

/** This skin with [recipe] as its own layer for [slot] or its [state] variant. An empty state or slot is dropped. */
fun SkinFile.withRecipe(slot: SkinSlot, state: SkinState?, recipe: Recipe): SkinFile {
    val own = components[slot] ?: Recipe()
    val next = if (state == null) {
        recipe
    } else {
        own.copy(states = if (recipe == Recipe()) own.states - state else own.states + (state to recipe))
    }
    return copy(components = if (next == Recipe()) components - slot else components + (slot to next))
}

fun SkinFile.resetField(slot: SkinSlot, state: SkinState?, field: RecipeField): SkinFile {
    val r = recipeAt(slot, state)
    val cleared = when (field) {
        RecipeField.Fill -> r.copy(fill = null)
        RecipeField.Text -> r.copy(text = null)
        RecipeField.Border -> r.copy(border = null)
        RecipeField.Corner -> r.copy(corner = null)
        RecipeField.Shadow -> r.copy(shadow = null)
        RecipeField.Offset -> r.copy(offset = null)
        RecipeField.Brightness -> r.copy(brightness = null)
        RecipeField.Font -> r.copy(font = null)
    }
    return withRecipe(slot, state, cleared)
}

/** Sets color [name] (in `dark.colors` when [dark]); null removes it. */
fun SkinFile.withColor(name: String, value: SkinColor?, dark: Boolean): SkinFile {
    fun Map<String, SkinColor>.put() = if (value == null) this - name else this + (name to value)
    return if (dark) copy(darkColors = (darkColors ?: emptyMap()).put()) else copy(colors = colors.put())
}

/** Starts a `dark` block from the current colors; a skin that has one is unchanged. */
fun SkinFile.withDarkColorsAdded(): SkinFile = if (darkColors != null) this else copy(darkColors = colors)

fun SkinFile.withType(type: SkinType): SkinFile = copy(type = type)

fun SkinFile.withCorner(corner: Float?): SkinFile = copy(corner = corner)

/**
 * Every Material role of [MaterialBase.light] built from one [hue]. Roles the color scheme has no property for (the
 * bevel and soft tones, `ok`) keep Material's own value.
 */
fun paletteFromHue(hue: Float, dark: Boolean): Map<String, SkinColor> {
    val scheme = generateScheme(PaletteSeed(hue, chroma = 0.12f, tertiaryHue = hue + 60f), dark)
    val fallback = if (dark) MaterialBase.dark else MaterialBase.light
    return MaterialBase.light.mapValues { (role, _) ->
        val base = fallback.getValue(role)
        val color = scheme.role(role)
        SkinColor.Hex(color?.toArgb()?.toLong()?.and(0xFFFFFFFFL) ?: base)
    }
}

private fun ColorScheme.role(name: String): Color? = when (name) {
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
 * What [slot] would draw without the skin's own layer: its parent chain over Material, with [state]'s variant laid
 * over. Null when the skin doesn't resolve.
 */
fun inheritedRecipe(
    file: SkinFile,
    slot: SkinSlot,
    state: SkinState?,
    dark: Boolean,
    lookup: (String) -> SkinFile?,
): Recipe? {
    // A state's own base layer still counts: only the variant being edited is left out.
    val source = if (state == null) {
        file.copy(components = file.components - slot)
    } else {
        val own = file.components[slot]
        file.copy(components = if (own == null) file.components else file.components + (slot to own.copy(states = own.states - state)))
    }
    val resolved = SkinResolver.resolve(source, dark, lookup) as? SkinResolve.Ok ?: return null
    val base = resolved.spec.recipes[slot] ?: Recipe()
    val variant = state?.let { base.states[it] }
    val plain = base.copy(states = emptyMap())
    return if (variant == null) plain else plain.overlay(variant.copy(states = emptyMap()))
}
