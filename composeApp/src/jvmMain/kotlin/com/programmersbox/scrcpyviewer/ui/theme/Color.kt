package com.programmersbox.scrcpyviewer.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

val LightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF006A6A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF9CF1F0),
    onPrimaryContainer = Color(0xFF002020),
    secondary = Color(0xFF4A6363),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCCE8E7),
    onSecondaryContainer = Color(0xFF051F1F),
    tertiary = Color(0xFF48617D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD3E4FF),
    onTertiaryContainer = Color(0xFF041C35),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF4FBFA),
    onBackground = Color(0xFF161D1D),
    surface = Color(0xFFF4FBFA),
    onSurface = Color(0xFF161D1D),
    surfaceVariant = Color(0xFFDAE5E4),
    onSurfaceVariant = Color(0xFF3F4948),
    outline = Color(0xFF6F7979),
    outlineVariant = Color(0xFFBEC9C8),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF2B3231),
    inverseOnSurface = Color(0xFFECF2F1),
    inversePrimary = Color(0xFF4CDADA),
    surfaceTint = Color(0xFF006A6A),
    surfaceDim = Color(0xFFD5DBDA),
    surfaceBright = Color(0xFFF4FBFA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF5F4),
    surfaceContainer = Color(0xFFE9EFEE),
    surfaceContainerHigh = Color(0xFFE3E9E8),
    surfaceContainerHighest = Color(0xFFDDE4E3),
)

val DarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFF4CDADA),
    onPrimary = Color(0xFF003737),
    primaryContainer = Color(0xFF004F4F),
    onPrimaryContainer = Color(0xFF9CF1F0),
    secondary = Color(0xFFB0CCCB),
    onSecondary = Color(0xFF1B3534),
    secondaryContainer = Color(0xFF324B4B),
    onSecondaryContainer = Color(0xFFCCE8E7),
    tertiary = Color(0xFFB0C9E9),
    onTertiary = Color(0xFF173249),
    tertiaryContainer = Color(0xFF33485F),
    onTertiaryContainer = Color(0xFFD3E4FF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0E1514),
    onBackground = Color(0xFFDDE4E3),
    surface = Color(0xFF0E1514),
    onSurface = Color(0xFFDDE4E3),
    surfaceVariant = Color(0xFF3F4948),
    onSurfaceVariant = Color(0xFFBEC9C8),
    outline = Color(0xFF889392),
    outlineVariant = Color(0xFF3F4948),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFDDE4E3),
    inverseOnSurface = Color(0xFF2B3231),
    inversePrimary = Color(0xFF006A6A),
    surfaceTint = Color(0xFF4CDADA),
    surfaceDim = Color(0xFF0E1514),
    surfaceBright = Color(0xFF343B3B),
    surfaceContainerLowest = Color(0xFF090F0F),
    surfaceContainerLow = Color(0xFF161D1D),
    surfaceContainer = Color(0xFF1A2121),
    surfaceContainerHigh = Color(0xFF252B2B),
    surfaceContainerHighest = Color(0xFF2F3636),
)

/** True when [scheme] is a dark scheme (its surface is darker than mid-gray). */
fun isDarkScheme(scheme: ColorScheme): Boolean = scheme.surface.luminance() < 0.5f

private val LightWarn = Color(0xFF8A5100)
private val DarkWarn = Color(0xFFFFB870)

/** Amber for "needs attention" states (Material 3 has no warning role) in [scheme]. */
fun warnColor(scheme: ColorScheme): Color = if (isDarkScheme(scheme)) DarkWarn else LightWarn

/** Amber for "needs attention" states (Material 3 has no warning role). */
@androidx.compose.runtime.Composable
fun warnColor(): Color = warnColor(androidx.compose.material3.MaterialTheme.colorScheme)

private val LightWarnContainer = Color(0xFFFFDDB8)
private val LightOnWarnContainer = Color(0xFF2C1600)
private val DarkWarnContainer = Color(0xFF6A3C00)
private val DarkOnWarnContainer = Color(0xFFFFDDB8)

/** The amber container behind "needs attention" badges and chips in [scheme], the warning twin of errorContainer. */
fun warnContainerColor(scheme: ColorScheme): Color = if (isDarkScheme(scheme)) DarkWarnContainer else LightWarnContainer

/** The amber container behind "needs attention" badges and chips, the warning twin of errorContainer. */
@androidx.compose.runtime.Composable
fun warnContainerColor(): Color = warnContainerColor(androidx.compose.material3.MaterialTheme.colorScheme)

/** Text and icons on [warnContainerColor] in [scheme]. */
fun onWarnContainerColor(scheme: ColorScheme): Color = if (isDarkScheme(scheme)) DarkOnWarnContainer else LightOnWarnContainer

/** Text and icons on [warnContainerColor]. */
@androidx.compose.runtime.Composable
fun onWarnContainerColor(): Color = onWarnContainerColor(androidx.compose.material3.MaterialTheme.colorScheme)

private val LightGood = Color(0xFF2F6B2B)
private val DarkGood = Color(0xFF9DD893)

/** Green for "all good" states (Material 3 has no success role) in [scheme]. */
fun goodColor(scheme: ColorScheme): Color = if (isDarkScheme(scheme)) DarkGood else LightGood

/** Green for "all good" states (Material 3 has no success role). */
@androidx.compose.runtime.Composable
fun goodColor(): Color = goodColor(androidx.compose.material3.MaterialTheme.colorScheme)
