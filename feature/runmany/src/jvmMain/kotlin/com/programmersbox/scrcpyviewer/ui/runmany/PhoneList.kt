package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.runmany.PhoneStatus
import com.programmersbox.scrcpyviewer.ui.common.SearchField
import com.programmersbox.scrcpyviewer.ui.common.expandFadeIn
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.rememberSelectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.common.shrinkFadeOut
import com.programmersbox.scrcpyviewer.ui.devices.LinkedDevice
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.warnColor

/** The find box and connection chips show only past this many phones; with fewer they would be clutter. */
internal const val FIND_PAST = 8

/** The phone list's groups, in list order: ready phones by connection, then every phone that can't run. */
internal enum class PhoneGroup(val title: String) { Usb("USB"), Wifi("Wi-Fi"), Emulator("Emulators"), NotReady("Not ready") }

internal fun RunManyUiState.groupOf(phone: LinkedDevice): PhoneGroup = when {
    !phone.ready || phone.key in gone -> PhoneGroup.NotReady
    else -> when (phone.connection) {
        Connection.Usb -> PhoneGroup.Usb
        Connection.Wifi -> PhoneGroup.Wifi
        Connection.Emulator -> PhoneGroup.Emulator
    }
}

/** True when [phone] can be picked: connected, ready, and not a picked phone that went away. */
internal fun RunManyUiState.canPick(phone: LinkedDevice): Boolean = phone.ready && phone.key !in gone

/** The phones that can be picked. */
internal val RunManyUiState.readyPhones: List<LinkedDevice> get() = phones.filter { canPick(it) }

/** The status of [key] in the latest run, or null when it is not in it. */
internal fun RunManyUiState.statusOf(key: String): PhoneStatus? = run?.phones?.firstOrNull { it.key == key }?.status

internal fun Connection.label(): String = when (this) {
    Connection.Usb -> "USB"
    Connection.Wifi -> "Wi-Fi"
    Connection.Emulator -> "Emulator"
}

/** "USB · Android 15", or why the phone can't run. */
internal fun RunManyUiState.subtitle(phone: LinkedDevice): String {
    if (phone.key in gone) return "Disconnected"
    val device = phone.primary
    return when (device.state) {
        DeviceState.Device -> {
            val link = if (phone.both) "USB + Wi-Fi" else phone.connection.label()
            device.info?.androidVersion?.let { "$link · Android $it" } ?: link
        }
        DeviceState.Unauthorized -> "Accept the USB debugging prompt on the phone"
        DeviceState.Offline -> "Offline"
        DeviceState.Other -> device.rawState
    }
}

internal fun LinkedDevice.icon(): ImageVector = if (connection == Connection.Emulator) Icons.Filled.Computer else Icons.Filled.PhoneAndroid

