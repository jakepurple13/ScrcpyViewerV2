package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.BuiltinSkins
import com.programmersbox.scrcpyviewer.skins.SkinError
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.SkinWarning
import com.programmersbox.scrcpyviewer.skins.label
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.RowOrigin
import com.programmersbox.scrcpyviewer.ui.common.highlightContainer
import com.programmersbox.scrcpyviewer.ui.common.highlightPart
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.rememberRowHighlight
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.common.rowOrigin
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.isDark
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.materialRows
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlin.math.roundToInt

/** Below this section width a row's tags wrap under its name (a 520 dp window leaves about 340 dp). */
private val TagsInlineMinWidth = 420.dp

/** The skins under the Custom tile: the picked skin's banner, the rows, and the buttons. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SkinSection(b: SettingsBindings) {
    val skins = b.state.skins
    val pickedId = b.state.settings.customSkin ?: BuiltinSkins.first.value
    val picked = skins.firstOrNull { it.entry.id.value == pickedId }
    var newDialog by remember { mutableStateOf(false) }
    val reduceMotion = LocalReduceMotion.current
    val enter = if (reduceMotion) fadeIn() else expandVertically(layoutSpring()) + fadeIn()
    val exit = if (reduceMotion) fadeOut() else shrinkVertically(layoutSpring()) + fadeOut()
    val dark = b.state.settings.themeMode.isDark()
    // Each block carries its own gap below it: a folded block then leaves no gap behind.
    Column {
        Text(
            "Pure black, Neon and Color palette are hidden while Custom is on: the skin sets every color.",
            Modifier.padding(bottom = 12.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val bannerText = picked?.let { SkinBanner(it.entry.fileName ?: it.entry.name, it.entry.error, it.hasLastGood) }
        // Kept while the banner folds away, so it keeps its words as it goes.
        val lastBanner = remember { arrayOf<String?>(null) }
        if (bannerText != null) lastBanner[0] = bannerText
        AnimatedVisibility(bannerText != null, enter = enter, exit = exit) {
            Box(Modifier.padding(bottom = 12.dp)) { Banner(bannerText ?: lastBanner[0].orEmpty()) }
        }
        Text("Skin", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Files in the skins folder. Pick one, or make your own.",
            Modifier.padding(top = 2.dp, bottom = 12.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BoxWithConstraints(Modifier.padding(bottom = 12.dp)) {
            val tagsInline = maxWidth >= TagsInlineMinWidth
            val bar = swatchWidth(maxWidth)
            val highlight = rememberRowHighlight()
            val material = materialRows
            Column(
                Modifier.fillMaxWidth().selectableGroup().then(if (material) Modifier.highlightContainer(highlight) else Modifier),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Keyed by skin, so an insert above keeps each row's open ⋮ and highlight origin on its own skin.
                AnimatedEach(skins, keyOf = { it.entry.id }, enter = enter, exit = exit) { row ->
                    SkinListRow(row, selected = row.entry.id.value == pickedId, tagsInline, bar, material, highlight, dark, b.actions)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Nothing to edit when the picked skin isn't in the list or its file is gone.
            val editable = picked != null && picked.entry.error != SkinError.Missing
            if (picked == null || picked.entry.id.isBuiltin) {
                Button(onClick = { b.actions.onDuplicateSkinToEdit(SkinId(pickedId)) }, enabled = editable) { Text("Duplicate to edit", maxLines = 1) }
            } else {
                Button(onClick = { picked.entry.fileName?.let(b.actions.onEditSkin) }, enabled = editable) { Text("Edit skin", maxLines = 1) }
            }
            OutlinedButton(onClick = { newDialog = true }) { Text("New skin…", maxLines = 1) }
            OutlinedButton(onClick = b.actions.onImportSkin) { Text("Import…", maxLines = 1) }
            OutlinedButton(onClick = b.actions.onOpenSkinsFolder) { Text("Open skins folder", maxLines = 1) }
        }
    }
    if (newDialog) {
        NewSkinDialog(
            startFrom = listOf("Material") + skins.filter { it.entry.error == null }.map { it.entry.name },
            onCancel = { newDialog = false },
            onCreate = { name, from -> newDialog = false; b.actions.onNewSkin(name, from) },
        )
    }
}

/** What to tell about the picked skin, or null when it is fine. */
private fun SkinBanner(file: String, error: SkinError?, hasLastGood: Boolean): String? {
    val showing = if (hasLastGood) "Showing its last good version." else "Showing Material."
    return when (error) {
        null -> null
        SkinError.Missing ->
            if (hasLastGood) "$file is gone. Using its last look until Scrcpy Vwr restarts, then Material."
            else "$file is gone. Showing Material."
        is SkinError.Parse ->
            if (error.line != null) "$file has an error on line ${error.line}. $showing"
            else "$file has an error: ${error.message}. $showing"
        else -> "$file has an error: ${error.label()}. $showing"
    }
}

