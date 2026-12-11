package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.filled.Workspaces
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.runmany.Fix
import com.programmersbox.scrcpyviewer.runmany.PhoneRun
import com.programmersbox.scrcpyviewer.runmany.PhoneStatus
import com.programmersbox.scrcpyviewer.runmany.Progress
import com.programmersbox.scrcpyviewer.runmany.RunOrder
import com.programmersbox.scrcpyviewer.runmany.RunState
import com.programmersbox.scrcpyviewer.runmany.RunTask
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** The console's fixed dark colors, the same in light and dark themes (a terminal). */
internal object ConsoleColors {
    val Background = Color(0xFF0F1716)
    val Text = Color(0xFFD5E5E3)
    val Prompt = Color(0xFF4CDADA)
    val Ok = Color(0xFF9CF1F0)
    val Error = Color(0xFFFFB4AB)
    val Amber = Color(0xFFF5BF48)
    val Running = Color(0xFFA9C7FF)
    val Muted = Color(0xFF9FB3B1)
    val Dim = Color(0xFF7E918F)
    val Idle = Color(0xFF56605F)
    val Rule = Color(0x14FFFFFF)
}

private val Mono = FontFamily.Monospace

/** The console's bar drops its button labels (icons with tooltips) below this width. */
private val BarLabelsMin = 560.dp

/** The All view's name column, beside the output from [RunManyWide]. */
private val NameColumn = 170.dp

/** Key of the All phones tab among the phone keys. */
private const val ALL_TAB = "\u0000all"

internal fun StatusFilter.label(): String = when (this) {
    StatusFilter.All -> "All"
    StatusFilter.Running -> "Running"
    StatusFilter.Ok -> "OK"
    StatusFilter.Failed -> "Failed"
    StatusFilter.ExitNonZero -> "Exit ≠ 0"
}

internal fun StatusFilter.matches(status: PhoneStatus): Boolean = when (this) {
    StatusFilter.All -> true
    StatusFilter.Running -> status is PhoneStatus.Waiting || status is PhoneStatus.Running
    StatusFilter.Ok -> status == PhoneStatus.Ok
    StatusFilter.Failed -> status is PhoneStatus.Failed
    StatusFilter.ExitNonZero -> status is PhoneStatus.ExitNonZero
}

private fun StatusFilter.countColor(): Color = when (this) {
    StatusFilter.All -> ConsoleColors.Text
    StatusFilter.Running -> ConsoleColors.Running
    StatusFilter.Ok -> ConsoleColors.Prompt
    StatusFilter.Failed -> ConsoleColors.Error
    StatusFilter.ExitNonZero -> ConsoleColors.Amber
}

private fun PhoneStatus.dotColor(): Color = when (this) {
    PhoneStatus.Waiting, PhoneStatus.Stopped -> ConsoleColors.Idle
    is PhoneStatus.Running -> ConsoleColors.Running
    PhoneStatus.Ok -> ConsoleColors.Prompt
    is PhoneStatus.Failed -> ConsoleColors.Error
    is PhoneStatus.ExitNonZero -> ConsoleColors.Amber
}

/** Group regroups only text answers: Shell, adb and quick actions. */
private val RunState.groupable: Boolean get() = task is RunTask.Shell || task is RunTask.Adb || task is RunTask.Action

/** "12.3 of 46 MB", or "12.3 MB" while the size is unknown. */
internal fun progressText(p: Progress): String {
    fun mb(bytes: Long) = String.format(Locale.ROOT, "%.1f", bytes / 1_000_000.0).removeSuffix(".0")
    return if (p.total != null) "${mb(p.bytes)} of ${mb(p.total)} MB" else "${mb(p.bytes)} MB"
}

private fun PhoneRun.lastLine(): String? = lines.lastOrNull { it.isNotBlank() }

