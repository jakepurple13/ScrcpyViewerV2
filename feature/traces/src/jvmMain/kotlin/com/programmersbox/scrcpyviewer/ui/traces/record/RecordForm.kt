package com.programmersbox.scrcpyviewer.ui.traces.record

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PhoneAndroid
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.traces.record.TraceBufferSizesMb
import com.programmersbox.scrcpyviewer.traces.record.TraceLength
import com.programmersbox.scrcpyviewer.traces.record.TracePreset
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.traces.record.buildTraceConfig
import com.programmersbox.scrcpyviewer.traces.record.tabsFedBy
import com.programmersbox.scrcpyviewer.traces.record.unavailableReason
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReflowGrid
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.CopyButton
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.ui.mirror.apps.AppPicker
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlin.math.roundToInt

const val RecordTitle = "Record a trace"
const val RecordText = "Record"
const val AdvancedText = "Advanced: data sources and buffer"
const val ColdStartText = "Stop the app first, then start it with the trace running (cold start)"
const val ColdStartNeedsAppText = "Pick an app to focus on first"
const val TurnOnTracingText = "Turn on tracing on this phone"
const val Android9NoteText =
    "Android 9 can have its trace service turned off. Scrcpy Vwr turns it on before recording " +
        "(setprop persist.traced.enable 1). It stays on."
const val YoullGetTitle = "You'll get these tabs"
const val PerfettoConfigTitle = "Perfetto config"
const val NoPhoneText = "No phone connected"
const val UnknownAndroidText = "Android version unknown"

/** Test tag of the Length chip row. */
const val LengthChipsTag = "record-length"
const val SavedToText = "Saved to ~/Downloads/Scrcpy Vwr/Traces/"

/** State description of a "You'll get" chip whose tab gets data from the ticked sources. */
const val TabLit = "Gets data"

/** State description of a "You'll get" chip whose tab gets nothing from the ticked sources. */
const val TabDimmed = "No data from these sources"

/** Test tag of the cold start option's expanding box. */
const val ColdStartTag = "record-cold-start"

/** The viewer's tabs, in its order: what "You'll get these tabs" lists. */
val RecordTabs = listOf("Overview", "Timeline", "Frames", "CPU", "Memory", "Power", "Processes", "Logcat", "Binder", "Slices", "SQL", "Trace info")

/** A preset card's second line. */
internal val TracePreset.blurb: String
    get() = when (this) {
        TracePreset.General -> "CPU, threads, app slices"
        TracePreset.AppStartup -> "Cold start of one app"
        TracePreset.Scrolling -> "Jank, dropped frames"
        TracePreset.Battery -> "Drain, wakelocks, rails"
        TracePreset.Memory -> "RSS, kills, heap"
        TracePreset.Custom -> "Pick sources below"
    }

internal val TraceSource.label: String
    get() = when (this) {
        TraceSource.Scheduling -> "Scheduling and thread states"
        TraceSource.CpuFrequency -> "CPU frequency and idle"
        TraceSource.AppTracing -> "App tracing"
        TraceSource.FrameTimeline -> "Frame timeline"
        TraceSource.Logcat -> "Logcat"
        TraceSource.MemoryCounters -> "Process and memory counters"
        TraceSource.BatteryCounters -> "Battery counters"
        TraceSource.PowerRails -> "Power rails"
        TraceSource.JavaHeapDump -> "Java heap dump at the end"
        TraceSource.NativeHeap -> "Native heap sampling"
    }

internal val TraceSource.detail: String
    get() = when (this) {
        TraceSource.Scheduling -> "Who ran on each CPU and why threads waited"
        TraceSource.CpuFrequency -> "Clock speeds per cluster"
        TraceSource.AppTracing -> "Slices from gfx, view, input, am, wm, dalvik, binder_driver, sched, freq"
        TraceSource.FrameTimeline -> "Expected and actual frames, jank types (Android 12+)"
        TraceSource.Logcat -> "Log lines recorded with the trace"
        TraceSource.MemoryCounters -> "RSS, swap, low-memory kills, GC"
        TraceSource.BatteryCounters -> "Level, current, wakelocks"
        TraceSource.PowerRails -> "Energy per subsystem (phones with power rails, such as Pixels)"
        TraceSource.JavaHeapDump -> "Every object, for leaks (debuggable apps; needs an app to focus on)"
        TraceSource.NativeHeap -> "Allocation call stacks (profileable apps; needs an app to focus on)"
    }

