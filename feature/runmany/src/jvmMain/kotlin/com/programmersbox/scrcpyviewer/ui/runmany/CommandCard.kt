package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.runmany.InstallFlag
import com.programmersbox.scrcpyviewer.runmany.RunOrder
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.math.max
import kotlin.math.roundToInt

private val Mono = FontFamily.Monospace

private val ShellStarters = listOf("getprop ro.build.version.release", "pm list packages", "settings get global window_animation_scale")
private val AdbStarters = listOf("reverse tcp:8081 tcp:8081", "logcat -c", "root")
private val PushTargets = listOf("/sdcard/Download/", "/sdcard/DCIM/", "/data/local/tmp/")

private fun InstallFlag.label(): String = when (this) {
    InstallFlag.Replace -> "Replace"
    InstallFlag.Grant -> "Grant permissions"
    InstallFlag.Downgrade -> "Allow downgrade"
}

/** "24.1 MB". */
internal fun sizeText(bytes: Long): String = String.format(Locale.ROOT, "%.1f MB", bytes / 1_000_000.0)

/**
 * The command card: mode tabs with a sliding indicator ([labels] false: icons with tooltips), the mode's body sliding
 * in from the side of its tab, and the footer: the phones chip ([narrow] only), All at once | One by one, and Run (red
 * for a risky command, Stop while running).
 */
@Composable
internal fun CommandCard(
    state: RunManyUiState,
    onEvent: (RunManyEvent) -> Unit,
    narrow: Boolean,
    labels: Boolean,
    motion: Boolean,
    onChooseFile: (folder: Boolean) -> Unit,
    onOpenActions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier,
        shape = styledCorner(24.dp),
        color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
        shadowElevation = 1.dp,
    ) {
        Column {
            ModeTabs(state.mode, labels, motion) { onEvent(RunManyEvent.SetMode(it)) }
            HorizontalDivider(color = colors.surfaceContainerHigh)
            val body: @Composable (RunMode) -> Unit = { mode ->
                Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
                    ModeBody(mode, state, onEvent, motion, onChooseFile, onOpenActions)
                }
            }
            // A short window scrolls the body, so the tabs and Run stay on screen above and below it.
            Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (motion) {
                    AnimatedContent(
                        state.mode,
                        transitionSpec = {
                            val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                            ((slideInHorizontally(tween(280)) { dir * it / 10 } + fadeIn(tween(220, delayMillis = 40))) togetherWith
                                (slideOutHorizontally(tween(180)) { -dir * it / 10 } + fadeOut(tween(150))))
                                .using(SizeTransform(clip = true) { _, _ -> layoutSpring() })
                        },
                        label = "modeBody",
                    ) { body(it) }
                } else {
                    body(state.mode)
                }
            }
            Footer(state, onEvent, narrow, motion)
        }
    }
}

/** The five mode tabs, equal widths, with a filled indicator that slides to the current one. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModeTabs(selected: RunMode, labels: Boolean, motion: Boolean, onSelect: (RunMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val modes = RunMode.entries
    val position = animateFloatAsState(modes.indexOf(selected).toFloat(), if (motion) layoutSpring() else snap(), label = "modeIndicator")
    val label by layoutFraction(labels, motion)
    Box(Modifier.fillMaxWidth().padding(6.dp)) {
        Layout(
            content = { Box(Modifier.testTag(ModeIndicatorTag).background(colors.secondaryContainer, RoundedCornerShape(12.dp))) },
            modifier = Modifier.matchParentSize(),
        ) { measurables, constraints ->
            val each = constraints.maxWidth / modes.size
            val indicator = measurables.single().measure(Constraints.fixed(each, constraints.maxHeight))
            layout(constraints.maxWidth, constraints.maxHeight) { indicator.place((position.value * each).roundToInt(), 0) }
        }
        Row(Modifier.fillMaxWidth()) {
            modes.forEach { mode ->
                val on = mode == selected
                val tint by animateColorAsState(if (on) colors.onSecondaryContainer else colors.onSurfaceVariant, if (motion) tween(200) else snap(), label = "modeTint")
                TooltipArea(tooltip = { if (!labels) LabelTooltip(mode.label) }, modifier = Modifier.weight(1f)) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Tab) { onSelect(mode) }
                            .semantics { this.selected = on }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(mode.icon, contentDescription = if (label < 1f) mode.label else null, Modifier.size(18.dp), tint = tint)
                        if (label > 0f) {
                            ShrinkingText(label) {
                                Text(mode.label, Modifier.padding(start = 6.dp), color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** [content] at [fraction] of its natural width, faded with it, so a label narrows away. */
