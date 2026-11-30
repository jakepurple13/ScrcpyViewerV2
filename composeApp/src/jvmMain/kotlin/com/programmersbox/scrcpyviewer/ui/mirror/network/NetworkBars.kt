package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** The filter chips' names. */
internal fun NetFilter.label(): String = when (this) {
    NetFilter.All -> "All"
    NetFilter.Http -> "HTTP"
    NetFilter.WebSocket -> "WS"
    NetFilter.Errors -> "Errors"
}

/** The HTTPS chip's text and tooltip. */
internal fun HttpsMode.label(): String = when (this) {
    HttpsMode.AllApps -> "HTTPS: all apps"
    HttpsMode.Decrypted -> "HTTPS: decrypted"
    HttpsMode.HostOnly -> "HTTPS: host only"
}

internal fun HttpsMode.tooltip(): String = when (this) {
    HttpsMode.AllApps -> "Rooted phone: the certificate is a system certificate. Every app decrypts unless it pins certificates."
    HttpsMode.Decrypted -> "This debug build trusts user certificates, so its HTTPS decrypts."
    HttpsMode.HostOnly -> "This app doesn’t trust user certificates. Root the phone, or watch a debug build, to see inside HTTPS."
}

/**
 * The bar over the list: the app picker, Watching / Pause, the HTTPS chip (from [COMPACT_BAR_UNDER]), Clear and Save
 * all as HAR. The picker takes what the others leave, up to 280 dp. Under it, the shared-uid note ([SharedUidNote]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CaptureBar(
    controller: NetworkController,
    view: NetworkView,
    width: Dp,
    motion: Boolean,
    onSaveHar: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val compact = width < COMPACT_BAR_UNDER
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.Top) {
            // What doesn't fit beside the picker wraps under it, as in the mockup; Clear and HAR stay at the end.
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                AppPicker(controller, view, motion, Modifier.widthIn(min = PICKER_MIN, max = 280.dp))
                WatchButton(view.paused, compact, motion) { view.paused = !view.paused }
                if (!compact) HttpsChip(controller.httpsMode(view))
            }
            IconButton(onClick = { controller.clear(view) }, Modifier.size(36.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = "Clear list", Modifier.size(18.dp))
            }
            IconButton(onClick = onSaveHar, enabled = view.appRows.isNotEmpty(), modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Download, contentDescription = "Save all as HAR", Modifier.size(18.dp))
            }
            trailing()
        }
        SharedUidNote(controller, view.app, motion)
    }
}

/** The app picker never gets narrower than this; the Watching button wraps under it first. */
private val PICKER_MIN = 140.dp

