package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.links.Extra
import com.programmersbox.scrcpyviewer.links.ExtraType
import com.programmersbox.scrcpyviewer.send.problem
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.glideHeightOnFlip
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** The extras editor's semantics tag (tests measure its height). */
const val EXTRAS_TAG = "sendExtras"

/** Under this row width an extra stacks: Key on its own line, then type, value and remove. */
private val STACK_BELOW = 320.dp
private val TYPE_WIDTH = 104.dp
private const val FADE_MILLIS = 150

/** A row that is leaving: shown at [index] until its exit ends. */
private class Leaving(val id: Long, val index: Int, val extra: Extra) {
    val visible = MutableTransitionState(true).apply { targetState = false }
}

/**
 * An intent's extras: type, key and value per row, Add extra and a remove button per row. Rows grow in and shrink out
 * on the layout spring (fade only without [motion]); a row narrower than [STACK_BELOW] stacks, gliding when it flips.
 */
@Composable
fun ExtrasEditor(extras: List<Extra>, onChange: (List<Extra>) -> Unit, motion: Boolean, enabled: Boolean = true) {
    // Stable ids parallel to extras, so a row keeps its fields and motion when one above it goes.
    val ids = remember { mutableListOf<Long>() }
    val nextId = remember { longArrayOf(0) }
    // Rows shown since the start appear at once; rows added later grow in.
    val firstIds = remember { mutableSetOf<Long>() }
    val first = remember { booleanArrayOf(true) }
    while (ids.size < extras.size) ids += nextId[0]++.also { if (first[0]) firstIds += it }
    while (ids.size > extras.size) ids.removeAt(ids.lastIndex)
    first[0] = false
    val leaving = remember { mutableStateListOf<Leaving>() }
    // The list as of the last change made here: two clicks before the next composition each build on the one before.
    val latest = remember { arrayOf(extras) }
    latest[0] = extras

    Column(Modifier.fillMaxWidth().testTag(EXTRAS_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Extras", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { onChange((latest[0] + Extra(ExtraType.String, "", "")).also { latest[0] = it }) }, enabled = enabled) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add extra")
            }
        }
        // Live rows and leaving ones, each leaving row back at the index it left from.
        val shown: List<Triple<Long, Extra, Leaving?>> = buildList {
            extras.forEachIndexed { i, e -> add(Triple(ids[i], e, null)) }
            leaving.sortedBy { it.index }.forEach { l -> add(l.index.coerceAtMost(size), Triple(l.id, l.extra, l)) }
        }
        shown.forEach { (id, extra, gone) ->
            key(id) {
                val state = gone?.visible ?: remember { MutableTransitionState(id in firstIds).apply { targetState = true } }
                AnimatedVisibility(
                    visibleState = state,
                    enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(FADE_MILLIS)) else fadeIn(tween(FADE_MILLIS)),
                    exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(FADE_MILLIS)) else fadeOut(tween(FADE_MILLIS)),
                ) {
                    ExtraRow(
                        extra,
                        enabled = enabled && gone == null,
                        motion = motion,
                        onEdit = { edited ->
                            ids.indexOf(id).takeIf { it >= 0 }?.let { i -> onChange(latest[0].toMutableList().also { it[i] = edited }.also { latest[0] = it }) }
                        },
                        onRemove = {
                            val i = ids.indexOf(id)
                            if (i >= 0) {
                                leaving += Leaving(id, i, latest[0][i])
                                ids.removeAt(i)
                                onChange(latest[0].toMutableList().also { it.removeAt(i) }.also { latest[0] = it })
                            }
                        },
                    )
                }
                if (gone != null) {
                    LaunchedEffect(gone) {
                        snapshotFlow { gone.visible.isIdle && !gone.visible.currentState }.collect { done -> if (done) leaving.remove(gone) }
                    }
                }
            }
        }
    }
}

