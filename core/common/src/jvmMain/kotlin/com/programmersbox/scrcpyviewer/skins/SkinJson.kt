package com.programmersbox.scrcpyviewer.skins

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Writes skin files in their canonical form: 2-space indent, keys in the order `format`, `name`, `author`, `extends`,
 * `colors`, `dark`, `type`, `shape`, `components`, `format` 2 only when an image fill is used, null fields and defaults left out, a trailing newline.
 */
object SkinJson {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json { prettyPrint = true; prettyPrintIndent = "  " }

    fun encode(file: SkinFile): String = json.encodeToString(JsonElement.serializer(), toJson(file)) + "\n"

    fun formatColor(color: SkinColor): String = when (color) {
        is SkinColor.Hex -> {
            val rgb = "%06x".format(color.argb and 0xFFFFFF)
            val alpha = (color.argb ushr 24) and 0xFF
            if (alpha == 0xFFL) "#$rgb" else "#$rgb%02x".format(alpha)
        }
        is SkinColor.Token -> "$" + color.name + (color.alphaPercent?.let { "/$it" } ?: "")
        SkinColor.Transparent -> "transparent"
    }

    private fun toJson(f: SkinFile): JsonObject = buildJsonObject {
        put("format", if (f.usesImages()) 2 else 1)
        put("name", f.name)
        f.author?.let { put("author", it) }
        f.extends?.let { put("extends", it) }
        if (f.colors.isNotEmpty()) put("colors", palette(f.colors))
        f.darkColors?.let { put("dark", buildJsonObject { put("colors", palette(it)) }) }
        with(f.type) {
            if (font != null || display != null || titleWeight != null || scale != null) {
                put("type", buildJsonObject {
                    font?.let { put("font", it) }
                    display?.let { put("display", it) }
                    titleWeight?.let { put("titleWeight", it) }
                    scale?.let { put("scale", number(it)) }
                })
            }
        }
        f.corner?.let { c -> put("shape", buildJsonObject { put("corner", number(c)) }) }
        if (f.components.isNotEmpty()) {
            put("components", buildJsonObject {
                SkinSlot.entries.forEach { slot -> f.components[slot]?.let { put(slot.json, recipe(it)) } }
            })
        }
    }

    private fun palette(colors: Map<String, SkinColor>): JsonObject =
        buildJsonObject { colors.forEach { (k, v) -> put(k, formatColor(v)) } }

    private fun recipe(r: Recipe): JsonObject = buildJsonObject {
        r.fill?.let { put("fill", fill(it)) }
        r.text?.let { put("text", formatColor(it)) }
        r.border?.let { put("border", border(it)) }
        r.corner?.let { put("corner", number(it)) }
        r.shadow?.let { list -> put("shadow", JsonArray(list.map(::shadow))) }
        r.offset?.let { o -> put("offset", buildJsonArray { add(number(o.x)); add(number(o.y)) }) }
        r.brightness?.let { put("brightness", number(it)) }
        r.font?.let { put("font", it) }
        if (r.states.isNotEmpty()) {
            put("states", buildJsonObject {
                SkinState.entries.forEach { s -> r.states[s]?.let { put(s.json, recipe(it)) } }
            })
        }
    }

    private fun fill(f: SkinFill): JsonElement = when (f) {
        is SkinFill.Solid -> JsonPrimitive(formatColor(f.color))
        is SkinFill.Gradient -> buildJsonObject {
            put("gradient", JsonArray(f.colors.map { JsonPrimitive(formatColor(it)) }))
            if (f.angle != 180f) put("angle", number(f.angle))
        }
        is SkinFill.Image -> buildJsonObject {
            put("image", f.path)
            if (f.slice != listOf(0, 0, 0, 0)) put("slice", JsonArray(f.slice.map { JsonPrimitive(it) }))
            if (f.repeat != SliceRepeat.Tile) put("repeat", f.repeat.json)
            if (f.pixelated) put("pixelated", true)
            f.dark?.let { put("dark", it) }
        }
        is SkinFill.Pattern -> buildJsonObject {
            put("pattern", f.kind.json)
            put("color", formatColor(f.color))
            f.on?.let { put("on", formatColor(it)) }
            if (f.sizeDp != 2f) put("size", number(f.sizeDp))
        }
    }

    private fun border(b: SkinBorder): JsonObject = buildJsonObject {
        put("kind", b.kind.json)
        b.widthDp?.let { put("width", number(it)) }
        b.style?.let { put("style", it.json) }
        b.color?.let { put("color", formatColor(it)) }
    }

    private fun shadow(s: SkinShadow): JsonObject = buildJsonObject {
        val d = SkinShadow()
        putIf("x", s.x, d.x)
        putIf("y", s.y, d.y)
        putIf("blur", s.blur, d.blur)
        putIf("spread", s.spread, d.spread)
        if (s.color != d.color) put("color", formatColor(s.color))
        if (s.inset) put("inset", true)
    }

    private fun JsonObjectBuilder.putIf(key: String, value: Float, default: Float) {
        if (value != default) put(key, number(value))
    }

    /** Whole numbers without a trailing `.0`. */
    private fun number(v: Float): JsonPrimitive =
        if (v == Math.round(v).toFloat() && kotlin.math.abs(v) < 1e9f) JsonPrimitive(Math.round(v)) else JsonPrimitive(v)
}