/** The phone's SDK for the config and the checklist; a phone that hasn't said is taken as current. */
internal fun sdkOf(device: Device?): Int = device?.info?.sdk ?: Int.MAX_VALUE

/** The ticked sources the phone will record: those it supports, and the heap ones only with an app. */
internal fun recordedSources(options: TraceRecordOptions, sdk: Int): Set<TraceSource> =
    options.sources.filter { it.unavailableReason(sdk) == null }
        .filter { options.app != null || (it != TraceSource.JavaHeapDump && it != TraceSource.NativeHeap) }
        .toSet()

/** The phone's apps for the app picker: null until listed, with [loading] while they are read. */
internal class PickerApps(val apps: List<DeviceApp>?, val loading: Boolean, val load: () -> Unit)

/**
 * The record dialog's form: the choices on one side and what they give (tabs, config) on the other, side by side
 * from [SideBySideMin] of content width and stacked under it, gliding between the two ([glideOnFlip]).
 */
@Composable
internal fun RecordForm(form: RecordFormState, options: TraceRecordOptions, phones: List<Device>, phone: Device?, enableTraced: Boolean, apps: PickerApps) {
    val reduce = LocalReduceMotion.current
    val sdk = sdkOf(phone)
    val flips = remember { LayoutFlips() }
    val presetFlips = remember { LayoutFlips() }
    LookaheadScope {
        val scope = this
        Layout(
            content = {
                Column(Modifier.glideOnFlip(scope, flips, enabled = !reduce), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Field("Phone") {
                        PhoneField(phones, phone, form::pickPhone)
                        // A phone that hasn't said its Android version is taken as current; say so.
                        Expand(phone != null && phone.info == null) {
                            Text(UnknownAndroidText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Expand(phone?.info?.sdk == 28) { Android9Note(enableTraced, form::setEnableTraced) }
                    Field("What are you looking into?") {
                        scope.ReflowGrid(
                            count = TracePreset.entries.size,
                            flips = presetFlips,
                            columnsOf = ::presetColumns,
                            shapeOf = ::presetColumns,
                            modifier = Modifier.fillMaxWidth(),
                            gap = 8.dp,
                        ) { i, m ->
                            val p = TracePreset.entries[i]
                            PresetCard(p, p == options.preset, { form.pickPreset(p) }, m)
                        }
                    }
                    Field("App to focus on (optional)") { AppField(options.app, apps, !reduce, form::pickApp) }
                    Expand(options.preset == TracePreset.AppStartup, Modifier.testTag(ColdStartTag)) {
                        CheckRow(
                            ColdStartText,
                            detail = if (options.app == null) ColdStartNeedsAppText else null,
                            checked = options.coldStart && options.app != null,
                            enabled = options.app != null,
                            onChange = form::setColdStart,
                        )
                    }
                    Field("Length") { LengthChips(options.length, form::setLength) }
                    Advanced(options, sdk, form)
                }
                Column(Modifier.glideOnFlip(scope, flips, enabled = !reduce), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    val fed = remember(options, sdk) { tabsFedBy(recordedSources(options, sdk)) }
                    val config = remember(options, sdk) { buildTraceConfig(options, sdk) }
                    YoullGet(fed)
                    ConfigBox(config)
                }
            },
            modifier = Modifier.fillMaxWidth().glideOnFlip(scope, flips, enabled = !reduce),
            measurePolicy = remember(flips) { FormSidePolicy(flips) },
        )
    }
}

/** Content width from which the form and its side sit side by side. */
internal val SideBySideMin = 600.dp
private val ColumnGap = 24.dp

/** Three preset cards a row from 420 dp of form width, else two. */
private fun presetColumns(widthPx: Int, density: Float): Int = if (widthPx / density >= 420f) 3 else 2

/** The form (1.45 shares) beside its side (1 share), or the side under the form. */
private class FormSidePolicy(flips: LayoutFlips) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val width = constraints.maxWidth
        val stacked = width < SideBySideMin.roundToPx()
        noteShape(stacked)
        val gap = ColumnGap.roundToPx()
        val (form, side) = measurables
        return if (stacked) {
            val f = form.measure(Constraints(minWidth = width, maxWidth = width))
            val s = side.measure(Constraints(minWidth = width, maxWidth = width))
            layout(width, f.height + gap + s.height) {
                f.place(0, 0)
                s.place(0, f.height + gap)
            }
        } else {
            val formWidth = ((width - gap) * 1.45f / 2.45f).roundToInt()
            val sideWidth = (width - gap - formWidth).coerceAtLeast(0)
            val f = form.measure(Constraints(minWidth = formWidth, maxWidth = formWidth))
            val s = side.measure(Constraints(minWidth = sideWidth, maxWidth = sideWidth))
            layout(width, maxOf(f.height, s.height)) {
                f.place(0, 0)
                s.place(formWidth + gap, 0)
            }
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Field(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FieldLabel(label)
        content()
    }
}

/**
 * The lengths as single-choice chips that wrap onto more rows when the form is narrow (following a window drag at once).
 * The picked chip's fill fades and its check grows in (the shared [FilterChip]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LengthChips(length: TraceLength, onPick: (TraceLength) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().testTag(LengthChipsTag).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (l in TraceLength.entries) {
            FilterChip(
                selected = l == length,
                onClick = { onPick(l) },
                label = { Text(l.label, maxLines = 1, softWrap = false) },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
        }
    }
}

/**
 * [content] shown while [visible]: its height (its width when [horizontal]) and opacity follow [layoutFraction] (the layout spring; at once under
 * reduce motion), clipped, never below 0. Gone from the composition once hidden and settled.
 */
@Composable
internal fun Expand(visible: Boolean, modifier: Modifier = Modifier, horizontal: Boolean = false, content: @Composable () -> Unit) {
    val reduce = LocalReduceMotion.current
    val shown by layoutFraction(visible, glide = !reduce)
    if (!visible && shown <= 0f) return
    Box(
        modifier
            .layout { measurable, constraints ->
                val p = measurable.measure(if (horizontal) constraints.copy(minWidth = 0) else constraints.copy(minHeight = 0))
                val f = shown.coerceIn(0f, 1f)
                fun part(px: Int) = (px * f).roundToInt().coerceAtLeast(0)
                if (horizontal) layout(part(p.width), p.height) { p.place(0, 0) } else layout(p.width, part(p.height)) { p.place(0, 0) }
            }
            .clipToBounds()
            .graphicsLayer { alpha = shown.coerceIn(0f, 1f) },
    ) { content() }
}

/** The phone menu: every connected phone; one too old to record is listed, greyed, with its reason. */
@Composable
private fun PhoneField(phones: List<Device>, phone: Device?, onPick: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(8.dp))
                .border(1.dp, colors.outline, RoundedCornerShape(8.dp))
                .clickable(enabled = phones.isNotEmpty(), role = Role.DropdownList, onClickLabel = "Choose a phone") { open = true }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.PhoneAndroid, contentDescription = null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            Text(
                phone?.let(::phoneLine) ?: NoPhoneText, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                color = if (phone == null) colors.onSurfaceVariant else colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            for (d in phones) {
                val reason = phoneUnavailableReason(d)
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(phoneLine(d), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val hint = reason ?: UnknownAndroidText.takeIf { d.info == null }
                            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    onClick = {
                        open = false
                        onPick(d.serial)
                    },
                    enabled = reason == null,
                    trailingIcon = if (d.serial == phone?.serial) ({ Icon(Icons.Filled.Check, contentDescription = "Picked") }) else null,
                )
            }
        }
    }
}

private fun phoneLine(d: Device): String = deviceTitle(d) + (d.info?.androidVersion?.let { " · Android $it" } ?: "")

@Composable
private fun Android9Note(enableTraced: Boolean, onChange: (Boolean) -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = styledCorner(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Android9NoteText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            CheckRow(TurnOnTracingText, detail = null, checked = enableTraced, enabled = true, onChange = onChange)
        }
    }
}