@Composable
private fun Banner(text: String) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.errorContainer).padding(10.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

@Composable
private fun SkinListRow(
    row: SkinRow,
    selected: Boolean,
    tagsInline: Boolean,
    swatchWidth: Dp,
    material: Boolean,
    highlight: com.programmersbox.scrcpyviewer.ui.common.RowHighlight,
    dark: Boolean,
    actions: SettingsActions,
) {
    val entry = row.entry
    val shape = styledCorner(12.dp)
    val origin = remember { RowOrigin() }
    val usable = entry.error == null
    val tags = skinTags(row)
    Row(
        Modifier.fillMaxWidth()
            .then(if (material) Modifier.selectionHighlightTarget(highlight.state, selected).rowOrigin(highlight, origin) else Modifier)
            .then(
                if (material) Modifier.clip(shape).highlightPart(highlight, shape, origin)
                else Modifier.listRow(selected, shape),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // An errored skin is dimmed and can't be picked, but its ⋮ still works (Delete, Show in folder).
        Row(
            Modifier.weight(1f).clip(shape).alpha(if (usable) 1f else 0.5f)
                .selectable(selected = selected, enabled = usable, role = Role.RadioButton) { actions.onPickSkin(entry.id) }
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Swatches(if (dark) row.darkSwatches else row.swatches, swatchWidth)
            TagsMorph(
                stacked = !tagsInline && tags.isNotEmpty(),
                modifier = Modifier.weight(1f),
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(entry.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            skinSubtitle(row),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                tags = { if (tags.isNotEmpty()) Tags(tags, entry.error != null) },
            )
        }
        if (entry.error != SkinError.Missing) SkinMenu(row, actions)
        else Box(Modifier.size(48.dp))
    }
}

private val TagGap = 8.dp
private val StackedTagGap = 4.dp
private val InlineTagMaxWidth = 160.dp

/**
 * A skin's name and the tags beside it ([stacked] false) or under it. A switch glides with [layoutSpring] (a fraction
 * from inline to stacked); under reduce motion it snaps. Sizes follow the incoming width directly, so a window drag
 * never lags: only the switch animates.
 */
@Composable
private fun TagsMorph(stacked: Boolean, text: @Composable () -> Unit, tags: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val target = if (stacked) 1f else 0f
    val fraction = remember { Animatable(target) }
    LaunchedEffect(target, reduceMotion) {
        if (reduceMotion) fraction.snapTo(target) else fraction.animateTo(target, layoutSpring())
    }
    Layout({ Box { text() }; Box { tags() } }, modifier) { measurables, constraints ->
        val f = fraction.value
        val maxW = constraints.maxWidth
        val gap = TagGap.roundToPx()
        val tagMax = if (stacked) maxW else minOf(InlineTagMaxWidth.roundToPx(), maxW)
        val tagP = measurables[1].measure(Constraints(maxWidth = tagMax))
        val hasTags = tagP.width > 0
        // Text width runs from "beside the tags" to the full width as the fraction goes to 1.
        val besideW = if (hasTags) (maxW - tagP.width - gap).coerceAtLeast(0) else maxW
        val textW = (besideW + (maxW - besideW) * f).roundToInt().coerceIn(0, maxW)
        val textP = measurables[0].measure(Constraints(maxWidth = textW))
        val stackGap = if (hasTags) StackedTagGap.roundToPx() else 0
        val inlineH = maxOf(textP.height, tagP.height)
        val stackedH = textP.height + stackGap + tagP.height
        val h = (inlineH + (stackedH - inlineH) * f).roundToInt().coerceAtLeast(0)
        layout(maxW, h) {
            val textY = ((inlineH - textP.height) / 2f) * (1f - f)
            val tagY = (inlineH - tagP.height) / 2f + ((textP.height + stackGap).toFloat() - (inlineH - tagP.height) / 2f) * f
            val tagX = (maxW - tagP.width) * (1f - f)
            textP.place(0, textY.roundToInt())
            tagP.place(tagX.roundToInt().coerceAtLeast(0), tagY.roundToInt())
        }
    }
}

private fun skinSubtitle(row: SkinRow): String = when {
    row.entry.fileName == null -> "Built in · read only"
    row.extends != null -> "${row.entry.fileName} · extends ${row.extends}"
    else -> row.entry.fileName!!
}

/** The error text, or the contrast count and the first missing font. */
private fun skinTags(row: SkinRow): List<String> {
    row.entry.error?.let { return listOf(it.label()) }
    val warnings = row.entry.warnings
    val contrast = warnings.count { it is SkinWarning.Contrast }
    val font = warnings.filterIsInstance<SkinWarning.FontMissing>().firstOrNull()
    return listOfNotNull(
        if (contrast > 0) "$contrast contrast" else null,
        font?.let { "Font missing: ${it.family}" },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tags(tags: List<String>, error: Boolean) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        tags.forEach { tag ->
            Text(
                tag,
                Modifier.clip(RoundedCornerShape(6.dp))
                    .background(if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The swatch bars thin from 10 dp to 4 dp as the list narrows (a 360 dp window leaves about 150 dp), so the name keeps
 * room. It follows the width directly, so a window drag doesn't lag.
 */
private fun swatchWidth(listWidth: Dp): Dp = ((listWidth - 150.dp) / 5).coerceIn(4.dp, 10.dp)

/** window, panel, primary, secondaryContainer, onSurface: five bars, 28 dp tall; grey bars while the skin has an error. */
@Composable
private fun Swatches(colors: List<Long>, barWidth: Dp) {
    Row(Modifier.clip(RoundedCornerShape(6.dp))) {
        repeat(5) { i ->
            val color = colors.getOrNull(i)?.let { Color(it) } ?: MaterialTheme.colorScheme.outlineVariant
            Box(Modifier.size(width = barWidth, height = 28.dp).background(color))
        }
    }
}

@Composable
private fun SkinMenu(row: SkinRow, actions: SettingsActions) {
    val entry = row.entry
    var open by remember { mutableStateOf(false) }
    fun item(label: String, run: () -> Unit) = label to run
    val items = if (entry.fileName == null) {
        listOf(
            item("Duplicate") { actions.onDuplicateSkin(entry.id) },
            item("Export…") { actions.onExportSkin(entry.id) },
        )
    } else {
        listOf(
            item("Edit") { actions.onEditSkin(entry.fileName!!) },
            item("Duplicate") { actions.onDuplicateSkin(entry.id) },
            item("Export…") { actions.onExportSkin(entry.id) },
            item(revealLabel(OpenPlatform.current())) { actions.onRevealSkin(entry.fileName!!) },
            item("Delete") { actions.onAskDeleteSkin(entry.id) },
        )
    }
    Box {
        IconButton(onClick = { open = true }, Modifier.semantics { contentDescription = "Actions for ${entry.name}" }) {
            Icon(Icons.Filled.MoreVert, contentDescription = null)
        }
        DropdownMenu(open, { open = false }) {
            items.forEach { (label, run) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; run() })
            }
        }
    }
}
