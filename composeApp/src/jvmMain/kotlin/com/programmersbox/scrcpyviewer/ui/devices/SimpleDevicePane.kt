package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.remote.LinkPath
import androidx.compose.material.icons.filled.Public
import com.programmersbox.scrcpyviewer.adb.isWifi
import com.programmersbox.scrcpyviewer.ui.mirror.mirrorOrigin
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.material.icons.filled.Usb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.styleSunken
import androidx.compose.foundation.background
import com.programmersbox.scrcpyviewer.ui.theme.styledFieldColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Wifi
import com.programmersbox.scrcpyviewer.ui.theme.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LookaheadScope
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.collapseSpring
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.bugreport.BUG_REPORT_SDK_REASON
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.bugReportSdkTooOld
import com.programmersbox.scrcpyviewer.ui.bugreport.TakeBugReportButton
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob
import com.programmersbox.scrcpyviewer.ui.traces.record.RecordTraceButton
import com.programmersbox.scrcpyviewer.ui.traces.record.phoneUnavailableReason
import com.programmersbox.scrcpyviewer.options.OptionCatalog
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.ui.common.DetailBackButton
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import com.programmersbox.scrcpyviewer.ui.common.animateHeight

/**
 * The detail pane's default view: the device's basics, its preset, Mirror and Connect over Wi-Fi (not for an emulator),
 * with a way into every option. Internal for screenshots.
 */
