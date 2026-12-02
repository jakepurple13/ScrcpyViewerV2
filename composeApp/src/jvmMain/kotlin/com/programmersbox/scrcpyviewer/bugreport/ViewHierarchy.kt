package com.programmersbox.scrcpyviewer.bugreport

import java.io.IOException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** One view of a window's view tree, from a `visible_windows.zip` dump. */
data class ViewNode(
    val className: String,
    /** Resource id such as `id/title`; null when the view has none. */
    val id: String?,
    val width: Int?,
    val height: Int?,
    /** `visible`, `invisible` or `gone` (another raw value as its number). */
    val visibility: String?,
    /** Every other property as text, keyed by its name (`#<n>` when the dump's name table lacks it). */
    val properties: Map<String, String>,
    val children: List<ViewNode>,
)

/**
 * One window of `visible_windows.zip`: [name] is its entry name; [root] is null when it could not be read, with [error].
 * [bytes] is the dump's size (0 when empty or unknown; past the 16 MB cap, the cap plus one).
 */
data class WindowDump(val name: String, val root: ViewNode?, val error: String?, val bytes: Int = 0)

private const val MAX_DEPTH = 200
private const val MAX_MAPS = 50_000
private const val MAX_WINDOW_BYTES = 16 * 1024 * 1024
private const val MAX_WINDOWS = 64
private const val VISIBLE_WINDOWS = "visible_windows.zip"

/**
 * Decodes a view tree written by Android's `ViewHierarchyEncoder` (what `ViewDebug.dumpEncoded` writes for each
 * window). The stream is big-endian tagged values: top-level `S <id>` + value pairs (`window:left`, `window:top`),
 * the root view as a map, then a map from property id to name. Child views are map values under
 * `meta:__child__<n>` keys. Throws [IllegalArgumentException] on malformed input.
 */
fun decodeViewHierarchy(bytes: ByteArray): ViewNode {
    val reader = EncodedReader(ByteBuffer.wrap(bytes))
    val topProps = mutableListOf<Pair<Int, Encoded>>()
    val maps = mutableListOf<Encoded.Map>()
    try {
        while (reader.buf.hasRemaining()) {
            when (val tag = reader.buf.get().toInt().toChar()) {
                'S' -> {
                    val key = reader.buf.short.toInt() and 0xFFFF
                    topProps += key to reader.value(depth = 0)
                }
                'M' -> maps += reader.map(depth = 1)
                else -> throw IllegalArgumentException("Unexpected tag 0x%02x at offset %d".format(tag.code, reader.buf.position() - 1))
            }
        }
    } catch (e: BufferUnderflowException) {
        throw IllegalArgumentException("Window dump cut short")
    }
    require(maps.size >= 2) { "Window dump has no view or no name table" }
    val names = HashMap<Int, String>()
    for ((id, v) in maps.last().entries) if (v is Encoded.Text) names[id] = v.text
    val root = maps.first().toNode(names)
    return root.copy(properties = topProps.associate { (id, v) -> names.nameOf(id) to v.text() } + root.properties)
}

/**
 * Reads the windows in the report's `visible_windows.zip`, in zip order, at most 64; empty when the report has none.
 * A corrupt `visible_windows.zip` never throws: the windows read before the damage are kept, then one [WindowDump]
 * named `visible_windows.zip` carries the error.
 */
fun readVisibleWindows(file: BugReportFile): List<WindowDump> {
    val entryName = file.items.firstOrNull { it.name == VISIBLE_WINDOWS }?.name
        ?: file.items.firstOrNull { it.name.endsWith("/$VISIBLE_WINDOWS") }?.name
        ?: return emptyList()
    val dumps = mutableListOf<WindowDump>()
    try {
        ZipFile(file.zipPath.toFile()).use { zip ->
            val entry = zip.getEntry(entryName) ?: return emptyList()
            ZipInputStream(zip.getInputStream(entry).buffered()).use { windows ->
                while (dumps.size < MAX_WINDOWS) {
                    val e = windows.nextEntry ?: break
                    if (e.isDirectory) continue
                    val bytes = windows.readNBytes(MAX_WINDOW_BYTES + 1)
                    dumps += when {
                        bytes.isEmpty() -> WindowDump(e.name, null, "Empty window dump")
                        bytes.size > MAX_WINDOW_BYTES -> WindowDump(e.name, null, "Window dump too large", bytes.size)
                        else -> try {
                            WindowDump(e.name, decodeViewHierarchy(bytes), null, bytes.size)
                        } catch (ex: IllegalArgumentException) {
                            WindowDump(e.name, null, ex.message ?: "Unreadable window dump", bytes.size)
                        }
                    }
                }
            }
        }
    } catch (e: IOException) {
        // A ZipException is an IOException too.
        dumps += WindowDump(VISIBLE_WINDOWS, null, e.message ?: "Unreadable $VISIBLE_WINDOWS")
    }
    return dumps
}

