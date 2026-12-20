package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.Slider
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlin.math.roundToInt

/**
 * [color] at [percent] opacity: a token keeps its name and takes `alphaPercent`, a hex color takes the alpha byte.
 * At 100 the alpha is dropped (a token with no percent, a hex at `FF`). Transparent stays transparent.
 */
internal fun colorWithOpacity(color: SkinColor, percent: Int): SkinColor {
    val p = percent.coerceIn(0, 100)
    return when (color) {
        is SkinColor.Token -> color.copy(alphaPercent = if (p == 100) null else p)
        is SkinColor.Hex -> {
            val alpha = if (p == 100) 0xFFL else (p * 255 / 100.0).roundToInt().toLong()
            SkinColor.Hex((alpha shl 24) or (color.argb and 0xFFFFFFL))
        }
        SkinColor.Transparent -> color
    }
}

/** `#RRGGBB` as an opaque argb, or null for anything else. */
private fun parseHex(text: String): Long? {
    val t = text.trim()
    if (t.length != 7 || t[0] != '#') return null
    val rgb = t.substring(1).toLongOrNull(16) ?: return null
    if (t.substring(1).any { !it.isLetterOrDigit() }) return null
    return 0xFF000000L or rgb
}

private fun hexLabel(argb: Long) = "#%06X".format(argb and 0xFFFFFFL)

private fun withAlphaPercent(argb: Long, percent: Int): Long {
    val a = ((argb ushr 24 and 0xFFL) * percent / 100.0).roundToInt().toLong()
    return (a shl 24) or (argb and 0xFFFFFFL)
}

private fun swatchColor(argb: Long) = Color(argb.toInt())

private fun SkinColor.percent(): Int = when (this) {
    is SkinColor.Token -> alphaPercent ?: 100
    is SkinColor.Hex -> ((argb ushr 24 and 0xFFL) * 100 / 255.0).roundToInt()
    SkinColor.Transparent -> 0
}

@Composable
private fun Swatch(argb: Long, modifier: Modifier = Modifier) {
    Box(
        modifier.size(20.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
            .background(swatchColor(argb), RoundedCornerShape(4.dp)),
    )
}

/**
 * A color control: swatch, token name or hex, `Opacity`, a ▾ menu of [tokens] then `Custom`. A null [value] shows
 * [inherited] dimmed and labeled `inherited`. `Reset` sends null. With [showReset] false (inside an
 * `InspectorRow`, which owns both) neither shows; the swatch stays dimmed. The opacity slider sends live changes and [onDone] when the drag ends; a token pick, a hex commit and `Reset`
 * send [onDone] right after their change.
 */
@Composable
internal fun ColorField(
    value: SkinColor?,
    inherited: Long?,
    tokens: Map<String, Long>,
    enabled: Boolean,
    onChange: (SkinColor?) -> Unit,
    modifier: Modifier = Modifier,
    showReset: Boolean = true,
    onDone: () -> Unit = {},
) {
    var menuOpen by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    val isCustom = custom || value is SkinColor.Hex
    val shownArgb: Long? = when (value) {
        null -> inherited
        is SkinColor.Hex -> value.argb
        is SkinColor.Token -> tokens[value.name]?.let { withAlphaPercent(it, value.alphaPercent ?: 100) }
        SkinColor.Transparent -> 0L
    }
    val label = when (value) {
        null -> if (showReset) "inherited" else inherited?.let(::hexLabel).orEmpty()
        is SkinColor.Token -> value.name
        is SkinColor.Hex -> hexLabel(value.argb)
        SkinColor.Transparent -> "transparent"
    }
    // An unset value shows the inherited color's own alpha, and the first drag keeps its color as the base.
    val percent = value?.percent() ?: inherited?.let { SkinColor.Hex(it).percent() } ?: 100
    val base: SkinColor = value ?: SkinColor.Hex(inherited ?: 0xFF000000L)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Swatch(shownArgb ?: 0L, Modifier.alpha(if (value == null) 0.5f else 1f))
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false).alpha(if (value == null) 0.7f else 1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box {
                TextButton(
                    onClick = { menuOpen = true },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = "Color menu" },
                ) { Text("▾") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    tokens.forEach { (name, argb) ->
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Swatch(argb)
                                    Text(name)
                                }
                            },
                            onClick = {
                                menuOpen = false
                                custom = false
                                onChange(colorWithOpacity(SkinColor.Token(name), percent))
                                onDone()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Custom") },
                        onClick = {
                            menuOpen = false
                            custom = true
                        },
                    )
                }
            }
            if (showReset && value != null) TextButton(onClick = { onChange(null); onDone() }, enabled = enabled) { Text("Reset") }
        }
        if (isCustom) {
            HexInput(
                current = (value as? SkinColor.Hex)?.argb ?: shownArgb,
                enabled = enabled,
                onValid = { argb ->
                    onChange(colorWithOpacity(SkinColor.Hex(argb), percent))
                    onDone()
                },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Opacity", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = percent.toFloat(),
                onValueChange = { onChange(colorWithOpacity(base, it.roundToInt())) },
                modifier = Modifier.weight(1f),
                enabled = enabled,
                valueRange = 0f..100f,
                onValueChangeFinished = onDone,
            )
            Text("$percent%", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** A `#RRGGBB` field: commits on Enter or focus loss; bad text stays red and isn't sent. */
@Composable
private fun HexInput(current: Long?, enabled: Boolean, onValid: (Long) -> Unit) {
    var text by remember(current) { mutableStateOf(current?.let(::hexLabel) ?: "#") }
    var bad by remember { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    fun commit() {
        val argb = parseHex(text)
        if (argb == null) {
            bad = true
        } else {
            bad = false
            if (current == null || argb and 0xFFFFFFL != current and 0xFFFFFFL) onValid(argb)
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            bad = false
        },
        modifier = Modifier.fillMaxWidth()
            .semantics { contentDescription = "Hex color" }
            .onFocusChanged {
                if (hadFocus && !it.isFocused) commit()
                hadFocus = it.isFocused
            }
            .onPreviewKeyEvent {
                if (it.key == Key.Enter && it.type == KeyEventType.KeyDown) {
                    commit()
                    true
                } else false
            },
        enabled = enabled,
        singleLine = true,
        isError = bad,
    )
}