@Composable
private fun ShrinkingText(fraction: Float, content: @Composable () -> Unit) {
    val f = fraction.coerceIn(0f, 1f)
    Layout(content, Modifier.graphicsLayer { alpha = f; clip = f < 1f }) { measurables, constraints ->
        val p = measurables.single().measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
        val w = (p.width * f).roundToInt().coerceAtMost(constraints.maxWidth).coerceAtLeast(0)
        layout(w, p.height) { p.place(0, 0) }
    }
}

@Composable
private fun ModeBody(
    mode: RunMode,
    state: RunManyUiState,
    onEvent: (RunManyEvent) -> Unit,
    motion: Boolean,
    onChooseFile: (folder: Boolean) -> Unit,
    onOpenActions: () -> Unit,
) {
    when (mode) {
        RunMode.Shell -> CommandBody(
            prefix = "adb shell", text = state.shellText, placeholder = "command",
            suggestions = state.shellHistory.ifEmpty { ShellStarters }, problem = null, risky = state.risky, motion = motion,
            onChange = { onEvent(RunManyEvent.SetShell(it)) }, onRun = { onEvent(RunManyEvent.Run) },
        )
        RunMode.Adb -> CommandBody(
            prefix = "adb", text = state.adbText, placeholder = "reverse, forward, root, logcat…",
            suggestions = state.adbHistory.ifEmpty { AdbStarters }, problem = state.adbProblem, risky = state.risky, motion = motion,
            onChange = { onEvent(RunManyEvent.SetAdb(it)) }, onRun = { onEvent(RunManyEvent.Run) },
        )
        RunMode.Install -> InstallBody(state, onEvent, motion, onChooseFile)
        RunMode.Push -> PushBody(state, onEvent, motion, onChooseFile)
        RunMode.Action -> ActionGrid(state, onEvent, motion, onOpenActions)
    }
}

/** A command line: the prefix, the field (Enter runs), suggestion chips, and the inline refusal and risk notes. */
@Composable
private fun CommandBody(
    prefix: String,
    text: String,
    placeholder: String,
    suggestions: List<String>,
    problem: String?,
    risky: Boolean,
    motion: Boolean,
    onChange: (String) -> Unit,
    onRun: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column {
        CommandField(text, onChange, onRun, placeholder, motion, prefix = prefix)
        Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            suggestions.forEach { s -> Suggestion(s) { onChange(s) } }
        }
        Collapsing(problem != null, motion) {
            Text(problem.orEmpty(), Modifier.padding(top = 8.dp, start = 4.dp), color = colors.error, fontSize = 12.5.sp)
        }
        Collapsing(risky, motion) {
            Row(
                Modifier.padding(top = 10.dp).fillMaxWidth().background(colors.errorContainer, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null, Modifier.size(16.dp), tint = colors.onErrorContainer)
                Spacer(Modifier.width(8.dp))
                Text("Changes or erases data. You'll confirm before it runs.", color = colors.onErrorContainer, fontSize = 12.5.sp)
            }
        }
    }
}