private sealed interface Encoded {
    data class Text(val text: String) : Encoded
    class Map(val entries: List<Pair<Int, Encoded>>) : Encoded
}

private fun Encoded.text(): String = when (this) {
    is Encoded.Text -> text
    is Encoded.Map -> "{…}"
}

private fun Map<Int, String>.nameOf(id: Int): String = this[id] ?: "#$id"

private class EncodedReader(val buf: ByteBuffer) {
    private var mapCount = 0

    fun value(depth: Int): Encoded = when (val tag = buf.get().toInt().toChar()) {
        'Z' -> Encoded.Text((buf.get().toInt() != 0).toString())
        'B' -> Encoded.Text(buf.get().toString())
        'S' -> Encoded.Text(buf.short.toString())
        'I' -> Encoded.Text(buf.int.toString())
        'J' -> Encoded.Text(buf.long.toString())
        'F' -> Encoded.Text(buf.float.toString())
        'D' -> Encoded.Text(buf.double.toString())
        'R' -> {
            val len = buf.short.toInt() and 0xFFFF
            val bytes = ByteArray(len).also { buf.get(it) }
            Encoded.Text(bytes.toString(Charsets.UTF_8))
        }
        'M' -> map(depth + 1)
        else -> throw IllegalArgumentException("Unknown tag 0x%02x at offset %d".format(tag.code, buf.position() - 1))
    }

    /** A map after its `M` tag: `S <id>` + value entries up to `S 0`. */
    fun map(depth: Int): Encoded.Map {
        require(depth <= MAX_DEPTH) { "View tree deeper than $MAX_DEPTH" }
        require(++mapCount <= MAX_MAPS) { "View tree larger than $MAX_MAPS objects" }
        val entries = mutableListOf<Pair<Int, Encoded>>()
        while (true) {
            val tag = buf.get().toInt().toChar()
            require(tag == 'S') { "Expected a property id at offset ${buf.position() - 1}" }
            val key = buf.short.toInt() and 0xFFFF
            if (key == 0) return Encoded.Map(entries)
            entries += key to value(depth)
        }
    }
}

private val childKey = Regex("meta:__child__\\d+")

private fun Encoded.Map.toNode(names: Map<Int, String>): ViewNode {
    var className = ""
    var id: String? = null
    var width: Int? = null
    var height: Int? = null
    var visibility: String? = null
    val props = LinkedHashMap<String, String>()
    val children = mutableListOf<ViewNode>()
    for ((key, v) in entries) {
        val name = names.nameOf(key)
        when {
            v is Encoded.Map && childKey.matches(name) -> children += v.toNode(names)
            v is Encoded.Map -> v.flattenInto(props, name, names)
            name == "meta:__name__" -> className = v.text()
            name == "id" -> id = v.text().takeUnless { it == "NO_ID" || it == "NO_IDS" || it.isBlank() }
            name == "layout:width" -> width = v.text().toIntOrNull()
            name == "layout:height" -> height = v.text().toIntOrNull()
            name == "misc:visibility" -> visibility = when (v.text()) {
                "0" -> "visible"
                "4" -> "invisible"
                "8" -> "gone"
                else -> v.text()
            }
            else -> props[name] = v.text()
        }
    }
    fun span(start: String, end: String): Int? {
        val a = props["layout:$start"]?.toIntOrNull() ?: return null
        val b = props["layout:$end"]?.toIntOrNull() ?: return null
        return b - a
    }
    return ViewNode(
        className = className,
        id = id,
        width = width ?: span("left", "right"),
        height = height ?: span("top", "bottom"),
        visibility = visibility,
        properties = props,
        children = children,
    )
}

/** A nested non-child object (layout params, theme): its class under [key], its properties under `key.name`. */
private fun Encoded.Map.flattenInto(props: MutableMap<String, String>, key: String, names: Map<Int, String>) {
    for ((id, v) in entries) {
        val name = names.nameOf(id)
        when {
            name == "meta:__name__" -> props[key] = v.text()
            v is Encoded.Map -> v.flattenInto(props, "$key.$name", names)
            else -> props["$key.$name"] = v.text()
        }
    }
}
