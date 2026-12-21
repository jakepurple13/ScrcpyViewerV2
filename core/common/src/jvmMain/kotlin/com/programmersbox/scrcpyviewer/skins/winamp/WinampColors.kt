package com.programmersbox.scrcpyviewer.skins.winamp

import kotlin.math.pow

/** Color roles from a Winamp skin's `pledit.txt`, `genex.bmp` and `main.bmp`. All colors are opaque ARGB. */
object WinampColors {
    private const val OPAQUE = 0xFF shl 24
    private val SURFACES = listOf("background", "surface", "surfaceContainer", "surfaceContainerHigh")
    private val PLEDIT_KEYS = setOf("normal", "current", "normalbg", "selectedbg")

    /** `genex.bmp` color pixels, in row 0: x to key. */
    private val GENEX_X = mapOf(
        48 to "itemBg", 50 to "itemFg", 52 to "windowBg", 54 to "buttonText", 56 to "windowText", 58 to "divider",
        74 to "scrollFg", 76 to "scrollBg", 78 to "scrollFgInverse", 84 to "selText", 86 to "selBg",
    )

    private val HEX = ('0'..'9') + ('a'..'f') + ('A'..'F')

    private fun entries(text: String): Sequence<Pair<String, String>> = text.removePrefix("\uFEFF").lineSequence().mapNotNull { line ->
        val i = line.indexOf('=')
        if (i <= 0) null else line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
    }

    /** The `normal`, `current`, `normalbg` and `selectedbg` colors of `pledit.txt` that are `RRGGBB` (with or without `#`): exactly six hex digits, no sign. */
    fun pledit(text: String): Map<String, Int> {
        val out = linkedMapOf<String, Int>()
        for ((key, value) in entries(text)) {
            if (key !in PLEDIT_KEYS) continue
            val hex = value.removePrefix("#")
            if (hex.length != 6 || !hex.all { it in HEX }) continue
            val rgb = hex.toInt(16)
            out[key] = OPAQUE or rgb
        }
        return out
    }

    /** The `Font=` name of `pledit.txt`, or null. */
    fun pleditFont(text: String): String? =
        entries(text).firstOrNull { it.first == "font" }?.second?.takeIf { it.isNotEmpty() }

    /** The color pixels of `genex.bmp` that fit inside [p]. */
    fun genex(p: Pixels): Map<String, Int> {
        val out = linkedMapOf<String, Int>()
        if (p.height < 1) return out
        for ((x, key) in GENEX_X) if (x < p.width) out[key] = p[x, 0] or OPAQUE
        return out
    }

    /**
     * Each role from the first source that has it. Roles with no source at all stay out (Material fills them in), but
     * every role is set together with its `on` partner, so no text falls back to a light Material color on a Winamp
     * surface: a missing text color is black or white by contrast, a missing accent contrasts the surface.
     */
    fun roles(pledit: Map<String, Int>, genex: Map<String, Int>, mainAverage: Int?): Map<String, Int> {
        fun first(vararg c: Int?): Int? = c.firstOrNull { it != null }
        val out = linkedMapOf<String, Int>()
        val surface = first(pledit["normalbg"], genex["windowBg"], mainAverage)
        val text = first(pledit["normal"], genex["windowText"]) ?: surface?.let { onColor(it) }
        if (surface != null) for (k in SURFACES) out[k] = surface
        text?.let { out["onSurface"] = it; out["onSurfaceVariant"] = it }
        val primary = first(pledit["current"], genex["selBg"]) ?: surface?.let { onColor(it) }
        if (primary != null) {
            out["primary"] = primary
            out["onPrimary"] = onColor(primary)
        }
        val container = first(pledit["selectedbg"], genex["selBg"])
        val shown = container ?: primary
        if (shown != null) {
            out["secondaryContainer"] = shown
            out["onSecondaryContainer"] = (if (container != null) genex["selText"] else null) ?: onColor(shown)
            out["primaryContainer"] = shown
            out["onPrimaryContainer"] = onColor(shown)
        }
        genex["divider"]?.let { out["outline"] = it; out["outlineVariant"] = it }
        return out
    }

    /** Black or white, whichever contrasts more with [bg]. */
    internal fun onColor(bg: Int): Int {
        val l = luminance(bg)
        val white = 1.05 / (l + 0.05)
        val black = (l + 0.05) / 0.05
        return if (black >= white) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun luminance(c: Int): Double {
        fun lin(v: Int): Double = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * lin((c shr 16) and 0xFF) + 0.7152 * lin((c shr 8) and 0xFF) + 0.0722 * lin(c and 0xFF)
    }
}