/**
 * The phone list column: "Phones N of M" with All / None, a find box and connection chips past [FIND_PAST] phones, and
 * the phones under USB, Wi-Fi, Emulators and Not ready. Rows the find text or chips leave out collapse, and so does a
 * group left empty, so the list never jumps.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhoneList(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, motion: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(colors.surfaceContainerLow)) {
        val ready = state.readyPhones
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Phones", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.width(6.dp))
            BumpText("${state.picks.count { key -> ready.any { it.key == key } }} of ${ready.size}", motion, color = colors.onSurfaceVariant, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            val shownReady = state.shown.filter { state.canPick(it) }
            val all = shownReady.isNotEmpty() && state.picks.containsAll(shownReady.map { it.key })
            val filtered = state.find.isNotBlank() || state.linkFilter.isNotEmpty()
            val label = when {
                all && filtered -> "None shown"
                all -> "None"
                filtered -> "All shown"
                else -> "All"
            }
            TextButton(onClick = { onEvent(RunManyEvent.ToggleAllShown) }, enabled = shownReady.isNotEmpty(), contentPadding = PaddingValues(horizontal = 10.dp)) {
                BumpText(label, motion)
            }
        }
        if (state.phones.size > FIND_PAST) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp)) {
                SearchField(state.find, { onEvent(RunManyEvent.Find(it)) }, "Find a phone or serial", Modifier.fillMaxWidth().height(34.dp))
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Connection.entries.forEach { c ->
                        val count = state.phones.count { it.connection == c }
                        if (count > 0 || c in state.linkFilter) {
                            FilterChip(
                                selected = c in state.linkFilter,
                                onClick = { onEvent(RunManyEvent.ToggleLink(c)) },
                                label = { Text("${c.label()} $count", fontSize = 12.sp) },
                                motion = motion,
                            )
                        }
                    }
                }
            }
        }
        val shown = remember(state.shown) { state.shown.mapTo(HashSet()) { it.key } }
        val grouped = PhoneGroup.entries.map { g -> g to state.phones.filter { state.groupOf(it) == g } }.filter { it.second.isNotEmpty() }
        val highlight = rememberSelectionHighlight()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize().selectionHighlight(highlight, colors.surfaceContainerLowest, RoundedCornerShape(12.dp)),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                for ((group, phones) in grouped) {
                    item(key = "group:${group.name}") {
                        Collapsing(phones.any { it.key in shown }, motion, Modifier.animateItem(fadeInSpec = null, placementSpec = if (motion) layoutSpring() else null, fadeOutSpec = null)) {
                            Text(
                                group.title.uppercase(),
                                Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 4.dp),
                                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    items(phones, key = { it.key }) { phone ->
                        Collapsing(
                            phone.key in shown, motion,
                            Modifier.animateItem(
                                fadeInSpec = if (motion) tween(260) else null,
                                placementSpec = if (motion) layoutSpring() else null,
                                fadeOutSpec = if (motion) tween(200) else null,
                            ),
                        ) {
                            PhoneRow(phone, state, onEvent, motion, Modifier.selectionHighlightTarget(highlight, state.focus == phone.key && state.statusOf(phone.key) != null))
                        }
                    }
                }
            }
            if (state.phones.isNotEmpty() && state.shown.isEmpty()) {
                Text("No phone matches.", Modifier.padding(horizontal = 18.dp, vertical = 12.dp), fontSize = 13.sp, color = colors.onSurfaceVariant)
            } else if (state.phones.isEmpty()) {
                Text("Connect a phone to run on it.", Modifier.padding(horizontal = 18.dp, vertical = 12.dp), fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
        }
    }
}

/** [content] collapsing away (height and fade) while not [visible]; instant without [motion]. */
@Composable
internal fun Collapsing(visible: Boolean, motion: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible, modifier,
        enter = if (motion) expandFadeIn() else EnterTransition.None,
        exit = if (motion) shrinkFadeOut() else ExitTransition.None,
    ) { content() }
}

/**
 * One phone: tick, icon, name, "USB · Android 15" (or why it can't run) and the run status. Clicking a phone of the
 * current run opens its console tab; clicking any other ticks it.
 */
@Composable
private fun PhoneRow(phone: LinkedDevice, state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, motion: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val key = phone.key
    val pickable = state.canPick(phone)
    val status = state.statusOf(key)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).then(modifier).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = pickable || status != null) {
                onEvent(if (status != null) RunManyEvent.Focus(key) else RunManyEvent.TogglePhone(key))
            }
            .alpha(if (pickable) 1f else 0.45f)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SmallCheckbox(key in state.picks, if (pickable) ({ onEvent(RunManyEvent.TogglePhone(key)) }) else null)
        Spacer(Modifier.width(10.dp))
        DeviceBadge(phone, 30.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(deviceTitle(phone.primary), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(state.subtitle(phone), fontSize = 11.5.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        StatusIcon(status, motion)
    }
}

/** A checkbox without Material's 48 dp touch padding, for dense rows. */
@Composable
internal fun SmallCheckbox(checked: Boolean, onChange: (() -> Unit)?) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Checkbox(checked, onChange?.let { { _: Boolean -> it() } }, Modifier.size(20.dp), enabled = onChange != null)
    }
}

/** The phone's icon on a rounded tile. */
@Composable
internal fun DeviceBadge(phone: LinkedDevice, size: Dp) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(size).background(colors.surfaceContainerHigh, RoundedCornerShape(size / 3)), contentAlignment = Alignment.Center) {
        Icon(phone.icon(), contentDescription = null, Modifier.size(size * 0.55f), tint = colors.secondary)
    }
}

private enum class StatusKind { None, Running, Ok, Failed, NonZero }

private fun PhoneStatus?.kind(): StatusKind = when (this) {
    null, PhoneStatus.Waiting, PhoneStatus.Stopped -> StatusKind.None
    is PhoneStatus.Running -> StatusKind.Running
    PhoneStatus.Ok -> StatusKind.Ok
    is PhoneStatus.Failed -> StatusKind.Failed
    is PhoneStatus.ExitNonZero -> StatusKind.NonZero
}

