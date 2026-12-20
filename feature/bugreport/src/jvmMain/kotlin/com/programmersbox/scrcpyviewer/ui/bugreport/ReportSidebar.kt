package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.materialRows
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.Animation
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Monitor
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.CircleShape
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.crashTypeColors
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.ReportGroup
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.rememberSelectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.settings.SidebarIconsWidth
import com.programmersbox.scrcpyviewer.ui.settings.SidebarNarrowestListWidth
import com.programmersbox.scrcpyviewer.ui.settings.settingsSidebarIcons
import com.programmersbox.scrcpyviewer.ui.settings.settingsSidebarWidth
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.onWarnContainerColor
import com.programmersbox.scrcpyviewer.ui.theme.warnContainerColor
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** The sidebar's test tag. */
const val ReportSidebarTag = "reportSidebar"

/** Each section's sidebar icon. */
val ReportSection.icon: ImageVector
    get() = when (this) {
        ReportSection.Overview -> Icons.Outlined.GridView
        ReportSection.Health -> Icons.Outlined.MonitorHeart
        ReportSection.Timeline -> Icons.Outlined.Timeline
        ReportSection.Crashes -> Icons.Outlined.ReportProblem
        ReportSection.Logcat -> Icons.AutoMirrored.Outlined.Article
        ReportSection.Running -> Icons.Outlined.Monitor
        ReportSection.Cpu -> Icons.Outlined.DeveloperBoard
        ReportSection.Graphics -> Icons.Outlined.Animation
        ReportSection.Battery -> Icons.Outlined.BatteryStd
        ReportSection.Power -> Icons.Outlined.PowerSettingsNew
        ReportSection.Memory -> Icons.Outlined.Memory
        ReportSection.Trace -> Icons.Outlined.Insights
        ReportSection.Services -> Icons.AutoMirrored.Outlined.ListAlt
        ReportSection.Properties -> Icons.Outlined.Tune
        ReportSection.Files -> Icons.Outlined.Folder
        ReportSection.Apps -> Icons.Outlined.Apps
        ReportSection.KeptAwake -> Icons.Outlined.LightMode
        ReportSection.Network -> Icons.Outlined.Wifi
        ReportSection.Radios -> Icons.Outlined.CellTower
        ReportSection.Storage -> Icons.Outlined.Storage
        ReportSection.Setup -> Icons.Outlined.ManageAccounts
        ReportSection.Heat -> Icons.Outlined.Thermostat
        ReportSection.KernelLog -> Icons.Outlined.Terminal
    }

/**
 * A report window's section sidebar in a [width] window, the Settings sidebar's widths and switch point
 * ([settingsSidebarWidth], [settingsSidebarIcons]): named rows that narrow with the window, then a column of icons
 * named by their tooltips. The switch springs ([layoutFraction]); the forms cross-fade. Crashes & ANRs carries
 * its [badges] (crash, memory-kill and heat, Report health's amber problem count and All services' neutral entry
 * count); while a search has [counts], each item shows its count instead. [parsing] items show a small spinner,
 * [progress] items a progress ring (Trace while its trace processor downloads).
 * In the Material style the selection slides between rows (SelectionHighlight); other styles keep their own row look.
 */
@Composable
fun ReportSidebar(
    selected: ReportSection,
    counts: Map<ReportSection, Int>,
    badges: Map<ReportSection, SectionBadge>,
    onSelect: (ReportSection) -> Unit,
    width: Dp,
    modifier: Modifier = Modifier,
    parsing: Set<ReportSection> = emptySet(),
    progress: Map<ReportSection, Float> = emptyMap(),
) {
    val reduceMotion = LocalReduceMotion.current
    val icons = settingsSidebarIcons(width)
    val toIcons by layoutFraction(icons, glide = !reduceMotion)
    val listWidth = settingsSidebarWidth(maxOf(width, ListMinWindow))
    // The spring can undershoot; a width never goes below 0.
    val sidebarWidth = lerp(listWidth, SidebarIconsWidth, toIcons).coerceAtLeast(0.dp)
    // Reduced motion too: the width snaps, the forms still fade.
    val form = updateTransition(icons, label = "reportSidebarForm")
    val listAlpha by form.animateFloat({ tween(FormFadeMillis) }, label = "reportSidebarList") { if (it) 0f else 1f }
    val items = SidebarBadges(counts, badges, parsing, progress)
    Box(
        modifier.width(sidebarWidth).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clipToBounds().testTag(ReportSidebarTag),
    ) {
        if (listAlpha > 0f) {
            // While the sidebar springs to the icons, the list keeps its narrowest width and is clipped.
            SectionList(selected, items, onSelect, Modifier.atLeastWidth(SidebarNarrowestListWidth).faded(listAlpha))
        }
        if (listAlpha < 1f) {
            SectionIcons(selected, items, onSelect, Modifier.faded(1f - listAlpha))
        }
    }
}