/** A rounded monospace field that rings in the primary color while focused; Enter calls [onEnter]. */
@Composable
private fun CommandField(
    text: String,
    onChange: (String) -> Unit,
    onEnter: () -> Unit,
    placeholder: String,
    motion: Boolean,
    prefix: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val spec = if (motion) tween<Color>(200) else snap()
    val ring by animateColorAsState(if (focused) colors.primary else Color.Transparent, spec, label = "fieldRing")
    val bg by animateColorAsState(if (focused) colors.surfaceContainerLowest else colors.surfaceContainerLow, spec, label = "fieldBg")
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape).background(bg).border(2.dp, ring, shape).padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (prefix != null) {
            Text(prefix, color = colors.primary, fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, softWrap = false)
            Spacer(Modifier.width(8.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text(placeholder, color = colors.onSurfaceVariant, fontFamily = Mono, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                text, onChange,
                Modifier.fillMaxWidth().padding(vertical = 10.dp).onFocusChanged { focused = it.isFocused }.onPreviewKeyEvent { e ->
                    if (e.key == Key.Enter && e.type == KeyEventType.KeyDown) {
                        onEnter()
                        true
                    } else {
                        e.key == Key.Enter
                    }
                },
                singleLine = true,
                textStyle = TextStyle(color = colors.onSurface, fontFamily = Mono, fontSize = 13.5.sp),
                cursorBrush = SolidColor(colors.primary),
            )
        }
    }
}

@Composable
private fun Suggestion(text: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(9.dp), color = Color.Transparent, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 5.dp), fontFamily = Mono, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 1)
    }
}