/** What the All view shows for [phone]: its last line (or its state) in the status color. */
internal fun allLine(task: RunTask, phone: PhoneRun): Pair<String, Color> = when (val s = phone.status) {
    PhoneStatus.Waiting -> "waiting…" to ConsoleColors.Dim
    is PhoneStatus.Running -> (
        s.progress?.let(::progressText) ?: phone.lastLine() ?: when (task) {
            is RunTask.Install -> "Installing…"
            is RunTask.Push -> "Pushing…"
            else -> "running…"
        }
        ) to ConsoleColors.Running
    PhoneStatus.Ok -> (
        phone.lastLine() ?: when (task) {
            is RunTask.Install -> "Installed"
            is RunTask.Push -> "Pushed"
            else -> "(no output)"
        }
        ) to ConsoleColors.Ok
    is PhoneStatus.ExitNonZero -> (phone.lastLine()?.let { "$it  " }.orEmpty() + "exit ${s.code}") to ConsoleColors.Amber
    is PhoneStatus.Failed -> s.reason to ConsoleColors.Error
    PhoneStatus.Stopped -> "stopped" to ConsoleColors.Dim
}

/** The line under a phone's full output: how it ended, or that it still runs. */
private fun endLine(task: RunTask, status: PhoneStatus): Pair<String, Color> = when (status) {
    PhoneStatus.Waiting -> "waiting…" to ConsoleColors.Dim
    is PhoneStatus.Running -> (
        status.progress?.let(::progressText) ?: when (task) {
            is RunTask.Install -> "Installing…"
            is RunTask.Push -> "Pushing…"
            else -> "running…"
        }
        ) to ConsoleColors.Running
    PhoneStatus.Ok -> when (task) {
        is RunTask.Install -> "Installed"
        is RunTask.Push -> "Pushed"
        else -> "exit 0"
    } to ConsoleColors.Ok
    is PhoneStatus.ExitNonZero -> "exit ${status.code}" to ConsoleColors.Amber
    is PhoneStatus.Failed -> status.reason to ConsoleColors.Error
    PhoneStatus.Stopped -> "stopped" to ConsoleColors.Dim
}

/** [label] as run on [serial]: `adb …` gets `-s serial`; a quick action's name stays as it is. */
internal fun commandFor(label: String, serial: String): String =
    if (label.startsWith("adb ")) "adb -s $serial ${label.removePrefix("adb ")}" else label

/**
 * The dark console: a tab for All phones and one per phone of the run, a bar with status filters, Group, Retry failed
 * and Copy, and the selected tab's output. [stacked] (narrow) puts each phone's name above its line in the All view.
 */
@Composable
internal fun RunConsole(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, stacked: Boolean, motion: Boolean, modifier: Modifier = Modifier) {
    val run = state.run
    val keys = listOf(ALL_TAB) + run?.phones.orEmpty().map { it.key }
    val selected = state.focus?.takeIf { it in keys } ?: ALL_TAB
    val shape = styledCorner(20.dp)
    // The faint edge keeps the panel apart from a dark theme's background.
    BoxWithConstraints(modifier.clip(shape).background(ConsoleColors.Background).border(1.dp, ConsoleColors.Rule, shape)) {
        val barLabels = maxWidth >= BarLabelsMin
        Column(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = 1.6.em)) {
                ConsoleTabs(run, selected, onEvent, motion)
                ConsoleBar(state, selected, barLabels, onEvent, motion)
                val stack by layoutFraction(stacked, motion)
                AnimatedContent(
                    targetState = run?.id to selected,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = {
                        if (!motion) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            val from = keys.indexOf(initialState.second)
                            val to = keys.indexOf(targetState.second)
                            val dir = if (to >= from) 1 else -1
                            (slideInHorizontally(tween(260)) { dir * it / 12 } + fadeIn(tween(220, delayMillis = 40))) togetherWith
                                (slideOutHorizontally(tween(180)) { -dir * it / 12 } + fadeOut(tween(150)))
                        }
                    },
                    label = "consoleView",
                ) { (_, key) ->
                    val current = state.run
                    when {
                        current == null -> ConsoleHint(motion)
                        key == ALL_TAB -> AllView(current, state, stack, onEvent, motion)
                        else -> current.phones.firstOrNull { it.key == key }?.let { PhoneView(current, it, onEvent, motion) }
                            ?: AllView(current, state, stack, onEvent, motion)
                    }
                }
            }
        }
    }
}

