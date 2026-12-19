package com.programmersbox.scrcpyviewer.ui.mirror.apps

import com.programmersbox.scrcpyviewer.ui.theme.skinTooltipInk
import com.programmersbox.scrcpyviewer.ui.theme.skinSlotModifier
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.capture.InstalledPackage
import com.programmersbox.scrcpyviewer.ui.common.SearchField
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

/** The app pickers' groups, in the order they show them. */
enum class PickerGroup(val title: String) {
    Debug("Debug builds"),

    /** Launchable user apps. */
    Apps("Apps"),

    /** Launchable system apps. */
    System("System apps"),

    /** Installed packages the Apps tab doesn't list: services, providers, overlays, the `android` package. */
    Background("Background and system services"),
}

data class PickerSection(val group: PickerGroup, val apps: List<DeviceApp>)

/**
 * The picker's non-empty sections: [launchable] (the Apps tab's list, with labels and flags) plus every other
 * [installed] package, labelled by its package name. A debug build (either list says so) goes under
 * [PickerGroup.Debug], launchable or not; other unlisted packages under [PickerGroup.Background]. The companion is
 * never listed. [query] (trimmed, any case) keeps apps whose label or package contains it. Each section is sorted by
 * label.
 *
 * Before the Apps tab has listed its apps ([launchable] null), launchability is unknown: user packages go under
 * [PickerGroup.Apps] and system ones under [PickerGroup.System]. Without [installed], only [launchable] shows.
 */
fun pickerSections(launchable: List<DeviceApp>?, installed: List<InstalledPackage>?, query: String): List<PickerSection> {
    val known = launchable.orEmpty().associateBy { it.packageName }
    val debugBuilds = installed.orEmpty().filter { it.debuggable }.mapTo(HashSet()) { it.name }
    val entries = buildList {
        launchable.orEmpty().forEach { listed ->
            val app = if (!listed.debuggable && listed.packageName in debugBuilds) listed.copy(debuggable = true) else listed
            val group = when {
                app.debuggable -> PickerGroup.Debug
                app.system -> PickerGroup.System
                else -> PickerGroup.Apps
            }
            add(group to app)
        }
        installed.orEmpty().filter { it.name !in known }.forEach { p ->
            val group = when {
                p.debuggable -> PickerGroup.Debug
                launchable != null -> PickerGroup.Background
                p.system -> PickerGroup.System
                else -> PickerGroup.Apps
            }
            add(group to DeviceApp(p.name, p.name, p.system, null, null, debuggable = p.debuggable))
        }
    }
    val q = query.trim()
    val order = compareBy(String.CASE_INSENSITIVE_ORDER) { a: DeviceApp -> a.label }.thenBy { it.packageName }
    return entries
        .filter { (_, a) -> a.packageName != COMPANION_PACKAGE }
        .filter { (_, a) -> q.isEmpty() || a.label.contains(q, ignoreCase = true) || a.packageName.contains(q, ignoreCase = true) }
        .groupBy({ it.first }, { it.second })
        .toSortedMap()
        .map { (group, apps) -> PickerSection(group, apps.distinctBy { it.packageName }.sortedWith(order)) }
}

