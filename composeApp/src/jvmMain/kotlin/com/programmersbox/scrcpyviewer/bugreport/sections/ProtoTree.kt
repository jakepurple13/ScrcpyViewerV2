package com.programmersbox.scrcpyviewer.bugreport.sections

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlin.math.abs

/** The shape of a [ProtoNode]'s value. [More] stands for the fields left out past the node limit. */
enum class ProtoKind(val label: String) {
    Varint("varint"),
    Fixed64("fixed64"),
    Fixed32("fixed32"),
    Message("message"),
    Text("string"),
    Bytes("bytes"),
    More("more"),
}

/**
 * One field of a protobuf message decoded without its schema: its [field] number, what it holds ([kind]), its value
 * as text ([value]: a number, a quoted string, "N bytes", "N fields") and, for a nested message, its [children].
 */
data class ProtoNode(val field: Int, val kind: ProtoKind, val value: String, val children: List<ProtoNode> = emptyList())

/** How deep nested messages are decoded; deeper ones show as bytes. */
private const val MaxDepth = 48

/** How many nodes one file decodes into; past it a message ends with one [ProtoKind.More] node. */
internal const val MaxProtoNodes = 300_000

/** The longest string shown whole; longer ones are cut with "…". */
private const val MaxShownText = 300

/** A length-delimited field longer than this that starts with a valid tag is tried as a message before as text. */
private const val TextFirstMaxBytes = 4096

/** How many fields are read between two calls of the cancellation check. */
private const val CheckEvery = 4096

/** The decode's running state: nodes kept so far against [MaxProtoNodes], and fields read since the last [check]. */
private class Budget(val check: () -> Unit) {
    var nodes = 0
    var sinceCheck = 0

    fun tick() {
        if (++sinceCheck >= CheckEvery) {
            sinceCheck = 0
            check()
        }
    }
}

/**
 * Decodes [bytes] as one protobuf message without its schema, like `protoc --decode_raw`: field numbers, wire types and
 * values. A length-delimited field shows as printable UTF-8 text when it reads as text (unless it starts like a nested
 * message), else as a nested message when its bytes parse as one exactly, else as "N bytes" with the first few in hex.
 * Throws [IllegalArgumentException] when [bytes] is not a message (a bad tag, a length past the end, a group).
 * [check] runs every few thousand fields; it can throw (a cancelled job's `ensureActive`) to stop a long decode.
 */
fun decodeProtoTree(bytes: ByteArray, check: () -> Unit = {}): List<ProtoNode> {
    val budget = Budget(check)
    return parseMessage(bytes, 0, bytes.size, 0, budget) ?: throw IllegalArgumentException("It isn't a protobuf message")
}

/** The fields of [bytes] from [from] to [to], or null when they don't parse exactly as a message. */
private fun parseMessage(bytes: ByteArray, from: Int, to: Int, depth: Int, budget: Budget): List<ProtoNode>? {
    val start = budget.nodes
    val out = mutableListOf<ProtoNode>()
    var pos = from
    var skipped = 0
    while (pos < to) {
        budget.tick()
        val tag = readVarint(bytes, pos, to) ?: return fail(budget, start)
        pos = tag.second
        val key = tag.first
        val field = (key ushr 3)
        val wire = (key and 7).toInt()
        if (field < 1 || field > 0x1FFFFFFF) return fail(budget, start)
        // Counted before a nested message decodes, so its fields come after it in the budget.
        val kept = budget.nodes < MaxProtoNodes
        if (kept) budget.nodes++ else skipped++
        val node: ProtoNode?
        when (wire) {
            0 -> {
                val v = readVarint(bytes, pos, to) ?: return fail(budget, start)
                pos = v.second
                node = if (kept) ProtoNode(field.toInt(), ProtoKind.Varint, v.first.toULong().toString()) else null
            }
            1 -> {
                if (to - pos < 8) return fail(budget, start)
                val v = ByteBuffer.wrap(bytes, pos, 8).order(ByteOrder.LITTLE_ENDIAN).long
                pos += 8
                node = if (kept) ProtoNode(field.toInt(), ProtoKind.Fixed64, withReal(v.toString(), Double.fromBits(v), Double.fromBits(v).toString())) else null
            }
            5 -> {
                if (to - pos < 4) return fail(budget, start)
                val v = ByteBuffer.wrap(bytes, pos, 4).order(ByteOrder.LITTLE_ENDIAN).int
                pos += 4
                node = if (kept) ProtoNode(field.toInt(), ProtoKind.Fixed32, withReal(v.toString(), Float.fromBits(v).toDouble(), Float.fromBits(v).toString())) else null
            }
            2 -> {
                val len = readVarint(bytes, pos, to) ?: return fail(budget, start)
                pos = len.second
                if (len.first < 0 || len.first > (to - pos).toLong()) return fail(budget, start)
                val end = pos + len.first.toInt()
                node = if (kept) lengthDelimited(field.toInt(), bytes, pos, end, depth, budget) else null
                pos = end
            }
            else -> return fail(budget, start)
        }
        if (node != null) out += node
    }
    if (out.isEmpty() && skipped == 0) return fail(budget, start)
    if (skipped > 0) out += ProtoNode(0, ProtoKind.More, if (skipped == 1) "1 more field not shown" else "$skipped more fields not shown")
    return out
}

