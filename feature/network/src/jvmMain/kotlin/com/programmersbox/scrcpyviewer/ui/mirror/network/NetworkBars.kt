package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.ui.theme.skinTooltipInk
import com.programmersbox.scrcpyviewer.ui.theme.skinSlotModifier
import com.programmersbox.scrcpyviewer.skins.SkinSlot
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
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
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
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.programmersbox.scrcpyviewer.capture.CompanionMismatch
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandIn
import androidx.compose.animation.shrinkOut
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.programmersbox.scrcpyviewer.agent.AgentLabels
import kotlinx.coroutines.launch
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.SearchField
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.mirror.apps.AppPicker
import com.programmersbox.scrcpyviewer.ui.mirror.apps.PickerNote
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** The kind chips' names. */
internal fun KindChip.label(): String = when (this) {
    KindChip.All -> "All"
    KindChip.Http -> "HTTP"
    KindChip.Ws -> "WS"
    KindChip.Mqtt -> "MQTT"
    KindChip.Dns -> "DNS"
    KindChip.Tcp -> "TCP"
    KindChip.Udp -> "UDP"
    KindChip.Errors -> "Errors"
}

/** The kind menu button's text: All, the one kind picked, or how many. */
internal fun kindsSummary(kinds: Set<KindChip>): String = when {
    KindChip.All in kinds -> "All"
    kinds.size == 1 -> kinds.single().label()
    else -> "${kinds.size} kinds"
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
 * The bar over the list: the app picker (Picked apps only), Watching / Pause, the Picked apps | All apps switch (icons
 * only under [COMPACT_BAR_UNDER]), the "Whole phone" chip (All apps only), the HTTPS chip (from [COMPACT_BAR_UNDER]),
 * Clear and Save all as HAR. The picker takes what the others leave, up to 280 dp. Under it, the shared-uid note
 * ([SharedUidNote]). The picker and the chip fade, scale and glide in and out as the mode changes.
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
    val allApps = controller.mode == CaptureMode.All
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.Top) {
            // What doesn't fit beside the picker wraps under it, as in the mockup; Clear and HAR stay at the end.
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedVisibility(
                    !allApps,
                    Modifier.widthIn(max = 280.dp),
                    enter = if (motion) fadeIn(tween(200)) + expandHorizontally(layoutSpring(), expandFrom = Alignment.Start) else EnterTransition.None,
                    exit = if (motion) fadeOut(tween(120)) + shrinkHorizontally(layoutSpring(), shrinkTowards = Alignment.Start) else ExitTransition.None,
                ) {
                    WatchPicker(controller, view, motion, Modifier.widthIn(min = PICKER_MIN, max = 280.dp))
                }
                WatchButton(view.paused, compact, motion) { view.paused = !view.paused }
                ModeSwitch(controller, view.id, compact)
                AnimatedVisibility(
                    allApps,
                    enter = if (motion) fadeIn(tween(200)) + scaleIn(tween(280), initialScale = 0.8f) + expandHorizontally(layoutSpring(), expandFrom = Alignment.Start) else EnterTransition.None,
                    exit = if (motion) fadeOut(tween(120)) + scaleOut(tween(200), targetScale = 0.8f) + shrinkHorizontally(layoutSpring(), shrinkTowards = Alignment.Start) else ExitTransition.None,
                ) {
                    WholePhoneChip(controller.agentsHoldingAll)
                }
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
        SharedUidNote(controller, if (allApps) null else view.app, motion)
    }
}

/**
 * Picked apps | All apps. All apps asks first ([NetworkController.requestMode]); the switch is off while any question
 * is open, so a second tap can't stack another. Icons only (labels in tooltips) when [compact].
 */
@Composable
private fun ModeSwitch(controller: NetworkController, host: Int, compact: Boolean) {
    AdaptiveSegmentedButtons(
        options = MODE_OPTIONS,
        selected = controller.mode,
        onSelect = { controller.requestMode(it, host) },
        size = if (compact) ControlSize.Icons else ControlSize.Full,
        modifier = Modifier.height(36.dp),
        enabled = controller.confirm == null,
        wholeLabels = true,
    )
}

