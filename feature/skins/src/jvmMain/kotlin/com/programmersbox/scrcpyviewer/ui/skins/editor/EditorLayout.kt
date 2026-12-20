package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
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
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.ContrastWarning
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.editor.InspectOrCode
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

/** From this width (to [WideMinWidth]) the parts list is the `Part` dropdown at the top of the inspector. Narrower, the inspector moves under the preview. */
internal val MediumMinWidth = 840.dp

private val PartsListWidth = 240.dp
private val InspectorWidth = 320.dp
private val PreviewMinHeight = 200.dp
private val CodeMinHeight = 160.dp
private const val CodeShare = 0.4f
private const val NarrowBottomShare = 0.5f

internal enum class EditorShape { Wide, Medium, Narrow }

internal fun editorShape(width: Dp): EditorShape = when {
    width >= WideMinWidth -> EditorShape.Wide
    width >= MediumMinWidth -> EditorShape.Medium
    else -> EditorShape.Narrow
}

private enum class LayoutSlot { Side, Preview, Inspector, Code }

/**
 * The editor's three shapes, switched by the window's [width]. Wide (1100 dp and up): [partsList] (240 dp), the
 * [preview], and the [inspector] (320 dp), with [code] under the preview when [showCode]. Medium (840 to 1099): the
 * [preview] beside the [inspector], with the [partPicker] (the `Part` dropdown) at the top of the inspector's column
 * and [code] under the preview when [showCode]. Narrow (under 840): the [partPicker] above the preview, and under it
 * the [inspector] or the [code], by [inspectOrCode]. The preview takes the remaining height, at least 200 dp; code
 * takes 40% of the height (at least 160 dp) while shown, less if the preview would be left under 200 dp; the narrow
 * panel under the preview takes half. A switch of shape glides ([glideOnFlip]); a drag inside a shape follows in the
 * same frame. Code's height glides open and shut with [layoutFraction], or snaps while it fades under reduced motion
 * (not in the narrow shape, where the panel keeps its height and Inspect and Code crossfade in it, or swap at once under reduced motion).
 */
@Composable
internal fun EditorLayout(
    width: Dp,
    showCode: Boolean,
    partsList: @Composable () -> Unit,
    preview: @Composable () -> Unit,
    code: @Composable () -> Unit,
    partPicker: @Composable () -> Unit = {},
    inspector: @Composable () -> Unit = {},
    inspectOrCode: InspectOrCode = InspectOrCode.Inspect,
) {
    val shape = editorShape(width)
    val narrow = shape == EditorShape.Narrow
    val reduce = LocalReduceMotion.current
    val fraction = layoutFraction(showCode, glide = !reduce)
    val latestShow by rememberUpdatedState(showCode)
    val animatedCode by remember { derivedStateOf { latestShow || fraction.value > 0.001f } }
    // Narrow: Inspect and Code crossfade in one panel (0 is the inspector, 1 the code); reduced motion snaps.
    val swap by animateFloatAsState(
        if (inspectOrCode == InspectOrCode.Code) 1f else 0f,
        if (reduce) snap() else tween(150),
    )
    val codePresent = if (narrow) swap > 0.001f else animatedCode
    val inspectorPresent = !narrow || swap < 0.999f
    val flips = remember { LayoutFlips() }
    val wide = shape == EditorShape.Wide
    LookaheadScope {
        // One glide per child: each keeps its own state.
        val scope = this
        Layout(
            content = {
                if (wide) Box(Modifier.layoutId(LayoutSlot.Side).glideOnFlip(scope, flips, enabled = !reduce)) { partsList() }
                else Box(Modifier.layoutId(LayoutSlot.Side).glideOnFlip(scope, flips, enabled = !reduce)) { partPicker() }
                Box(Modifier.layoutId(LayoutSlot.Preview).glideOnFlip(scope, flips, enabled = !reduce)) { preview() }
                if (inspectorPresent) {
                    val alpha = if (narrow) 1f - swap else 1f
                    Box(Modifier.layoutId(LayoutSlot.Inspector).glideOnFlip(scope, flips, enabled = !reduce).alpha(alpha)) { inspector() }
                }
                if (codePresent) {
                    // Under reduced motion the height snaps, so the code view fades in and out instead.
                    val alpha = if (narrow) swap else if (reduce) animateAlpha(showCode) else 1f
                    Box(Modifier.layoutId(LayoutSlot.Code).glideOnFlip(scope, flips, enabled = !reduce).alpha(alpha)) { code() }
                }
            },
            measurePolicy = remember(flips, shape, fraction) { EditorPolicy(flips, shape, fraction) },
        )
    }
}

@Composable
private fun animateAlpha(on: Boolean): Float = animateFloatAsState(if (on) 1f else 0f, tween(150)).value