/** A rounded tile with the app's initial, tinted by its package. */
@Composable
internal fun AppInitial(app: DeviceApp?) {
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

@Composable
private fun SmallChip(text: String, bg: Color, fg: Color) {
    Text(
        text, Modifier.background(bg, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp), color = fg, maxLines = 1, softWrap = false,
    )
}

/**
 * "Choose the app to watch": every installed package, in [PickerGroup] order, filtered by the menu's search field.
 * Each open reads the installed packages again ([NetworkController.loadInstalled]); the list known so far shows meanwhile.
 */
@Composable
private fun AppPicker(controller: NetworkController, view: NetworkView, motion: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val app = view.app
    Box(modifier) {
        Row(
            Modifier.height(36.dp).clip(RoundedCornerShape(10.dp))
                // No app yet: the primary outline draws the eye to the one thing left to do.
                .border(1.dp, animateColorAsState(if (app == null) colors.primary else colors.outlineVariant, tween(200)).value, RoundedCornerShape(10.dp))
                .background(colors.surfaceContainerLowest)
                .clickable(role = Role.DropdownList, onClickLabel = "Choose the app to watch") {
                    open = true
                    controller.loadInstalled()
                }
                .padding(start = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppInitial(app)
            Text(
                app?.label ?: "Pick an app",Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (app?.debuggable == true) SmallChip("DEBUG", colors.tertiaryContainer, colors.onTertiaryContainer)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }, Modifier.widthIn(min = 260.dp).heightIn(max = 440.dp)) {
            var query by remember { mutableStateOf("") }
            SearchField(query, { query = it }, "Search apps", Modifier.padding(horizontal = 10.dp, vertical = 6.dp).width(PICKER_MENU_WIDTH - 20.dp))
            val loading = controller.loadingInstalled || controller.apps() == null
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
            val sections = controller.pickerSections(query)
            if (sections.isEmpty() && !loading) DropdownMenuItem(text = { Text("No app matches") }, onClick = {}, enabled = false)
            // The menu sizes itself by intrinsics, which a lazy list can't answer: FixedIntrinsics answers for it. The
            // bounded height lets it scroll inside the menu's own scrolling column.
            FixedIntrinsics(PICKER_MENU_WIDTH, PICKER_LIST_MAX_HEIGHT) {
                LazyColumn(Modifier.width(PICKER_MENU_WIDTH).heightIn(max = PICKER_LIST_MAX_HEIGHT)) {
                    for (section in sections) {
                        item(key = "group:${section.group.name}", contentType = "header") {
                            Text(
                                section.group.title.uppercase(), Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                            )
                        }
                        items(section.apps, key = { it.packageName }, contentType = { "app" }) { a ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        // A package without a label shows its name once.
                                        if (a.label != a.packageName) {
                                            Text(a.packageName, style = NetMono.copy(fontSize = 11.sp), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                },
                                leadingIcon = { AppInitial(a) },
                                trailingIcon = if (a.packageName == app?.packageName) ({ Icon(Icons.Filled.Check, contentDescription = "Watching") }) else null,
                                onClick = {
                                    open = false
                                    view.app = a
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The picker menu's width: fixed, so it fits a 360 dp window beside the bar's start padding. */
private val PICKER_MENU_WIDTH = 280.dp
private val PICKER_LIST_MAX_HEIGHT = 380.dp

/**
 * Lays out [content] (a lazy list) at most [maxHeight] tall and answers intrinsic queries with [width] and [maxHeight]
 * itself, never asking the list, which can't answer them.
 */
@Composable
private fun FixedIntrinsics(width: Dp, maxHeight: Dp, content: @Composable () -> Unit) {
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

/**
 * "Shares its network ID with N other apps": the phone's VPN routes by uid, so the other packages on [app]'s uid show
 * in its list too. Folds in and out with [layoutSpring].
 */
@Composable
internal fun SharedUidNote(controller: NetworkController, app: DeviceApp?, motion: Boolean) {
    val count = app?.let { controller.sharedUidCount(it.packageName) } ?: 0
    val last = remember { intArrayOf(0) }
    if (count > 0) last[0] = count
    AnimatedVisibility(
        count > 0,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
    ) {
        Text(
            sharedUidText(last[0]), Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun sharedUidText(others: Int): String =
    "Shares its network ID with $others other ${if (others == 1) "app" else "apps"}; their traffic shows too."

/** Watching (a pulsing square: the list is live) or Resume (paused); "Live" when the bar is compact. */
@Composable
private fun WatchButton(paused: Boolean, compact: Boolean, motion: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (paused) colors.primary else colors.errorContainer, if (motion) tween(300) else snap())
    val fg by animateColorAsState(if (paused) colors.onPrimary else colors.onErrorContainer, if (motion) tween(300) else snap())
    Row(
        Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(bg)
            .clickable(role = Role.Button, onClickLabel = if (paused) "Resume this list" else "Pause this list", onClick = onClick)
            .padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnimatedContent(
            paused,
            transitionSpec = {
                if (motion) {
                    (fadeIn(tween(200)) togetherWith fadeOut(tween(120))).using(SizeTransform { _, _ -> layoutSpring() })
                } else {
                    EnterTransition.None togetherWith ExitTransition.None
                }
            },
        ) { isPaused ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isPaused) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(14.dp), tint = fg)
                    Text("Resume", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, softWrap = false)
                } else {
                    val pulse = if (motion) {
                        rememberInfiniteTransition(label = "watching").animateFloat(
                            1f, 0.35f, infiniteRepeatable(tween(600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                        )
                    } else {
                        null
                    }
                    Box(Modifier.size(10.dp).graphicsLayer { alpha = pulse?.value ?: 1f }.background(fg, RoundedCornerShape(2.dp)))
                    Text(if (compact) "Live" else "Watching", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/** "HTTPS: decrypted" and friends, with the mockup's tooltip on hover. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HttpsChip(mode: HttpsMode) {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    val (bg, fg) = when (mode) {
        HttpsMode.AllApps -> p.warnContainer to p.onWarnContainer
        HttpsMode.Decrypted -> colors.tertiaryContainer to colors.onTertiaryContainer
        HttpsMode.HostOnly -> colors.surfaceContainerHighest to colors.onSurfaceVariant
    }
    val bgAnimated by animateColorAsState(bg, tween(300))
    TooltipArea(
        tooltip = {
            Surface(shape = RoundedCornerShape(8.dp), color = colors.inverseSurface) {
                Text(
                    mode.tooltip(), Modifier.widthIn(max = 250.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.inverseOnSurface,
                )
            }
        },
        tooltipPlacement = TooltipPlacement.ComponentRect(anchor = Alignment.BottomStart, alignment = Alignment.BottomEnd, offset = DpOffset(0.dp, 4.dp)),
    ) {
        Row(
            Modifier.background(bgAnimated, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(if (mode == HttpsMode.HostOnly) Icons.Filled.Lock else Icons.Filled.LockOpen, contentDescription = null, Modifier.size(12.dp), tint = fg)
            Text(mode.label(), style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1, softWrap = false)
        }
    }
}

/** The filter field, then the All / HTTP / WS / Errors chips with counts, or (under [FILTER_CHIPS_FROM]) one menu button. */
@Composable
internal fun FilterRow(view: NetworkView, width: Dp, motion: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SearchField(view.query, { view.query = it }, "Filter by URL or method", Modifier.weight(1f))
        if (width >= FILTER_CHIPS_FROM) {
            val counts = view.counts
            for (f in NetFilter.entries) FilterChip(f.label(), counts[f] ?: 0, f == view.filter, motion) { view.filter = f }
        } else {
            FilterMenu(view, motion)
        }
    }
}

@Composable
private fun FilterChip(label: String, count: Int?, selected: Boolean, motion: Boolean, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (selected) colors.secondaryContainer else Color.Transparent, if (motion) tween(200) else snap())
    val border by animateColorAsState(if (selected) Color.Transparent else colors.outlineVariant, if (motion) tween(200) else snap())
    val fg = if (selected) colors.onSecondaryContainer else colors.onSurface
    Row(
        Modifier.height(30.dp).clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1, softWrap = false)
        if (count != null) {
            Text("%,d".format(count), style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), color = fg.copy(alpha = 0.7f), maxLines = 1, softWrap = false)
        }
        trailing?.invoke()
    }
}

@Composable
private fun FilterMenu(view: NetworkView, motion: Boolean) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            view.filter.label(), null, view.filter != NetFilter.All, motion,
            trailing = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null, Modifier.size(16.dp)) },
        ) { open = true }
        DropdownMenu(open, { open = false }) {
            val counts = view.counts
            for (f in NetFilter.entries) {
                DropdownMenuItem(
                    text = { Text(f.label()) },
                    leadingIcon = { Box(Modifier.size(18.dp)) { if (f == view.filter) Icon(Icons.Filled.Check, contentDescription = null) } },
                    trailingIcon = { Text("%,d".format(counts[f] ?: 0), style = MaterialTheme.typography.labelSmall) },
                    onClick = {
                        open = false
                        view.filter = f
                    },
                )
            }
        }
    }
}

/** "Stopped on the phone": the companion's Stop ended capture. Folds in and out with [layoutSpring]. */
@Composable
internal fun StoppedBanner(visible: Boolean, motion: Boolean, onStart: () -> Unit) {
    val p = netPalette()
    AnimatedVisibility(
        visible,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
    ) {
        Row(
            Modifier.fillMaxWidth().background(p.warnContainer).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Stopped on the phone", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = p.onWarnContainer)
                Text("Capture was turned off from the companion app. The requests so far stay here.", style = MaterialTheme.typography.bodySmall, color = p.onWarnContainer)
            }
            TextButton(onClick = onStart) { Text("Start again") }
        }
    }
}

/** The panel's short confirmation ("Copied as cURL", "Saved …"), rising from the bottom edge. */
@Composable
internal fun PanelToast(message: String?, motion: Boolean, modifier: Modifier = Modifier) {
    val last = remember { arrayOf<String?>(null) }
    if (message != null) last[0] = message
    AnimatedVisibility(
        message != null,
        modifier,
        enter = if (motion) slideInVertically(tween(400, easing = EmphasizedDecelerate)) { it * 2 } + fadeIn(tween(200)) else fadeIn(snap()),
        exit = if (motion) slideOutVertically(tween(250)) { it * 2 } + fadeOut(tween(200)) else fadeOut(snap()),
    ) {
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
            Text(
                last[0].orEmpty(), Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.inverseOnSurface,
            )
        }
    }
}