/** What a sidebar item shows beside its name, apart from a search count. */
sealed interface SectionBadge {
    /** A count pill; [alert] paints it as an error, [warn] in amber (Report health), neither as a neutral total. */
    data class Count(val n: Int, val alert: Boolean, val warn: Boolean = false) : SectionBadge

    /** A small amber dot. */
    data object Dot : SectionBadge
}

/** What each item shows beside its name: a search count, its [badges], or a spinner. */
private class SidebarBadges(
    val counts: Map<ReportSection, Int>,
    val badges: Map<ReportSection, SectionBadge>,
    val parsing: Set<ReportSection>,
    val progress: Map<ReportSection, Float>,
) {
    val searching get() = counts.isNotEmpty()

    /** A search count replaces every badge while a search has counts. */
    fun badge(s: ReportSection): SectionBadge? =
        if (searching) counts[s]?.takeIf { it > 0 }?.let { SectionBadge.Count(it, alert = false) } else badges[s]
}

@Composable
private fun SectionList(
    selected: ReportSection,
    badges: SidebarBadges,
    onSelect: (ReportSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val material = materialRows
    val highlight = rememberSelectionHighlight()
    val shape = styledCorner(18.dp)
    // Scrolls, so a short window keeps every section reachable.
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)
            .then(if (material) Modifier.selectionHighlight(highlight, MaterialTheme.colorScheme.secondaryContainer, shape) else Modifier),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (s in ReportSection.entries) {
            if (s.group != ReportSection.entries.getOrNull(s.ordinal - 1)?.group) GroupHeader(s.group)
            val isSelected = s == selected
            Row(
                Modifier.fillMaxWidth().height(RowHeight)
                    .then(if (material) Modifier.selectionHighlightTarget(highlight, isSelected).clip(shape) else Modifier.listRow(isSelected, shape))
                    .selectable(selected = isSelected, role = Role.Tab) { onSelect(s) }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint by itemColor(isSelected)
                Icon(s.icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                Text(
                    s.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = tint,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
                ItemBadge(s, badges, Modifier.padding(start = 4.dp))
            }
        }
    }
}

/**
 * A group's small uppercase title above its first row (the icon column has none), a heading for screen readers. With
 * the column's 2 dp spacing the gaps are 8 dp above and 4 dp below.
 */
@Composable
private fun GroupHeader(group: ReportGroup) {
    Text(
        group.label.uppercase(), style = MaterialTheme.typography.labelSmall, letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(start = 10.dp, top = 6.dp, bottom = 2.dp).semantics { heading() },
    )
}

/** A section as its icon, centred, with its badge at the top end; its name is the tooltip and description. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SectionIcons(
    selected: ReportSection,
    badges: SidebarBadges,
    onSelect: (ReportSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val material = materialRows
    val highlight = rememberSelectionHighlight()
    val shape = styledCorner(12.dp)
    Column(
        modifier.width(SidebarIconsWidth).fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)
            .then(if (material) Modifier.selectionHighlight(highlight, MaterialTheme.colorScheme.secondaryContainer, shape) else Modifier),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (s in ReportSection.entries) {
            val isSelected = s == selected
            TooltipArea(tooltip = { LabelTooltip(s.label) }) {
                Box(
                    Modifier.fillMaxWidth().height(RowHeight + 4.dp)
                        .then(if (material) Modifier.selectionHighlightTarget(highlight, isSelected).clip(shape) else Modifier.listRow(isSelected, shape))
                        .selectable(selected = isSelected, role = Role.Tab) { onSelect(s) },
                    contentAlignment = Alignment.Center,
                ) {
                    val tint by itemColor(isSelected)
                    Icon(s.icon, contentDescription = s.label, tint = tint, modifier = Modifier.size(20.dp))
                    ItemBadge(s, badges, Modifier.align(Alignment.TopEnd), small = true)
                }
            }
        }
    }
}

@Composable
private fun itemColor(selected: Boolean) = animateColorAsState(
    if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
    tween(150), label = "reportSectionColor",
)

/** The item's badge, fading and scaling in (a fade under reduced motion), or its first-parse spinner. */
@Composable
private fun ItemBadge(s: ReportSection, badges: SidebarBadges, modifier: Modifier = Modifier, small: Boolean = false) {
    val reduceMotion = LocalReduceMotion.current
    val badge = badges.badge(s)
    // The last badge stays while it leaves, in the colors it had: a search starting or ending doesn't repaint it.
    var last by remember { mutableStateOf(badge to badges.searching) }
    if (badge != null) last = badge to badges.searching
    Box(modifier) {
        val ring = badges.progress[s]
        if (ring != null && badge == null) {
            val shown by animateFloatAsState(ring, tween(250), label = "sidebarRing")
            CircularProgressIndicator(
                progress = { shown }, modifier = Modifier.size(if (small) 12.dp else 16.dp).testTag(SidebarRingTag),
                strokeWidth = 2.dp, trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
            )
        } else if (s in badges.parsing && badge == null) {
            CircularProgressIndicator(Modifier.size(if (small) 10.dp else 12.dp), strokeWidth = 1.5.dp)
        }
        AnimatedVisibility(
            visible = badge != null,
            enter = if (reduceMotion) fadeIn(tween(BadgeMillis)) else fadeIn(tween(BadgeMillis)) + scaleIn(tween(BadgeMillis), initialScale = 0.6f),
            exit = if (reduceMotion) fadeOut(tween(BadgeMillis)) else fadeOut(tween(BadgeMillis)) + scaleOut(tween(BadgeMillis), targetScale = 0.6f),
        ) {
            val scheme = MaterialTheme.colorScheme
            val (shown, wasSearching) = last
            when (shown) {
                is SectionBadge.Count -> {
                    val crash = crashTypeColors(CrashType.Crash)
                    val (container, content) = when {
                        wasSearching -> scheme.primary to scheme.onPrimary
                        shown.alert -> crash.container to crash.onContainer
                        shown.warn -> warnContainerColor() to onWarnContainerColor()
                        else -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
                    }
                    Surface(shape = styledCorner(999.dp), color = container, contentColor = content) {
                        Text(
                            "${shown.n}", style = MaterialTheme.typography.labelSmall,
                            fontSize = if (small) 9.sp else 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            modifier = Modifier.padding(horizontal = if (small) 4.dp else 7.dp, vertical = if (small) 0.dp else 1.dp),
                        )
                    }
                }
                SectionBadge.Dot -> Box(Modifier.size(8.dp).background(warnColor(), CircleShape))
                null -> Unit
            }
        }
    }
}

/** Lays the content out at least [min] wide, at the start; the parent clips what overflows. */
private fun Modifier.atLeastWidth(min: Dp): Modifier = layout { measurable, constraints ->
    val width = maxOf(constraints.maxWidth, min.roundToPx())
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(0, 0) }
}

/** [alpha] while it fades; no layer once it is opaque. */
private fun Modifier.faded(alpha: Float): Modifier = if (alpha < 1f) graphicsLayer { this.alpha = alpha } else this

/** The list form's narrowest window (below it, the icons). */
private val ListMinWindow = 480.dp

/** A sidebar item's download ring. */
const val SidebarRingTag = "sidebarRing"

/** How long a badge takes to fade and scale in or out. */
private const val BadgeMillis = 150

/** How long the list and icons forms take to cross-fade. */
private const val FormFadeMillis = 150

private val RowHeight = 36.dp