/** One extra: type menu, Key, Value (with its problem) and remove; stacked below [STACK_BELOW]. */
@Composable
private fun ExtraRow(extra: Extra, enabled: Boolean, motion: Boolean, onEdit: (Extra) -> Unit, onRemove: () -> Unit) {
    val flips = remember { LayoutFlips() }
    LookaheadScope {
        val glide = Modifier.glideOnFlip(this, flips, enabled = motion)
        Layout(
            content = {
                Box(glide) { TypeMenu(extra.type, enabled) { onEdit(extra.copy(type = it)) } }
                Box(glide) {
                    OutlinedTextField(
                        extra.key, { onEdit(extra.copy(key = it)) }, Modifier.fillMaxWidth(),
                        enabled = enabled, label = { Text("Key") }, singleLine = true,
                    )
                }
                Box(glide) {
                    OutlinedTextField(
                        extra.value, { onEdit(extra.copy(value = it)) }, Modifier.fillMaxWidth(),
                        enabled = enabled, label = { Text("Value") }, singleLine = true,
                        supportingText = extra.problem()?.let { p -> { Text(p) } },
                    )
                }
                Box(glide) {
                    IconButton(onClick = onRemove, enabled = enabled) {
                        Icon(Icons.Filled.Close, "Remove extra ${extra.key}", Modifier.size(18.dp))
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).glideHeightOnFlip(flips, enabled = motion),
            measurePolicy = remember(flips) { ExtraRowPolicy(flips) },
        )
    }
}

/** Type | Key | Value | remove in one row; narrower than [STACK_BELOW], Key on its own line above the rest. */
private class ExtraRowPolicy(flips: LayoutFlips) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val (type, key, value, remove) = measurables
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val stacked = width < STACK_BELOW.roundToPx()
        noteShape(stacked)
        val typeP = type.measure(Constraints.fixedWidth(TYPE_WIDTH.roundToPx()))
        val removeP = remove.measure(Constraints())
        return if (stacked) {
            val keyP = key.measure(Constraints.fixedWidth(width))
            val valueW = (width - typeP.width - removeP.width - gap * 2).coerceAtLeast(0)
            val valueP = value.measure(Constraints.fixedWidth(valueW))
            val row2 = maxOf(typeP.height, valueP.height, removeP.height)
            val height = keyP.height + gap + row2
            layout(width, constraints.constrainHeight(height)) {
                keyP.place(0, 0)
                val y = keyP.height + gap
                typeP.place(0, y + fieldTop(valueP.height, typeP.height))
                valueP.place(typeP.width + gap, y)
                removeP.place(width - removeP.width, y + fieldTop(valueP.height, removeP.height))
            }
        } else {
            val fieldW = ((width - typeP.width - removeP.width - gap * 3) / 2).coerceAtLeast(0)
            val keyP = key.measure(Constraints.fixedWidth(fieldW))
            val valueP = value.measure(Constraints.fixedWidth(fieldW))
            val height = maxOf(typeP.height, keyP.height, valueP.height, removeP.height)
            layout(width, constraints.constrainHeight(height)) {
                var x = 0
                typeP.place(x, fieldTop(keyP.height, typeP.height)); x += typeP.width + gap
                keyP.place(x, 0); x += keyP.width + gap
                valueP.place(x, 0)
                removeP.place(width - removeP.width, fieldTop(keyP.height, removeP.height))
            }
        }
    }

    /** Centres a control on a text field's box (its first 56 dp, above any supporting text), never above 0. */
    private fun MeasureScope.fieldTop(fieldHeight: Int, height: Int): Int =
        ((minOf(fieldHeight, 64.dp.roundToPx()) - height) / 2).coerceAtLeast(0)
}

/** The extra's type: a small outlined button that opens a menu of every type. */
@Composable
private fun TypeMenu(type: ExtraType, enabled: Boolean, onSelect: (ExtraType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
            // The default 24 dp padding leaves "string" no room beside the arrow in the 104 dp column.
            contentPadding = PaddingValues(start = 12.dp, end = 4.dp),
        ) {
            Text(type.name.lowercase(), fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, "Extra type", Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ExtraType.entries.forEach { t ->
                DropdownMenuItem(
                    text = { Text(t.name.lowercase(), fontFamily = FontFamily.Monospace) },
                    onClick = { open = false; onSelect(t) },
                )
            }
        }
    }
}