/** A preset: its name and what it is for; picked, it fills with the primary container. */
@Composable
private fun PresetCard(preset: TracePreset, picked: Boolean, onPick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val tint = tween<Color>(200)
    val container by animateColorAsState(if (picked) colors.primaryContainer else colors.surfaceContainerLowest, tint, label = "presetFill")
    val border by animateColorAsState(if (picked) colors.primary else colors.outlineVariant, tint, label = "presetBorder")
    val content by animateColorAsState(if (picked) colors.onPrimaryContainer else colors.onSurface, tint, label = "presetText")
    Surface(
        onClick = onPick,
        modifier = modifier.semantics { selected = picked },
        shape = styledCorner(12.dp),
        color = container,
        contentColor = content,
        border = BorderStroke(1.dp, border),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
            Text(preset.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(preset.blurb, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.8f))
        }
    }
}

/** The app picker with a clear button once an app is picked. */
@Composable
private fun AppField(app: String?, apps: PickerApps, motion: Boolean, onPick: (String?) -> Unit) {
    val selected = app?.let { pkg -> apps.apps?.firstOrNull { it.packageName == pkg } ?: DeviceApp(pkg, pkg, false, null, null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppPicker(
            selected = selected,
            launchable = apps.apps,
            installed = null,
            loading = apps.loading,
            motion = motion,
            onOpen = apps.load,
            onPick = { onPick(it.packageName) },
            modifier = Modifier.weight(1f),
            placeholder = "Any app",
            clickLabel = "Choose an app to focus on",
        )
        Expand(app != null, horizontal = true) {
            IconButton(onClick = { onPick(null) }) { Icon(Icons.Filled.Close, contentDescription = "Clear app") }
        }
    }
}

/** A checkbox row: [text], then [detail] in small type; the whole row toggles. */
@Composable
private fun CheckRow(text: String, detail: String?, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Column(Modifier.weight(1f).padding(top = 2.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = if (enabled) colors.onSurface else colors.onSurfaceVariant)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

/** Advanced, collapsed at first: the buffer size and the data source checklist. */
@Composable
private fun Advanced(options: TraceRecordOptions, sdk: Int, form: RecordFormState) {
    var open by remember { mutableStateOf(false) }
    val reduce = LocalReduceMotion.current
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(if (reduce) 0 else 200), label = "advancedArrow")
    Column {
        Row(
            Modifier.clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Open" else "Closed" }
                .padding(vertical = 6.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(AdvancedText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Filled.ExpandMore, contentDescription = null, Modifier.graphicsLayer { rotationZ = turn }, tint = MaterialTheme.colorScheme.primary)
        }
        Expand(open) {
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AdaptiveRow(
                    text = { FieldLabel("Buffer") },
                    control = { size ->
                        AdaptiveSegmentedButtons(TraceBufferSizesMb.map { SegmentOption(it, "$it MB") }, options.bufferMb, form::setBuffer, size)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    textMin = 56.dp,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (s in TraceSource.entries) {
                        val reason = s.unavailableReason(sdk)
                        CheckRow(
                            s.label, detail = reason ?: s.detail, checked = s in options.sources && reason == null,
                            enabled = reason == null, onChange = { form.toggle(s) },
                        )
                    }
                }
            }
        }
    }
}

/** The viewer's tabs, each lit when [fed] holds it, dimmed otherwise; the change fades. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YoullGet(fed: Set<String>) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = styledCorner(12.dp), color = colors.surfaceContainerLow, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(YoullGetTitle, style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (tab in RecordTabs) TabChip(tab, tab in fed)
            }
        }
    }
}

@Composable
private fun TabChip(tab: String, lit: Boolean) {
    val colors = MaterialTheme.colorScheme
    val alpha by animateFloatAsState(if (lit) 1f else 0.4f, tween(250), label = "tabChipAlpha")
    val dot by animateColorAsState(if (lit) colors.primary else colors.outline, tween(250), label = "tabChipDot")
    Row(
        Modifier
            .semantics(mergeDescendants = true) { stateDescription = if (lit) TabLit else TabDimmed }
            .graphicsLayer { this.alpha = alpha }
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text(tab, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
    }
}

/** The generated config: read-only, selectable monospace that scrolls both ways, with Copy. */
@Composable
private fun ConfigBox(config: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(PerfettoConfigTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            CopyButton(text = { config })
        }
        Surface(Modifier.fillMaxWidth(), shape = styledCorner(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Box(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(10.dp)) {
                SelectionContainer {
                    Text(config, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), softWrap = false)
                }
            }
        }
    }
}
