package com.programmersbox.scrcpyviewer.capture.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

// Teal palette from the approved mockup. Warning (the "Set up" tag) lives in tertiaryContainer.
private val Light = lightColorScheme(
    primary = Color(0xFF006A6A), onPrimary = Color.White,
    primaryContainer = Color(0xFF9CF1F0), onPrimaryContainer = Color(0xFF002020),
    secondaryContainer = Color(0xFFCCE8E7), onSecondaryContainer = Color(0xFF051F1F),
    tertiaryContainer = Color(0xFFFFDDB0), onTertiaryContainer = Color(0xFF2B1700),
    error = Color(0xFFBA1A1A), errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF4FBFA), onBackground = Color(0xFF161D1D),
    surface = Color(0xFFF4FBFA), onSurface = Color(0xFF161D1D), onSurfaceVariant = Color(0xFF3F4948),
    surfaceContainer = Color(0xFFE9EFEE), surfaceContainerHighest = Color(0xFFDDE4E3),
    outlineVariant = Color(0xFFBEC9C8),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF4CDADA), onPrimary = Color(0xFF003737),
    primaryContainer = Color(0xFF004F4F), onPrimaryContainer = Color(0xFF9CF1F0),
    secondaryContainer = Color(0xFF324B4B), onSecondaryContainer = Color(0xFFCCE8E7),
    tertiaryContainer = Color(0xFF5C3F00), onTertiaryContainer = Color(0xFFFFDDB0),
    error = Color(0xFFFFB4AB), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0E1514), onBackground = Color(0xFFDDE4E3),
    surface = Color(0xFF0E1514), onSurface = Color(0xFFDDE4E3), onSurfaceVariant = Color(0xFFBEC9C8),
    surfaceContainer = Color(0xFF1A2121), surfaceContainerHighest = Color(0xFF2F3636),
    outlineVariant = Color(0xFF3F4948),
)

@Composable
fun CaptureTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val scheme: ColorScheme = if (dark) Dark else Light
    MaterialTheme(colorScheme = scheme) {
        // No Surface here, so text needs its default color set by hand.
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}
