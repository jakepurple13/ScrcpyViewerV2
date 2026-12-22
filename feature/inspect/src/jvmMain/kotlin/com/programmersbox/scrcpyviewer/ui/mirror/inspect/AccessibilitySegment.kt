package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

const val A11Y_LIST_TAG = "a11y-issues"
const val A11Y_FIX_TAG = "a11y-fix"
const val A11Y_AGENT_TAG = "a11y-agent"

private val AGENT_TIME = java.time.format.DateTimeFormatter.ofPattern("HH:mm")

/** The warning colour the mockup uses for pins and badges (Material has no warning role). */
val A11Y_WARNING = Color(0xFFB86E00)

private val ROW_STAGGER_MS = 60
private val FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")

/**
 * The Accessibility tool while on: Check screen, the filter chips, the numbered issues (a click opens the fix and boxes
 * the node on the mirror), "Check again when the screen changes", and the Markdown export ([onCopy], [onSave]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccessibilitySegment(
    state: InspectState,
    sheetWidth: Dp,
    motion: Boolean,
    onCopy: (String) -> Unit,
    onSave: suspend (String) -> Path?,
) {
    val a11y = state.a11y
    val run by a11y.run.collectAsState()
    val filter by a11y.filter.collectAsState()
    val expanded by a11y.expanded.collectAsState()
    val auto by a11y.autoCheck.collectAsState()
    val scope = rememberCoroutineScope()
    // While checking again, the last result stays.
    val done = run.result
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AdaptiveRow(
            text = {
                Column {
                    Text("Accessibility check", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Checks labels and touch targets from the layout tree, and text contrast from a screenshot.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            control = {
                Button(onClick = a11y::check, enabled = run !is A11yRun.Checking) {
                    Text(
                        when (run) {
                            is A11yRun.Checking -> "Checking…"
                            A11yRun.NotChecked -> "Check screen"
                            else -> "Check again"
                        },
                    )
                }
            },
            textMin = 180.dp,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val all = done?.issues.orEmpty()
            (listOf<IssueKind?>(null) + IssueKind.entries).forEach { kind ->
                val name = kind?.chip ?: "All"
                val count = if (kind == null) all.size else all.count { it.kind == kind }
                FilterChip(
                    selected = filter == kind,
                    onClick = { a11y.filter.value = kind },
                    label = { Text(if (done != null) "$name $count" else name) },
                    motion = motion,
                )
            }
        }
        val lastFailed = remember { arrayOfNulls<A11yRun.Failed>(1) }
        (run as? A11yRun.Failed)?.let { lastFailed[0] = it }
        AnimatedVisibility(
            visible = run is A11yRun.Failed,
            enter = if (motion) fadeIn(tween(150)) + expandVertically(layoutSpring()) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(150)) + shrinkVertically(layoutSpring()) else ExitTransition.None,
        ) {
            val failed = (run as? A11yRun.Failed) ?: lastFailed[0] ?: return@AnimatedVisibility
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Couldn't check this screen", style = MaterialTheme.typography.titleSmall)
                    Text(failed.reason, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = a11y::check) { Text("Try again") }
                }
            }
        }
        when {
            done == null && run !is A11yRun.Failed -> Note("Not checked yet.")
            done != null && done.issues.isEmpty() -> Note("No issues found")
            done != null -> IssueList(numbered(done, filter), expanded, motion) { a11y.expanded.value = if (expanded == it) null else it }
        }
        done?.let { d ->
            if (d.stale) Note("Screen rotated. Check again.")
            d.skipped.forEach { (kind, why) -> Note("${kind.chip} not checked: $why.") }
        }
        AgentCheckCard(a11y, motion)
        Row(Modifier.clickable { a11y.autoCheck.value = !auto }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = auto, onCheckedChange = { a11y.autoCheck.value = it })
            Text("Check again when the screen changes", style = MaterialTheme.typography.bodyMedium)
        }
        AnimatedVisibility(
            visible = done != null,
            enter = if (motion) fadeIn(tween(150)) + expandVertically(layoutSpring()) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(150)) + shrinkVertically(layoutSpring()) else ExitTransition.None,
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fun markdown() = (a11y.run.value as? A11yRun.Done)?.let { a11yMarkdown(it, state.deviceName()) }
                OutlinedButton(onClick = { markdown()?.let(onCopy) }) { Text("Copy as Markdown") }
                OutlinedButton(onClick = {
                    val d = a11y.run.value as? A11yRun.Done ?: return@OutlinedButton
                    val text = a11yMarkdown(d, state.deviceName())
                    val name = "a11y-${d.app}-${FILE_STAMP.format(Instant.ofEpochMilli(d.at).atZone(ZoneId.systemDefault()))}"
                    scope.launch {
                        val path = onSave(name) ?: return@launch
                        withContext(Dispatchers.IO) { runCatching { Files.writeString(path, text) } }
                            .onSuccess { state.notify("Saved ${path.fileName}") }
                            .onFailure { state.notify("Couldn't save: ${it.message ?: it}") }
                    }
                }) { Text("Save…") }
            }
        }
    }
}

/**
 * The issues [filter] lets through, each with its number in the whole check, so a pin keeps its number whatever the
 * filter. By position, not by lookup: two identical issues still get two numbers.
 */
