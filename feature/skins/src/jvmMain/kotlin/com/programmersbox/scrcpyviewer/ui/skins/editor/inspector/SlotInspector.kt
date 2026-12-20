package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.LaunchedEffect
import com.programmersbox.scrcpyviewer.ui.common.collapseSpring
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.LineStyle
import com.programmersbox.scrcpyviewer.skins.PatternKind
import com.programmersbox.scrcpyviewer.skins.Recipe
import com.programmersbox.scrcpyviewer.skins.SkinBorder
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinOffset
import com.programmersbox.scrcpyviewer.skins.SkinShadow
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.editor.RecipeField
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorState
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.skins.editor.inheritedRecipe
import com.programmersbox.scrcpyviewer.skins.editor.recipeAt
import com.programmersbox.scrcpyviewer.skins.editor.resetField
import com.programmersbox.scrcpyviewer.skins.editor.withRecipe
import com.programmersbox.scrcpyviewer.skins.editor.imageAt
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import java.nio.file.Path
import kotlin.math.roundToInt

private const val PillCorner = 999f
private const val DefaultCorner = 12f

private enum class FillKind(val label: String) { None("None"), Color("Color"), Gradient("Gradient"), Pattern("Pattern") }

private val FillOptions = FillKind.entries.map { SegmentOption<FillKind?>(it, it.label) }

private val BorderLabels = mapOf(
    BorderKind.None to "None",
    BorderKind.Outline to "Outline",
    BorderKind.Bevel to "Bevel",
    BorderKind.BevelIn to "Bevel in",
    BorderKind.Soft to "Soft",
    BorderKind.SoftIn to "Soft in",
)
private val BorderOptions = BorderKind.entries.map { SegmentOption<BorderKind?>(it, BorderLabels.getValue(it)) }

private val LineOptions = listOf(
    SegmentOption<LineStyle?>(LineStyle.Solid, "Solid"),
    SegmentOption<LineStyle?>(LineStyle.Dashed, "Dashed"),
    SegmentOption<LineStyle?>(LineStyle.Dotted, "Dotted"),
    SegmentOption<LineStyle?>(LineStyle.Double, "Double"),
)

private val PatternOptions = listOf(
    SegmentOption<PatternKind?>(PatternKind.Scanlines, "Scanlines"),
    SegmentOption<PatternKind?>(PatternKind.Dither, "Dither"),
    SegmentOption<PatternKind?>(PatternKind.Checker, "Checker"),
    SegmentOption<PatternKind?>(PatternKind.Dots, "Dots"),
    SegmentOption<PatternKind?>(PatternKind.Noise, "Noise"),
)

private val StateLabels = mapOf(
    SkinState.Hover to "Hover",
    SkinState.Pressed to "Pressed",
    SkinState.Selected to "Selected",
    SkinState.Checked to "Checked",
    SkinState.Focus to "Focus",
    SkinState.Disabled to "Disabled",
)

/**
 * The inspector of the picked slot: the state row, `Show in preview`, then one row per recipe field. A value the skin
 * doesn't set shows what it inherits, dimmed, with `Reset` once it is set. Each slider sends
 * `<slot>/<state>/<field>` as its gesture and [onDone] when the drag ends; every other change is its own undo step.
 * [fonts] are the installed families for the `Font` menu. Without a parsed draft, or while the draft has an error, no
 * controls show.
 */
