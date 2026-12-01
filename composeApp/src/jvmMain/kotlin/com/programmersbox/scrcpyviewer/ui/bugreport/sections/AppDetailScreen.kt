package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.sections.AppDetail
import com.programmersbox.scrcpyviewer.bugreport.sections.AppInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.AppOp
import com.programmersbox.scrcpyviewer.bugreport.sections.AppPermission
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.ui.bugreport.SectionState
import com.programmersbox.scrcpyviewer.ui.common.BackArrowRow
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import java.util.Locale

/** The app page's test tag. */
const val AppDetailTag = "appDetail"

/** The test tag of the found card labelled [label] on an app page. */
fun appFoundTag(label: String) = "appFound:$label"

/** Shown in two panes before an app is picked. */
const val PickAnAppText = "Pick an app to see everything the report knows about it."

/** An app page's line when no section has anything about [pkg]. */
fun noActivityText(pkg: String) = "This report has no activity for $pkg."

/** Permissions shown before "Show all". */
internal const val PermissionsShown = 12

/** One card at the top of an app page: [value] of [label], with a [hint]; [onClick] jumps to where it came from. */
private data class AppFound(val value: String, val label: String, val hint: String?, val alert: Boolean, val onClick: (() -> Unit)?)

/**
 * The page of [pkg] ([state] while it is gathered): its letter tile, package and version (with Back to list while
 * [onBack] is set), then "found" cards (crashes and ANRs, opening the newest through [onOpenCrash]; janky frames,
 * jumping to Graphics, and the last exit, to the Timeline, through [onGo]), what the other sections hold about it,
 * its permissions (runtime first, folded after [PermissionsShown]) and its non-default app ops. An app no section
 * mentions says so plainly. [pkg] null: a hint to pick one.
 */
