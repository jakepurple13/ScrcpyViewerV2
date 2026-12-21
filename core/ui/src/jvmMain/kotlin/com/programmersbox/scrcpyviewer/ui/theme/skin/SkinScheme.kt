package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.isSpecified
import com.programmersbox.scrcpyviewer.skins.ResolvedSkinSpec
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.theme.forcedStates
import com.programmersbox.scrcpyviewer.ui.theme.Bevel
import com.programmersbox.scrcpyviewer.ui.theme.StyleTokens
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle

/** The scheme's roles by their skin-file names. */
internal fun ColorScheme.roles(): Map<String, Color> = mapOf(
    "primary" to primary, "onPrimary" to onPrimary, "primaryContainer" to primaryContainer,
    "onPrimaryContainer" to onPrimaryContainer, "inversePrimary" to inversePrimary,
    "secondary" to secondary, "onSecondary" to onSecondary, "secondaryContainer" to secondaryContainer,
    "onSecondaryContainer" to onSecondaryContainer,
    "tertiary" to tertiary, "onTertiary" to onTertiary, "tertiaryContainer" to tertiaryContainer,
    "onTertiaryContainer" to onTertiaryContainer,
    "background" to background, "onBackground" to onBackground,
    "surface" to surface, "onSurface" to onSurface, "surfaceVariant" to surfaceVariant,
    "onSurfaceVariant" to onSurfaceVariant, "surfaceTint" to surfaceTint,
    "inverseSurface" to inverseSurface, "inverseOnSurface" to inverseOnSurface,
    "error" to error, "onError" to onError, "errorContainer" to errorContainer, "onErrorContainer" to onErrorContainer,
    "outline" to outline, "outlineVariant" to outlineVariant, "scrim" to scrim,
    "surfaceBright" to surfaceBright, "surfaceDim" to surfaceDim,
    "surfaceContainer" to surfaceContainer, "surfaceContainerHigh" to surfaceContainerHigh,
    "surfaceContainerHighest" to surfaceContainerHighest, "surfaceContainerLow" to surfaceContainerLow,
    "surfaceContainerLowest" to surfaceContainerLowest,
)

/**
 * Roles a skin may leave out, each filled from one it set: a skin that sets `surface` but not the container
 * shades gets shades of its own surface, not Teal's. Only used when the source is set and the target isn't.
 */
private val Derived: List<Pair<String, (Map<String, Color>) -> Color?>> = listOf(
    "background" to { c -> c["surface"] },
    "surface" to { c -> c["background"] },
    "onBackground" to { c -> c["onSurface"] },
    "surfaceContainerLowest" to { c -> c["surface"] },
    "surfaceContainerLow" to { c -> c["surface"]?.let { s -> c["surfaceContainer"]?.let { lerp(s, it, 0.5f) } } },
    "surfaceContainerHighest" to { c -> c["surfaceContainerHigh"] },
    "surfaceDim" to { c -> c["surface"] },
    "surfaceBright" to { c -> c["surfaceContainerHigh"] },
    "surfaceVariant" to { c -> c["surfaceContainerHigh"] },
    "inverseSurface" to { c -> c["onSurface"] },
    "inverseOnSurface" to { c -> c["surface"] },
    "secondary" to { c -> c["primary"] },
    "tertiary" to { c -> c["primary"] },
    "onSecondary" to { c -> c["onPrimary"] },
    "onTertiary" to { c -> c["onPrimary"] },
    "surfaceTint" to { c -> c["primary"] },
    "inversePrimary" to { c -> c["primary"] },
    "primaryContainer" to { c -> c["secondaryContainer"] },
    "onPrimaryContainer" to { c -> c["onSecondaryContainer"] },
    "tertiaryContainer" to { c -> c["secondaryContainer"] },
    "onTertiaryContainer" to { c -> c["onSecondaryContainer"] },
    "outlineVariant" to { c -> c["outline"]?.let { o -> c["surface"]?.let { lerp(o, it, 0.5f) } } },
)

/**
 * This scheme (Material's, for the skin's mode) with the skin's colors: every role the skin's chain set, the roles
 * [Derived] fills from those, and Material's for the rest.
 */