/** The tab strip: scrolls sideways with a fade at the right edge; the underline slides to the selected tab. */
@Composable
private fun ConsoleTabs(run: RunState?, selected: String, onEvent: (RunManyEvent) -> Unit, motion: Boolean) {
    val scroll = rememberScrollState()
    // Each tab's x and width in the strip, in px.
    val bounds = remember { mutableStateMapOf<String, Pair<Int, Int>>() }
    val tabs = listOf(Triple(ALL_TAB, "All phones", null as PhoneStatus?)) + run?.phones.orEmpty().map { Triple(it.key, it.name, it.status) }
    Box(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (scroll.canScrollForward) {
                    val fade = 40.dp.toPx()
                    drawRect(
                        Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = size.width - fade, endX = size.width),
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
    ) {
        Box(Modifier.horizontalScroll(scroll)) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                tabs.forEach { (key, name, status) ->
                    ConsoleTab(
                        name, status, key == selected, motion,
                        Modifier.onPlaced { bounds[key] = it.positionInParent().x.roundToInt() to it.size.width },
                    ) { onEvent(RunManyEvent.Focus(key.takeIf { it != ALL_TAB })) }
                }
            }
            val target = bounds[selected]
            if (target != null) {
                val inset = 8.dp
                val density = LocalDensity.current
                val x by animateFloatAsState(target.first.toFloat(), if (motion) layoutSpring() else snap(), label = "tabX")
                val w by animateFloatAsState(target.second.toFloat(), if (motion) layoutSpring() else snap(), label = "tabW")
                Box(
                    Modifier.align(Alignment.BottomStart)
                        .offset { IntOffset((x + inset.toPx()).roundToInt(), 0) }
                        .width(with(density) { (w - 2 * inset.toPx()).coerceAtLeast(0f).toDp() })
                        .height(2.dp).background(ConsoleColors.Prompt, RoundedCornerShape(2.dp)),
                )
            }
        }
    }
    LaunchedEffect(tabs.map { it.first }) { bounds.keys.retainAll(tabs.map { it.first }.toSet()) }
    LaunchedEffect(selected) {
        val (x, w) = snapshotFlow { bounds[selected] }.filterNotNull().first()
        val view = scroll.viewportSize
        val to = when {
            x < scroll.value -> x
            x + w > scroll.value + view -> x + w - view
            else -> return@LaunchedEffect
        }
        if (motion) scroll.animateScrollTo(to) else scroll.scrollTo(to)
    }
}

@Composable
private fun ConsoleTab(name: String, status: PhoneStatus?, selected: Boolean, motion: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) Color.White else ConsoleColors.Muted, if (motion) tween(200) else snap(), label = "tabText")
    Row(
        modifier.clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (status != null) {
            StatusDot(status, motion)
            Spacer(Modifier.width(7.dp))
        }
        Text(name, color = color, fontSize = 12.5.sp, maxLines = 1)
    }
}

/** A phone's status dot; a running one blinks (steady under reduce motion). */
@Composable
private fun StatusDot(status: PhoneStatus, motion: Boolean) {
    val color by animateColorAsState(status.dotColor(), if (motion) tween(300) else snap(), label = "dot")
    val blink = if (motion && status is PhoneStatus.Running) {
        rememberInfiniteTransition(label = "blink").animateFloat(1f, 0.35f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "blinkAlpha").value
    } else {
        1f
    }
    Box(Modifier.size(8.dp).alpha(blink).background(color, CircleShape))
}

/**
 * The bar under the tabs: status filters with live counts (a filter at 0 hides unless selected), then Group, Retry
 * failed and Copy; [labels] false shows those as icons with tooltips. With no run it names how many phones are picked.
 */