@Composable
internal fun AppDetailPane(
    pkg: String?,
    state: SectionState<AppDetail>?,
    onBack: (() -> Unit)?,
    onOpenCrash: (CrashEvent) -> Unit,
    onGo: (ReportSection) -> Unit,
) {
    if (pkg == null) {
        return Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { EmptyLine(PickAnAppText) }
    }
    val app = (state as? SectionState.Ready<AppDetail>)?.data?.app ?: AppInfo(pkg, null, null, null, null, null, null)
    Column(Modifier.fillMaxSize().testTag(AppDetailTag)) {
        Box(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
            BackArrowRow(onBack) { m -> AppHeader(app, m) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Crossfade(state, Modifier.weight(1f), animationSpec = tween(150), label = "appPage") { s ->
            when (s) {
                is SectionState.Ready -> AppPage(s.data, onOpenCrash, onGo)
                SectionState.Missing -> Box(Modifier.fillMaxSize().padding(16.dp)) { EmptyLine("Couldn't gather this app's page.") }
                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

@Composable
private fun AppHeader(app: AppInfo, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        LetterTile(appLetter(app.pkg))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                app.pkg, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.primary,
            )
            val details = appDetails(app)
            if (details.isNotEmpty()) {
                Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AppPage(d: AppDetail, onOpenCrash: (CrashEvent) -> Unit, onGo: (ReportSection) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (d.noActivity) {
            EmptyLine(noActivityText(d.app.pkg))
        } else {
            val found = foundCards(d, onOpenCrash, onGo)
            val flips = remember { LayoutFlips() }
            LookaheadScope {
                ReflowGrid(found.size, flips, ::foundColumns, ::foundColumns, Modifier.fillMaxWidth()) { i, m -> FoundTile(found[i], m) }
            }
            FromTheReport(d)
        }
        if (d.permissions.isNotEmpty()) Permissions(d.permissions)
        if (d.appOps.isNotEmpty()) AppOps(d.appOps)
    }
}

private const val FoundMinDp = 140

// Two cards a row at the narrowest, so all three stay in a 360 dp window without much scrolling.
private fun foundColumns(width: Int, density: Float) = (width / (FoundMinDp * density)).toInt().coerceIn(2, 3)

private fun foundCards(d: AppDetail, onOpenCrash: (CrashEvent) -> Unit, onGo: (ReportSection) -> Unit): List<AppFound> = listOfNotNull(
    d.crashes.maxByOrNull { it.at }.let { newest ->
        AppFound(d.crashes.size.toString(), "crashes · ANRs", newest?.let { "Newest opens in Crashes" }, alert = newest != null, onClick = newest?.let { { onOpenCrash(it) } })
    },
    d.jank?.let { j ->
        AppFound(String.format(Locale.US, "%.0f%%", j.percent), "janky frames", "${j.janky} of ${j.frames} frames", alert = j.percent >= 20.0) { onGo(ReportSection.Graphics) }
    },
    d.exits.firstOrNull()?.let { e ->
        AppFound(e.atMillis?.let(::clockMinute) ?: "—", "last exit: ${e.reason.lowercase(Locale.US)}", e.description ?: e.subreason, alert = false) { onGo(ReportSection.Timeline) }
    },
)

private val TileShape = RoundedCornerShape(12.dp)

@Composable
private fun FoundTile(f: AppFound, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val container = if (f.alert) scheme.errorContainer else scheme.surfaceContainer
    val content = if (f.alert) scheme.onErrorContainer else scheme.onSurface
    val body: @Composable ColumnScope.() -> Unit = {
        Text(f.value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(f.label, style = MaterialTheme.typography.bodyMedium)
        f.hint?.let { Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
    val tagged = modifier.testTag(appFoundTag(f.label))
    if (f.onClick != null) {
        Surface(onClick = f.onClick, modifier = tagged, shape = TileShape, color = container, contentColor = content) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp), content = body)
        }
    } else {
        Surface(modifier = tagged, shape = TileShape, color = container, contentColor = content) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp), content = body)
        }
    }
}

@Composable
private fun PageCard(title: String, sub: String?, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = TileShape, color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(title, sub)
            content()
        }
    }
}

@Composable
private fun FromTheReport(d: AppDetail) {
    val rows = listOfNotNull(
        d.exits.takeIf { it.isNotEmpty() }?.let { "Process exits" to "${it.size} · last: ${it.first().reason}" },
        d.wakeLocks.takeIf { it.isNotEmpty() }?.let { w -> "Wake locks" to "${w.size} · held ${formatDuration(w.sumOf { it.heldMillis })}" },
        d.alarms?.let { "Alarm wakeups" to it.toString() },
        d.dataBytes?.let { "Data use" to formatBytes(it) },
        d.pssKb?.let { "Memory (PSS)" to formatKb(it) },
        d.memoryKills.takeIf { it > 0 }?.let { "Closed for memory" to if (it == 1) "once" else "$it times" },
        d.batteryPercent?.let { "Battery use" to String.format(Locale.US, "%.1f%%", it) },
    )
    if (rows.isEmpty()) return
    PageCard("From the report", null) {
        for ((label, value) in rows) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label, Modifier.weight(1f).padding(end = 12.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(value, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A permission's short name: `android.permission.CAMERA` is `CAMERA`; others keep their package. */
internal fun permissionLabel(name: String) = name.removePrefix("android.permission.")

@Composable
private fun Permissions(perms: List<AppPermission>) {
    val reduce = LocalReduceMotion.current
    var all by remember { mutableStateOf(false) }
    val granted = perms.count { it.granted }
    val sub = "$granted granted · ${perms.size - granted} denied"
    PageCard("Permissions · ${perms.size}", sub) {
        perms.take(PermissionsShown).forEach { PermissionRow(it) }
        if (perms.size > PermissionsShown) {
            AnimatedVisibility(
                all,
                enter = if (reduce) fadeIn(tween(150)) else fadeIn(tween(150)) + expandVertically(layoutSpring()),
                exit = if (reduce) fadeOut(tween(150)) else fadeOut(tween(120)) + shrinkVertically(layoutSpring()),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    perms.drop(PermissionsShown).forEach { PermissionRow(it) }
                }
            }
            TextButton(onClick = { all = !all }) { Text(if (all) "Show fewer" else "Show all ${perms.size}") }
        }
    }
}

@Composable
private fun PermissionRow(p: AppPermission) {
    val scheme = MaterialTheme.colorScheme
    NameWithPill(
        permissionLabel(p.name),
        if (p.granted) "granted" else "denied",
        if (p.granted) scheme.secondaryContainer else scheme.errorContainer,
        if (p.granted) scheme.onSecondaryContainer else scheme.onErrorContainer,
    )
}

@Composable
private fun AppOps(ops: List<AppOp>) {
    val scheme = MaterialTheme.colorScheme
    PageCard("App ops · ${ops.size}", "Only ops set away from their default") {
        for (op in ops) {
            val (bg, fg) = when (op.mode) {
                "allow" -> scheme.secondaryContainer to scheme.onSecondaryContainer
                "ignore", "deny", "errored" -> scheme.errorContainer to scheme.onErrorContainer
                "foreground" -> scheme.tertiaryContainer to scheme.onTertiaryContainer
                else -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
            }
            NameWithPill(op.op, op.mode, bg, fg)
        }
    }
}

@Composable
private fun NameWithPill(name: String, pill: String, background: Color, content: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(999.dp), color = background, contentColor = content) {
            Text(
                pill, Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1,
            )
        }
        Text(
            name, Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
        )
    }
}