internal fun ColorScheme.fromSkin(spec: ResolvedSkinSpec): ColorScheme {
    val own = spec.setRoles.mapNotNull { k -> spec.colors[k]?.let { k to Color(it) } }.toMap().toMutableMap()
    for ((role, from) in Derived) if (role !in own) from(own)?.let { own[role] = it }
    val all = roles() + spec.colors.filterKeys { it in RoleNames }.mapValues { Color(it.value) } + own
    fun c(name: String) = all.getValue(name)
    return copy(
        primary = c("primary"), onPrimary = c("onPrimary"), primaryContainer = c("primaryContainer"),
        onPrimaryContainer = c("onPrimaryContainer"), inversePrimary = c("inversePrimary"),
        secondary = c("secondary"), onSecondary = c("onSecondary"), secondaryContainer = c("secondaryContainer"),
        onSecondaryContainer = c("onSecondaryContainer"),
        tertiary = c("tertiary"), onTertiary = c("onTertiary"), tertiaryContainer = c("tertiaryContainer"),
        onTertiaryContainer = c("onTertiaryContainer"),
        background = c("background"), onBackground = c("onBackground"),
        surface = c("surface"), onSurface = c("onSurface"), surfaceVariant = c("surfaceVariant"),
        onSurfaceVariant = c("onSurfaceVariant"), surfaceTint = c("surfaceTint"),
        inverseSurface = c("inverseSurface"), inverseOnSurface = c("inverseOnSurface"),
        error = c("error"), onError = c("onError"), errorContainer = c("errorContainer"),
        onErrorContainer = c("onErrorContainer"), outline = c("outline"), outlineVariant = c("outlineVariant"),
        scrim = c("scrim"), surfaceBright = c("surfaceBright"), surfaceDim = c("surfaceDim"),
        surfaceContainer = c("surfaceContainer"), surfaceContainerHigh = c("surfaceContainerHigh"),
        surfaceContainerHighest = c("surfaceContainerHighest"), surfaceContainerLow = c("surfaceContainerLow"),
        surfaceContainerLowest = c("surfaceContainerLowest"),
    )
}

private val RoleNames: Set<String> = androidx.compose.material3.lightColorScheme().roles().keys

/**
 * Material's type with the skin's fonts: the body font on body and label styles, the display font and title
 * weight on display, headline and title styles; every size scaled by the skin's `scale`.
 */
internal fun skinTypography(skin: ResolvedSkin): Typography {
    val base = Typography()
    val scale = skin.spec.type.scale ?: 1f
    val weight = FontWeight(skin.spec.type.titleWeight ?: 600)
    fun TextStyle.s() = copy(
        fontSize = if (fontSize.isSpecified) fontSize * scale else fontSize,
        lineHeight = if (lineHeight.isSpecified) lineHeight * scale else lineHeight,
    )
    fun TextStyle.body() = s().copy(fontFamily = skin.body)
    fun TextStyle.title() = s().copy(fontFamily = skin.display, fontWeight = weight)
    return Typography(
        displayLarge = base.displayLarge.title(), displayMedium = base.displayMedium.title(),
        displaySmall = base.displaySmall.title(),
        headlineLarge = base.headlineLarge.title(), headlineMedium = base.headlineMedium.title(),
        headlineSmall = base.headlineSmall.title(),
        titleLarge = base.titleLarge.title(), titleMedium = base.titleMedium.title(), titleSmall = base.titleSmall.title(),
        bodyLarge = base.bodyLarge.body(), bodyMedium = base.bodyMedium.body(), bodySmall = base.bodySmall.body(),
        labelLarge = base.labelLarge.body(), labelMedium = base.labelMedium.body(), labelSmall = base.labelSmall.body(),
    )
}

/** Every Material shape at the skin's corner. */
internal fun skinShapes(corner: Dp): Shapes {
    val shape = skinShape(corner) as? androidx.compose.foundation.shape.CornerBasedShape
        ?: androidx.compose.foundation.shape.RoundedCornerShape(0)
    return Shapes(extraSmall = shape, small = shape, medium = shape, large = shape, extraLarge = shape)
}

/** Style tokens for Custom: the skin's bevel and soft tones, and its title bar colors. */
internal fun skinTokens(
    skin: ResolvedSkin,
    scheme: ColorScheme,
    dark: Boolean,
    forced: Pair<SkinSlot, SkinState>? = null,
): StyleTokens {
    fun r(name: String, fallback: Color) = skin.role(name) ?: fallback
    val bar = skin.look(SkinSlot.TitleBar, forcedStates(SkinSlot.TitleBar, emptySet(), forced))
    val (start, end) = when (val f = bar?.fill) {
        is PartFill.Solid -> f.color to f.color
        is PartFill.Gradient -> f.colors.first() to f.colors.last()
        is PartFill.Pattern -> (f.on ?: scheme.surfaceContainer) to (f.on ?: scheme.surfaceContainer)
        is PartFill.Image, null -> scheme.surfaceContainer to scheme.surfaceContainer
    }
    return StyleTokens(
        style = ThemeStyle.Custom,
        dark = dark,
        edge = scheme.outline,
        wallpaper = listOf(scheme.background),
        softLight = r("softLight", Color.White),
        softDark = r("softDark", Color.Black.copy(alpha = 0.2f)),
        bevel = Bevel(r("bevelHi", Color.White), r("bevelLight", Color.LightGray), r("bevelShadow", Color.Gray), r("bevelDark", Color.Black)),
        // A translucent bar fill sits on the window: composite it over the background, never just drop its alpha.
        titleStart = start.compositeOver(scheme.background).copy(alpha = 1f),
        titleEnd = end.compositeOver(scheme.background).copy(alpha = 1f),
        onTitle = bar?.text ?: scheme.onSurface,
    )
}