private val MODE_OPTIONS = listOf(
    SegmentOption(CaptureMode.Picked, "Picked apps", Icons.Filled.Person),
    SegmentOption(CaptureMode.All, "All apps", Icons.Filled.Apps),
)

/**
 * "Whole phone": every app's traffic goes through this computer while All apps is on; "Whole phone · <tool>" while an
 * AI agent ([holders], tool ids) holds it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WholePhoneChip(holders: List<String>) {
    val p = netPalette()
    val colors = MaterialTheme.colorScheme
    TooltipArea(
        tooltip = {
            val skin = skinSlotModifier(SkinSlot.Tooltip, emptySet(), RoundedCornerShape(8.dp), colors.inverseSurface)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (skin != null) Color.Transparent else colors.inverseSurface,
                modifier = skin ?: Modifier,
            ) {
                Text(
                    "Every app on the phone goes through this computer while watching.",
                    Modifier.widthIn(max = 250.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = skinTooltipInk(colors.inverseOnSurface),
                )
            }
        },
        tooltipPlacement = TooltipPlacement.ComponentRect(anchor = Alignment.BottomStart, alignment = Alignment.BottomEnd, offset = DpOffset(0.dp, 4.dp)),
    ) {
        Row(
            Modifier.widthIn(max = WHOLE_PHONE_MAX).background(p.warnContainer, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(Icons.Filled.Warning, contentDescription = null, Modifier.size(12.dp), tint = p.onWarnContainer)
            // Agents' names make it long: it ends in … rather than leave a narrow window.
            Text(
                wholePhoneLabel(holders), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelSmall,
                color = p.onWarnContainer, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}

/** The Whole phone chip's widest: room for "Whole phone · " and one agent's name; longer lists end in …. */
private val WHOLE_PHONE_MAX = 220.dp

/** The app picker never gets narrower than this; the Watching button wraps under it first. */
private val PICKER_MIN = 140.dp

/**
 * "Choose the app to watch": the shared [AppPicker] over every installed package. Each open reads the installed
 * packages again ([NetworkController.loadInstalled]); the list known so far shows meanwhile.
 */
@Composable
private fun WatchPicker(controller: NetworkController, view: NetworkView, motion: Boolean, modifier: Modifier) {
    AppPicker(
        selected = view.app,
        launchable = controller.apps(),
        installed = controller.installed,
        loading = controller.loadingInstalled || controller.apps() == null,
        motion = motion,
        onOpen = controller::loadInstalled,
        onPick = { view.app = it },
        modifier = modifier,
        placeholder = "Pick an app",
        clickLabel = "Choose the app to watch",
        selectedDescription = "Watching",
    )
}

/**
 * "Shares its network ID with N other apps": the phone's VPN routes by uid, so the other packages on [app]'s uid show
 * in its list too. Folds in and out with [layoutSpring] ([PickerNote]).
 */
