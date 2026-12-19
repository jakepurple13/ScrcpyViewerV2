package com.programmersbox.scrcpyviewer.skins

/**
 * Material's colors (the Teal palette) as `0xAARRGGBB`: what a skin leaves out. The roles the app reads, plus the bevel
 * tones, the soft shadow tones and `ok`. Sub-PR 2 checks these against the app's own Teal color scheme.
 */
object MaterialBase {
    val light: Map<String, Long> = mapOf(
        "primary" to 0xFF006A6A,
        "onPrimary" to 0xFFFFFFFF,
        "primaryContainer" to 0xFF9CF1F0,
        "onPrimaryContainer" to 0xFF002020,
        "secondaryContainer" to 0xFFCCE8E7,
        "onSecondaryContainer" to 0xFF051F1F,
        "background" to 0xFFF4FBFA,
        "surface" to 0xFFF4FBFA,
        "surfaceContainer" to 0xFFE9EFEE,
        "surfaceContainerHigh" to 0xFFE3E9E8,
        "onSurface" to 0xFF161D1D,
        "onSurfaceVariant" to 0xFF3F4948,
        "outline" to 0xFF6F7979,
        "outlineVariant" to 0xFFBEC9C8,
        "error" to 0xFFBA1A1A,
        "bevelHi" to 0xFFFFFFFF,
        "bevelLight" to 0xFFDFDFDF,
        "bevelShadow" to 0xFF808080,
        "bevelDark" to 0xFF0A0A0A,
        "softLight" to 0xFFFFFFFF,
        "softDark" to 0xFFC9CFCE,
        "ok" to 0xFF1E8E3E,
    )

    val dark: Map<String, Long> = light + mapOf(
        "primary" to 0xFF4CDADA,
        "onPrimary" to 0xFF003737,
        "primaryContainer" to 0xFF004F4F,
        "onPrimaryContainer" to 0xFF9CF1F0,
        "secondaryContainer" to 0xFF324B4B,
        "onSecondaryContainer" to 0xFFCCE8E7,
        "error" to 0xFFFFB4AB,
        "background" to 0xFF0E1514,
        "surface" to 0xFF0E1514,
        "surfaceContainer" to 0xFF1A2121,
        "surfaceContainerHigh" to 0xFF252B2B,
        "onSurface" to 0xFFDDE4E3,
        "onSurfaceVariant" to 0xFFBEC9C8,
        "outline" to 0xFF889392,
        "outlineVariant" to 0xFF3F4948,
        "bevelHi" to 0xFF6F7979,
        "bevelLight" to 0xFF3F4948,
        "bevelShadow" to 0xFF0A0F0F,
        "bevelDark" to 0xFF000000,
        "softLight" to 0xFF253030,
        "softDark" to 0xFF060A0A,
    )
}