/** A rounded tile with the app's initial, tinted by its package. */
@Composable
fun AppInitial(app: DeviceApp?) {
    val colors = MaterialTheme.colorScheme
    val pairs = listOf(
        colors.primaryContainer to colors.onPrimaryContainer,
        colors.secondaryContainer to colors.onSecondaryContainer,
        colors.tertiaryContainer to colors.onTertiaryContainer,
    )
    val (bg, fg) = pairs[Math.floorMod(app?.packageName.hashCode(), pairs.size)]
    Box(Modifier.size(24.dp).background(bg, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
        Text(app?.label?.firstOrNull()?.uppercase() ?: "?", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

/** A small word on a tinted background: DEBUG, ROOT. */
@Composable
fun PickerChip(text: String, bg: Color, fg: Color) {
    Text(
        text, Modifier.background(bg, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp), color = fg, maxLines = 1, softWrap = false,
    )
}

/** The DEBUG chip, in the tertiary container colors. */
@Composable
fun DebugChip() {
    val colors = MaterialTheme.colorScheme
    PickerChip("DEBUG", colors.tertiaryContainer, colors.onTertiaryContainer)
}

private val PickerMono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp)

/**
 * A field showing [selected] that opens a menu of every installed package: [launchable] (the Apps tab's list) merged
 * with [installed], in [PickerGroup] order, filtered by the menu's search field ([query], cleared on each open).
 * Opening calls [onOpen] (to read the packages again); [loading] shows a spinner row meanwhile.
 *
 * Per row, [disabledReason] non-null disables it (shown, greyed, with the reason as its tooltip and state
 * description), and [badge] adds a trailing badge. While searching, rows and headers that stop matching fade out,
 * new ones fade in, and the rest glide to their places ([layoutSpring]); without [motion] they snap.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppPicker(
    selected: DeviceApp?,
    launchable: List<DeviceApp>?,
    installed: List<InstalledPackage>?,
    loading: Boolean,
    motion: Boolean,
    onOpen: () -> Unit,
    onPick: (DeviceApp) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Pick an app",
    clickLabel: String = "Choose an app",
    selectedDescription: String = "Selected",
    query: MutableState<String> = remember { mutableStateOf("") },
    disabledReason: (DeviceApp) -> String? = { null },
    badge: (@Composable (DeviceApp) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.height(36.dp).clip(RoundedCornerShape(10.dp))
                // No app yet: the primary outline draws the eye to the one thing left to do.
                .border(1.dp, animateColorAsState(if (selected == null) colors.primary else colors.outlineVariant, tween(200)).value, RoundedCornerShape(10.dp))
                .background(colors.surfaceContainerLowest)
                .clickable(role = Role.DropdownList, onClickLabel = clickLabel) {
                    query.value = ""
                    open = true
                    onOpen()
                }
                .padding(start = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppInitial(selected)
            Text(
                selected?.label ?: placeholder, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (selected?.debuggable == true) DebugChip()
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }, Modifier.widthIn(min = 260.dp).heightIn(max = 440.dp)) {
            SearchField(query.value, { query.value = it }, "Search apps", Modifier.padding(horizontal = 10.dp, vertical = 6.dp).width(PICKER_MENU_WIDTH - 20.dp))
            AnimatedVisibility(
                loading,
                enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
                exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
            ) {
                Row(
                    Modifier.width(PICKER_MENU_WIDTH).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text("Loading every installed app…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val q = query.value
            val sections = remember(q, launchable, installed) { pickerSections(launchable, installed, q) }
            if (sections.isEmpty() && !loading) DropdownMenuItem(text = { Text("No app matches") }, onClick = {}, enabled = false)
            // A short window leaves the list less room, so the menu never runs off its bottom edge.
            val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
            val listMax = (windowHeight - PICKER_CHROME_HEIGHT).coerceIn(PICKER_LIST_MIN_HEIGHT, PICKER_LIST_MAX_HEIGHT)
            // Searching: rows that stop matching fade out, new ones fade in, the rest glide. Without motion, all snap.
            val fadeInSpec = if (motion) tween<Float>(150) else null
            val fadeOutSpec = if (motion) tween<Float>(120) else null
            val placementSpec = if (motion) layoutSpring<androidx.compose.ui.unit.IntOffset>() else null
            // The menu sizes itself by intrinsics, which a lazy list can't answer: FixedIntrinsics answers for it. The
            // bounded height lets it scroll inside the menu's own scrolling column.
            FixedIntrinsics(PICKER_MENU_WIDTH, listMax) {
                LazyColumn(Modifier.width(PICKER_MENU_WIDTH).heightIn(max = listMax)) {
                    for (section in sections) {
                        item(key = "group:${section.group.name}", contentType = "header") {
                            Text(
                                section.group.title.uppercase(),
                                Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec).padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                            )
                        }
                        items(section.apps, key = { it.packageName }, contentType = { "app" }) { a ->
                            val reason = disabledReason(a)
                            Box(Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec)) {
                                if (reason == null) {
                                    PickerRow(a, a.packageName == selected?.packageName, selectedDescription, null, badge) {
                                        open = false
                                        onPick(a)
                                    }
                                } else {
                                    TooltipArea(
                                        tooltip = {
                                            val skin = skinSlotModifier(SkinSlot.Tooltip, emptySet(), RoundedCornerShape(8.dp), colors.inverseSurface)
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (skin != null) Color.Transparent else colors.inverseSurface,
                                                modifier = skin ?: Modifier,
                                            ) {
                                                Text(
                                                    reason, Modifier.widthIn(max = 250.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                                                    style = MaterialTheme.typography.bodySmall, color = skinTooltipInk(colors.inverseOnSurface),
                                                )
                                            }
                                        },
                                        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 16.dp)),
                                    ) {
                                        PickerRow(a, a.packageName == selected?.packageName, selectedDescription, reason, badge) {}
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One app in the menu: its initial, label and package (once when they match), then its badge and the check. */
@Composable
private fun PickerRow(
    a: DeviceApp,
    isSelected: Boolean,
    selectedDescription: String,
    disabledReason: String?,
    badge: (@Composable (DeviceApp) -> Unit)?,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val check: (@Composable () -> Unit)? = if (isSelected) ({ Icon(Icons.Filled.Check, contentDescription = selectedDescription) }) else null
    DropdownMenuItem(
        text = {
            Column {
                Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // A package without a label shows its name once.
                if (a.label != a.packageName) {
                    Text(a.packageName, style = PickerMono, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        leadingIcon = { AppInitial(a) },
        trailingIcon = if (badge == null) {
            check
        } else {
            {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    badge(a)
                    check?.invoke()
                }
            }
        },
        enabled = disabledReason == null,
        modifier = if (disabledReason != null) Modifier.semantics { stateDescription = disabledReason } else Modifier,
        onClick = onClick,
    )
}

/**
 * A line of text under a picker ([text] null hides it), as the Network tab's shared-uid note. Folds in and out with
 * [layoutSpring]; without [motion] it snaps.
 */
@Composable
fun PickerNote(text: String?, motion: Boolean, modifier: Modifier = Modifier) {
    val last = remember { arrayOf<String?>(null) }
    if (text != null) last[0] = text
    AnimatedVisibility(
        text != null,
        modifier,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
    ) {
        Text(
            last[0].orEmpty(), Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The picker menu's width: fixed, so it fits a 360 dp window beside a bar's start padding. */
private val PICKER_MENU_WIDTH = 280.dp
private val PICKER_LIST_MAX_HEIGHT = 380.dp
private val PICKER_LIST_MIN_HEIGHT = 160.dp

/** What the menu needs around the list: the field over the menu, the search and loading rows, the window's edges. */
private val PICKER_CHROME_HEIGHT = 200.dp

/**
 * Lays out [content] (a lazy list) at most [maxHeight] tall and answers intrinsic queries with [width] and [maxHeight]
 * itself, never asking the list, which can't answer them.
 */
@Composable
fun FixedIntrinsics(width: Dp, maxHeight: Dp, content: @Composable () -> Unit) {
    Layout(
        content,
        measurePolicy = object : MeasurePolicy {
            override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
                val bounded = constraints.copy(maxHeight = minOf(constraints.maxHeight, maxHeight.roundToPx()))
                val placeables = measurables.map { it.measure(bounded) }
                val w = placeables.maxOfOrNull { it.width } ?: constraints.minWidth
                val h = placeables.maxOfOrNull { it.height } ?: constraints.minHeight
                return layout(w, h) { placeables.forEach { it.place(0, 0) } }
            }

            override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = width.roundToPx()
            override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = width.roundToPx()
            override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = 0
            override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = maxHeight.roundToPx()
        },
    )
}