@Composable
private fun ConsoleBar(state: RunManyUiState, selected: String, labels: Boolean, onEvent: (RunManyEvent) -> Unit, motion: Boolean) {
    val run = state.run
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawLine(ConsoleColors.Rule, Offset(0f, 0f), Offset(size.width, 0f), stroke)
                drawLine(ConsoleColors.Rule, Offset(0f, size.height - stroke), Offset(size.width, size.height - stroke), stroke)
            }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (run == null) {
                val n = state.pickedCount
                val text = when (n) {
                    0 -> "No phones picked"
                    1 -> "1 phone picked"
                    else -> "$n phones picked"
                }
                Text(text, Modifier.padding(horizontal = 4.dp), color = ConsoleColors.Muted, fontSize = 12.sp, maxLines = 1)
            } else {
                StatusFilter.entries.forEach { filter ->
                    val count = run.phones.count { filter.matches(it.status) }
                    AnimatedVisibility(
                        filter == StatusFilter.All || count > 0 || state.statusFilter == filter,
                        enter = if (motion) expandHorizontally(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
                        exit = if (motion) shrinkHorizontally(layoutSpring()) + fadeOut(tween(150)) else ExitTransition.None,
                    ) {
                        FilterButton(filter, count, state.statusFilter == filter, motion) {
                            onEvent(RunManyEvent.FilterStatus(if (state.statusFilter == filter) StatusFilter.All else filter))
                            if (selected != ALL_TAB) onEvent(RunManyEvent.Focus(null))
                        }
                    }
                }
            }
        }
        if (run != null) {
            if (run.groupable) {
                BarButton(Icons.Filled.Workspaces, "Group", labels, state.grouped, motion) {
                    onEvent(RunManyEvent.ToggleGroup)
                    if (selected != ALL_TAB) onEvent(RunManyEvent.Focus(null))
                }
            }
            AnimatedVisibility(
                run.finished && run.phones.any { it.status is PhoneStatus.Failed },
                enter = if (motion) expandHorizontally(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
                exit = if (motion) shrinkHorizontally(layoutSpring()) + fadeOut(tween(150)) else ExitTransition.None,
            ) {
                BarButton(Icons.AutoMirrored.Filled.Redo, "Retry failed", labels, false, motion) { onEvent(RunManyEvent.RetryFailed) }
            }
            BarButton(Icons.Filled.ContentCopy, "Copy", labels, false, motion) {
                onEvent(RunManyEvent.Copy(selected.takeIf { it != ALL_TAB }))
            }
        }
    }
}

