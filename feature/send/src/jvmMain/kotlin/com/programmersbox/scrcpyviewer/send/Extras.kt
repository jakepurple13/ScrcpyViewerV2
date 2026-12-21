package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.links.Extra
import com.programmersbox.scrcpyviewer.links.ExtraType
import com.programmersbox.scrcpyviewer.links.shellArg

/** Why `am` would reject this extra's value, or null. A row with a blank key is left out, so it is never a problem. */
fun Extra.problem(): String? {
    if (key.isBlank()) return null
    val v = value.trim()
    return when (type) {
        ExtraType.String -> null
        ExtraType.Int -> when {
            v.toLongOrNull() == null -> "Not a whole number"
            v.toIntOrNull() == null -> "Too big for an int"
            else -> null
        }
        ExtraType.Long -> "Not a whole number".takeIf { v.toLongOrNull() == null }
        ExtraType.Float -> "Not a number".takeIf { v.toFloatOrNull() == null }
        ExtraType.Bool -> "true or false".takeIf { v != "true" && v != "false" }
    }
}

/** The extras as `am` arguments (`--es key value …`), rows with a blank key left out; "" for none. Numbers and Bools are trimmed. */
fun extrasArgs(extras: List<Extra>): String = extras.filter { it.key.isNotBlank() }.joinToString(" ") {
    val value = if (it.type == ExtraType.String) it.value else it.value.trim()
    "${it.type.flag} ${shellArg(it.key)} ${shellArg(value)}"
}

/** How many extras will be sent (a blank key is left out). */
fun List<Extra>.counted(): Int = count { it.key.isNotBlank() }
