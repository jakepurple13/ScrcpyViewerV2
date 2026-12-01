package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.ui.theme.isDarkScheme
import com.programmersbox.scrcpyviewer.ui.theme.warnColor

/** Colors for one crash type: [accent] for marks and text, [container]/[onContainer] for badges and chips. */
data class CrashTypeColors(val accent: Color, val container: Color, val onContainer: Color)

// ANR's accent is the shared warnColor; these are its container and on-container.
private val AnrLight = Color(0xFFFFDDB8) to Color(0xFF2C1600)
private val AnrDark = Color(0xFF5A3B00) to Color(0xFFFFDDB8)
private val NativeLight = CrashTypeColors(Color(0xFF7B3FA3), Color(0xFFF2DAFF), Color(0xFF2C0A45))
private val NativeDark = CrashTypeColors(Color(0xFFDDB4FF), Color(0xFF4E2A6B), Color(0xFFF2DAFF))

fun crashTypeColors(type: CrashType, scheme: ColorScheme): CrashTypeColors {
    val dark = isDarkScheme(scheme)
    return when (type) {
        CrashType.Crash -> CrashTypeColors(scheme.error, scheme.errorContainer, scheme.onErrorContainer)
        CrashType.Anr -> (if (dark) AnrDark else AnrLight).let { (c, on) -> CrashTypeColors(warnColor(scheme), c, on) }
        CrashType.Native -> if (dark) NativeDark else NativeLight
    }
}

@Composable
fun crashTypeColors(type: CrashType): CrashTypeColors = crashTypeColors(type, MaterialTheme.colorScheme)

val CrashType.icon: ImageVector
    get() = when (this) {
        CrashType.Crash -> Icons.Outlined.Bolt
        CrashType.Anr -> Icons.Outlined.HourglassTop
        CrashType.Native -> Icons.Outlined.Memory
    }

@Composable
internal fun TypeBadge(type: CrashType) {
    val colors = crashTypeColors(type)
    Surface(color = colors.container, contentColor = colors.onContainer, shape = RoundedCornerShape(4.dp)) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(type.icon, contentDescription = null, Modifier.size(13.dp))
            Text(
                type.badge, Modifier.padding(start = 4.dp),
                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
            )
        }
    }
}