private fun fail(budget: Budget, start: Int): List<ProtoNode>? {
    budget.nodes = start
    return null
}

/** A length-delimited field from [from] to [to]: text, a nested message or bytes. */
private fun lengthDelimited(field: Int, bytes: ByteArray, from: Int, to: Int, depth: Int, budget: Budget): ProtoNode {
    val len = to - from
    if (len == 0) return ProtoNode(field, ProtoKind.Text, "\"\"")
    // A long run that starts like a message is tried as one first: checking all of it as text first costs a decode.
    val messageFirst = len > TextFirstMaxBytes && startsWithTag(bytes, from, to)
    var text = if (messageFirst) null else printableText(bytes, from, to)
    if (text != null && bytes[from] != 0x0A.toByte()) return textNode(field, text)
    if (depth < MaxDepth && budget.nodes < MaxProtoNodes) {
        val before = budget.nodes
        val children = parseMessage(bytes, from, to, depth + 1, budget)
        // Long text can happen to parse as a message too; when all of it is printable text (and it doesn't start like
        // a nested message), it is text, as for short fields. Only checked once the message parse has succeeded.
        if (children != null && messageFirst && bytes[from] != 0x0A.toByte()) {
            printableText(bytes, from, to)?.let {
                budget.nodes = before
                return textNode(field, it)
            }
        }
        if (children != null) {
            val n = children.count { it.kind != ProtoKind.More }
            return ProtoNode(field, ProtoKind.Message, if (n == 1) "1 field" else "$n fields", children)
        }
    }
    if (messageFirst) text = printableText(bytes, from, to)
    if (text != null) return textNode(field, text)
    val head = (from until minOf(to, from + 8)).joinToString(" ") { "%02x".format(bytes[it]) }
    return ProtoNode(field, ProtoKind.Bytes, "${if (len == 1) "1 byte" else "$len bytes"} · $head${if (len > 8) " …" else ""}")
}

private fun textNode(field: Int, text: String): ProtoNode {
    // Only what can be shown is escaped: a long string is cut first.
    val shown = text.take(MaxShownText + 1).replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
    val cut = if (text.length > MaxShownText || shown.length > MaxShownText) shown.take(MaxShownText) + "…" else shown
    return ProtoNode(field, ProtoKind.Text, "\"$cut\"")
}

/** The bytes as text when they are valid UTF-8 with no control characters but tab, newline and return; else null. */
private fun printableText(bytes: ByteArray, from: Int, to: Int): String? {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    val text = try {
        decoder.decode(ByteBuffer.wrap(bytes, from, to - from)).toString()
    } catch (e: CharacterCodingException) {
        return null
    }
    for (c in text) {
        if ((c < ' ' && c != '\n' && c != '\r' && c != '\t') || c == '\u007f' || c == '\uFFFD') return null
    }
    return text
}

/** True when [bytes] at [from] start with a tag a message could hold: a field number and a known wire type. */
private fun startsWithTag(bytes: ByteArray, from: Int, to: Int): Boolean {
    val key = readVarint(bytes, from, to)?.first ?: return false
    val field = key ushr 3
    return field in 1..0x1FFFFFFF && (key and 7).toInt() in setOf(0, 1, 2, 5)
}

/** A varint at [pos] (before [to]) and the position after it, or null when it is cut short or longer than 10 bytes. */
private fun readVarint(bytes: ByteArray, pos: Int, to: Int): Pair<Long, Int>? {
    var result = 0L
    var shift = 0
    var p = pos
    while (p < to && shift < 70) {
        val b = bytes[p++].toInt()
        result = result or ((b and 0x7F).toLong() shl shift)
        if (b and 0x80 == 0) return result to p
        shift += 7
    }
    return null
}

/** [raw] followed by [realText] when [real] (the same bits as a floating-point number) the bits read as an ordinary number (not tiny, huge or NaN). */
private fun withReal(raw: String, real: Double, realText: String): String {
    val a = abs(real)
    val plausible = a.isFinite() && a >= 1e-6 && a < 1e15
    return if (plausible) "$raw · $realText" else raw
}