@Composable
internal fun SlotInspector(
    state: SkinEditorState,
    lookup: (String) -> SkinFile?,
    fonts: Set<String>,
    onEdit: (SkinFile, Any?) -> Unit,
    onDone: () -> Unit,
    onPickState: (SkinState?) -> Unit,
    onToggleForce: () -> Unit,
    modifier: Modifier = Modifier,
    images: ImageActions? = null,
    imageFile: (String) -> Path? = { null },
) {
    val part = state.picked as? SkinPart.Slot
    val file = state.file
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.error != null) {
            InspectorOffNotice()
            return@Column
        }
        if (part == null || file == null) return@Column

        val dark = state.previewDark
        val tokens = state.looks?.let { if (dark) it.dark else it.light }?.colors.orEmpty()
        val inherited = remember(file, part, dark, lookup) { inheritedRecipe(file, part.slot, part.state, dark, lookup) } ?: Recipe()
        val e = Editing(file, part.slot, part.state, file.recipeAt(part.slot, part.state), inherited, tokens, !state.readOnly, onEdit, onDone)

        StateRow(part.slot, part.state, onPickState)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Show in preview", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(checked = state.forcePreview, onCheckedChange = { onToggleForce() })
        }
        UnknownEntriesNote(state.notes.size)

        val own = file.imageAt(part.slot, part.state)
        // A state that sets no fill draws Normal's image: it stays in the image section, dimmed.
        val inheritsImage = own == null && part.state != null && e.own.fill == null && file.imageAt(part.slot, null) != null
        val image = own ?: if (inheritsImage) file.imageAt(part.slot, null) else null
        if (images != null) DrawWithRow(image != null, inheritsImage, e.enabled, images) { e.put(e.own.copy(fill = SkinFill.Solid(SkinColor.Token("surface")))) }
        FillOrImage(image, inheritsImage, part, file, imageFile, e, images, state.notes)
        Column {
            TextRow(e)
            val reduce = LocalReduceMotion.current
            AnimatedVisibility(
                visible = image == null,
                enter = if (reduce) EnterTransition.None else expandVertically(layoutSpring()) + fadeIn(tween(150)),
                exit = if (reduce) ExitTransition.None else shrinkVertically(collapseSpring()) + fadeOut(tween(100)),
            ) {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { BorderRows(e) }
            }
        }
        CornerRow(e)
        ShadowRows(e)
        NudgeRow(e)
        BrightnessRow(e)
        FontRow(e, fonts)
    }
}

private enum class DrawKind(val label: String) { Recipe("Recipe"), Image("Image") }

private val DrawOptions = DrawKind.entries.map { SegmentOption<DrawKind?>(it, it.label) }

/** `Draw with`: a recipe or an image. Choosing Image with no image yet asks for a file; cancelling leaves Recipe. */
@Composable
private fun DrawWithRow(isImage: Boolean, inherited: Boolean, enabled: Boolean, images: ImageActions, ownFill: () -> Unit) {
    ChoiceRow(
        "Draw with", DrawOptions, if (isImage) DrawKind.Image else DrawKind.Recipe,
        { kind ->
            when {
                kind == DrawKind.Image && !isImage -> images.replace()
                // A state that inherits Normal's image opts out with its own plain fill.
                kind == DrawKind.Recipe && inherited -> ownFill()
                kind == DrawKind.Recipe && isImage -> images.recipe()
            }
        },
        enabled, inherited = inherited,
    )
}

/** The fill rows, or the image section; they fade into each other and the height glides (a snap under reduced motion). */
@Composable
private fun FillOrImage(
    image: SkinFill.Image?,
    inherited: Boolean,
    part: SkinPart.Slot,
    file: SkinFile,
    imageFile: (String) -> Path?,
    e: Editing,
    images: ImageActions?,
    notes: List<String>,
) {
    if (images == null) {
        FillRows(e)
        return
    }
    val reduce = LocalReduceMotion.current
    // The section fades out after the part went back to Recipe: it keeps the image it last drew.
    var held by remember(part) { mutableStateOf(image) }
    LaunchedEffect(image) { if (image != null) held = image }
    AnimatedContent(
        targetState = image != null,
        transitionSpec = {
            if (reduce) {
                (EnterTransition.None togetherWith ExitTransition.None).using(null)
            } else {
                (fadeIn(tween(150)) togetherWith fadeOut(tween(100))).using(SizeTransform(clip = false) { _, _ -> layoutSpring() })
            }
        },
        label = "image or recipe",
    ) { isImage ->
        val shown = image ?: held
        if (isImage && shown != null) {
            ImageSection(shown, part.slot, part.state, file, imageFile, e.enabled, images, notes = notes, inherited = inherited)
        } else {
            FillRows(e)
        }
    }
}

