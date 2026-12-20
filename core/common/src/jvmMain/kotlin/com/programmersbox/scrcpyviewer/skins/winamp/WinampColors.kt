package com.programmersbox.scrcpyviewer.skins.winamp

import kotlin.math.pow

/** Color roles from a Winamp skin's `pledit.txt`, `genex.bmp` and `main.bmp`. All colors are opaque ARGB. */
object WinampColors {
    private const val OPAQUE = 0xFF shl 24
    private val PLEDIT_KEYS = setOf("normal", "current", "normalbg", "selectedbg")

    /** `genex.bmp` color pixels, in row 0: x to key. */
    private val GENEX_X = mapOf(
        48 to "itemBg", 50 to "itemFg", 52 to "windowBg", 54 to "buttonText", 56 to "windowText", 58 to "divider",
        74 to "scrollFg", 76 to "scrollBg", 78 to "scrollFgInverse", 84 to "selText", 86 to "selBg",
    )

    private fun entries(text: String): Sequence<Pair<String, String>> = text.removePrefix("\uFEFF").lineSequence().mapNotNull { line ->
        val i = line.indexOf('=')
        if (i <= 0) null else line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
    }

    /** The `normal`, `current`, `normalbg` and `selectedbg` colors of `pledit.txt` that parse as `RRGGBB` (with or without `#`). */
    fun pledit(text: String): Map<String, Int> {
        val out = linkedMapOf<String, Int>()
        for ((key, value) in entries(text)) {
            if (key !in PLEDIT_KEYS) continue
            val hex = value.removePrefix("#")
            if (hex.length != 6) continue
            val rgb = hex.toIntOrNull(16) ?: continue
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

    /** Each role from the first source that has it; roles with no source are left out (Material fills them in). */
    fun roles(pledit: Map<String, Int>, genex: Map<String, Int>, mainAverage: Int?): Map<String, Int> {
        fun first(vararg c: Int?): Int? = c.firstOrNull { it != null }
        val out = linkedMapOf<String, Int>()
        first(pledit["normal"], genex["windowText"])?.let { out["onSurface"] = it; out["onSurfaceVariant"] = it }
        val primary = first(pledit["current"], genex["selBg"])
        if (primary != null) {
            out["primary"] = primary
            out["onPrimary"] = onColor(primary)
        }
        first(pledit["normalbg"], genex["windowBg"], mainAverage)?.let {
            for (k in listOf("surface", "background", "surfaceContainer", "surfaceContainerHigh")) out[k] = it
        }
        val container = first(pledit["selectedbg"], genex["selBg"])
        if (container != null) out["secondaryContainer"] = container
        first(genex["selText"], container?.let { onColor(it) })?.let { out["onSecondaryContainer"] = it }
        genex["divider"]?.let { out["outline"] = it; out["outlineVariant"] = it }
        return out
    }

    /** Black or white, whichever contrasts more with [bg]. */
    private fun onColor(bg: Int): Int {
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
