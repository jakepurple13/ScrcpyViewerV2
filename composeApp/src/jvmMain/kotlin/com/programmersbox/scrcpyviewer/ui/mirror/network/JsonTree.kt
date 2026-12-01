package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** [text] as JSON, or null when it isn't (or is a bare value: only objects and arrays get a tree). */
internal fun parseJsonOrNull(text: String): JsonElement? = try {
    Json.parseToJsonElement(text.trim()).takeIf { it is JsonObject || it is JsonArray }
} catch (_: Exception) {
    null
}

private val pretty = Json { prettyPrint = true }

/** [element] indented two spaces a level, as the Payload and Response views show it. */
internal fun prettyJson(element: JsonElement): String = pretty.encodeToString(JsonElement.serializer(), element)

/** One line of a [JsonTree]: [path] identifies it for collapsing; a container's [summary] is "{3}" or "Array(2)". */
internal data class JsonLine(val path: String, val depth: Int, val key: String?, val value: JsonElement, val container: Boolean)

/** The lines a tree shows with [collapsed] containers folded, at most [limit] of them. */
internal fun jsonLines(root: JsonElement, collapsed: Set<String>, limit: Int = 5_000): List<JsonLine> {
    val out = ArrayList<JsonLine>()
    fun walk(v: JsonElement, key: String?, path: String, depth: Int) {
        if (out.size >= limit) return
        val container = v is JsonObject || v is JsonArray
        out += JsonLine(path, depth, key, v, container)
        if (!container || path in collapsed) return
        when (v) {
            is JsonObject -> for ((k, child) in v) walk(child, k, "$path/$k", depth + 1)
            is JsonArray -> v.forEachIndexed { i, child -> walk(child, i.toString(), "$path/$i", depth + 1) }
            else -> Unit
        }
    }
    walk(root, null, "", 0)
    return out
}

/** "{3}" for an object of three keys, "Array(2)" for an array of two. */
internal fun containerSummary(v: JsonElement): String = when (v) {
    is JsonObject -> "{${v.size}}"
    is JsonArray -> "Array(${v.size})"
    else -> ""
}

/**
 * The Preview tab's JSON: one line per key, objects and arrays fold by their arrow (it turns as they do).
 * [initialLines] are [root]'s lines with nothing folded, when already worked out off the UI thread.
 */
@Composable
internal fun JsonTree(root: JsonElement, motion: Boolean, modifier: Modifier = Modifier, initialLines: List<JsonLine>? = null) {
    var collapsed by remember(root) { mutableStateOf(emptySet<String>()) }
    val lines = remember(root, collapsed, initialLines) {
        if (collapsed.isEmpty() && initialLines != null) initialLines else jsonLines(root, collapsed)
    }
    val p = netPalette()
    val colors = MaterialTheme.colorScheme
    LazyColumn(modifier.fillMaxWidth()) {
        items(lines, key = { it.path }) { line ->
            val open = line.path !in collapsed
            Row(
                Modifier.fillMaxWidth().animateItem(
                    fadeInSpec = if (motion) tween(180) else null,
                    placementSpec = if (motion) tween(220, easing = EmphasizedDecelerate) else null,
                    fadeOutSpec = if (motion) tween(120) else null,
                )
                    .then(
                        if (line.container) {
                            Modifier.clickable(role = Role.Button) { collapsed = if (open) collapsed + line.path else collapsed - line.path }
                        } else {
                            Modifier
                        },
                    )
                    .padding(start = (line.depth * 14).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                    if (line.container) {
                        val turn by animateFloatAsState(if (open) 0f else -90f, if (motion) tween(250, easing = EmphasizedDecelerate) else snap())
                        Icon(
                            Icons.Filled.ArrowDropDown, contentDescription = if (open) "Fold" else "Unfold",
                            Modifier.size(14.dp).graphicsLayer { rotationZ = turn }, tint = colors.onSurfaceVariant,
                        )
                    }
                }
                if (line.key != null) {
                    Text(line.key, style = JsonStyle, color = p.key, maxLines = 1)
                    Text(": ", style = JsonStyle, color = colors.onSurfaceVariant)
                }
                Text(
                    if (line.container) AnnotatedString(containerSummary(line.value)) else valueText(line.value, p, colors.primary),
                    style = JsonStyle, color = if (line.container) colors.onSurfaceVariant else colors.onSurface,
                )
            }
        }
    }
}

private val JsonStyle = NetMono.copy(fontSize = 11.5.sp, lineHeight = 19.sp)

