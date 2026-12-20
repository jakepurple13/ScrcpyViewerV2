package com.programmersbox.scrcpyviewer.skins

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

sealed interface SkinParse {
    /** [notes] name what was ignored: unknown keys, slots, states and fills. */
    data class Ok(val file: SkinFile, val notes: List<String>) : SkinParse

    /** [line] is 1-based, or null when the problem isn't at one place in the text. */
    data class Failed(val message: String, val line: Int?) : SkinParse
}

/** Reads skin files (formats 1 and 2). Never throws. */
object SkinParser {
    const val MAX_BYTES = 1_048_576
    const val FORMAT = 2

    private const val PILL = 999f
    private val HexColor = Regex("#([0-9a-fA-F]{6})([0-9a-fA-F]{2})?")
    private val TokenColor = Regex("\\$([A-Za-z][A-Za-z0-9_]*)(?:/(\\d{1,3}))?")
    private val Offset = Regex("offset (\\d+)")

    private val ImagePath = Regex("images/(?:[A-Za-z0-9_.-]+/)*[A-Za-z0-9_.-]+\\.(?:png|jpe?g)", RegexOption.IGNORE_CASE)

    /** True for a skin-relative picture path: `images/…`, `.png` or `.jpg`, no `.` or `..` segments. */
    fun isImagePath(path: String): Boolean =
        ImagePath.matches(path) && path.split('/').none { it == ".." || it == "." }

    fun parse(text: String): SkinParse {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return SkinParse.Failed("The file is larger than 1 MB.", null)
        val body = text.removePrefix("\uFEFF")
        val root = try {
            Json.parseToJsonElement(body)
        } catch (e: SerializationException) {
            return SkinParse.Failed(jsonMessage(e), lineOf(body, e))
        } catch (e: IllegalArgumentException) {
            return SkinParse.Failed(jsonMessage(e), lineOf(body, e))
        }
        if (root !is JsonObject) return SkinParse.Failed("A skin file is one JSON object.", 1)
        return try {
            Reader().file(root)
        } catch (e: Bad) {
            SkinParse.Failed(e.message!!, lineOfPath(body, e.message!!.substringBefore(' ')))
        }
    }

    /** A color value, or null when [value] isn't one. */
    fun parseColor(value: String): SkinColor? {
        if (value == "transparent") return SkinColor.Transparent
        HexColor.matchEntire(value)?.let { m ->
            val rgb = m.groupValues[1].toLong(16)
            val alpha = m.groupValues[2].ifEmpty { "ff" }.toLong(16)
            return SkinColor.Hex((alpha shl 24) or rgb)
        }
        TokenColor.matchEntire(value)?.let { m ->
            val pct = m.groupValues[2].ifEmpty { null }?.toInt()
            if (pct != null && pct > 100) return null
            return SkinColor.Token(m.groupValues[1], pct)
        }
        return null
    }

    private fun jsonMessage(e: Exception): String {
        val first = e.message?.lineSequence()?.firstOrNull().orEmpty()
            .replace(Regex("^Unexpected JSON token at offset \\d+: "), "")
            .substringBefore(" at path")
            .trim()
        return "Not valid JSON: " + first.ifEmpty { "unreadable" }
    }

    private val PathToken = Regex("[a-z][A-Za-z0-9]*(\\.[A-Za-z0-9_]+|\\[\\d+])*")

    /**
     * The line of the key a value error names ([path], such as `components.button.text`): each key is looked for after
     * the one before it. Null when [path] isn't a path or its first key isn't in the text.
     */
    private fun lineOfPath(text: String, path: String): Int? {
        if (!PathToken.matches(path)) return null
        var at = -1
        for (key in path.replace(Regex("\\[\\d+]"), "").split('.')) {
            val found = text.indexOf("\"$key\"", at.coerceAtLeast(0))
            if (found < 0) break
            at = found
        }
        if (at < 0) return null
        return text.take(at).count { it == '\n' } + 1
    }

    /** The 1-based line kotlinx points at; the file's last line when the text ends too soon. */
    private fun lineOf(text: String, e: Exception): Int? {
        val message = e.message.orEmpty()
        val offset = Offset.find(message)?.groupValues?.get(1)?.toIntOrNull()
            ?: if ("end of the input" in message || "EOF" in message) text.length else return null
        return text.take(offset.coerceAtMost(text.length)).count { it == '\n' } + 1
    }

    private class Bad(message: String) : Exception(message)

    private class Reader {
        val notes = mutableListOf<String>()
        private var format = 1

