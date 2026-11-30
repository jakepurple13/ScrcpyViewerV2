package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.sections.AppInfo

/** An app's version, last update and target SDK on one line; parts the report lacks are left out. */
internal fun appDetails(a: AppInfo): String = listOfNotNull(
    when {
        a.versionName != null && a.versionCode != null -> "${a.versionName} (${a.versionCode})"
        else -> a.versionName ?: a.versionCode?.toString()
    },
    a.lastUpdate?.let { "Updated $it" },
    a.targetSdk?.let { "Target SDK $it" },
).joinToString(" · ")

/**
 * The installed apps, yours first then the system's: package, version, last update and target SDK, with DEBUG and
 * SYSTEM badges. Matches of the window's [search] are highlighted in package names. [apps] null: "Not in this report".
 */
@Composable
fun AppsScreen(apps: List<AppInfo>?, search: String, modifier: Modifier = Modifier) {
    if (apps == null) return NotInReportScreen("Apps", modifier)
    val yours = apps.count { !it.system }
    val match = matchBackground()
    SectionList("Apps", "${apps.size} packages · $yours you installed", modifier) {
        if (apps.isEmpty()) item(key = "none") { EmptyLine("No packages in this report") }
        // Index keys: a package can be listed twice, and a repeated key crashes a lazy list.
        itemsIndexed(apps, key = { i, _ -> "app:$i" }) { _, a ->
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            highlighted(a.pkg, search, match),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        val details = appDetails(a)
                        if (details.isNotEmpty()) {
                            Text(
                                details, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (a.debuggable) Badge("DEBUG", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                    if (a.system) Badge("SYSTEM", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
private fun Badge(text: String, background: Color, content: Color) {
    Surface(shape = RoundedCornerShape(999.dp), color = background, contentColor = content) {
        Text(
            text, Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
        )
    }
}
