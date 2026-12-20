package com.programmersbox.scrcpyviewer.ui.theme

import com.programmersbox.scrcpyviewer.skins.SkinLooks

import kotlinx.serialization.Serializable

/** What a generated palette is built from: main [hue] and [chroma], and the tertiary (accent) hue. */
data class PaletteSeed(val hue: Float, val chroma: Float, val tertiaryHue: Float)

/**
 * The app's color palettes. [seed] is null for [Teal] (the original hand-tuned scheme), [Custom]
 * (built from [CustomPalette]) and [CustomNeon] (from [CustomNeon]). Picking a [neon] palette turns the Neon
 * switch on; it can still be turned off.
 * Persisted by [name], so renaming an entry resets users to Teal.
 */
enum class ThemePalette(val label: String, val seed: PaletteSeed?, val neon: Boolean = false) {
    Teal("Teal", null),
    Ocean("Ocean", PaletteSeed(245f, 0.13f, 200f)),
    Indigo("Indigo", PaletteSeed(275f, 0.15f, 330f)),
    Orchid("Orchid", PaletteSeed(320f, 0.14f, 20f)),
    Rose("Rose", PaletteSeed(10f, 0.15f, 60f)),
    Ember("Ember", PaletteSeed(50f, 0.15f, 100f)),
    Citrus("Citrus", PaletteSeed(105f, 0.13f, 160f)),
    Droid("Droid", PaletteSeed(145f, 0.16f, 210f)),
    Forest("Forest", PaletteSeed(160f, 0.07f, 90f)),
    Espresso("Espresso", PaletteSeed(60f, 0.05f, 30f)),
    Slate("Slate", PaletteSeed(250f, 0.025f, 250f)),
    Custom("Custom", null),
    Synthwave("Synthwave", PaletteSeed(350f, NEON_CHROMA, 215f), neon = true),
    Cyber("Cyber", PaletteSeed(205f, NEON_CHROMA, 345f), neon = true),
    Toxic("Toxic", PaletteSeed(135f, NEON_CHROMA, 300f), neon = true),
    // Shown under the Neon heading, so "Custom" is enough and fits the tile.
    CustomNeon("Custom", null, neon = true);

    companion object {
        /** The palette saved as [name], or [Teal] for a missing or unknown name. */
        fun fromName(name: String?): ThemePalette = entries.firstOrNull { it.name == name } ?: Teal
    }
}

/** The user's own palette. [chroma] runs 0 (grey) to [MAX_CHROMA]; [accentShift] is degrees from [hue]. */
@Serializable
data class CustomPalette(
    val hue: Float = 25f,
    val chroma: Float = 0.14f,
    val accentShift: Float = 60f,
) {
    val seed: PaletteSeed
        get() {
            val h = hue.coerceIn(0f, 359f)
            return PaletteSeed(h, chroma.coerceIn(0f, MAX_CHROMA), (h + accentShift.coerceIn(0f, 180f)) % 360f)
        }

    companion object {
        const val MAX_CHROMA = 0.18f
    }
}

/** Chroma every neon palette uses; out-of-gamut tones lose some of it (see [oklch]). */
const val NEON_CHROMA = 0.26f

/** The user's neon palette: the glow (primary) and accent hues set directly, and how strong the glow is (0..1). */
@Serializable
data class CustomNeon(
    val glowHue: Float = 300f,
    val accentHue: Float = 190f,
    val glow: Float = DEFAULT_GLOW,
) {
    val seed: PaletteSeed
        get() = PaletteSeed(glowHue.coerceIn(0f, 359f), NEON_CHROMA, accentHue.coerceIn(0f, 359f))

    companion object {
        const val DEFAULT_GLOW = 0.7f
    }
}

/** Everything that decides the app's colors. [neon] is the Neon switch, which makes any palette neon. */
data class AppTheme(
    val mode: ThemeMode = ThemeMode.System,
    val palette: ThemePalette = ThemePalette.Teal,
    val pureBlack: Boolean = false,
    val custom: CustomPalette = CustomPalette(),
    val neon: Boolean = false,
    val customNeon: CustomNeon = CustomNeon(),
    val style: ThemeStyle = ThemeStyle.Material,
    /** Retro 95 only: use the palette's colors instead of the classic gray and navy. */
    val retroPalette: Boolean = false,
    /** Glass only: show the blurred desktop behind windows where the OS supports it (macOS). */
    val desktopBlur: Boolean = true,
    /** Glass only: how solid the panes are, 0 (nearly clear) to 1 (nearly solid). */
    val glassOpacity: Float = DEFAULT_GLASS_OPACITY,
    /** Custom only: the picked skin, resolved light and dark; null draws Material (see `withSkin`). */
    val skin: SkinLooks? = null,
) {
    /** Neon colors and glow: the Neon switch, for any palette. Picking a neon palette turns it on (see settings). */
    val isNeon: Boolean get() = neon

    /** Glow strength 0..1, or 0 when not neon. Only Custom neon changes it. */
    val glow: Float
        get() = when {
            !isNeon -> 0f
            palette == ThemePalette.CustomNeon -> customNeon.glow.coerceIn(0f, 1f)
            else -> CustomNeon.DEFAULT_GLOW
        }

    /**
     * The seed this theme generates from; null only for plain (non-neon) Teal. A neon palette with the switch off
     * keeps its hues at a regular palette's vividness.
     */
    val seed: PaletteSeed?
        get() {
            val s = when (palette) {
                ThemePalette.Teal -> if (neon) TealSeed else null
                ThemePalette.Custom -> custom.seed
                ThemePalette.CustomNeon -> customNeon.seed
                else -> palette.seed
            }
            return if (s != null && palette.neon && !neon) s.copy(chroma = CustomPalette.MAX_CHROMA * 0.8f) else s
        }
}

/** Teal's approximate seed, used to tint pure-black surfaces and for neon Teal. */
val TealSeed = PaletteSeed(195f, 0.11f, 250f)

/** Glass panes' default opacity: see-through, with text still easy to read over a busy desktop. */
const val DEFAULT_GLASS_OPACITY = 0.3f

enum class ThemeMode { System, Light, Dark }

/**
 * How surfaces and controls are drawn, on top of the palette's colors. [Material] is the app's original look.
 * Persisted by [name], so renaming an entry resets users to Material.
 */
enum class ThemeStyle(val label: String, val description: String) {
    Material("Material", "Flat Material 3 surfaces."),
    Glass("Glass", "Frosted, see-through panes with light edges."),
    Soft("Soft", "One surface color; controls raised from it or pressed into it."),
    Retro("Retro 95", "Beveled gray chrome, sharp corners and checkboxes."),
    Custom("Custom", "Your own look, from a skin file.");

    companion object {
        /** The style saved as [name], or [Material] for a missing or unknown name. */
        fun fromName(name: String?): ThemeStyle = entries.firstOrNull { it.name == name } ?: Material
    }
}