        fun file(root: JsonElement): SkinParse.Ok {
            val o = root as JsonObject
            val format = (o["format"] ?: throw Bad("Missing \"format\".")).int("format")
            this.format = format
            if (format > FORMAT) throw Bad("Made for a newer version of Scrcpy Vwr (format $format).")
            if (format < 1) throw Bad("Unknown format $format.")
            val name = (o["name"] ?: throw Bad("Missing \"name\".")).string("name").trim()
            if (name.isEmpty()) throw Bad("\"name\" is empty.")
            val known = setOf("format", "name", "author", "extends", "colors", "dark", "type", "shape", "components")
            o.keys.filter { it !in known }.forEach { note(it) }
            val dark = o["dark"]?.obj("dark")
            dark?.keys?.filter { it != "colors" }?.forEach { note("dark.$it") }
            val shape = o["shape"]?.obj("shape")
            shape?.keys?.filter { it != "corner" }?.forEach { note("shape.$it") }
            return SkinParse.Ok(
                SkinFile(
                    format = format,
                    name = name,
                    author = o["author"]?.string("author"),
                    extends = o["extends"]?.string("extends")?.trim()?.ifEmpty { null },
                    colors = o["colors"]?.let { palette(it, "colors") }.orEmpty(),
                    darkColors = dark?.let { d -> d["colors"]?.let { palette(it, "dark.colors") } ?: emptyMap() },
                    type = o["type"]?.let { type(it) } ?: SkinType(),
                    corner = shape?.get("corner")?.corner("shape.corner"),
                    components = o["components"]?.let { components(it) }.orEmpty(),
                ),
                notes.toList(),
            )
        }

        private fun note(path: String, why: String = "not used by this version, ignored") {
            notes += "$path: $why"
        }

        private fun palette(e: JsonElement, path: String): Map<String, SkinColor> =
            e.obj(path).mapValues { (k, v) ->
                val color = parseColor(v.string("$path.$k"))
                if (color == null || color is SkinColor.Token) {
                    throw Bad("$path.$k must be #RRGGBB, #RRGGBBAA or transparent.")
                }
                color
            }

        private fun type(e: JsonElement): SkinType {
            val o = e.obj("type")
            o.keys.filter { it !in setOf("font", "display", "titleWeight", "scale") }.forEach { note("type.$it") }
            return SkinType(
                font = o["font"]?.string("type.font"),
                display = o["display"]?.string("type.display"),
                titleWeight = o["titleWeight"]?.int("type.titleWeight")?.coerceIn(100, 900),
                scale = o["scale"]?.float("type.scale")?.coerceIn(0.9f, 1.15f),
            )
        }

        private fun components(e: JsonElement): Map<SkinSlot, Recipe> = buildMap {
            for ((key, value) in e.obj("components")) {
                val slot = SkinSlot.fromJson(key)
                if (slot == null) {
                    note("components.$key", "no such part, ignored")
                    continue
                }
                put(slot, recipe(value, "components.$key", slot))
            }
        }

        /** [slot] is null inside a state, where `states` can't nest. */
        private fun recipe(e: JsonElement, path: String, slot: SkinSlot?): Recipe {
            val o = e.obj(path)
            val known = setOf("fill", "text", "border", "corner", "shadow", "offset", "brightness", "font") +
                if (slot != null) setOf("states") else emptySet()
            o.keys.filter { it !in known }.forEach { note("$path.$it") }
            return Recipe(
                fill = o["fill"]?.let { fill(it, "$path.fill") },
                text = o["text"]?.color("$path.text"),
                border = o["border"]?.let { border(it, "$path.border") },
                corner = o["corner"]?.corner("$path.corner"),
                shadow = o["shadow"]?.let { shadows(it, "$path.shadow") },
                offset = o["offset"]?.let { offset(it, "$path.offset") },
                brightness = o["brightness"]?.float("$path.brightness")?.coerceIn(0.6f, 1.4f),
                font = o["font"]?.string("$path.font"),
                states = if (slot == null) emptyMap() else states(o["states"], "$path.states", slot),
            )
        }

        private fun states(e: JsonElement?, path: String, slot: SkinSlot): Map<SkinState, Recipe> {
            if (e == null) return emptyMap()
            return buildMap {
                for ((key, value) in e.obj(path)) {
                    val state = SkinState.fromJson(key)
                    if (state == null || state !in slot.states) {
                        note("$path.$key", "${slot.json} has no $key state, ignored")
                        continue
                    }
                    put(state, recipe(value, "$path.$key", null))
                }
            }
        }

        private fun fill(e: JsonElement, path: String): SkinFill? {
            if (e is JsonPrimitive) return SkinFill.Solid(e.color(path))
            val o = e.obj(path)
            return when {
                "gradient" in o -> {
                    val stops = (o["gradient"] as? JsonArray ?: throw Bad("$path.gradient must be a list of colors."))
                        .mapIndexed { i, c -> c.color("$path.gradient[$i]") }
                    if (stops.isEmpty()) throw Bad("$path.gradient needs at least one color.")
                    SkinFill.Gradient(stops, o["angle"]?.float("$path.angle") ?: 180f)
                }
                "pattern" in o -> {
                    val name = o["pattern"]!!.string("$path.pattern")
                    val kind = PatternKind.fromJson(name)
                        ?: throw Bad("$path.pattern must be one of ${PatternKind.entries.joinToString { it.json }}.")
                    SkinFill.Pattern(
                        kind = kind,
                        color = (o["color"] ?: throw Bad("$path needs a \"color\".")).color("$path.color"),
                        on = o["on"]?.color("$path.on"),
                        sizeDp = o["size"]?.float("$path.size")?.coerceAtLeast(1f) ?: 2f,
                    )
                }
                "image" in o && format >= 2 -> image(o, path)
                else -> {
                    note(path, "${o.keys.firstOrNull() ?: "empty"} fill isn't supported by this version, ignored")
                    null
                }
            }
        }