private class EditorPolicy(
    flips: LayoutFlips,
    private val shape: EditorShape,
    private val fraction: State<Float>,
) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        noteShape(shape)
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val wide = shape == EditorShape.Wide
        val narrow = shape == EditorShape.Narrow
        fun find(slot: LayoutSlot) = measurables.firstOrNull { it.layoutId == slot }
        val side = find(LayoutSlot.Side)
        val previewM = find(LayoutSlot.Preview)
        val inspectorM = find(LayoutSlot.Inspector)
        val codeM = find(LayoutSlot.Code)

        val listW = if (wide) PartsListWidth.roundToPx().coerceAtMost(w) else 0
        val inspW = if (narrow) 0 else InspectorWidth.roundToPx().coerceAtMost(w - listW)
        val centerW = (w - listW - inspW).coerceAtLeast(0)

        if (narrow) {
            // The picker row, the preview, then one panel (the inspector or the code, crossfading) of a steady height.
            val picker = side?.measure(Constraints(maxWidth = w))
            val pickerH = picker?.height ?: 0
            val avail = (h - pickerH).coerceAtLeast(0)
            val hasPanel = inspectorM != null || codeM != null
            val bottomH = if (!hasPanel) 0 else
                min(max((avail * NarrowBottomShare).roundToInt(), CodeMinHeight.roundToPx()), (avail - PreviewMinHeight.roundToPx()).coerceAtLeast(0))
            val previewH = (avail - bottomH).coerceAtLeast(0)
            val previewP = previewM?.measure(Constraints.fixed(w, previewH))
            val inspectorP = inspectorM?.measure(Constraints.fixed(w, bottomH))
            val codeP = codeM?.measure(Constraints.fixed(w, bottomH))
            return layout(w, h) {
                picker?.place(0, 0)
                previewP?.place(0, pickerH)
                inspectorP?.place(0, pickerH + previewH)
                codeP?.place(0, pickerH + previewH)
            }
        }

        // Wide: the parts list on the left. Medium: the Part dropdown tops the inspector's column.
        val list = if (wide) side?.measure(Constraints.fixed(listW, h)) else null
        val picker = if (wide) null else side?.measure(Constraints(maxWidth = inspW))
        val pickerH = picker?.height ?: 0
        val inspectorP = inspectorM?.measure(Constraints.fixed(inspW, (h - pickerH).coerceAtLeast(0)))

        val full = min(max((h * CodeShare).roundToInt(), CodeMinHeight.roundToPx()), (h - PreviewMinHeight.roundToPx()).coerceAtLeast(0))
        val codeH = if (codeM == null) 0 else (full * fraction.value).roundToInt().coerceIn(0, h)
        val previewH = (h - codeH).coerceAtLeast(0)
        val previewP = previewM?.measure(Constraints.fixed(centerW, previewH))
        val codeP = codeM?.measure(Constraints.fixed(centerW, codeH))
        return layout(w, h) {
            list?.place(0, 0)
            previewP?.place(listW, 0)
            codeP?.place(listW, previewH)
            picker?.place(listW + centerW, 0)
            inspectorP?.place(listW + centerW, pickerH)
        }
    }
}

/**
 * The `Part` dropdown the medium and narrow shapes use in place of the parts list: a button showing the picked part
 * that opens a styled menu with the same parts, each slot with its swatch. The menu sits outside any toolbar.
 */
@Composable
internal fun PartDropdown(
    picked: SkinPart,
    swatches: Map<SkinSlot, Color>,
    onPick: (SkinPart) -> Unit,
    modifier: Modifier = Modifier,
    warnings: List<ContrastWarning> = emptyList(),
    images: Set<SkinSlot> = emptySet(),
) {
    var open by remember { mutableStateOf(false) }
    Row(modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Part", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { open = true }) {
                Column(Modifier.padding(end = 4.dp)) {
                    Text(
                        when (picked) {
                            SkinPart.ColorsAndType -> ColorsAndTypeLabel
                            is SkinPart.Slot -> picked.slot.json
                        },
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if ((picked as? SkinPart.Slot)?.slot in images) ImageTag()
                }
                val pickedWarnings = when (picked) {
                    SkinPart.ColorsAndType -> warnings
                    is SkinPart.Slot -> warnings.filter { it.check.slot == picked.slot }
                }
                if (pickedWarnings.isNotEmpty()) {
                    ContrastDot(pickedWarnings, Modifier.padding(end = 6.dp))
                }
                Text("▾")
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(ColorsAndTypeLabel, fontWeight = if (picked == SkinPart.ColorsAndType) FontWeight.Bold else null)
                            if (warnings.isNotEmpty()) ContrastDot(warnings)
                        }
                    },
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
                                    Column {
                                        Text(slot.json, fontWeight = if ((picked as? SkinPart.Slot)?.slot == slot) FontWeight.Bold else null)
                                        if (slot in images) ImageTag()
                                    }
                                    val slotWarnings = warnings.filter { it.check.slot == slot }
                                    if (slotWarnings.isNotEmpty()) ContrastDot(slotWarnings)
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

/** The small "image" label under a part that is drawn with a picture. */
@Composable
private fun ImageTag() = Text("image", maxLines = 1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