private fun valueText(v: JsonElement, p: NetPalette, literal: androidx.compose.ui.graphics.Color): AnnotatedString = buildAnnotatedString {
    val prim = v as? JsonPrimitive
    when {
        v is JsonNull || prim == null -> withStyle(SpanStyle(color = literal)) { append("null") }
        prim.isString -> withStyle(SpanStyle(color = p.string)) { append("\"${prim.content}\"") }
        prim.content == "true" || prim.content == "false" -> withStyle(SpanStyle(color = literal)) { append(prim.content) }
        else -> withStyle(SpanStyle(color = p.number)) { append(prim.content) }
    }
}

/**
 * [text] (pretty JSON) colored like the mockup: keys purple, strings amber, numbers blue, literals primary.
 *
 * A linear scan, not a regex: Java's regex recurses once per character of a `(?:a|b)*` loop, so one long string
 * value (a base64 image, a token) overflowed the stack. It finds the tokens the old regex
 * `"(?:[^"\\]|\\.)*"(\s*:)?|\b(true|false|null)\b|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?` found, on any text (a piece may
 * start or end inside a string).
 */
internal fun highlightJson(text: String, p: NetPalette, literal: androidx.compose.ui.graphics.Color): AnnotatedString = buildAnnotatedString {
    val n = text.length
    var at = 0
    var i = 0
    fun token(end: Int, color: androidx.compose.ui.graphics.Color) {
        append(text, at, i)
        withStyle(SpanStyle(color = color)) { append(text, i, end) }
        at = end
        i = end
    }
    while (i < n) {
        val c = text[i]
        when {
            c == '"' -> {
                val close = jsonStringEnd(text, i)
                if (close < 0) {
                    i++
                    continue
                }
                // A key: the string, then any whitespace and a colon (both left uncolored).
                var j = close
                while (j < n && isRegexSpace(text[j])) j++
                val key = j < n && text[j] == ':'
                token(close, if (key) p.key else p.string)
                if (key) {
                    append(text, close, j + 1)
                    at = j + 1
                    i = j + 1
                }
            }
            c == 't' || c == 'f' || c == 'n' -> {
                val word = when (c) {
                    't' -> "true"
                    'f' -> "false"
                    else -> "null"
                }
                val end = i + word.length
                if ((i == 0 || !isRegexWord(text[i - 1])) && text.startsWith(word, i) && (end == n || !isRegexWord(text[end]))) {
                    token(end, literal)
                } else {
                    i++
                }
            }
            c == '-' || c in '0'..'9' -> {
                val end = jsonNumberEnd(text, i)
                if (end < 0) i++ else token(end, p.number)
            }
            else -> i++
        }
    }
    append(text, at, n)
}

/** The index after the string that opens at [start] (a quote), or -1 when it doesn't close as the old regex required. */
private fun jsonStringEnd(text: String, start: Int): Int {
    var j = start + 1
    while (j < text.length) {
        when (text[j]) {
            '"' -> return j + 1
            // `\\.`: an escape takes any next character but a line terminator.
            '\\' -> if (j + 1 < text.length && !isLineTerminator(text[j + 1])) j += 2 else return -1
            else -> j++
        }
    }
    return -1
}

/** The index after the number at [start] (`-?\d+(\.\d+)?([eE][+-]?\d+)?`), or -1 when there is none. */
private fun jsonNumberEnd(text: String, start: Int): Int {
    fun digits(from: Int): Int {
        var k = from
        while (k < text.length && text[k] in '0'..'9') k++
        return k
    }
    var j = if (text[start] == '-') start + 1 else start
    val intEnd = digits(j)
    if (intEnd == j) return -1
    j = intEnd
    if (j + 1 < text.length && text[j] == '.') {
        val fracEnd = digits(j + 1)
        if (fracEnd > j + 1) j = fracEnd
    }
    if (j < text.length && (text[j] == 'e' || text[j] == 'E')) {
        val sign = if (j + 1 < text.length && (text[j + 1] == '+' || text[j + 1] == '-')) j + 2 else j + 1
        val expEnd = digits(sign)
        if (expEnd > sign) j = expEnd
    }
    return j
}

/** Java regex `\s` (without UNICODE_CHARACTER_CLASS). */
private fun isRegexSpace(c: Char) = c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\u000C' || c == '\r'

/** A word character for Java regex `\b`. */
private fun isRegexWord(c: Char) = c == '_' || Character.isLetterOrDigit(c)

/** What Java regex `.` doesn't match (without DOTALL or UNIX_LINES). */
private fun isLineTerminator(c: Char) = c == '\n' || c == '\r' || c == '\u0085' || c == ' ' || c == ' '
