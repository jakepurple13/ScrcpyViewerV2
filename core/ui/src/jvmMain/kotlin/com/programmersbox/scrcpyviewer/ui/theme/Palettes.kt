package com.programmersbox.scrcpyviewer.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable

/** The Material 3 scheme for [theme] in light or [dark] mode. */
fun colorSchemeFor(theme: AppTheme, dark: Boolean): ColorScheme {
    val seed = theme.seed
    val base = when {
        seed != null && theme.isNeon -> generateNeonScheme(seed, dark)
        seed != null -> generateScheme(seed, dark)
        dark -> DarkColors
        else -> LightColors
    }
    // Retro has its own dark scheme (High Contrast Black), so pure black doesn't apply to it.
    val black = if (dark && theme.pureBlack && theme.style != ThemeStyle.Retro) base.pureBlack(seed ?: TealSeed) else base
    return black.styled(theme, dark)
}

/**
 * The neon look: [seed]'s hues at [NEON_CHROMA], whatever its own chroma. Dark mode sits on near-black
 * surfaces with bright primaries; light mode keeps regular surfaces with a vivid primary.
 */
fun generateNeonScheme(seed: PaletteSeed, dark: Boolean): ColorScheme {
    val h = seed.hue
    val th = seed.tertiaryHue
    val base = generateScheme(seed.copy(chroma = NEON_CHROMA), dark)
    fun p(l: Float, c: Float) = oklch(l, c, h)
    fun t(l: Float, c: Float) = oklch(l, c, th)
    return if (dark) base.copy(
        primary = p(0.80f, 0.21f), onPrimary = p(0.15f, 0.05f),
        primaryContainer = p(0.30f, 0.14f), onPrimaryContainer = p(0.90f, 0.12f),
        secondary = p(0.80f, 0.08f), onSecondary = p(0.20f, 0.05f),
        secondaryContainer = p(0.24f, 0.06f), onSecondaryContainer = p(0.90f, 0.1f),
        tertiary = t(0.80f, 0.18f), onTertiary = t(0.18f, 0.08f),
        tertiaryContainer = t(0.32f, 0.16f), onTertiaryContainer = t(0.88f, 0.16f),
        background = p(0.12f, 0.025f), surface = p(0.12f, 0.025f), surfaceDim = p(0.12f, 0.025f),
        surfaceContainerLowest = p(0.09f, 0.02f), surfaceContainerLow = p(0.14f, 0.03f),
        surfaceContainer = p(0.155f, 0.035f), surfaceContainerHigh = p(0.175f, 0.038f),
        surfaceContainerHighest = p(0.19f, 0.04f), surfaceBright = p(0.24f, 0.045f),
        surfaceVariant = p(0.24f, 0.05f),
        outline = p(0.60f, 0.12f), outlineVariant = p(0.32f, 0.09f),
        surfaceTint = p(0.80f, 0.21f), inversePrimary = p(0.55f, 0.24f),
    ) else base.copy(
        primary = p(0.55f, 0.26f), onPrimary = Color.White, surfaceTint = p(0.55f, 0.26f),
        tertiaryContainer = t(0.88f, 0.12f), onTertiaryContainer = t(0.30f, 0.2f),
    )
}