@Composable
internal fun SharedUidNote(controller: NetworkController, app: DeviceApp?, motion: Boolean) {
    // Worked out again only when the app or the phone's uid map changes, not on every recomposition.
    val pkg = app?.packageName
    val count by remember(controller, pkg) { derivedStateOf { pkg?.let(controller::sharedUidCount) ?: 0 } }
    PickerNote(if (count > 0) sharedUidText(count) else null, motion)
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
            val skin = skinSlotModifier(SkinSlot.Tooltip, emptySet(), RoundedCornerShape(8.dp), colors.inverseSurface)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (skin != null) Color.Transparent else colors.inverseSurface,
                modifier = skin ?: Modifier,
            ) {
                Text(
                    mode.tooltip(), Modifier.widthIn(max = 250.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = skinTooltipInk(colors.inverseOnSurface),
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

/**
 * The filter field and the kind chips with counts (any of them together, or All alone). From [FILTER_CHIPS_FROM] the
 * chips sit beside the field when, as measured, they leave it [SEARCH_MIN]; otherwise on their own scrolling row under
 * it. Narrower, one menu button. The field, the chips and the row's height glide when they switch ([glideOnFlip]);
 * a drag lands at once.
 */
@Composable
internal fun FilterRow(view: NetworkView, width: Dp, motion: Boolean) {
    val padding = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 8.dp)
    if (width < FILTER_CHIPS_FROM) {
        Row(padding, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchField(view.query, { view.query = it }, "Filter by URL or method", Modifier.weight(1f))
            KindMenu(view, motion)
        }
        return
    }
    val flips = remember { LayoutFlips() }
    LookaheadScope {
        Layout(
            content = {
                Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = motion)) {
                    SearchField(view.query, { view.query = it }, "Filter by URL or method", Modifier.fillMaxWidth())
                }
                Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = motion)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { KindChips(view, motion) }
                }
            },
            // The row's own height glides with its children on a flip (clipped meanwhile); a drag lands at once.
            modifier = padding.glideOnFlip(this@LookaheadScope, flips, enabled = motion).clipToBounds(),
            measurePolicy = remember(flips) { SearchAndKindsPolicy(flips) },
        )
    }
}

/** The filter field never gets narrower than this beside the kind chips. */
internal val SEARCH_MIN = 200.dp

/** Whether chips [chips] wide fit beside a field of [SEARCH_MIN] in [available], 6 dp apart. */
internal fun kindChipsInline(available: Dp, chips: Dp): Boolean = chips + 6.dp + SEARCH_MIN <= available

/** [FilterRow]'s field and chips: side by side when [kindChipsInline], else the chips under the field. */
private class SearchAndKindsPolicy(flips: LayoutFlips) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val (field, chips) = measurables
        val gap = 6.dp.roundToPx()
        val width = constraints.maxWidth
        val chipsWidth = chips.maxIntrinsicWidth(Constraints.Infinity)
        val inline = kindChipsInline(width.toDp(), chipsWidth.toDp())
        noteShape(inline)
        return if (inline) {
            val c = chips.measure(Constraints(maxWidth = chipsWidth))
            val f = field.measure(Constraints.fixedWidth(width - chipsWidth - gap))
            val h = maxOf(c.height, f.height)
            layout(width, constraints.constrainHeight(h)) {
                f.place(0, (h - f.height) / 2)
                c.place(width - c.width, (h - c.height) / 2)
            }
        } else {
            val f = field.measure(Constraints.fixedWidth(width))
            val c = chips.measure(Constraints(maxWidth = width))
            // Constrained: while the height glides the row is measured at it, and the chips stay top-placed under the clip.
            layout(width, constraints.constrainHeight(f.height + gap + c.height)) {
                f.place(0, 0)
                c.place(0, f.height + gap)
            }
        }
    }
}

@Composable
private fun KindChips(view: NetworkView, motion: Boolean) {
    val counts = view.kindCounts
    val kinds = view.kinds
    for (k in KindChip.entries) FilterChip(k.label(), counts[k] ?: 0, k in kinds, motion) { view.toggleKind(k) }
}

/**
 * A kind chip: a checkbox to screen readers (several can be on at once), or, with [trailing] (the kinds menu's
 * button), a dropdown.
 */
@Composable
private fun FilterChip(label: String, count: Int?, selected: Boolean, motion: Boolean, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (selected) colors.secondaryContainer else Color.Transparent, if (motion) tween(200) else snap())
    val border by animateColorAsState(if (selected) Color.Transparent else colors.outlineVariant, if (motion) tween(200) else snap())
    val fg = if (selected) colors.onSecondaryContainer else colors.onSurface
    Row(
        Modifier.height(30.dp).clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, border, RoundedCornerShape(8.dp))
            .then(
                if (trailing == null) Modifier.toggleable(selected, role = Role.Checkbox) { onClick() }
                else Modifier.clickable(role = Role.DropdownList, onClick = onClick),
            )
            .padding(horizontal = 9.dp),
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