        private fun image(o: JsonObject, path: String): SkinFill.Image {
            o.keys.filter { it !in setOf("image", "slice", "repeat", "pixelated", "dark") }.forEach { note("$path.$it") }
            fun imagePath(key: String): String {
                val value = o.getValue(key).string("$path.$key")
                if (!isImagePath(value)) throw Bad("$path.$key must be a .png or .jpg under images/.")
                return value
            }
            val slice = o["slice"]?.let { e ->
                val a = e as? JsonArray
                if (a == null || a.size != 4) throw Bad("$path.slice must be four whole numbers.")
                a.mapIndexed { i, v ->
                    v.int("$path.slice[$i]").also { if (it < 0) throw Bad("$path.slice[$i] must be 0 or more.") }
                }
            } ?: listOf(0, 0, 0, 0)
            val repeat = o["repeat"]?.let { r ->
                SliceRepeat.fromJson(r.string("$path.repeat"))
                    ?: throw Bad("$path.repeat must be one of ${SliceRepeat.entries.joinToString { it.json }}.")
            } ?: SliceRepeat.Tile
            return SkinFill.Image(
                path = imagePath("image"),
                slice = slice,
                repeat = repeat,
                pixelated = o["pixelated"]?.bool("$path.pixelated") ?: false,
                dark = if ("dark" in o) imagePath("dark") else null,
            )
        }

        private fun border(e: JsonElement, path: String): SkinBorder {
            val o = e.obj(path)
            o.keys.filter { it !in setOf("kind", "width", "style", "color") }.forEach { note("$path.$it") }
            val kindName = (o["kind"] ?: throw Bad("$path needs a \"kind\".")).string("$path.kind")
            return SkinBorder(
                kind = BorderKind.fromJson(kindName)
                    ?: throw Bad("$path.kind must be one of ${BorderKind.entries.joinToString { it.json }}."),
                widthDp = o["width"]?.float("$path.width")?.coerceAtLeast(0f),
                style = o["style"]?.string("$path.style")?.let {
                    LineStyle.fromJson(it)
                        ?: throw Bad("$path.style must be one of ${LineStyle.entries.joinToString { s -> s.json }}.")
                },
                color = o["color"]?.color("$path.color"),
            )
        }

        private fun shadows(e: JsonElement, path: String): List<SkinShadow> =
            if (e is JsonArray) e.mapIndexed { i, s -> shadow(s, "$path[$i]") } else listOf(shadow(e, path))

        private fun shadow(e: JsonElement, path: String): SkinShadow {
            val o = e.obj(path)
            o.keys.filter { it !in setOf("x", "y", "blur", "spread", "color", "inset") }.forEach { note("$path.$it") }
            val d = SkinShadow()
            return SkinShadow(
                x = o["x"]?.float("$path.x") ?: d.x,
                y = o["y"]?.float("$path.y") ?: d.y,
                blur = o["blur"]?.float("$path.blur")?.coerceAtLeast(0f) ?: d.blur,
                spread = o["spread"]?.float("$path.spread") ?: d.spread,
                color = o["color"]?.color("$path.color") ?: d.color,
                inset = o["inset"]?.bool("$path.inset") ?: d.inset,
            )
        }

        private fun offset(e: JsonElement, path: String): SkinOffset {
            val a = e as? JsonArray
            if (a == null || a.size != 2) throw Bad("$path must be [x, y].")
            return SkinOffset(a[0].float("$path[0]"), a[1].float("$path[1]"))
        }

        private fun JsonElement.obj(path: String): JsonObject = this as? JsonObject ?: throw Bad("$path must be an object.")

        private fun JsonElement.string(path: String): String =
            (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw Bad("$path must be text.")

        private fun JsonElement.float(path: String): Float =
            (this as? JsonPrimitive)?.takeIf { !it.isString }?.floatOrNull?.takeIf { it.isFinite() }
                ?: throw Bad("$path must be a number.")

        private fun JsonElement.int(path: String): Int =
            (this as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: throw Bad("$path must be a whole number.")

        private fun JsonElement.bool(path: String): Boolean =
            (this as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()
                ?: throw Bad("$path must be true or false.")

        private fun JsonElement.color(path: String): SkinColor =
            parseColor(string(path)) ?: throw Bad("$path must be a color (#RRGGBB, \$token, \$token/NN or transparent).")

        private fun JsonElement.corner(path: String): Float = float(path).coerceIn(0f, PILL)
    }
}
