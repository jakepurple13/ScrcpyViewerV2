package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** From this width the parts list sits beside the preview. */
internal val WideMinWidth = 1100.dp

/** From this width (to [WideMinWidth]) the parts list is the `Part` dropdown above the preview. Narrower is the same, with a narrower toolbar. */
internal val MediumMinWidth = 840.dp

private val PartsListWidth = 240.dp
private val PreviewMinHeight = 200.dp
private val CodeMinHeight = 160.dp
private const val CodeShare = 0.4f

internal enum class EditorShape { Wide, Medium, Narrow }

internal fun editorShape(width: Dp): EditorShape = when {
    width >= WideMinWidth -> EditorShape.Wide
    width >= MediumMinWidth -> EditorShape.Medium
    else -> EditorShape.Narrow
}

/**
 * The editor's three shapes, switched by the window's [width]. Wide (1100 dp and up): [partsList] (240 dp) beside
 * the [preview], with [code] under the preview when [showCode]. Medium (840 to 1099) and narrow (under 840): the
 * [partPicker] (the `Part` dropdown) above the preview, with [code] under it. The preview takes the remaining height,
 * at least 200 dp; code takes 40% of the height (at least 160 dp) while shown, less if the preview would be left
 * under 200 dp. A switch of shape glides ([glideOnFlip]); a drag inside a shape follows in the same frame. Code's
 * height glides open and shut with [layoutFraction], or snaps while it fades under reduced motion.
 */
@Composable
fun EditorLayout(
    width: Dp,
    showCode: Boolean,
    partsList: @Composable () -> Unit,
    preview: @Composable () -> Unit,
    code: @Composable () -> Unit,
    partPicker: @Composable () -> Unit = {},
) {
    val shape = editorShape(width)
    val reduce = LocalReduceMotion.current
    val fraction = layoutFraction(showCode, glide = !reduce)
    val latestShow by rememberUpdatedState(showCode)
    val codePresent by remember { derivedStateOf { latestShow || fraction.value > 0.001f } }
    val flips = remember { LayoutFlips() }
    val wide = shape == EditorShape.Wide
    LookaheadScope {
        // One glide per child: each keeps its own state.
        val scope = this
        Layout(
            content = {
                if (wide) Box(Modifier.glideOnFlip(scope, flips, enabled = !reduce)) { partsList() }
                else Box(Modifier.glideOnFlip(scope, flips, enabled = !reduce)) { partPicker() }
                Box(Modifier.glideOnFlip(scope, flips, enabled = !reduce)) { preview() }
                if (codePresent) {
                    // Under reduced motion the height snaps, so the code view fades in and out instead.
                    val alpha = if (reduce) animateAlpha(showCode) else 1f
                    Box(Modifier.glideOnFlip(scope, flips, enabled = !reduce).alpha(alpha)) { code() }
                }
            },
            measurePolicy = remember(flips, shape, codePresent, fraction) { EditorPolicy(flips, shape, codePresent, fraction) },
        )
    }
}

@Composable
private fun animateAlpha(on: Boolean): Float = animateFloatAsState(if (on) 1f else 0f, tween(150)).value

private class EditorPolicy(
    flips: LayoutFlips,
    private val shape: EditorShape,
    private val hasCode: Boolean,
    private val fraction: State<Float>,
) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        noteShape(shape)
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val wide = shape == EditorShape.Wide
        val listW = if (wide) PartsListWidth.roundToPx().coerceAtMost(w) else 0
        val rightW = w - listW
        val side = measurables[0]
        val previewM = measurables[1]
        val codeM = measurables.getOrNull(2).takeIf { hasCode }

        // The dropdown row is as tall as it is; the parts list takes the full height beside the rest.
        val picker: Placeable? = if (wide) null else side.measure(Constraints(maxWidth = w))
        val pickerH = picker?.height ?: 0
        val list: Placeable? = if (wide) side.measure(Constraints.fixed(listW, h)) else null
        val avail = (h - pickerH).coerceAtLeast(0)

        val full = min(max((h * CodeShare).roundToInt(), CodeMinHeight.roundToPx()), (avail - PreviewMinHeight.roundToPx()).coerceAtLeast(0))
        val codeH = if (codeM == null) 0 else (full * fraction.value).roundToInt().coerceIn(0, avail)
        val previewH = (avail - codeH).coerceAtLeast(0)
        val previewP = previewM.measure(Constraints.fixed(rightW, previewH))
        val codeP = codeM?.measure(Constraints.fixed(rightW, codeH))
        return layout(w, h) {
            list?.place(0, 0)
            picker?.place(0, 0)
            previewP.place(listW, pickerH)
            codeP?.place(listW, pickerH + previewH)
        }
    }
}

/**
 * The `Part` dropdown the medium and narrow shapes use in place of the parts list: a button showing the picked part
 * that opens a styled menu with the same parts, each slot with its swatch. The menu sits outside any toolbar.
 */
@Composable
fun PartDropdown(
    picked: SkinPart,
    swatches: Map<SkinSlot, Color>,
    onPick: (SkinPart) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Row(modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Part", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { open = true }) {
                Text(
                    when (picked) {
                        SkinPart.ColorsAndType -> ColorsAndTypeLabel
                        is SkinPart.Slot -> picked.slot.json
                    },
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 4.dp),
                )
                Text("▾")
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(
                    text = { Text(ColorsAndTypeLabel, fontWeight = if (picked == SkinPart.ColorsAndType) FontWeight.Bold else null) },
                    onClick = {
                        open = false
                        onPick(SkinPart.ColorsAndType)
                    },
                )
                for ((group, slots) in PartGroups) {
                    Text(
                        group,
                        Modifier.padding(start = 12.dp, top = 8.dp, bottom = 2.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    for (slot in slots) {
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(slot.json, fontWeight = if (picked == SkinPart.Slot(slot)) FontWeight.Bold else null)
                                    swatches[slot]?.let {
                                        Box(
                                            Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)).background(it)
                                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)),
                                        )
                                    }
                                }
                            },
                            onClick = {
                                open = false
                                onPick(SkinPart.Slot(slot))
                            },
                        )
                    }
                }
            }
        }
    }
}