/** The kind chips as one button: its menu toggles kinds and stays open, All clears the others and closes it. */
@Composable
private fun KindMenu(view: NetworkView, motion: Boolean) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            kindsSummary(view.kinds), null, KindChip.All !in view.kinds, motion,
            trailing = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null, Modifier.size(16.dp)) },
        ) { open = true }
        DropdownMenu(open, { open = false }) {
            val counts = view.kindCounts
            for (k in KindChip.entries) {
                DropdownMenuItem(
                    text = { Text(k.label()) },
                    leadingIcon = { Box(Modifier.size(18.dp)) { if (k in view.kinds) Icon(Icons.Filled.Check, contentDescription = null) } },
                    trailingIcon = { Text("%,d".format(counts[k] ?: 0), style = MaterialTheme.typography.labelSmall) },
                    onClick = {
                        if (k == KindChip.All) open = false
                        view.toggleKind(k)
                    },
                )
            }
        }
    }
}

/** The banner's sentence when the phone's companion is of a newer release than this app. */
internal const val COMPANION_NEWER_TEXT =
    "The capture app on the phone is newer than Scrcpy Vwr. Update Scrcpy Vwr, or reinstall the capture app to match."

/** The banner's sentence when the companion's release can't be compared with this app's. */
internal const val COMPANION_UNMATCHED_TEXT = "The capture app on the phone doesn't match this Scrcpy Vwr. Reinstall it to match."

/**
 * Shown while the phone's companion is of another release ([mismatch]): "Update the companion" (older), "Update
 * Scrcpy Vwr" (newer), or a neutral "Reinstall the capture app" when the versions can't be compared. Reinstall asks
 * first. Folds in and out with [layoutSpring]; the wording cross-fades when it changes while shown.
 */
@Composable
internal fun UpdateCompanionBanner(mismatch: CompanionMismatch?, motion: Boolean, onReinstall: () -> Unit) {
    val p = netPalette()
    // A plain holder (read and written in composition only), kept while the banner folds away so its last words
    // leave with it.
    val last = remember { arrayOf(mismatch ?: CompanionMismatch.Older) }
    if (mismatch != null) last[0] = mismatch
    val shown = last[0]
    AnimatedVisibility(
        mismatch != null,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
    ) {
        Row(
            Modifier.fillMaxWidth().background(p.warnContainer).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedContent(
                shown,
                Modifier.weight(1f),
                transitionSpec = {
                    if (motion) (fadeIn(tween(200)) togetherWith fadeOut(tween(120))).using(SizeTransform { _, _ -> layoutSpring() })
                    else (fadeIn(snap()) togetherWith fadeOut(snap())).using(SizeTransform { _, _ -> snap() })
                },
            ) { m ->
                Column(Modifier.fillMaxWidth()) {
                    val (title, text) = when (m) {
                        CompanionMismatch.Older -> "Update the companion" to "The companion app on the phone is from an older release of Scrcpy Vwr."
                        CompanionMismatch.Newer -> "Update Scrcpy Vwr" to COMPANION_NEWER_TEXT
                        CompanionMismatch.Unknown -> "Reinstall the capture app" to COMPANION_UNMATCHED_TEXT
                    }
                    Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = p.onWarnContainer)
                    Text(text, style = MaterialTheme.typography.bodySmall, color = p.onWarnContainer)
                }
            }
            TextButton(onClick = onReinstall) { Text("Reinstall") }
        }
    }
}

/** The Private DNS note's text; strict Private DNS (a specific provider) can't be read, only seen as a connection. */
internal const val PRIVATE_DNS_NOTE = "Private DNS is set to a specific provider, so lookups show as encrypted connections."

/**
 * A note while the phone's Private DNS is strict ([NetworkController.privateDnsStrict]). Folds in and out with
 * [layoutSpring]; under reduce motion it fades.
 */