/** Shown in place of every control while the draft has a code error. */
@Composable
internal fun InspectorOffNotice() = Text("Fix the code error to use the inspector.", style = MaterialTheme.typography.bodyMedium)

/** Warns that an inspector edit re-encodes the file and drops the parser's [count] unknown entries. Nothing for 0. */
@Composable
internal fun UnknownEntriesNote(count: Int) {
    if (count == 0) return
    Text(
        "Changes here rewrite the file and drop $count unknown entries. See Code.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** What one inspector row needs to read and write the picked slot's recipe. */
private class Editing(
    val file: SkinFile,
    val slot: SkinSlot,
    val state: SkinState?,
    val own: Recipe,
    val inherited: Recipe,
    val tokens: Map<String, Long>,
    val enabled: Boolean,
    private val onEdit: (SkinFile, Any?) -> Unit,
    val onDone: () -> Unit,
) {
    private fun gesture(field: String) = "${slot.json}/${state?.json ?: "normal"}/$field"

    /** Writes [recipe]; a [field] makes it part of a drag that is one undo step, null makes it its own step. */
    fun put(recipe: Recipe, field: String? = null) = onEdit(file.withRecipe(slot, state, recipe), field?.let(::gesture))

    fun reset(field: RecipeField) = onEdit(file.resetField(slot, state, field), null)

    fun argb(color: SkinColor?): Long? = when (color) {
        null -> null
        is SkinColor.Hex -> color.argb
        is SkinColor.Token -> tokens[color.name]?.let { base ->
            val a = ((base ushr 24 and 0xFFL) * (color.alphaPercent ?: 100) / 100.0).roundToInt().toLong()
            (a shl 24) or (base and 0xFFFFFFL)
        }
        SkinColor.Transparent -> 0L
    }
}

@Composable
private fun LabelText(label: String, inherited: Boolean) {
    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        if (inherited) {
            Text("inherited", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ResetButton(enabled: Boolean, onClick: () -> Unit) = TextButton(onClick = onClick, enabled = enabled) { Text("Reset") }

/** A label beside a segmented choice, which becomes an icon-less menu as the pane narrows. [onReset] adds `Reset`. */
@Composable
internal fun <T> ChoiceRow(
    label: String,
    options: List<SegmentOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    enabled: Boolean,
    inherited: Boolean = false,
    onReset: (() -> Unit)? = null,
) {
    AdaptiveRow(
        text = { LabelText(label, inherited) },
        control = { size ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AdaptiveSegmentedButtons(options, selected, onSelect, size, enabled = enabled, wholeLabels = true)
                if (onReset != null) ResetButton(enabled, onReset)
            }
        },
        textMin = 96.dp,
        fillControlWhenStacked = true,
    )
}

/** A part of a row above it, indented: a label beside its control. It has no `Reset` of its own. */
@Composable
internal fun SubRow(label: String, control: @Composable () -> Unit) {
    AdaptiveRow(
        text = { Text(label, style = MaterialTheme.typography.bodyMedium) },
        control = { Box(Modifier.inspectorControlWidth()) { control() } },
        modifier = Modifier.padding(start = 12.dp),
        textMin = 84.dp,
        fillControlWhenStacked = true,
    )
}

@Composable
private fun StateRow(slot: SkinSlot, state: SkinState?, onPick: (SkinState?) -> Unit) {
    val options = buildList {
        add(SegmentOption<SkinState?>(null, "Normal"))
        slot.states.sortedBy { it.ordinal }.forEach { add(SegmentOption<SkinState?>(it, StateLabels.getValue(it))) }
    }
    ChoiceRow("State", options, state, onPick, enabled = true)
}

@Composable
private fun SlotColor(
    e: Editing,
    value: SkinColor?,
    dim: Boolean,
    showReset: Boolean = false,
    onClear: () -> Unit = {},
    onChange: (SkinColor) -> Unit,
) {
    ColorField(
        value = if (dim) null else value,
        inherited = e.argb(value),
        tokens = e.tokens,
        enabled = e.enabled,
        onChange = { c -> if (c == null) onClear() else onChange(c) },
        showReset = showReset,
        onDone = e.onDone,
    )
}

private fun SkinFill?.kind(): FillKind? = when (this) {
    null -> null
    is SkinFill.Solid -> if (color == SkinColor.Transparent) FillKind.None else FillKind.Color
    is SkinFill.Gradient -> FillKind.Gradient
    is SkinFill.Pattern -> FillKind.Pattern
    is SkinFill.Image -> null
}

private fun SkinFill?.firstColor(): SkinColor? = when (this) {
    null -> null
    is SkinFill.Solid -> color.takeIf { it != SkinColor.Transparent }
    is SkinFill.Gradient -> colors.firstOrNull()
    is SkinFill.Pattern -> color
    is SkinFill.Image -> null
}

private fun newFill(kind: FillKind, from: SkinFill?): SkinFill {
    val color = from.firstColor() ?: SkinColor.Token("surface")
    return when (kind) {
        FillKind.None -> SkinFill.Solid(SkinColor.Transparent)
        FillKind.Color -> SkinFill.Solid(color)
        FillKind.Gradient -> SkinFill.Gradient(listOf(color, SkinColor.Token("surfaceContainerHigh")))
        FillKind.Pattern -> SkinFill.Pattern(PatternKind.Scanlines, from.firstColor() ?: SkinColor.Token("outline"))
    }
}

@Composable
private fun FillRows(e: Editing) {
    val shown = e.own.fill ?: e.inherited.fill
    val dim = e.own.fill == null
    fun put(fill: SkinFill, field: String? = null) = e.put(e.own.copy(fill = fill), field)
    ChoiceRow(
        "Fill", FillOptions, shown.kind(),
        { kind -> if (kind != null && kind != shown.kind()) put(newFill(kind, shown)) },
        e.enabled, inherited = dim, onReset = if (dim) null else ({ e.reset(RecipeField.Fill) }),
    )
    when (shown) {
        is SkinFill.Solid -> if (shown.color != SkinColor.Transparent) {
            SubRow("Color") { SlotColor(e, shown.color, dim) { put(SkinFill.Solid(it), "fill/color") } }
        }
        is SkinFill.Gradient -> {
            val first = shown.colors.firstOrNull() ?: SkinColor.Transparent
            val last = shown.colors.lastOrNull() ?: SkinColor.Transparent
            SubRow("From") {
                SlotColor(e, first, dim) {
                    put(shown.copy(colors = listOf(it) + shown.colors.drop(1)), "fill/from")
                }
            }
            SubRow("To") {
                SlotColor(e, last, dim) {
                    put(shown.copy(colors = shown.colors.dropLast(1) + it), "fill/to")
                }
            }
            SubRow("Angle") {
                DpSlider(
                    value = if (dim) null else shown.angle, inherited = shown.angle, range = 0f..360f, steps = 0, enabled = e.enabled,
                    onChange = { put(shown.copy(angle = it.roundToInt().toFloat()), "fill/angle") }, onDone = e.onDone,
                )
            }
        }
        is SkinFill.Pattern -> {
            ChoiceRow(
                "Pattern", PatternOptions, shown.kind,
                { k -> if (k != null) put(shown.copy(kind = k)) }, e.enabled,
            )
            SubRow("Color") { SlotColor(e, shown.color, dim) { put(shown.copy(color = it), "fill/pcolor") } }
            SubRow("On") {
                SlotColor(
                    e, shown.on, dim || shown.on == null, showReset = true,
                    onClear = { put(shown.copy(on = null)) },
                ) { put(shown.copy(on = it), "fill/on") }
            }
            SubRow("Size") {
                DpSlider(
                    value = if (dim) null else shown.sizeDp, inherited = shown.sizeDp, range = 1f..8f, steps = 0, enabled = e.enabled,
                    onChange = { put(shown.copy(sizeDp = it.roundToInt().toFloat()), "fill/size") }, onDone = e.onDone,
                )
            }
        }
        is SkinFill.Image, null -> Unit
    }
}

@Composable
private fun TextRow(e: Editing) {
    val shown = e.own.text ?: e.inherited.text
    InspectorRow("Text", set = e.own.text != null, onReset = { e.reset(RecipeField.Text) }, enabled = e.enabled) {
        ColorField(
            value = e.own.text,
            inherited = e.argb(shown),
            tokens = e.tokens,
            enabled = e.enabled,
            onChange = { c -> if (c != null) e.put(e.own.copy(text = c), "text") },
            showReset = false,
            onDone = e.onDone,
        )
    }
}

@Composable
private fun BorderRows(e: Editing) {
    val shown = e.own.border ?: e.inherited.border
    val dim = e.own.border == null
    fun put(border: SkinBorder, field: String? = null) = e.put(e.own.copy(border = border), field)
    ChoiceRow(
        "Border", BorderOptions, shown?.kind,
        { kind ->
            if (kind != null && kind != shown?.kind) {
                put(
                    if (kind == BorderKind.Outline) {
                        SkinBorder(kind, shown?.widthDp ?: 1f, shown?.style ?: LineStyle.Solid, shown?.color ?: SkinColor.Token("outline"))
                    } else {
                        SkinBorder(kind)
                    },
                )
            }
        },
        e.enabled, inherited = dim, onReset = if (dim) null else ({ e.reset(RecipeField.Border) }),
    )
    if (shown?.kind == BorderKind.Outline) {
        val width = shown.widthDp ?: 1f
        SubRow("Width") {
            DpSlider(
                value = if (dim) null else width, inherited = width, range = 0f..8f, steps = 0, enabled = e.enabled,
                onChange = { put(shown.copy(widthDp = it.roundToInt().toFloat()), "border/width") }, onDone = e.onDone,
            )
        }
        ChoiceRow("Line", LineOptions, shown.style ?: LineStyle.Solid, { s -> if (s != null) put(shown.copy(style = s)) }, e.enabled)
        SubRow("Color") {
            SlotColor(e, shown.color ?: SkinColor.Token("outline"), dim) { put(shown.copy(color = it), "border/color") }
        }
    }
}

@Composable
private fun CornerRow(e: Editing) {
    val shown = e.own.corner ?: e.inherited.corner ?: DefaultCorner
    val pill = shown >= PillCorner
    InspectorRow("Corner", set = e.own.corner != null, onReset = { e.reset(RecipeField.Corner) }, enabled = e.enabled) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DpSlider(
                value = e.own.corner?.coerceAtMost(32f), inherited = shown.coerceAtMost(32f), range = 0f..32f, steps = 0,
                enabled = e.enabled,
                onChange = { e.put(e.own.copy(corner = it.roundToInt().toFloat()), "corner") },
                onDone = e.onDone,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pill", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = pill,
                    onCheckedChange = { on ->
                        val back = e.inherited.corner?.takeIf { it < PillCorner } ?: DefaultCorner
                        e.put(e.own.copy(corner = if (on) PillCorner else back))
                    },
                    enabled = e.enabled,
                )
            }
        }
    }
}

@Composable
private fun ShadowRows(e: Editing) {
    val list = e.own.shadow ?: e.inherited.shadow
    val set = e.own.shadow != null
    val first = list?.firstOrNull()
    AdaptiveRow(
        text = { LabelText("Shadow", inherited = !set) },
        control = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (first == null) {
                    TextButton(onClick = { e.put(e.own.copy(shadow = listOf(SkinShadow()))) }, enabled = e.enabled) { Text("Add shadow") }
                } else {
                    TextButton(onClick = { e.put(e.own.copy(shadow = emptyList())) }, enabled = e.enabled) { Text("No shadow") }
                }
                if (set) ResetButton(e.enabled) { e.reset(RecipeField.Shadow) }
            }
        },
        textMin = 96.dp,
        fillControlWhenStacked = true,
    )
    if (first == null) return
    fun upd(shadow: SkinShadow, field: String? = null) = e.put(e.own.copy(shadow = listOf(shadow) + list.drop(1)), field)

    @Composable
    fun Slide(label: String, value: Float, range: ClosedFloatingPointRange<Float>, field: String, change: (Float) -> SkinShadow) {
        SubRow(label) {
            DpSlider(
                value = if (set) value else null, inherited = value, range = range, steps = 0,
                enabled = e.enabled, onChange = { upd(change(it.roundToInt().toFloat()), "shadow/$field") }, onDone = e.onDone,
            )
        }
    }
    Slide("X", first.x, -16f..16f, "x") { first.copy(x = it) }
    Slide("Y", first.y, -16f..16f, "y") { first.copy(y = it) }
    Slide("Blur", first.blur, 0f..24f, "blur") { first.copy(blur = it) }
    Slide("Spread", first.spread, 0f..12f, "spread") { first.copy(spread = it) }
    SubRow("Color") { SlotColor(e, first.color, !set) { upd(first.copy(color = it), "shadow/color") } }
    SubRow("Inset") { Switch(checked = first.inset, onCheckedChange = { upd(first.copy(inset = it)) }, enabled = e.enabled) }
}

