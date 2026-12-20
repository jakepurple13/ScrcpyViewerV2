package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.MaterialBase
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.SkinType
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorState
import com.programmersbox.scrcpyviewer.skins.editor.paletteFromHue
import com.programmersbox.scrcpyviewer.skins.editor.withColor
import com.programmersbox.scrcpyviewer.skins.editor.withCorner
import com.programmersbox.scrcpyviewer.skins.editor.withDarkColorsAdded
import com.programmersbox.scrcpyviewer.skins.editor.withType
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlin.math.roundToInt

private val ColorName = Regex("[A-Za-z][A-Za-z0-9_]*")

/** Whether [name] can be added as a color: a letter then letters, digits or `_`, and not in [existing]. */
internal fun isValidColorName(name: String, existing: Set<String>): Boolean = ColorName.matches(name) && name !in existing

/** [scale] kept in the 0.90–1.15 range and to two decimals. */
internal fun clampScale(scale: Float): Float = ((scale * 100).roundToInt() / 100f).coerceIn(0.90f, 1.15f)

private fun SkinFile.colorsFor(dark: Boolean): Map<String, SkinColor>? = if (dark) darkColors else colors

/**
 * The Colors & type page: one row per color (Material's roles, then the skin's own names, each with a ✕), `Add color`,
 * `Palette from one hue`, then the fonts, `Title weight`, `Scale` and `Default corner`. While previewing Dark the
 * colors are `dark.colors`; a skin without them offers `Add dark colors` first. [fonts] are the installed families.
 * Sliders send a `<field>` gesture and [onDone] when a drag ends; every other change is its own undo step.
 */
@Composable
internal fun ColorsAndTypePage(
    state: SkinEditorState,
    fonts: Set<String>,
    onEdit: (SkinFile, Any?) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val file = state.file
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.error != null) {
            InspectorOffNotice()
            return@Column
        }
        if (file == null) return@Column
        val enabled = !state.readOnly
        UnknownEntriesNote(state.notes.size)
        ColorsSection(state, file, enabled, onEdit, onDone)
        TypeSection(state, file, fonts, enabled, onEdit, onDone)
    }
}

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleSmall)

@Composable
private fun ColorsSection(state: SkinEditorState, file: SkinFile, enabled: Boolean, onEdit: (SkinFile, Any?) -> Unit, onDone: () -> Unit) {
    val dark = state.previewDark
    Heading("Colors")
    val own = file.colorsFor(dark)
    if (own == null) {
        Text(
            "This skin has no dark colors yet.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { onEdit(file.withDarkColorsAdded(), null) }, enabled = enabled) { Text("Add dark colors") }
        return
    }
    val resolved = state.looks?.let { if (dark) it.dark else it.light }?.colors.orEmpty()
    val roles = MaterialBase.light.keys.toList()
    val extras = own.keys.filter { it !in MaterialBase.light }
    fun put(name: String, color: SkinColor?, gesture: Any? = null) = onEdit(file.withColor(name, color, dark), gesture)

    for (name in roles + extras) {
        val extra = name !in MaterialBase.light
        val value = own[name]
        val inherited = resolved[name] ?: (if (dark) MaterialBase.dark else MaterialBase.light)[name]
        InspectorRow(name, set = value != null, onReset = { put(name, null) }, enabled = enabled) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.weight(1f, fill = false)) {
                    // A palette color is hex or transparent: no tokens to offer.
                    ColorField(
                        value = value, inherited = inherited, tokens = emptyMap(), enabled = enabled,
                        onChange = { c -> put(name, c, "color/${if (dark) "dark" else "light"}/$name") },
                        showReset = false, onDone = onDone,
                    )
                }
                if (extra) TextButton(onClick = { put(name, null) }, enabled = enabled) { Text("✕") }
            }
        }
    }
    AddColor(own.keys + MaterialBase.light.keys, enabled) { name, color -> put(name, color) }
    PaletteFromHue(enabled) { hue ->
        val palette = paletteFromHue(hue, dark)
        onEdit(if (dark) file.copy(darkColors = own + palette) else file.copy(colors = own + palette), null)
    }
}

