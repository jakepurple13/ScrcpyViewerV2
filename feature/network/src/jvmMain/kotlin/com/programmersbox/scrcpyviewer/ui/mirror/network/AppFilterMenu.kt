package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.ui.common.SearchField
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.mirror.apps.FixedIntrinsics
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** The groups of the All apps filter's checklist, in this order. */
internal enum class FilterGroup(val title: String) {
    Apps("Apps"),
    System("System and background"),
    Unattributed("Unattributed"),
}

internal fun isUnknownApp(pkg: String) = pkg == UNKNOWN_APP || pkg == UNKNOWN_ANY

internal fun filterGroupOf(a: AppSeen): FilterGroup = when {
    isUnknownApp(a.pkg) -> FilterGroup.Unattributed
    a.system -> FilterGroup.System
    else -> FilterGroup.Apps
}

/**
 * The checklist's groups for [query] (a label or package, any case): every app of [seen] in its order (most traffic
 * first), system apps too. Groups without a match are left out.
 */
internal fun appFilterSections(seen: List<AppSeen>, query: String): List<Pair<FilterGroup, List<AppSeen>>> {
    val q = query.trim()
    val hits = if (q.isEmpty()) seen else seen.filter { it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }
    return FilterGroup.entries.mapNotNull { g -> hits.filter { filterGroupOf(it) == g }.takeIf { it.isNotEmpty() }?.let { g to it } }
}

/** "All apps" while no chip narrows the list, else "3 picked". */
internal fun appFilterSummary(filter: Set<String>): String = if (filter.isEmpty()) "All apps" else "${filter.size} picked"

/** The line under an app's label in the checklist: its package, or what a pseudo-package stands for. */
internal fun appSubtitle(a: AppSeen): String = when {
    a.pkg == UNKNOWN_APP -> "Android didn't say which watched app"
    a.pkg == UNKNOWN_ANY -> "Android didn't say which app"
    a.pkg.startsWith(UID_PREFIX) -> "No package on this uid"
    else -> a.pkg
}

/** [filter] with [pkg] added at the end, or taken out. */
internal fun toggled(filter: Set<String>, pkg: String): Set<String> = if (pkg in filter) filter - pkg else filter + pkg

/** Whether the checklist's box for [pkg] is checked: the empty filter shows every app, so every box is. */
internal fun appChecked(filter: Set<String>, pkg: String): Boolean = filter.isEmpty() || pkg in filter

/**
 * Whether [pkg]'s box is the only one checked, so it can't be unchecked: an empty filter means every app, so
 * unchecking the last box would check them all again. The box stays checked and disabled.
 */
internal fun appCheckLocked(filter: Set<String>, seen: List<AppSeen>, pkg: String): Boolean =
    if (filter.isEmpty()) seen.size == 1 && seen[0].pkg == pkg else filter.size == 1 && pkg in filter

/**
 * The filter after clicking [pkg]'s box. With the empty filter (every app) the click unchecks it: every app [seen]
 * but [pkg]. Otherwise [toggled]. The last checked box stays checked ([appCheckLocked]): the filter is unchanged.
 */
internal fun checklistToggled(filter: Set<String>, seen: List<AppSeen>, pkg: String): Set<String> = when {
    appCheckLocked(filter, seen, pkg) -> filter
    filter.isEmpty() -> seen.mapTo(LinkedHashSet()) { it.pkg }.apply { remove(pkg) }
    else -> toggled(filter, pkg)
}

/** At most this many chips show; the rest fold into a "+N more" chip that opens the checklist. */
internal const val MAX_APP_CHIPS = 6

/** The app colors of the mockup; the last is for traffic of no known app. */
private val AppTintsLight = listOf(0xFF2A7DE1, 0xFFC2410C, 0xFF15803D, 0xFF9333EA, 0xFFBE185D, 0xFF64748B).map(::Color)
private val AppTintsDark = listOf(0xFF7CB4FF, 0xFFFF9A6B, 0xFF6FD99A, 0xFFCFA3FF, 0xFFFF8FC2, 0xFFA7B4C6).map(::Color)

/** Which of [count] tints [pkg] gets: its hash mixed (Fibonacci hashing), so similar package names spread out. */
internal fun appTintIndex(pkg: String, count: Int): Int = ((pkg.hashCode() * -0x61c88647).toUInt() shr 27).toInt() % count

/** A rounded square with the app's initial, tinted by its package; "?" for traffic of no known app. */
@Composable
internal fun AppDot(pkg: String, label: String, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    val p = netPalette()
    val tints = if (p.dark) AppTintsDark else AppTintsLight
    val unknown = isUnknownApp(pkg) || pkg.startsWith(UID_PREFIX)
    val bg = if (unknown) tints.last() else tints[appTintIndex(pkg, tints.size - 1)]
    val fg = if (p.dark) Color(0xFF0E1514) else Color.White
    Box(modifier.size(size).background(bg, RoundedCornerShape(size * 0.3f)), contentAlignment = Alignment.Center) {
        Text(
            if (unknown) "?" else label.firstOrNull()?.uppercase() ?: "?",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = (size.value * 0.5f).sp), fontWeight = FontWeight.Bold, color = fg,
            maxLines = 1, softWrap = false,
        )
    }
}