/** A full M3 scheme from [seed]: tones picked in OKLCH, neutrals tinted toward the seed hue. */
fun generateScheme(seed: PaletteSeed, dark: Boolean): ColorScheme {
    val (h, c, th) = seed
    fun p(l: Float, k: Float) = oklch(l, c * k, h)
    fun t(l: Float, k: Float) = oklch(l, c * k, th)
    return if (dark) darkColorScheme(
        primary = p(0.80f, 0.85f), onPrimary = p(0.27f, 1f),
        primaryContainer = p(0.36f, 0.75f), onPrimaryContainer = p(0.92f, 0.5f),
        secondary = p(0.80f, 0.25f), onSecondary = p(0.28f, 0.3f),
        secondaryContainer = p(0.33f, 0.25f), onSecondaryContainer = p(0.90f, 0.25f),
        tertiary = t(0.80f, 0.6f), onTertiary = t(0.28f, 1f),
        tertiaryContainer = t(0.36f, 0.6f), onTertiaryContainer = t(0.90f, 0.5f),
        error = DarkColors.error, onError = DarkColors.onError,
        errorContainer = DarkColors.errorContainer, onErrorContainer = DarkColors.onErrorContainer,
        background = p(0.17f, 0.08f), onBackground = p(0.92f, 0.08f),
        surface = p(0.17f, 0.08f), onSurface = p(0.92f, 0.08f),
        surfaceVariant = p(0.32f, 0.12f), onSurfaceVariant = p(0.78f, 0.12f),
        outline = p(0.62f, 0.1f), outlineVariant = p(0.36f, 0.12f),
        scrim = Color.Black,
        inverseSurface = p(0.92f, 0.05f), inverseOnSurface = p(0.27f, 0.08f), inversePrimary = p(0.47f, 1f),
        surfaceTint = p(0.80f, 0.85f),
        surfaceDim = p(0.17f, 0.08f), surfaceBright = p(0.30f, 0.1f),
        surfaceContainerLowest = p(0.13f, 0.06f), surfaceContainerLow = p(0.19f, 0.08f),
        surfaceContainer = p(0.21f, 0.1f), surfaceContainerHigh = p(0.235f, 0.11f),
        surfaceContainerHighest = p(0.255f, 0.12f),
    ) else lightColorScheme(
        primary = p(0.47f, 1f), onPrimary = Color.White,
        primaryContainer = p(0.90f, 0.55f), onPrimaryContainer = p(0.26f, 1f),
        secondary = p(0.45f, 0.3f), onSecondary = Color.White,
        secondaryContainer = p(0.91f, 0.25f), onSecondaryContainer = p(0.28f, 0.35f),
        tertiary = t(0.48f, 1f), onTertiary = Color.White,
        tertiaryContainer = t(0.90f, 0.5f), onTertiaryContainer = t(0.28f, 1f),
        error = LightColors.error, onError = LightColors.onError,
        errorContainer = LightColors.errorContainer, onErrorContainer = LightColors.onErrorContainer,
        background = p(0.985f, 0.07f), onBackground = p(0.22f, 0.12f),
        surface = p(0.985f, 0.07f), onSurface = p(0.22f, 0.12f),
        surfaceVariant = p(0.92f, 0.15f), onSurfaceVariant = p(0.43f, 0.15f),
        outline = p(0.58f, 0.12f), outlineVariant = p(0.84f, 0.12f),
        scrim = Color.Black,
        inverseSurface = p(0.30f, 0.08f), inverseOnSurface = p(0.95f, 0.05f), inversePrimary = p(0.80f, 0.85f),
        surfaceTint = p(0.47f, 1f),
        surfaceDim = p(0.90f, 0.1f), surfaceBright = p(0.985f, 0.07f),
        surfaceContainerLowest = Color.White, surfaceContainerLow = p(0.97f, 0.09f),
        surfaceContainer = p(0.955f, 0.1f), surfaceContainerHigh = p(0.94f, 0.11f),
        surfaceContainerHighest = p(0.925f, 0.12f),
    )
}

/** Black background and surfaces; raised containers stay faintly tinted so layers still read. */
private fun ColorScheme.pureBlack(seed: PaletteSeed): ColorScheme {
    fun n(l: Float, k: Float) = oklch(l, seed.chroma * k, seed.hue)
    return copy(
        background = Color.Black, surface = Color.Black, surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = n(0.10f, 0.06f), surfaceContainer = n(0.13f, 0.08f),
        surfaceContainerHigh = n(0.16f, 0.09f), surfaceContainerHighest = n(0.18f, 0.1f),
        surfaceVariant = n(0.24f, 0.1f), surfaceBright = n(0.24f, 0.1f),
        outlineVariant = n(0.30f, 0.1f),
    )
}

