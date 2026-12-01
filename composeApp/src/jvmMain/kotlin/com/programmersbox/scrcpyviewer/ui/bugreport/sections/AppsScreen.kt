package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.sections.AppInfo
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip

/** Shown above the list when the report leaves out some apps' flags. */
internal const val AppsPartialNote = "Some details aren't in this report."

/** Which apps the Apps screen lists. */
enum class AppFilter(val label: String) {
    All("All"),
    User("You installed"),
    System("System"),
    Debuggable("Debuggable"),
}

/** Whether this app is listed under [f]. An app whose flag the report leaves out is in All only. */
fun AppInfo.matches(f: AppFilter): Boolean = when (f) {
    AppFilter.All -> true
    AppFilter.User -> system == false
    AppFilter.System -> system == true
    AppFilter.Debuggable -> debuggable == true
}

/** The test tag of the filter chip for [f]. */
fun appFilterTag(f: AppFilter) = "appFilter:${f.name}"

/** The letter in an app's tile: the first letter of the last package segment, uppercase. */
internal fun appLetter(pkg: String): String =
    pkg.substringAfterLast('.').firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"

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
 * SYSTEM badges. A badge shows only where the report says so; when it leaves flags out (apps from the short checkin
 * list), a note says some details are missing. Matches of the window's [search] are highlighted in package names.
 * [apps] null: "Not in this report".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppsScreen(apps: List<AppInfo>?, search: String, modifier: Modifier = Modifier) {
    if (apps == null) return NotInReportScreen("Apps", modifier)
    var filter by remember { mutableStateOf(AppFilter.All) }
    val counts = remember(apps) { AppFilter.entries.associateWith { f -> apps.count { it.matches(f) } } }
    val shown = remember(apps, filter) { apps.filter { it.matches(filter) } }
    // A package can be listed twice, and a repeated key crashes a lazy list: the second one gets "#1". Keyed by
    // package, a row that stays when the filter changes keeps its place and the others fade.
    val keys = remember(shown) {
        val seen = HashMap<String, Int>()
        shown.map { a -> "app:${a.pkg}#" + seen.merge(a.pkg, 1, Int::plus)!! }
    }
    val reduce = LocalReduceMotion.current
    val dragging = resizing(with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() })
    val yours = apps.count { it.system == false }
    val partial = apps.any { it.system == null || it.debuggable == null }
    val match = matchBackground()
    val sub = if (partial && apps.any { it.system == null }) "${apps.size} packages" else "${apps.size} packages · $yours you installed"
    SectionList("Apps", sub, modifier) {
        item(key = "chips") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (f in AppFilter.entries) {
                    if (f == AppFilter.Debuggable && counts.getValue(f) == 0) continue
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text("${f.label} ${counts.getValue(f)}") },
                        modifier = Modifier.testTag(appFilterTag(f)),
                    )
                }
            }
        }
        if (partial) item(key = "partial") { EmptyLine(AppsPartialNote) }
        if (apps.isEmpty()) item(key = "none") { EmptyLine("No packages in this report") }
        itemsIndexed(shown, key = { i, _ -> keys[i] }) { _, a ->
            Column(
                Modifier.animateItem(
                    fadeInSpec = tween(150),
                    fadeOutSpec = tween(150),
                    placementSpec = if (reduce || dragging) null else layoutSpring<IntOffset>(),
                ),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    LetterTile(appLetter(a.pkg))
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
                    if (a.debuggable == true) Badge("DEBUG", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                    if (a.system == true) Badge("SYSTEM", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
private fun LetterTile(letter: String) {
    Box(
        Modifier.size(28.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(letter, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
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