/**
 * All apps mode's app filter, per view: the Apps button (a badge says All or how many are picked) that opens the
 * checklist ([AppFilterMenu]), then a chip with × per picked app. No chip means every app. Chips fade and scale in
 * and out while the others glide; under reduced motion they snap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppFilterRow(controller: NetworkController, view: NetworkView, motion: Boolean) {
    val seen = controller.appsSeenNow.value
    val byPkg = remember(seen) { seen.associateBy { it.pkg } }
    var open by remember { mutableStateOf(false) }
    val filter = view.appFilter
    fun labelOf(pkg: String) = byPkg[pkg]?.label ?: pkg
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        // The menu sits beside the button, never inside a chip or a bar item.
        Box {
            AppsButton(filter.size, motion) { open = !open }
            AppFilterMenu(open, { open = false }, seen, view, motion)
        }
        val shownChips = filter.take(MAX_APP_CHIPS).toSet()
        AnimatedChips(shownChips, motion) { pkg ->
            AppChip(pkg, labelOf(pkg)) { view.appFilter = filter - pkg }
        }
        val more = filter.size - shownChips.size
        val moreState = remember { MutableTransitionState(false) }
        moreState.targetState = more > 0
        val lastMore = remember { intArrayOf(0) }
        if (more > 0) lastMore[0] = more
        AnimatedVisibility(moreState, enter = chipEnter(motion), exit = chipExit(motion)) {
            Row(
                Modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(role = Role.Button, onClickLabel = "Show every picked app") { open = true }.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("+${lastMore[0]} more", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
            }
        }
    }
}

private fun chipEnter(motion: Boolean): EnterTransition =
    if (motion) fadeIn(tween(200)) + scaleIn(tween(280), initialScale = 0.8f) + expandHorizontally(layoutSpring(), expandFrom = Alignment.Start) else EnterTransition.None

private fun chipExit(motion: Boolean): ExitTransition =
    if (motion) fadeOut(tween(160)) + scaleOut(tween(200), targetScale = 0.8f) + shrinkHorizontally(layoutSpring(), shrinkTowards = Alignment.Start) else ExitTransition.None

/**
 * One [content] per key of [keys], in the order they were first shown; a key that leaves stays until its exit has run.
 * The bookkeeping is a plain holder read during composition only; [pruned] recomposes once an exit is done.
 */
@Composable
private fun AnimatedChips(keys: Set<String>, motion: Boolean, content: @Composable (String) -> Unit) {
    val order = remember { LinkedHashSet<String>() }
    var pruned by remember { mutableIntStateOf(0) }
    pruned.let { } // read: a finished exit recomposes the list
    order.addAll(keys)
    for (k in order.toList()) key(k) {
        val state = remember { MutableTransitionState(false) }
        state.targetState = k in keys
        AnimatedVisibility(state, enter = chipEnter(motion), exit = chipExit(motion)) { content(k) }
        if (state.isIdle && !state.currentState && k !in keys) SideEffect {
            order.remove(k)
            pruned++
        }
    }
}

