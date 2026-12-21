package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.ContrastWarning
import com.programmersbox.scrcpyviewer.skins.ResolvedSkinSpec
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.argb
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.RowOrigin
import com.programmersbox.scrcpyviewer.ui.common.highlightContainer
import com.programmersbox.scrcpyviewer.ui.common.highlightPart
import com.programmersbox.scrcpyviewer.ui.common.rememberRowHighlight
import com.programmersbox.scrcpyviewer.ui.common.rowOrigin
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.materialRows
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlin.math.floor

/** The parts list's groups, each with its slots in display order. */
internal val PartGroups: List<Pair<String, List<SkinSlot>>> = listOf(
    "Window" to listOf(SkinSlot.Window, SkinSlot.TitleBar),
    "Navigation" to listOf(SkinSlot.Rail, SkinSlot.RailItem, SkinSlot.Tab, SkinSlot.Segmented),
    "Content" to listOf(SkinSlot.Panel, SkinSlot.Card, SkinSlot.ListRow, SkinSlot.Badge, SkinSlot.Progress, SkinSlot.Scrollbar),
    "Buttons" to listOf(
        SkinSlot.Button, SkinSlot.OutlinedButton, SkinSlot.TonalButton, SkinSlot.TextButton, SkinSlot.IconButton, SkinSlot.Chip,
    ),
    "Inputs" to listOf(
        SkinSlot.SwitchTrack, SkinSlot.SwitchThumb, SkinSlot.Checkbox, SkinSlot.Radio, SkinSlot.Slider, SkinSlot.Field,
    ),
    "Overlays" to listOf(SkinSlot.Menu, SkinSlot.MenuItem, SkinSlot.Dialog, SkinSlot.Tooltip, SkinSlot.Snackbar),
)

/** The row label of the colors-and-type part. */
internal const val ColorsAndTypeLabel = "Colors & type"

/**
 * One swatch color per slot of [spec]: a solid fill's color, a gradient's first color or a pattern's `color`. A slot
 * with no fill, or whose color doesn't resolve, gets none.
 */
internal fun slotSwatches(spec: ResolvedSkinSpec): Map<SkinSlot, Color> = buildMap {
    for ((slot, recipe) in spec.recipes) {
        val color: SkinColor = when (val fill = recipe.fill) {
            is SkinFill.Solid -> fill.color
            is SkinFill.Gradient -> fill.colors.firstOrNull()
            is SkinFill.Pattern -> fill.color
            is SkinFill.Image -> null
            null -> null
        } ?: continue
        spec.argb(color)?.let { put(slot, Color(it.toInt())) }
    }
}

/** The slots whose fill, own or inherited (the spec is resolved), is an image. */
internal fun slotImages(spec: ResolvedSkinSpec): Set<SkinSlot> =
    spec.recipes.filterValues { it.fill is SkinFill.Image }.keys

/** `<check label>: <ratio>:1, needs <needed>:1`, the ratio cut (not rounded) to one decimal so a failing check never reads as passing. */
internal fun contrastTooltip(warning: ContrastWarning): String {
    val needed = warning.check.needed
    val shown = if (needed == floor(needed)) needed.toInt().toString() else needed.toString()
    return "${warning.check.label}: ${floor(warning.ratio * 10) / 10}:1, needs $shown:1"
}

/**
 * Colors & type, then every slot by group, each with its JSON name and a swatch. [picked] is highlighted. A slot a
 * failing contrast check names gets an `error`-colored dot, and so does Colors & type when any check fails; the dot's
 * tooltip says which check and by how much.
 */
@Composable
internal fun PartsList(
    picked: SkinPart,
    swatches: Map<SkinSlot, Color>,
    onPick: (SkinPart) -> Unit,
    modifier: Modifier = Modifier,
    warnings: List<ContrastWarning> = emptyList(),
    images: Set<SkinSlot> = emptySet(),
) {
    val highlight = rememberRowHighlight()
    val material = materialRows
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(8.dp).selectableGroup()
            .then(if (material) Modifier.highlightContainer(highlight) else Modifier),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PartRow(ColorsAndTypeLabel, null, false, warnings, picked == SkinPart.ColorsAndType, material, highlight) { onPick(SkinPart.ColorsAndType) }
        for ((group, slots) in PartGroups) {
            Text(
                group,
                Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
            )
            for (slot in slots) {
                PartRow(slot.json, swatches[slot], slot in images, warnings.filter { it.check.slot == slot }, (picked as? SkinPart.Slot)?.slot == slot, material, highlight) { onPick(SkinPart.Slot(slot)) }
            }
        }
    }
}

@Composable
private fun PartRow(
    label: String,
    swatch: Color?,
    image: Boolean,
    warnings: List<ContrastWarning>,
    selected: Boolean,
    material: Boolean,
    highlight: com.programmersbox.scrcpyviewer.ui.common.RowHighlight,
    onClick: () -> Unit,
) {
    val shape = styledCorner(8.dp)
    val origin = remember { RowOrigin() }
    Row(
        Modifier.fillMaxWidth()
            .then(if (material) Modifier.selectionHighlightTarget(highlight.state, selected).rowOrigin(highlight, origin) else Modifier)
            .then(
                if (material) Modifier.clip(shape).highlightPart(highlight, shape, origin)
                else Modifier.listRow(selected, shape),
            )
            .clip(shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            if (image) {
                Text(
                    "image", maxLines = 1, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (warnings.isNotEmpty()) ContrastDot(warnings)
        if (swatch != null) {
            Box(
                Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(swatch)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)),
            )
        }
    }
}

/** The small error-colored dot on a row; hovering it lists each failing check. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContrastDot(warnings: List<ContrastWarning>, modifier: Modifier = Modifier) {
    val text = warnings.joinToString("\n") { contrastTooltip(it) }
    TooltipArea(tooltip = { LabelTooltip(text) }) {
        Box(
            modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error)
                .semantics { contentDescription = text },
        )
    }
}