@Composable
internal fun SimpleDevicePane(
    state: DevicesUiState,
    onPreset: (String?) -> Unit,
    onMirror: () -> Unit,
    onConnectWifi: (String) -> Unit,
    onAdvanced: () -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Starts the preset menu open (for screenshots). */
    presetMenuOpen: Boolean = false,
    /** Animates the switch to and from the advanced view; null when there is no switch to animate. */
    motion: ViewSwitchMotion? = null,
    /** An emulator's AVD name once the launcher knows it: the title then, as in its connected row. */
    avdName: String? = null,
    /** Animates the title's change to [avdName] (a crossfade); without it the title changes at once. */
    titleMotion: Boolean = !LocalReduceMotion.current,
    /** The bug report running on this device, if any: its button shows the step. */
    reportJob: BugReportJob? = null,
    /** Take bug report, with the device's serial; null shows no button. */
    onTakeBugReport: ((String) -> Unit)? = null,
    /** The trace recording on this device, if any: its button shows the step. */
    traceJob: TraceRecordJob? = null,
    /** Record trace, with the device's serial (opens the record dialog for it); null shows no button. */
    onRecordTrace: ((String) -> Unit)? = null,
    /** Mirrors over one link of a phone on USB and Wi-Fi (the split Mirror button's menu), by serial. */
    onMirrorOver: (String) -> Unit = {},
    /** Disconnects a Wi-Fi serial (the Wi-Fi button of a phone on both links). */
    onDisconnect: (String) -> Unit = {},
    /** Whether a serial can mirror now: the split button's menu disables a link that cannot. */
    canMirror: (String) -> Boolean = { true },
    /** A link's preset label, by serial: the split button's menu names a remote link's. */
    linkPreset: (String) -> String? = { null },
    /** The Scrcpy Vwr Companion card's state; null shows no card. */
    companion: CompanionCardState? = null,
    companionActions: CompanionActions = CompanionActions(),
) {
    val device = state.devices.firstOrNull { it.serial == state.selectedSerial } ?: return
    Column(modifier.fillMaxSize()) {
        if (onBack != null) DetailBackButton(onBack, Modifier.padding(start = 6.dp, top = 6.dp))
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                // The shared controls and the row's surface escape this fade: they move to the advanced pane instead.
                Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(horizontal = 28.dp, vertical = 32.dp)
                    .simpleContentMotion(motion),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                DeviceHeader(device, linkOf(device.serial, state.devices), avdName, titleMotion)
                PresetSection(state, onPreset, presetMenuOpen, motion)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // On USB and Wi-Fi, Mirror splits: its arrow picks the link (the menu opens under the button's end).
                    val link = linkOf(device.serial, state.devices)
                    var linkMenu by remember { mutableStateOf(false) }
                    Box {
                        MirrorSplitButton(
                            both = link?.multi == true,
                            enabled = state.canMirror,
                            onMirror = onMirror,
                            onArrow = { linkMenu = true },
                            motion = titleMotion,
                            modifier = Modifier.sharedPart(motion, SharedPart.Mirror).mirrorOrigin(device.serial).fillMaxWidth(),
                            height = 52.dp,
                            fill = true,
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(22.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Mirror", style = MaterialTheme.typography.titleMedium)
                        }
                        if (link != null) {
                            Box(Modifier.align(Alignment.BottomEnd)) {
                                MirrorLinkMenu(link, linkMenu, onDismiss = { linkMenu = false }, onMirrorOver = onMirrorOver, canMirror = canMirror, linkPreset = linkPreset)
                            }
                        }
                    }
                    if (onTakeBugReport != null) {
                        TakeBugReportButton(
                            device, reportJob, onClick = { onTakeBugReport(device.serial) },
                            Modifier.fillMaxWidth().height(44.dp), fill = true,
                        )
                        if (reportJob == null && bugReportSdkTooOld(device.info?.sdk)) {
                            Text(
                                BUG_REPORT_SDK_REASON,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (onRecordTrace != null) {
                        RecordTraceButton(
                            device, traceJob, onClick = { onRecordTrace(device.serial) },
                            Modifier.fillMaxWidth().height(44.dp), fill = true,
                        )
                        val reason = phoneUnavailableReason(device)
                        if (traceJob == null && reason != null) {
                            Text(
                                reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    // An emulator has no Wi-Fi to switch to: no button and no hint.
                    val wifi = if (isEmulatorSerial(device.serial)) null else wifiButtonState(device, state)
                    if (wifi != null) OutlinedButton(
                        onClick = { wifi.disconnect?.let(onDisconnect) ?: onConnectWifi(device.serial) },
                        enabled = wifi.enabled,
                        modifier = Modifier.sharedPart(motion, SharedPart.Wifi).fillMaxWidth().height(44.dp),
                    ) {
                        Icon(Icons.Filled.Wifi, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(wifi.label)
                    }
                    wifi?.hint?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (companion != null) {
                    CompanionCard(
                        companion,
                        onInstall = companionActions.onInstall,
                        onSetUp = companionActions.onSetUp,
                        onRetry = companionActions.onSetUp,
                        onTurnOff = companionActions.onTurnOff,
                        onTurnOn = companionActions.onSetUp,
                        onRecheck = companionActions.onRecheck,
                        motion = titleMotion,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                AdvancedLink(onAdvanced, motion)
            }
        }
    }
}

/**
 * The Connect over Wi-Fi button's label, whether it can be pressed, and the line under it in the simple view. On a phone
 * on USB and Wi-Fi it disconnects the Wi-Fi link: [disconnect] is that serial.
 */
internal data class WifiButtonState(val label: String, val enabled: Boolean, val hint: String?, val disconnect: String? = null)

/** The Wi-Fi button for [device]; null for a remote link, which is already off the cable. */
internal fun wifiButtonState(device: Device, state: DevicesUiState): WifiButtonState? {
    val switching = device.serial in state.switching
    val link = linkOf(device.serial, state.devices)
    return when {
        device.remote != null -> null
        !device.isTcp && link?.wifi != null -> WifiButtonState(
            "Disconnect Wi-Fi", enabled = true, hint = "Unplug the cable and this device stays connected over Wi-Fi.",
            disconnect = link.wifi.serial,
        )
        device.isWifi || isOnWifi(device, state.devices) ->
            WifiButtonState("Connected over Wi-Fi", enabled = false, hint = "This device is already on Wi-Fi.")
        switching -> WifiButtonState("Connecting over Wi-Fi…", enabled = false, hint = null)
        device.state != DeviceState.Device -> WifiButtonState("Connect over Wi-Fi", enabled = false, hint = null)
        else -> WifiButtonState(
            "Connect over Wi-Fi", enabled = true, hint = "Keeps this device connected after you unplug the cable.",
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceHeader(device: Device, link: LinkedDevice?, avdName: String?, motion: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(
            Icons.Filled.PhoneAndroid,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(56.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val title = connectedTitle(device, avdName)
            val titleText = @Composable { shown: String ->
                Text(
                    shown,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isEmulatorSerial(device.serial)) {
                // Model or serial, then the AVD's name once matched: a crossfade like its connected row's, the height
                // following.
                Crossfade(
                    title,
                    Modifier.animateHeight(enabled = motion),
                    animationSpec = if (motion) tween(EMULATOR_TITLE_MILLIS) else snap(),
                    label = "emulatorDetailTitle",
                ) { titleText(it) }
            } else {
                titleText(title)
            }
            GlidingFlowRow { glide ->
                val emulator = isEmulatorSerial(device.serial)
                val connection = when {
                    emulator -> "Emulator"
                    link != null && link.multi -> link.links.joinToString(" + ", transform = ::linkName)
                    device.remote != null -> "Remote"
                    device.isTcp -> "Wi-Fi"
                    else -> "USB"
                }
                when (device.state) {
                    DeviceState.Device -> Fact(
                        "Connected · $connection",
                        MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, modifier = glide,
                        motion = motion,
                    )
                    DeviceState.Unauthorized -> Fact("Needs USB debugging approval", contentColor = warnColor(), modifier = glide)
                    DeviceState.Offline -> Fact("Offline", contentColor = MaterialTheme.colorScheme.error, modifier = glide)
                    DeviceState.Other -> Fact(device.rawState, contentColor = MaterialTheme.colorScheme.error, modifier = glide)
                }
                device.info?.let { info ->
                    Fact("Android ${info.androidVersion}", modifier = glide)
                    Fact("SDK ${info.sdk}", modifier = glide)
                }
                if (emulator || link == null) {
                    Fact(device.serial, mono = true, modifier = glide)
                } else {
                    // One fact per link, each growing in or out as its link comes and goes; the Wi-Fi one keeps its
                    // address while it leaves.
                    val usbSerial = remember { arrayOf("") }
                    val wifiSerial = remember { arrayOf("") }
                    val remotePath = remember { arrayOf("Remote") }
                    link.usb?.let { usbSerial[0] = it.serial }
                    link.wifi?.let { wifiSerial[0] = it.serial }
                    link.remote?.remote?.let { info ->
                        remotePath[0] = when (info.path) {
                            LinkPath.Direct -> "Remote · direct"
                            LinkPath.Relay -> "Remote · relay"
                            else -> "Remote"
                        }
                    }
                    // The glide goes on the fact, not on its growing wrapper: its bounds spring would carry a width
                    // shrinking to nothing below zero.
                    LinkFact(link.usb != null, motion, Modifier.semantics { contentDescription = "USB link" }) {
                        Fact(usbSerial[0], mono = true, icon = Icons.Filled.Usb, modifier = glide)
                    }
                    LinkFact(link.wifi != null, motion, Modifier.semantics { contentDescription = "Wi-Fi link" }) {
                        Fact(
                            wifiSerial[0], MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer,
                            mono = true, icon = Icons.Filled.Wifi, modifier = glide,
                        )
                    }
                    LinkFact(link.remote != null, motion, Modifier.semantics { contentDescription = "Remote link" }) {
                        Fact(
                            remotePath[0], MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer,
                            icon = Icons.Filled.Public, modifier = glide,
                        )
                    }
                }
            }
        }
    }
}

/** A link's fact that grows in and out sideways on the layout spring; without [motion] it lands at once. */
@Composable
private fun LinkFact(visible: Boolean, motion: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandHorizontally(if (motion) layoutSpring() else snap()) + fadeIn(if (motion) tween(150) else snap()),
        exit = shrinkHorizontally(if (motion) collapseSpring() else snap()) + fadeOut(if (motion) tween(150) else snap()),
        label = "link fact",
    ) { content() }
}

@Composable
private fun Fact(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    mono: Boolean = false,
    modifier: Modifier = Modifier,
    /** An icon before the text (a link's USB or Wi-Fi). */
    icon: ImageVector? = null,
    /** Crossfades a change of [text]; null or false changes it at once. */
    motion: Boolean = false,
) {
    Surface(color = containerColor, contentColor = contentColor, shape = styledCorner(8.dp), modifier = modifier) {
        Row(
            Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, Modifier.size(13.dp))
            Crossfade(text, animationSpec = if (motion) tween(150) else snap(), label = "fact text") { shown ->
                Text(
                    shown,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = if (mono) FontFamily.Monospace else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetSection(state: DevicesUiState, onPreset: (String?) -> Unit, initiallyOpen: Boolean, motion: ViewSwitchMotion?) {
    var open by remember { mutableStateOf(initiallyOpen) }
    val base = state.presets.firstOrNull { it.id == state.basePresetId }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "PRESET",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Box(Modifier.sharedPart(motion, SharedPart.Preset)) {
            val shape = styledCorner(12.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .presetField(shape)
                    .clickable { open = true }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(state.presetLabel, fontWeight = FontWeight.SemiBold)
                    val description = base?.description?.takeIf { it.isNotBlank() }
                        ?: if (base == null) "Your own options for this device" else null
                    description?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Icon(Icons.Filled.ArrowDropDown, contentDescription = "Choose preset", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                PresetMenuItem("No preset", checked = state.basePresetId == null) { open = false; onPreset(null) }
                state.presets.forEach { preset ->
                    PresetMenuItem(preset.name, checked = state.basePresetId == preset.id) { open = false; onPreset(preset.id) }
                }
            }
        }
        GlidingFlowRow { glide ->
            val flags = flagSummary(state.values)
            if (flags.isEmpty()) FlagChip("no extra options", glide) else flags.forEach { FlagChip(it, glide) }
        }
    }
}

/** The selected options as scrcpy flags (`--max-size=1920`), in catalog order. */
internal fun flagSummary(values: OptionValues): List<String> =
    OptionCatalog.all.filter { it.flag in values.entries }.map { spec ->
        val value = values.entries[spec.flag]
        if (value.isNullOrEmpty()) "--${spec.flag}" else "--${spec.flag}=$value"
    }

/**
 * A wrapping row of chips: when the width changes which line a chip sits on, each chip ([content] gets the modifier
 * to put on it) glides to its new place and the row's height springs, both with [layoutSpring]. Under reduced motion
 * they jump.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun GlidingFlowRow(content: @Composable (glide: Modifier) -> Unit) {
    val reduce = LocalReduceMotion.current
    // The height springs here, outside the lookahead: a size animated by animateBounds can overshoot below zero.
    Box(if (reduce) Modifier else Modifier.animateContentSize(layoutSpring())) {
        LookaheadScope {
            val glide = if (reduce) Modifier else Modifier.animateBounds(this, boundsTransform = { _, _ -> layoutSpring() })
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) { content(glide) }
        }
    }
}

@Composable
private fun FlagChip(text: String, modifier: Modifier = Modifier) {
    val shape = styledCorner(6.dp)
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun AdvancedLink(onAdvanced: () -> Unit, motion: ViewSwitchMotion?) {
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.offset(y = 4.dp)) {
            // The spot the advanced pane grows out of and shrinks back into.
            ViewSwitchContainer(motion, isPane = false, Modifier.matchParentSize())
            TextButton(
                onClick = onAdvanced,
                shape = styledCorner(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Advanced options", fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "  ·  ${OptionCatalog.all.size} options, command line",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        }
    }
}

/** The preset picker's frame: Material's outline, or the style's pressed-in field. */
@Composable
private fun Modifier.presetField(shape: androidx.compose.ui.graphics.Shape): Modifier {
    val scheme = MaterialTheme.colorScheme
    return when (currentStyle) {
        ThemeStyle.Material -> clip(shape).border(1.dp, scheme.outline, shape)
        ThemeStyle.Retro -> background(scheme.surfaceContainerLowest).styleSunken(shape).clip(shape)
        else -> styleSunken(shape).clip(shape).background(styledFieldColors().unfocusedContainerColor)
    }
}
