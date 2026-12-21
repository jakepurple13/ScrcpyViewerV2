package com.programmersbox.scrcpyviewer.macros.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.actions.macros.Key
import com.programmersbox.scrcpyviewer.actions.macros.LongPress
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import com.programmersbox.scrcpyviewer.actions.macros.Swipe
import com.programmersbox.scrcpyviewer.actions.macros.Tap
import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.actions.macros.WaitFor
import com.programmersbox.scrcpyviewer.actions.macros.WaitForText
import com.programmersbox.scrcpyviewer.actions.macros.positionOnly
import com.programmersbox.scrcpyviewer.actions.macros.stepSummary
import com.programmersbox.scrcpyviewer.macros.matchLine

/** The short kind of a step, shown in its pill: Tap, Aa, Swp, Key, Wait (the mockup's step icons). */
internal fun stepPill(step: MacroStep): String = when (step) {
    is Tap, is LongPress -> "Tap"
    is Type -> "Aa"
    is Swipe -> "Swp"
    is Key -> "Key"
    is WaitFor, is WaitForText -> "Wait"
}

@Composable
internal fun StepPill(step: MacroStep) {
    val colors = MaterialTheme.colorScheme
    Text(
        stepPill(step),
        Modifier.background(colors.secondaryContainer, RoundedCornerShape(6.dp)).widthIn(min = 34.dp).padding(horizontal = 6.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = colors.onSecondaryContainer,
        maxLines = 1,
    )
}

/** A step as a read-only line: its pill and summary, and a "Done" badge once [done]. */
@Composable
internal fun StepLine(step: MacroStep, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        StepPill(step)
        Text(
            stepSummary(step),
            Modifier.weight(1f).padding(horizontal = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        trailing()
    }
}

/** What one Review row can change. */
internal class StepEdits(
    val onDelete: () -> Unit,
    val onAddWaitAfter: () -> Unit,
    val onRecordAgain: () -> Unit,
    val onText: (String) -> Unit,
    val onWaitText: (String) -> Unit,
    val onWaitTime: (Long) -> Unit,
    val onWaitUntilText: (Boolean) -> Unit,
)

/**
 * One step in Review: its line with a ⋮ menu (Add a wait after, Delete), what it matched ("“Add to cart” ·
 * #add_btn") or Position only with Record this step again, and fields for typed text and waits.
 */
@Composable
internal fun ReviewStepRow(index: Int, step: MacroStep, edits: StepEdits, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        StepLine(step) {
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Step ${index + 1} options") }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Add a wait after") }, onClick = { menu = false; edits.onAddWaitAfter() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; edits.onDelete() })
                }
            }
        }
        val target = when (step) {
            is Tap -> step.target
            is LongPress -> step.target
            else -> null
        }
        if (step is Tap || step is LongPress) {
            val line = matchLine(target)
            if (line != null && !target.positionOnly) {
                Text(line, Modifier.padding(start = 44.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                FlowRow(Modifier.padding(start = 44.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Position only",
                        Modifier.background(colors.tertiaryContainer, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onTertiaryContainer,
                    )
                    TextButton(onClick = edits.onRecordAgain) { Text("Record this step again") }
                }
            }
        }
        when (step) {
            is Type -> {
                // Each field keeps its own text (the row's key stays with its step): see the name field in Review.
                var text by remember { mutableStateOf(step.text.orEmpty()) }
                OutlinedTextField(
                text, { text = it; edits.onText(it) }, Modifier.fillMaxWidth().padding(start = 44.dp),
                label = { Text("Text") }, singleLine = true,
                placeholder = { if (step.text == null) Text("Left out: asked when it plays") },
            )
            }
            is WaitForText -> {
                FlowRow(Modifier.padding(start = 44.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    var text by remember { mutableStateOf(step.text) }
                    OutlinedTextField(
                        text, { text = it; edits.onWaitText(it) }, Modifier.widthIn(min = 160.dp).weight(1f),
                        label = { Text("Wait until this shows") }, singleLine = true,
                        isError = step.text.isBlank(),
                        supportingText = { if (step.text.isBlank()) Text("Type the text to wait for") },
                    )
                    SecondsField(step.timeoutMs, "Up to (s)", edits.onWaitTime)
                }
                TextButton(onClick = { edits.onWaitUntilText(false) }, Modifier.padding(start = 36.dp)) { Text("Wait a set time instead") }
            }
            is WaitFor -> {
                Row(Modifier.padding(start = 44.dp)) { SecondsField(step.ms, "Seconds", edits.onWaitTime) }
                TextButton(onClick = { edits.onWaitUntilText(true) }, Modifier.padding(start = 36.dp)) { Text("Wait for text instead") }
            }
            else -> Unit
        }
    }
}

@Composable
private fun SecondsField(ms: Long, label: String, onMs: (Long) -> Unit) {
    // Its own text, so it can be emptied while typing a new number; only a number reaches the step.
    var text by remember { mutableStateOf((ms / 1000).toString()) }
    OutlinedTextField(
        text,
        { t ->
            text = t.filter(Char::isDigit).take(3)
            text.toLongOrNull()?.let { onMs(it * 1000) }
        },
        Modifier.width(110.dp),
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}