@Composable
internal fun PrivateDnsNote(visible: Boolean, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else fadeIn(tween(150)),
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else fadeOut(tween(120)),
    ) {
        Row(
            Modifier.fillMaxWidth().background(colors.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(PRIVATE_DNS_NOTE, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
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

/** The Whole phone chip's words: "Whole phone", or "Whole phone · Claude Code" while agents ([holders]) hold All apps. */
internal fun wholePhoneLabel(holders: List<String>): String =
    if (holders.isEmpty()) "Whole phone" else "Whole phone · " + holders.joinToString(", ") { AgentLabels.label(it) }

/** What the agent banner says: [tool] (an id) is the one named, and Take back takes it back. */
internal data class AgentBannerText(val tool: String, val label: String, val rest: String)

/**
 * The agent banner's words. [recent]: the tools that called in the last minute, latest last; [granted]: the tools holding
 * an Ask me grant on this window. The tool named is the latest recent one that watches something, else any watching
 * tool, else the latest reader, else a granted tool: "<tool> started watching <app>" (its newest app, or every app while
 * it holds All apps), "<tool> is reading captures" or "<tool> can control capture"; then "· N agents reading" (the
 * recent tools; left out when none, or for one reader alone). Null when no tool is recent, watching or granted.
 */
internal fun agentBannerText(
    recent: List<String>,
    granted: List<String>,
    agentApps: Map<String, Set<String>>,
    holdingAll: List<String>,
    appLabel: (String) -> String,
): AgentBannerText? {
    fun watches(t: String) = t in holdingAll || agentApps[t].orEmpty().isNotEmpty()
    val watching = holdingAll + agentApps.filterValues { it.isNotEmpty() }.keys
    val tool = recent.lastOrNull(::watches) ?: watching.lastOrNull() ?: recent.lastOrNull() ?: granted.lastOrNull()
        ?: return null
    val what = when {
        tool in holdingAll -> "started watching every app"
        agentApps[tool].orEmpty().isNotEmpty() -> "started watching ${appLabel(agentApps.getValue(tool).last())}"
        tool in recent -> "is reading captures"
        else -> "can control capture"
    }
    val n = recent.size
    val rest = when {
        n == 0 || (n == 1 && what == "is reading captures") -> what
        n == 1 -> "$what · 1 agent reading"
        else -> "$what · $n agents reading"
    }
    return AgentBannerText(tool, AgentLabels.label(tool), rest)
}

/**
 * The mirror window's agent strip, over its status line, whatever sheet tab shows and with the sheet closed: "<tool>
 * started watching <app> · N agents reading" with Take back. It stays while an AI agent controls this phone (holds an
 * Ask me grant, watches apps or holds All apps) or read or controlled its capture in the last minute
 * ([NetworkController.agentRecent]). Take back ends that tool's grant and its watch list
 * ([NetworkController.takeBackAgent]). Folds in and out with [layoutSpring]; under reduce motion it fades in place.
 */
@Composable
fun AgentWindowBanner(controller: NetworkController) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    AgentBanner(controller, !LocalReduceMotion.current) { tool -> scope.launch { controller.takeBackAgent(tool) } }
}

@Composable
internal fun AgentBanner(controller: NetworkController, motion: Boolean, onTakeBack: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val agentApps by controller.agentApps.collectAsState()
    val text = agentBannerText(controller.agentRecent, controller.agentsGranted, agentApps, controller.agentsHoldingAll, controller::appLabel)
    // Kept while the banner folds away, so it leaves with its words.
    val last = remember { arrayOf<AgentBannerText?>(null) }
    if (text != null) last[0] = text
    AnimatedVisibility(
        text != null,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else fadeIn(tween(150)),
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else fadeOut(tween(120)),
    ) {
        val shown = last[0] ?: return@AnimatedVisibility
        Row(
            Modifier.fillMaxWidth().background(colors.tertiaryContainer).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, Modifier.size(16.dp), tint = colors.onTertiaryContainer)
            Spacer(Modifier.width(10.dp))
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(shown.label) }
                    append(" ")
                    append(shown.rest)
                },
                Modifier.weight(1f).padding(vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = colors.onTertiaryContainer,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            TextButton(onClick = { onTakeBack(shown.tool) }) { Text("Take back") }
        }
    }
}

/** One item of the agent chip row: a tool's "<tool> is watching:" (no [pkg]) or one of its apps. */
private data class AgentChipKey(val tool: String, val pkg: String?)

/**
 * "<tool> is watching: <app> ×" for each AI agent's watch list ([NetworkController.agentApps]); × ([onRemove]) takes
 * that app off the tool's list. The row wraps at narrow widths; chips fade and grow in and out, the row's height
 * following them (not a window drag, which it follows at once). Under reduce motion they fade.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentChips(controller: NetworkController, width: Dp, motion: Boolean, onRemove: (tool: String, pkg: String) -> Unit) {
    val agentApps by controller.agentApps.collectAsState()
    val keys = agentApps.flatMap { (tool, apps) ->
        if (apps.isEmpty()) emptyList() else listOf(AgentChipKey(tool, null)) + apps.map { AgentChipKey(tool, it) }
    }
    val items = rememberLeaving(keys)
    val dragging = resizing(width)
    AnimatedVisibility(
        keys.isNotEmpty(),
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else fadeIn(tween(150)),
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else fadeOut(tween(120)),
    ) {
        FlowRow(
            Modifier.fillMaxWidth()
                .then(if (motion && !dragging) Modifier.animateContentSize(layoutSpring()) else Modifier)
                .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            for ((key, state) in items) {
                androidx.compose.runtime.key(key) {
                    AnimatedVisibility(
                        state,
                        enter = if (motion) fadeIn(tween(200)) + expandIn(layoutSpring(), expandFrom = Alignment.CenterStart) else fadeIn(tween(150)),
                        exit = if (motion) fadeOut(tween(120)) + shrinkOut(layoutSpring(), shrinkTowards = Alignment.CenterStart) else fadeOut(tween(120)),
                    ) {
                        val label = AgentLabels.label(key.tool)
                        if (key.pkg == null) {
                            Text(
                                "$label is watching:", Modifier.padding(vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, softWrap = false,
                            )
                        } else {
                            AgentAppChip(label, controller.appLabel(key.pkg)) { onRemove(key.tool, key.pkg) }
                        }
                    }
                }
            }
        }
    }
}

/** One app an agent watches, with × to stop it. */
@Composable
private fun AgentAppChip(tool: String, app: String, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.height(28.dp).background(colors.tertiaryContainer, RoundedCornerShape(8.dp)).padding(start = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            app, Modifier.widthIn(max = 220.dp), style = MaterialTheme.typography.labelMedium, color = colors.onTertiaryContainer,
            maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        IconButton(onClick = onRemove, Modifier.size(24.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Stop $tool watching $app", Modifier.size(14.dp), tint = colors.onTertiaryContainer)
        }
    }
}

/**
 * [current] plus the items that just left it, each with its visibility: a new item grows in (an item there on the
 * first composition starts shown), a removed one stays, hidden, until its exit animation ends. Order: [current]'s,
 * a leaving item keeping its place.
 */
@Composable
private fun <K> rememberLeaving(current: List<K>): List<Pair<K, MutableTransitionState<Boolean>>> {
    val states = remember { HashMap<K, MutableTransitionState<Boolean>>() }
    val order = remember { mutableListOf<K>() }
    val first = remember { booleanArrayOf(true) }
    // Reading currentState here recomposes once an exit ends, dropping the item then.
    order.removeAll { k ->
        val st = states.getValue(k)
        (k !in current && !st.currentState && !st.targetState && st.isIdle).also { gone -> if (gone) states.remove(k) }
    }
    current.forEachIndexed { i, k ->
        if (k !in states) {
            states[k] = MutableTransitionState(first[0]).apply { targetState = true }
            val after = if (i == 0) -1 else order.indexOf(current[i - 1])
            order.add(after + 1, k)
        }
    }
    first[0] = false
    val shown = order.map { it to states.getValue(it) }
    SideEffect {
        for ((k, st) in shown) st.targetState = k in current
    }
    return shown
}
