package com.programmersbox.scrcpyviewer.bugreport.trace

// Reading one cell of a [QueryRows] row. A cell is a Long, Double, String, ByteArray or null; these turn it into the
// type a query asked for, or null when the cell is null or can't be read as that type.

/** Cell [i] as a whole number: a Double is truncated, a String parsed. */
internal fun List<Any?>.long(i: Int): Long? = when (val v = getOrNull(i)) {
    is Long -> v
    is Int -> v.toLong()
    is Double -> v.toLong()
    is String -> v.toLongOrNull()
    else -> null
}

/** Cell [i] as a decimal number: a whole number widened, a String parsed. */
internal fun List<Any?>.double(i: Int): Double? = when (val v = getOrNull(i)) {
    is Double -> v
    is Long -> v.toDouble()
    is Int -> v.toDouble()
    is String -> v.toDoubleOrNull()
    else -> null
}

/** Cell [i] as text: a blob decoded as UTF-8, a number written out. */
internal fun List<Any?>.string(i: Int): String? = when (val v = getOrNull(i)) {
    null -> null
    is String -> v
    is ByteArray -> v.decodeToString()
    else -> v.toString()
}