/** The status slot: empty, a spinner, ✓, ✕ or ⚠; a new icon pops in. */
@Composable
private fun StatusIcon(status: PhoneStatus?, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    val warn = warnColor()
    AnimatedContent(
        status.kind(),
        Modifier.size(20.dp),
        transitionSpec = {
            if (motion) {
                (scaleIn(layoutSpring(), initialScale = 0.75f) + fadeIn(tween(160))) togetherWith fadeOut(tween(100))
            } else {
                EnterTransition.None togetherWith ExitTransition.None
            }
        },
        contentAlignment = Alignment.Center,
        label = "phoneStatus",
    ) { kind ->
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            when (kind) {
                StatusKind.None -> Unit
                StatusKind.Running -> CircularProgressIndicator(Modifier.size(12.dp), color = colors.tertiary, strokeWidth = 2.dp)
                StatusKind.Ok -> Icon(Icons.Filled.Check, "OK", Modifier.size(16.dp), tint = colors.primary)
                StatusKind.Failed -> Icon(Icons.Filled.Close, "Failed", Modifier.size(16.dp), tint = colors.error)
                StatusKind.NonZero -> Icon(Icons.Filled.Warning, "Exit code not 0", Modifier.size(16.dp), tint = warn)
            }
        }
    }
}

/** [text] that bumps (slides and fades) when it changes; plain without [motion]. */
@Composable
internal fun BumpText(
    text: String,
    motion: Boolean,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    fontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
) {
    if (!motion) {
        Text(text, modifier, color = color, fontSize = fontSize, fontWeight = fontWeight, maxLines = 1)
        return
    }
    AnimatedContent(
        text, modifier,
        transitionSpec = {
            (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(220))) togetherWith
                (slideOutVertically(tween(160)) { -it / 2 } + fadeOut(tween(160)))
        },
        label = "bump",
    ) { Text(it, color = color, fontSize = fontSize, fontWeight = fontWeight, maxLines = 1) }
}

/**
 * The narrow footer's phones chip: the picked phones' icons stacked, "All phones" / "N phones", and a menu with a find
 * box (past [FIND_PAST] phones), All connected, and every phone with a tick. The menu opens above or below, where it
 * fits, scaling and fading from the chip.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PhonesChip(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val ready = state.readyPhones
    val picked = ready.filter { it.key in state.picks }
    val label = when {
        picked.isNotEmpty() && picked.size == ready.size -> "All phones"
        picked.size == 1 -> "1 phone"
        picked.isNotEmpty() -> "${picked.size} phones"
        else -> "No phones"
    }
    Box(modifier) {
        Surface(onClick = { open = true }, shape = RoundedCornerShape(10.dp), color = colors.surfaceContainerHigh) {
            Row(Modifier.height(32.dp).padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                // Up to three picked phones' icons, each overlapping the one before by 6 dp.
                val stack = picked.take(3).ifEmpty { ready.take(1) }
                if (stack.isNotEmpty()) {
                    Box(Modifier.width(20.dp + 14.dp * stack.lastIndex).height(20.dp)) {
                        stack.forEachIndexed { i, phone ->
                            Box(
                                Modifier.offset(x = 14.dp * i).size(20.dp)
                                    .border(2.dp, colors.surfaceContainerHigh, RoundedCornerShape(7.dp))
                                    .background(colors.surfaceContainerLowest, RoundedCornerShape(7.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(phone.icon(), contentDescription = null, Modifier.size(13.dp), tint = colors.secondary)
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = "Pick phones", Modifier.size(20.dp))
            }
        }
        DropdownMenu(open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
            if (state.phones.size > FIND_PAST) {
                SearchField(state.find, { onEvent(RunManyEvent.Find(it)) }, "Find a phone", Modifier.padding(horizontal = 8.dp, vertical = 4.dp).width(240.dp).height(34.dp))
            }
            val filtered = state.find.isNotBlank()
            val shownReady = state.shown.filter { state.canPick(it) }
            MenuRow(
                checked = shownReady.isNotEmpty() && state.picks.containsAll(shownReady.map { it.key }),
                title = if (filtered) "All shown" else "All connected",
                subtitle = "${ready.size} ready",
                enabled = shownReady.isNotEmpty(),
            ) { onEvent(RunManyEvent.ToggleAllShown) }
            HorizontalDivider(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), color = colors.outlineVariant)
            state.shown.forEach { phone ->
                MenuRow(
                    checked = phone.key in state.picks,
                    title = deviceTitle(phone.primary),
                    subtitle = state.subtitle(phone),
                    enabled = state.canPick(phone),
                ) { onEvent(RunManyEvent.TogglePhone(phone.key)) }
            }
        }
    }
}

@Composable
private fun MenuRow(checked: Boolean, title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.width(260.dp).padding(horizontal = 6.dp).clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SmallCheckbox(checked, if (enabled) onClick else null)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 11.5.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
