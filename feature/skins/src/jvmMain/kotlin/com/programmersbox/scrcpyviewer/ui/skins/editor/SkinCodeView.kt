package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.editor.DraftError
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart

/** The colors of the code view's JSON: [key]s, [string]s, [number]s, `true` / `false` / `null`, and braces, commas, colons. */
internal data class JsonColors(val key: Color, val string: Color, val number: Color, val literal: Color, val punctuation: Color)

private val JsonLiterals = setOf("true", "false", "null")

/** The sample note shown under a read-only code view. */
internal const val SampleNote = "Samples are read only. Duplicate to edit a copy."

/** The line under the code error. */
internal const val ErrorNote = "The preview shows the last version that worked."

/** [text] with JSON syntax colors, and the full lines of [highlight] tinted with [tint]. Never changes the text itself. */
internal fun jsonHighlight(text: String, colors: JsonColors, highlight: IntRange? = null, tint: Color = Color.Transparent): AnnotatedString =
    AnnotatedString.Builder(text).apply {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '"' -> {
                    val end = stringEnd(text, i)
                    var k = end
                    while (k < text.length && text[k].isWhitespace()) k++
                    val isKey = k < text.length && text[k] == ':'
                    addStyle(SpanStyle(color = if (isKey) colors.key else colors.string), i, end)
                    i = end
                }
                c == '-' || c.isDigit() -> {
                    var end = i + 1
                    while (end < text.length && (text[end].isDigit() || text[end] in ".eE+-")) end++
                    addStyle(SpanStyle(color = colors.number), i, end)
                    i = end
                }
                c.isLetter() -> {
                    var end = i + 1
                    while (end < text.length && text[end].isLetter()) end++
                    if (text.substring(i, end) in JsonLiterals) addStyle(SpanStyle(color = colors.literal), i, end)
                    i = end
                }
                c in "{}[],:" -> {
                    addStyle(SpanStyle(color = colors.punctuation), i, i + 1)
                    i++
                }
                else -> i++
            }
        }
        if (highlight != null && text.isNotEmpty()) {
            val first = highlight.first.coerceIn(0, text.length)
            val last = (highlight.last + 1).coerceIn(first, text.length)
            val from = text.lastIndexOf('\n', first - 1) + 1
            val to = text.indexOf('\n', last).let { if (it < 0) text.length else it }
            if (to > from) addStyle(SpanStyle(background = tint), from, to)
        }
    }.toAnnotatedString()

/** The index just past the string that starts at [start] (a quote), or the end of [text] when it never closes. */
private fun stringEnd(text: String, start: Int): Int {
    var i = start + 1
    while (i < text.length) {
        when (text[i]) {
            '\\' -> i++
            '"' -> return i + 1
        }
        i++
    }
    return text.length
}

/** The index of the brace or bracket that closes the one at [open], skipping strings; -1 when it never closes. */
private fun matching(text: String, open: Int): Int {
    var depth = 0
    var i = open
    while (i < text.length) {
        when (text[i]) {
            '"' -> {
                i = stringEnd(text, i)
                continue
            }
            '{', '[' -> depth++
            '}', ']' -> if (--depth == 0) return i
        }
        i++
    }
    return -1
}

/** The member [key] of the object that opens at [open]: the range from its key's quote to the end of its value. */
private fun member(text: String, open: Int, key: String): IntRange? {
    var depth = 0
    var i = open
    while (i < text.length) {
        when (text[i]) {
            '"' -> {
                val end = stringEnd(text, i)
                var k = end
                while (k < text.length && text[k].isWhitespace()) k++
                if (depth == 1 && k < text.length && text[k] == ':' && text.substring(i + 1, (end - 1).coerceAtLeast(i + 1)) == key) {
                    k++
                    while (k < text.length && text[k].isWhitespace()) k++
                    if (k >= text.length) return null
                    val close = if (text[k] == '{' || text[k] == '[') matching(text, k) else {
                        var e = k
                        while (e < text.length && text[e] != ',' && text[e] != '}' && text[e] != '\n') e++
                        e - 1
                    }
                    return if (close < 0) null else i..close
                }
                i = end
                continue
            }
            '{', '[' -> depth++
            '}', ']' -> if (--depth <= 0) return null
        }
        i++
    }
    return null
}

private fun rootObject(text: String): Int = text.indexOf('{')

/**
 * The characters of `"<slot>": { … }` inside `"components"`, found by a brace-matching scan that skips strings: from
 * the slot's opening quote to its closing brace. Null when the slot isn't in the file.
 */
fun slotRange(text: String, slot: SkinSlot): IntRange? {
    val root = rootObject(text).takeIf { it >= 0 } ?: return null
    val components = member(text, root, "components") ?: return null
    val open = text.indexOf('{', components.first + "\"components\"".length).takeIf { it in components } ?: return null
    return member(text, open, slot.json)
}

/** The range [part] picks in [text]: a slot's block, or the `colors` block for Colors & type. */
internal fun partRange(text: String, part: SkinPart): IntRange? = when (part) {
    is SkinPart.Slot -> slotRange(text, part.slot)
    SkinPart.ColorsAndType -> rootObject(text).takeIf { it >= 0 }?.let { member(text, it, "colors") }
}

/**
 * The skin's JSON as an editable monospace field with syntax colors. [highlight] (a character range, such as the
 * picked slot's block) tints its lines. The view scrolls them into view each time [revealKey] changes; by default
 * that is whenever [highlight] changes. A caller whose highlight moves as the user types passes a steadier key (the
 * picked part), so typing doesn't scroll. [readOnly] refuses typing and shows the sample note. A draft [error] is
 * shown above the text. [focusRequester] goes on the text field.
 */
@Composable
fun SkinCodeView(
    text: String,
    readOnly: Boolean,
    error: DraftError?,
    highlight: IntRange?,
    onEdit: (String) -> Unit,
    modifier: Modifier = Modifier,
    revealKey: Any? = highlight,
    focusRequester: FocusRequester? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = JsonColors(scheme.primary, scheme.tertiary, scheme.secondary, scheme.secondary, scheme.onSurfaceVariant)
    val tint = scheme.primary.copy(alpha = 0.18f)
    val transformation = remember(colors, highlight, tint) {
        VisualTransformation { raw ->
            TransformedText(jsonHighlight(raw.text, colors, highlight, tint), OffsetMapping.Identity)
        }
    }
    val requester = remember { BringIntoViewRequester() }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val latest = rememberUpdatedState(highlight)
    LaunchedEffect(revealKey, layout != null) {
        val range = latest.value ?: return@LaunchedEffect
        val result = layout ?: return@LaunchedEffect
        if (text.isEmpty()) return@LaunchedEffect
        val first = range.first.coerceIn(0, text.length - 1)
        val last = range.last.coerceIn(first, text.length - 1)
        val top = result.getBoundingBox(first)
        val bottom = result.getBoundingBox(last)
        requester.bringIntoView(Rect(0f, top.top, result.size.width.toFloat(), bottom.bottom))
    }

    Column(modifier.background(scheme.surfaceContainerLow)) {
        if (error != null) {
            Column(Modifier.fillMaxWidth().background(scheme.errorContainer).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(draftErrorText(error), color = scheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                Text(ErrorNote, color = scheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                BasicTextField(
                    value = text,
                    onValueChange = onEdit,
                    readOnly = readOnly,
                    modifier = Modifier.fillMaxWidth().bringIntoViewRequester(requester)
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp, color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    visualTransformation = transformation,
                    onTextLayout = { layout = it },
                )
            }
        }
        if (readOnly) {
            Text(
                SampleNote,
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