@Composable
private fun AddColor(existing: Set<String>, enabled: Boolean, onAdd: (String, SkinColor) -> Unit) {
    var name by remember { mutableStateOf("") }
    val valid = isValidColorName(name, existing)
    Text("Add color", style = MaterialTheme.typography.bodyMedium)
    SubRow("Name") {
        Column {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth())
            if (name.isNotEmpty() && !valid) {
                Text(
                    if (name in existing) "That name is already used." else "Start with a letter; then letters, digits or _.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
    // The color is held until the gesture ends: dragging Opacity must not add it on the first frame.
    var pending by remember { mutableStateOf<SkinColor?>(null) }
    SubRow("Color") {
        ColorField(
            value = pending, inherited = 0xFF808080L, tokens = emptyMap(), enabled = enabled && valid,
            onChange = { pending = it },
            showReset = false,
            onDone = {
                pending?.let { c ->
                    if (valid) {
                        onAdd(name, c)
                        name = ""
                    }
                }
                pending = null
            },
        )
    }
}

@Composable
private fun PaletteFromHue(enabled: Boolean, onApply: (Float) -> Unit) {
    var hue by remember { mutableFloatStateOf(180f) }
    Text("Palette from one hue", style = MaterialTheme.typography.bodyMedium)
    SubRow("Hue") {
        Column {
            DpSlider(hue, hue, 0f..360f, steps = 0, enabled = enabled, onChange = { hue = it.roundToInt().toFloat() }, onDone = {})
            TextButton(onClick = { onApply(hue) }, enabled = enabled) { Text("Apply") }
        }
    }
}

@Composable
private fun TypeSection(
    state: SkinEditorState,
    file: SkinFile,
    fonts: Set<String>,
    enabled: Boolean,
    onEdit: (SkinFile, Any?) -> Unit,
    onDone: () -> Unit,
) {
    Heading("Type")
    val type = file.type
    val resolved = state.looks?.light
    fun putType(next: SkinType, gesture: Any? = null) = onEdit(file.withType(next), gesture)

    FontRow("Body font", type.font, resolved?.type?.font, fonts, enabled, { putType(type.copy(font = it)) }) { putType(type.copy(font = null)) }
    FontRow("Display font", type.display, resolved?.type?.display, fonts, enabled, { putType(type.copy(display = it)) }) {
        putType(type.copy(display = null))
    }
    val weight = type.titleWeight
    val weightShown = (weight ?: resolved?.type?.titleWeight ?: SkinResolver.DEFAULT_TITLE_WEIGHT).toFloat()
    InspectorRow("Title weight", set = weight != null, onReset = { putType(type.copy(titleWeight = null)) }, enabled = enabled) {
        DpSlider(
            value = weight?.toFloat(), inherited = weightShown, range = 100f..900f, steps = 7, enabled = enabled,
            onChange = { putType(type.copy(titleWeight = ((it / 100).roundToInt() * 100).coerceIn(100, 900)), "type/titleWeight") },
            onDone = onDone,
        )
    }
    val scale = type.scale
    InspectorRow("Scale", set = scale != null, onReset = { putType(type.copy(scale = null)) }, enabled = enabled) {
        DpSlider(
            value = scale, inherited = resolved?.type?.scale ?: 1f, range = 0.90f..1.15f, steps = 0, enabled = enabled,
            onChange = { putType(type.copy(scale = clampScale(it)), "type/scale") },
            onDone = onDone,
            format = { "%.2f".format(java.util.Locale.ROOT, it) },
        )
    }
    val corner = file.corner
    InspectorRow("Default corner", set = corner != null, onReset = { onEdit(file.withCorner(null), null) }, enabled = enabled) {
        DpSlider(
            value = corner?.coerceIn(0f, 32f), inherited = (resolved?.corner ?: 12f).coerceIn(0f, 32f), range = 0f..32f, steps = 0,
            enabled = enabled,
            onChange = { onEdit(file.withCorner(it.roundToInt().toFloat()), "type/corner") },
            onDone = onDone,
        )
    }
}

/** The names `Body font` and `Display font` list: `App default` first, then [fonts] sorted. */
internal fun fontMenuChoices(fonts: Set<String>): List<String?> = listOf<String?>(null) + fonts.sorted()

@Composable
private fun FontRow(
    label: String,
    value: String?,
    inherited: String?,
    fonts: Set<String>,
    enabled: Boolean,
    onPick: (String?) -> Unit,
    onReset: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val shown = value ?: inherited
    InspectorRow(label, set = value != null, onReset = onReset, enabled = enabled) {
        Box(Modifier.widthIn(min = 0.dp)) {
            TextButton(onClick = { open = true }, enabled = enabled) { Text("${shown ?: "App default"} ▾", maxLines = 1) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (family in fontMenuChoices(fonts)) {
                    DropdownMenuItem(
                        text = { Text(family ?: "App default") },
                        onClick = {
                            open = false
                            onPick(family)
                        },
                    )
                }
            }
        }
    }
}