/** A picked app: its dot, label and ×, which takes it out of the filter. */
@Composable
private fun AppChip(pkg: String, label: String, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(colors.surfaceContainerHighest).padding(start = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AppDot(pkg, label)
        Text(
            label, Modifier.widthIn(max = 180.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontStyle = if (isUnknownApp(pkg)) FontStyle.Italic else FontStyle.Normal,
        )
        Box(
            Modifier.size(24.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onRemove)
                .semantics { contentDescription = "Remove $label" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Close, contentDescription = null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
        }
    }
}

/** "Apps" with a badge: All, or how many apps are picked; the badge pops when the number changes. */
@Composable
private fun AppsButton(picked: Int, motion: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pop = remember { Animatable(1f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(picked) {
        if (first[0]) {
            first[0] = false
            return@LaunchedEffect
        }
        if (!motion) return@LaunchedEffect
        pop.snapTo(1.3f)
        pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
    }
    Row(
        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
            .background(colors.surfaceContainerLowest)
            .clickable(role = Role.DropdownList, onClickLabel = "Choose the apps to show", onClick = onClick)
            .padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Filled.FilterList, contentDescription = null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
        Text("Apps", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
        Text(
            if (picked == 0) "All" else picked.toString(),
            Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                .background(colors.secondaryContainer, RoundedCornerShape(9.dp)).padding(horizontal = 6.dp),
            style = MaterialTheme.typography.labelSmall, color = colors.onSecondaryContainer, maxLines = 1, softWrap = false,
        )
    }
}

private val MENU_WIDTH = 300.dp
private val MENU_LIST_MAX = 380.dp
private val MENU_LIST_MIN = 140.dp

/** What the menu needs around the list: the bar over it, the search and action rows, the window's edges. */
private val MENU_CHROME = 240.dp

/**
 * The checklist of every app with traffic so far, live counts beside each: a search (label or package), Select all
 * (the empty filter: every app, all boxes checked), then the groups of [appFilterSections]. A row toggles its app
 * ([checklistToggled]) and the menu stays open. Rows that stop matching the search fade out, new ones fade in, the rest glide; without [motion] they snap.
 */
@Composable
internal fun AppFilterMenu(open: Boolean, onDismiss: () -> Unit, seen: List<AppSeen>, view: NetworkView, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    LaunchedEffect(open) { if (open) query = "" }
    DropdownMenu(open, onDismiss, Modifier.widthIn(min = MENU_WIDTH)) {
        SearchField(query, { query = it }, "Search apps or packages", Modifier.padding(horizontal = 10.dp, vertical = 6.dp).width(MENU_WIDTH - 20.dp))
        Row(Modifier.width(MENU_WIDTH).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // Every app, including apps whose traffic shows up later: the empty filter, not a frozen set of today's apps.
            // No "None": the empty filter already means every app, so there is no state that shows none.
            TextButton(onClick = { view.appFilter = emptySet() }) { Text("Select all") }
            Spacer(Modifier.weight(1f))
            Text(appFilterSummary(view.appFilter), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1)
        }
        val sections = remember(seen, query) { appFilterSections(seen, query) }
        if (sections.isEmpty()) {
            Text(
                if (seen.isEmpty()) "No traffic yet" else "No app matches",
                Modifier.width(MENU_WIDTH).padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            )
            return@DropdownMenu
        }
        val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        val listMax = (windowHeight - MENU_CHROME).coerceIn(MENU_LIST_MIN, MENU_LIST_MAX)
        val fadeInSpec = if (motion) tween<Float>(150) else null
        val fadeOutSpec = if (motion) tween<Float>(120) else null
        val placementSpec = if (motion) layoutSpring<androidx.compose.ui.unit.IntOffset>() else null
        FixedIntrinsics(MENU_WIDTH, listMax) {
            LazyColumn(Modifier.width(MENU_WIDTH).heightIn(max = listMax)) {
                for ((group, apps) in sections) {
                    item(key = "group:${group.name}", contentType = "header") {
                        Text(
                            group.title.uppercase(), Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec).padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                        )
                    }
                    items(apps, key = { it.pkg }, contentType = { "app" }) { a ->
                        Box(Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec)) {
                            FilterItem(a, appChecked(view.appFilter, a.pkg), !appCheckLocked(view.appFilter, seen, a.pkg), motion) {
                                view.appFilter = checklistToggled(view.appFilter, seen, a.pkg)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterItem(a: AppSeen, checked: Boolean, enabled: Boolean, motion: Boolean, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.width(MENU_WIDTH).padding(horizontal = 6.dp).clip(RoundedCornerShape(8.dp))
            .toggleable(checked, enabled = enabled, role = Role.Checkbox) { onToggle() }.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // The last checked box can't be unchecked: it dims (fading, or snapping under reduced motion).
        val dim by animateFloatAsState(if (enabled) 1f else 0.45f, if (motion) tween(200) else snap())
        Box(Modifier.graphicsLayer { alpha = dim }) { CheckBox(checked, motion) }
        AppDot(a.pkg, a.label)
        Column(Modifier.weight(1f)) {
            Text(
                a.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontStyle = if (isUnknownApp(a.pkg)) FontStyle.Italic else FontStyle.Normal,
            )
            val sub = appSubtitle(a)
            if (sub != a.label) {
                Text(sub, style = NetMono.copy(fontSize = 11.sp), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text("%,d".format(a.count), style = NetMono.copy(fontSize = 11.sp), color = colors.onSurfaceVariant, maxLines = 1, softWrap = false)
    }
}

/** The checklist's box: fills and its check springs in when [checked]; under reduced motion both snap. */
@Composable
private fun CheckBox(checked: Boolean, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (checked) colors.primary else Color.Transparent, if (motion) tween(200) else snap())
    val edge by animateColorAsState(if (checked) colors.primary else colors.outline, if (motion) tween(200) else snap())
    val mark by animateFloatAsState(
        if (checked) 1f else 0f,
        if (motion) spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium) else snap(),
    )
    Box(
        Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(fill).border(2.dp, edge, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(14.dp).graphicsLayer { scaleX = mark; scaleY = mark }, tint = colors.onPrimary)
    }
}