@Composable
private fun NudgeRow(e: Editing) {
    val shown = e.own.offset ?: e.inherited.offset ?: SkinOffset(0f, 0f)
    val set = e.own.offset != null
    InspectorRow("Nudge", set = set, onReset = { e.reset(RecipeField.Offset) }, enabled = e.enabled) {
        Column {
            for ((axis, value) in listOf("X" to shown.x, "Y" to shown.y)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(axis, style = MaterialTheme.typography.labelMedium)
                    DpSlider(
                        value = if (set) value else null, inherited = value, range = -4f..4f, steps = 0, enabled = e.enabled,
                        onChange = {
                            val v = it.roundToInt().toFloat()
                            e.put(e.own.copy(offset = if (axis == "X") SkinOffset(v, shown.y) else SkinOffset(shown.x, v)), "offset/${axis.lowercase()}")
                        },
                        onDone = e.onDone,
                    )
                }
            }
        }
    }
}

@Composable
private fun BrightnessRow(e: Editing) {
    val shown = e.own.brightness ?: e.inherited.brightness ?: 1f
    InspectorRow("Brightness", set = e.own.brightness != null, onReset = { e.reset(RecipeField.Brightness) }, enabled = e.enabled) {
        DpSlider(
            value = e.own.brightness, inherited = shown, range = 0.6f..1.4f, steps = 0, enabled = e.enabled,
            onChange = { e.put(e.own.copy(brightness = (it * 100).roundToInt() / 100f), "brightness") },
            onDone = e.onDone,
            format = { "%.2f".format(java.util.Locale.ROOT, it) },
        )
    }
}

@Composable
private fun FontRow(e: Editing, fonts: Set<String>) {
    var open by remember { mutableStateOf(false) }
    val shown = e.own.font ?: e.inherited.font
    val label = when (shown) {
        null -> "App default"
        "display" -> "Display"
        else -> shown
    }
    InspectorRow("Font", set = e.own.font != null, onReset = { e.reset(RecipeField.Font) }, enabled = e.enabled) {
        Box {
            TextButton(onClick = { open = true }, enabled = e.enabled) { Text("$label ▾", maxLines = 1) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                fun choose(font: String?) {
                    open = false
                    e.put(e.own.copy(font = font))
                }
                DropdownMenuItem(text = { Text("App default") }, onClick = { choose(null) })
                DropdownMenuItem(text = { Text("Display") }, onClick = { choose("display") })
                fonts.sorted().forEach { family -> DropdownMenuItem(text = { Text(family) }, onClick = { choose(family) }) }
            }
        }
    }
}