/** The file line: a file icon and "Choose …" with an outline, or the chosen file's name and size; a folder button. */
@Composable
private fun FileLine(chosen: Boolean, title: String, subtitle: String, folderLabel: String, onFile: () -> Unit, onFolder: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape)
            .then(if (chosen) Modifier.background(colors.surfaceContainerLow) else Modifier.border(1.5.dp, colors.outlineVariant, shape))
            .clickable(onClick = onFile).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(38.dp).background(if (chosen) colors.secondaryContainer else colors.surfaceContainerHigh, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (chosen) Icons.Filled.CheckCircle else Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, Modifier.size(20.dp),
                tint = if (chosen) colors.onSecondaryContainer else colors.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onFolder) {
            Icon(Icons.Filled.Folder, contentDescription = null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(folderLabel, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstallBody(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, motion: Boolean, onChooseFile: (folder: Boolean) -> Unit) {
    val apks = state.apks
    val size = remember(apks) { apks.sumOf { runCatching { Files.size(it) }.getOrDefault(0L) } }
    val title = when {
        apks.isEmpty() -> "Choose an APK"
        state.split -> apks.first().parent?.name ?: apks.first().name
        else -> apks.single().name
    }
    val subtitle = when {
        apks.isEmpty() -> "or drop one on the window · .apk or a split APK folder"
        state.split -> "${apks.size} split APKs · ${sizeText(size)}"
        else -> sizeText(size)
    }
    Column {
        FileLine(apks.isNotEmpty(), title, subtitle, "Split folder", onFile = { onChooseFile(false) }, onFolder = { onChooseFile(true) })
        FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            InstallFlag.entries.forEach { flag ->
                FilterChip(
                    selected = flag in state.flags,
                    onClick = { onEvent(RunManyEvent.ToggleFlag(flag)) },
                    label = {
                        Text(flag.label(), fontSize = 12.5.sp)
                        Text(" ${flag.arg}", fontFamily = Mono, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    motion = motion,
                )
            }
        }
    }
}

@Composable
private fun PushBody(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, motion: Boolean, onChooseFile: (folder: Boolean) -> Unit) {
    val source: Path? = state.pushSource
    val size = remember(source) { source?.takeIf { !it.isDirectory() }?.let { runCatching { Files.size(it) }.getOrNull() } }
    Column {
        FileLine(
            source != null,
            source?.name ?: "Choose a file or folder",
            when {
                source == null -> "or drop it on the window"
                source.isDirectory() -> "Folder"
                else -> size?.let(::sizeText) ?: ""
            },
            "Folder",
            onFile = { onChooseFile(false) }, onFolder = { onChooseFile(true) },
        )
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("To", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            CommandField(state.pushTarget, { onEvent(RunManyEvent.SetTarget(it)) }, { onEvent(RunManyEvent.Run) }, "/sdcard/Download/", motion = motion, modifier = Modifier.weight(1f))
        }
        Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PushTargets.forEach { t -> Suggestion(t) { onEvent(RunManyEvent.SetTarget(t)) } }
        }
    }
}

/** How the footer fits: Run on the chip's line or on its own line under it, and the order choice's form. */
internal data class FooterFit(val twoRows: Boolean, val order: ControlSize)

/**
 * The widest footer that fits [available] px, from measured widths ([chip] 0 when there is no chip): one line with
 * the order choice in full, then with icons only; else Run on its own line under the chip and the order choice, in
 * full, with icons, or as a menu.
 */
internal fun footerFit(available: Int, chip: Int, gap: Int, orderFull: Int, orderIcons: Int, run: Int): FooterFit {
    val lead = if (chip > 0) chip + gap else 0
    return when {
        lead + orderFull + gap + run <= available -> FooterFit(twoRows = false, order = ControlSize.Full)
        lead + orderIcons + gap + run <= available -> FooterFit(twoRows = false, order = ControlSize.Icons)
        lead + orderFull <= available -> FooterFit(twoRows = true, order = ControlSize.Full)
        lead + orderIcons <= available -> FooterFit(twoRows = true, order = ControlSize.Icons)
        else -> FooterFit(twoRows = true, order = ControlSize.Menu)
    }
}

private val FooterGap = 8.dp

private val OrderOptions = listOf(
    SegmentOption(RunOrder.AllAtOnce, "All at once", Icons.AutoMirrored.Filled.CallSplit),
    SegmentOption(RunOrder.OneByOne, "One by one", Icons.Filled.FormatListNumbered),
)

/**
 * The footer: the phones chip ([narrow] only, sliding in), the order choice, and Run at the end. Its shape comes from
 * the measured widths of the three ([footerFit]), so they never overlap: the order choice drops its labels first, then
 * Run moves to its own full-width line. Shape changes glide with [layoutSpring] (at once without [motion]); a window
 * drag inside one shape lays out at once.
 */
@Composable
private fun Footer(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, narrow: Boolean, motion: Boolean) {
    val current = rememberUpdatedState(state)
    val events = rememberUpdatedState(onEvent)
    // Measuring copies, composed only to read their widths: no effects, no semantics.
    val probes = remember {
        mapOf(
            "chip" to @Composable { Box(Modifier.clearAndSetSemantics { }) { PhonesChipFace(current.value, onClick = {}) } },
            "full" to @Composable {
                Box(Modifier.clearAndSetSemantics { }) {
                    AdaptiveSegmentedButtons(OrderOptions, current.value.order, {}, ControlSize.Full, wholeLabels = true)
                }
            },
            "icons" to @Composable {
                Box(Modifier.clearAndSetSemantics { }) {
                    AdaptiveSegmentedButtons(OrderOptions, current.value.order, {}, ControlSize.Icons, wholeLabels = true)
                }
            },
            "run" to @Composable { Box(Modifier.clearAndSetSemantics { }) { RunButtonFace(current.value, {}, motion = false, tagged = false) } },
        )
    }
    val contents = remember(narrow, motion) { HashMap<FooterFit, @Composable () -> Unit>() }
    SubcomposeLayout(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 10.dp)) { constraints ->
        fun widthOf(key: String) = subcompose(key, probes.getValue(key)).maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0
        val gap = FooterGap.roundToPx()
        val fit = footerFit(
            available = constraints.maxWidth,
            chip = if (narrow) widthOf("chip") else 0,
            gap = gap,
            orderFull = widthOf("full"),
            orderIcons = widthOf("icons"),
            run = widthOf("run"),
        )
        val content = contents.getOrPut(fit) {
            @Composable { FooterContent(fit, current.value, { events.value(it) }, narrow, motion) }
        }
        val placeables = subcompose("content", content).map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth, height) { placeables.forEach { it.place(0, 0) } }
    }
}

/** The footer at [fit]; the two-line share springs when the fit flips, and every frame lays out between the two. */
@Composable
private fun FooterContent(fit: FooterFit, state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, narrow: Boolean, motion: Boolean) {
    val stack = layoutFraction(fit.twoRows, motion)
    Layout(
        content = {
            // In a box: hidden, AnimatedVisibility emits nothing, and the layout counts on three slots.
            Box {
                AnimatedVisibility(
                    narrow,
                    enter = if (motion) expandHorizontally(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
                    exit = if (motion) shrinkHorizontally(layoutSpring()) + fadeOut(tween(150)) else ExitTransition.None,
                ) {
                    PhonesChip(state, onEvent, motion, Modifier.padding(end = FooterGap))
                }
            }
            AdaptiveSegmentedButtons(OrderOptions, state.order, { onEvent(RunManyEvent.SetOrder(it)) }, fit.order, wholeLabels = true)
            RunButton(state, onEvent, motion)
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val s = stack.value.coerceIn(0f, 1f)
        val width = constraints.maxWidth
        val gap = FooterGap.roundToPx()
        fun lerp(a: Int, b: Int) = (a + (b - a) * s).roundToInt()
        val loose = Constraints(maxWidth = width)
        val chip = measurables[0].measure(loose)
        val order = measurables[1].measure(Constraints(maxWidth = (width - chip.width).coerceAtLeast(0)))
        val runNatural = measurables[2].maxIntrinsicWidth(constraints.maxHeight).coerceAtMost(width)
        val runWidth = lerp(runNatural, width).coerceAtLeast(0)
        val run = measurables[2].measure(Constraints.fixedWidth(runWidth))
        val line = max(chip.height, order.height)
        val single = max(line, run.height)
        val height = lerp(single, line + gap + run.height).coerceAtLeast(0)
        layout(width, height) {
            val lineTop = lerp((single - line) / 2, 0)
            chip.place(0, lineTop + (line - chip.height) / 2)
            order.place(chip.width, lineTop + (line - order.height) / 2)
            run.place(lerp(width - run.width, 0), lerp((single - run.height) / 2, line + gap))
        }
    }
}

/** Run (Install on N, Push to N), red with a color tween for a risky command; Stop while running, cross-faded. */
@Composable
private fun RunButton(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, motion: Boolean) {
    AnimatedContent(
        state.running,
        transitionSpec = {
            if (motion) fadeIn(tween(200)) togetherWith fadeOut(tween(150)) using SizeTransform(clip = false) { _, _ -> layoutSpring() }
            else EnterTransition.None togetherWith ExitTransition.None
        },
        contentAlignment = Alignment.Center,
        label = "runStop",
    ) { running -> RunButtonFace(state, onEvent, motion, tagged = true, running = running) }
}

/** The Run button, or Stop when [running]; [tagged] marks Run for tests (the footer's measuring copy is not). */
@Composable
private fun RunButtonFace(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, motion: Boolean, tagged: Boolean, running: Boolean = state.running) {
    val colors = MaterialTheme.colorScheme
    val spec = if (motion) tween<Color>(250) else snap()
    val container by animateColorAsState(if (state.risky) colors.error else colors.primary, spec, label = "runColor")
    val content by animateColorAsState(if (state.risky) colors.onError else colors.onPrimary, spec, label = "runContent")
    if (running) {
        Button(
            onClick = { onEvent(RunManyEvent.Stop) },
            colors = ButtonDefaults.buttonColors(containerColor = colors.secondaryContainer, contentColor = colors.onSecondaryContainer),
        ) {
            Icon(Icons.Filled.Stop, contentDescription = null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Stop", maxLines = 1)
        }
    } else {
        Button(
            onClick = { onEvent(RunManyEvent.Run) },
            modifier = if (tagged) Modifier.testTag(RunButtonTag) else Modifier,
            enabled = state.canRun,
            colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(state.runLabel, maxLines = 1, softWrap = false)
        }
    }
}