internal fun numbered(done: A11yRun.Done, filter: IssueKind?): List<Pair<Int, A11yIssue>> =
    done.issues.mapIndexed { i, issue -> (i + 1) to issue }.filter { filter == null || it.second.kind == filter }

@Composable
private fun Note(text: String) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Text(text, Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun IssueList(shown: List<Pair<Int, A11yIssue>>, expanded: A11yIssue?, motion: Boolean, onClick: (A11yIssue) -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).testTag(A11Y_LIST_TAG),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        shown.forEachIndexed { k, (number, issue) ->
            IssueRow(number, issue, issue == expanded, motion, enterDelay = k * ROW_STAGGER_MS) { onClick(issue) }
        }
    }
}

@Composable
private fun IssueRow(number: Int, issue: A11yIssue, open: Boolean, motion: Boolean, enterDelay: Int, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val error = issue.severity == Severity.Error
    // Rows enter one after another: a short fade and rise.
    val enter = remember(issue) { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(issue, motion) {
        if (motion) {
            frameDelay(enterDelay.toLong())
            enter.animateTo(1f, layoutSpring())
        } else {
            enter.snapTo(1f)
        }
    }
    Row(
        Modifier.fillMaxWidth()
            .graphicsLayer {
                alpha = enter.value.coerceIn(0f, 1f)
                translationY = (1f - enter.value) * 10.dp.toPx()
            }
            .background(if (open) colors.secondaryContainer else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(30.dp).background(
                if (error) colors.errorContainer else A11Y_WARNING.copy(alpha = 0.22f),
                RoundedCornerShape(8.dp),
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(number.toString(), fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace,
                color = if (error) colors.onErrorContainer else A11Y_WARNING, style = MaterialTheme.typography.labelLarge)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(issue.kind.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (error) "Error" else "Warning",
                    Modifier.background(if (error) colors.errorContainer else A11Y_WARNING.copy(alpha = 0.22f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (error) colors.onErrorContainer else A11Y_WARNING,
                )
            }
            Text(issue.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            AnimatedVisibility(
                visible = open,
                modifier = Modifier.testTag(A11Y_FIX_TAG),
                enter = if (motion) fadeIn(tween(150)) + expandVertically(layoutSpring()) else EnterTransition.None,
                exit = if (motion) fadeOut(tween(120)) + shrinkVertically(layoutSpring()) else ExitTransition.None,
            ) {
                Text(
                    issue.fix,
                    Modifier.padding(top = 6.dp).fillMaxWidth().background(colors.surfaceContainerHighest, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * An agent's `check_accessibility` of this phone, under the user's own list: who, when, which app, and its issues as
 * the same rows (no pins on the mirror). Dismiss clears it. It glides in and out; a newer check cross-fades in.
 */
@Composable
private fun AgentCheckCard(a11y: A11yState, motion: Boolean) {
    val check by a11y.agentCheck.collectAsState()
    // The card leaving keeps the last check, not an empty one.
    val last = remember { arrayOfNulls<AgentCheck>(1) }
    check?.let { last[0] = it }
    AnimatedVisibility(
        visible = check != null,
        enter = if (motion) fadeIn(tween(150)) + expandVertically(layoutSpring()) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(150)) + shrinkVertically(layoutSpring()) else ExitTransition.None,
    ) {
        val shown = check ?: last[0] ?: return@AnimatedVisibility
        Surface(
            Modifier.fillMaxWidth().testTag(A11Y_AGENT_TAG),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            androidx.compose.animation.Crossfade(shown, animationSpec = if (motion) tween(150) else androidx.compose.animation.core.snap(), label = "agent-check") { c ->
                var open by androidx.compose.runtime.remember(c) { androidx.compose.runtime.mutableStateOf<A11yIssue?>(null) }
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Checked by ${c.agent}", style = MaterialTheme.typography.titleSmall)
                            val time = AGENT_TIME.format(Instant.ofEpochMilli(c.run.at).atZone(ZoneId.systemDefault()))
                            Text(
                                listOf(time, c.run.app).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = a11y::dismissAgentCheck) { Text("Dismiss") }
                    }
                    val n = c.run.issues.size
                    Text(if (n == 0) "No issues found" else if (n == 1) "1 issue" else "$n issues", style = MaterialTheme.typography.bodyMedium)
                    c.run.issues.forEachIndexed { k, issue ->
                        IssueRow(k + 1, issue, issue == open, motion, enterDelay = k * ROW_STAGGER_MS) { open = if (open == issue) null else issue }
                    }
                }
            }
        }
    }
}