@Composable
private fun FilterButton(filter: StatusFilter, count: Int, selected: Boolean, motion: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) ConsoleColors.Prompt.copy(alpha = 0.2f) else Color.Transparent, if (motion) tween(200) else snap(), label = "filterBg")
    Row(
        Modifier.padding(horizontal = 1.dp).clip(RoundedCornerShape(8.dp)).background(bg).clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(filter.label(), color = if (selected) ConsoleColors.Ok else ConsoleColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Spacer(Modifier.width(5.dp))
        BumpText("$count", motion, color = filter.countColor(), fontSize = 12.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BarButton(icon: ImageVector, label: String, showLabel: Boolean, selected: Boolean, motion: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) ConsoleColors.Prompt.copy(alpha = 0.2f) else Color.Transparent, if (motion) tween(200) else snap(), label = "barBg")
    val content = if (selected) ConsoleColors.Ok else ConsoleColors.Text
    TooltipArea(tooltip = { if (!showLabel) LabelTooltip(label) }) {
        Row(
            Modifier.padding(start = 2.dp).clip(RoundedCornerShape(8.dp)).background(bg).clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = if (showLabel) null else label, Modifier.size(15.dp), tint = content)
            AnimatedVisibility(
                showLabel,
                enter = if (motion) expandHorizontally(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
                exit = if (motion) shrinkHorizontally(layoutSpring()) + fadeOut(tween(150)) else ExitTransition.None,
            ) {
                Text(label, Modifier.padding(start = 5.dp), color = content, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

/** Before the first run: what the console is for, and a blinking cursor. */
@Composable
private fun ConsoleHint(motion: Boolean) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            "Pick phones, choose what to do below, and run. Every phone's output streams here.",
            color = ConsoleColors.Dim, fontFamily = Mono, fontSize = 12.5.sp,
        )
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$ ", color = ConsoleColors.Prompt, fontFamily = Mono, fontSize = 12.5.sp)
            Cursor(motion)
        }
    }
}

@Composable
private fun Cursor(motion: Boolean) {
    val alpha = if (motion) {
        rememberInfiniteTransition(label = "cursor").animateFloat(
            1f, 0f, infiniteRepeatable(androidx.compose.animation.core.keyframes { durationMillis = 1000; 1f at 0; 1f at 499; 0f at 500; 0f at 999 }),
            label = "cursorAlpha",
        ).value
    } else {
        1f
    }
    Box(Modifier.size(width = 8.dp, height = 15.dp).alpha(alpha).background(ConsoleColors.Prompt))
}

/**
 * Every phone's last line: `$ command`, "on N phones · all at once", then a line per phone (its name opens its tab).
 * Status filters collapse lines that don't match; Group puts them under "N phones answered the same" headers, and the
 * lines move there. [stack] 1 puts each name above its line.
 */
@Composable
private fun AllView(run: RunState, state: RunManyUiState, stack: Float, onEvent: (RunManyEvent) -> Unit, motion: Boolean) {
    val placement = if (motion) layoutSpring<IntOffset>() else null
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        item(key = "cmd") {
            Row {
                Text("$ ", color = ConsoleColors.Prompt, fontFamily = Mono, fontSize = 12.5.sp)
                Text(run.label, color = ConsoleColors.Text, fontFamily = Mono, fontSize = 12.5.sp)
            }
        }
        item(key = "summary") {
            val n = run.phones.size
            val order = if (run.order == RunOrder.OneByOne) "one by one" else "all at once"
            Text(
                "on $n ${if (n == 1) "phone" else "phones"} · $order",
                Modifier.padding(bottom = 6.dp), color = ConsoleColors.Dim, fontFamily = Mono, fontSize = 12.5.sp,
            )
        }
        val groups = if (state.grouped && run.groupable) groupByOutput(run) else listOf(null to run.phones)
        groups.forEach { (answer, phones) ->
            if (answer != null) {
                item(key = "group:$answer") {
                    val n = phones.size
                    Text(
                        if (n == 1) "── 1 phone answered ──" else "── $n phones answered the same ──",
                        Modifier.animateItem(fadeInSpec = if (motion) tween(300) else null, placementSpec = placement, fadeOutSpec = if (motion) tween(150) else null)
                            .padding(top = 8.dp, bottom = 2.dp),
                        color = ConsoleColors.Dim, fontFamily = Mono, fontSize = 12.5.sp,
                    )
                }
            }
            phones.forEach { phone ->
                item(key = phone.key) {
                    Collapsing(
                        state.statusFilter.matches(phone.status), motion,
                        Modifier.animateItem(fadeInSpec = if (motion) tween(250) else null, placementSpec = placement, fadeOutSpec = null),
                    ) {
                        AllRow(run, phone, stack) { onEvent(RunManyEvent.Focus(phone.key)) }
                    }
                }
            }
        }
    }
}

/** A phone's name and its last line: side by side ([stack] 0) or the name above the line ([stack] 1), gliding between. */
@Composable
private fun AllRow(run: RunState, phone: PhoneRun, stack: Float, onOpen: () -> Unit) {
    val (text, color) = allLine(run.task, phone)
    val s = stack.coerceIn(0f, 1f)
    Layout(
        content = {
            Text(
                phone.name, Modifier.clickable(onClick = onOpen), color = ConsoleColors.Muted, fontFamily = Mono, fontSize = 12.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(text, color = color, fontFamily = Mono, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val nameCol = NameColumn.roundToPx().coerceAtMost(width / 2)
        val gap = 12.dp.roundToPx()
        fun lerp(a: Int, b: Int) = (a + (b - a) * s).roundToInt()
        val nameWidth = lerp(nameCol, width).coerceAtLeast(0)
        val outX = lerp(nameCol + gap, 0)
        val outWidth = lerp(width - nameCol - gap, width).coerceAtLeast(0)
        val name = measurables[0].measure(Constraints(maxWidth = nameWidth))
        val out = measurables[1].measure(Constraints(maxWidth = outWidth))
        val outY = lerp(0, name.height)
        val height = lerp(max(name.height, out.height), name.height + out.height)
        layout(width, height) {
            name.place(0, 0)
            out.place(outX, outY)
        }
    }
}

/**
 * One phone's tab: `# Name · serial`, the command with `-s serial` filled in, the whole output (selectable, following
 * the bottom while it is there), how it ended, and a fix button when adb named the cause.
 */
@Composable
private fun PhoneView(run: RunState, phone: PhoneRun, onEvent: (RunManyEvent) -> Unit, motion: Boolean) {
    val list = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (scrolling, more) -> if (scrolling) follow = !more }
    }
    val fix = (phone.status as? PhoneStatus.Failed)?.fix
    // Head, command, the dropped marker, the lines, the end line and the fix.
    val total = 2 + (if (phone.dropped) 1 else 0) + phone.lines.size + 1 + (if (fix != null) 1 else 0)
    LaunchedEffect(total, phone.status) { if (follow && total > 0) list.scrollToItem(total - 1) }
    val lineStyle = Modifier.fillMaxWidth()
    SelectionContainer(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
            item(key = "head") { Text("# ${phone.name} · ${phone.serial}", lineStyle, color = ConsoleColors.Dim, fontFamily = Mono, fontSize = 12.5.sp) }
            item(key = "cmd") {
                Row(lineStyle) {
                    Text("$ ", color = ConsoleColors.Prompt, fontFamily = Mono, fontSize = 12.5.sp)
                    Text(commandFor(run.label, phone.serial), color = ConsoleColors.Text, fontFamily = Mono, fontSize = 12.5.sp)
                }
            }
            if (phone.dropped) item(key = "dropped") { Text("… earlier output dropped", lineStyle, color = ConsoleColors.Dim, fontFamily = Mono, fontSize = 12.5.sp) }
            itemsIndexed(phone.lines, key = { i, _ -> "line:$i" }) { _, line ->
                Text(
                    line, lineStyle.animateItem(fadeInSpec = if (motion) tween(250) else null, placementSpec = null, fadeOutSpec = null),
                    color = ConsoleColors.Text, fontFamily = Mono, fontSize = 12.5.sp,
                )
            }
            item(key = "end") {
                val (text, color) = endLine(run.task, phone.status)
                Row(lineStyle.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(text, color = color, fontFamily = Mono, fontSize = 12.5.sp)
                    if (phone.status is PhoneStatus.Running) {
                        Spacer(Modifier.width(6.dp))
                        Cursor(motion)
                    }
                }
            }
            if (fix != null) {
                item(key = "fix") {
                    when (fix) {
                        Fix.Downgrade -> Surface(
                            onClick = { onEvent(RunManyEvent.RetryDowngrade(phone.key)) },
                            modifier = Modifier.padding(top = 10.dp),
                            shape = RoundedCornerShape(50),
                            color = ConsoleColors.Prompt,
                            contentColor = Color(0xFF003737),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = null, Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Retry with downgrade (-d)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Fix.PortTaken -> Text(
                            "# Each phone needs its own computer port. Use tcp:9223, tcp:9224 …",
                            Modifier.padding(top = 6.dp), color = ConsoleColors.Dim, fontFamily = Mono, fontSize = 12.5.sp,
                        )
                    }
                }
            }
        }
    }
}
