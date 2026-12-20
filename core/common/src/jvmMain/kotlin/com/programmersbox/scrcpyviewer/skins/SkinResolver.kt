package com.programmersbox.scrcpyviewer.skins

import kotlin.math.roundToLong

/**
 * A skin with its `extends` chain applied over Material, for one of light or dark. [colors] are `0xAARRGGBB`;
 * [recipes] still hold unresolved [SkinColor]s, read through [argb]. [type] has every field but the fonts filled.
 * [oneLook] is true when the skin sets its own palette without a dark block, so dark mode changes nothing.
 */
data class ResolvedSkinSpec(
    val name: String,
    val colors: Map<String, Long>,
    val type: SkinType,
    val corner: Float,
    val recipes: Map<SkinSlot, Recipe>,
    val oneLook: Boolean,
    /** The color names the skin's own chain set for this mode; the rest of [colors] is Material's. */
    val setRoles: Set<String> = emptySet(),
    /** True when this spec was resolved for dark mode. */
    val dark: Boolean = false,
)

/** [color] as `0xAARRGGBB`, or null for a token the skin doesn't define. */
fun ResolvedSkinSpec.argb(color: SkinColor): Long? = when (color) {
    is SkinColor.Hex -> color.argb
    SkinColor.Transparent -> 0L
    is SkinColor.Token -> colors[color.name]?.let { c ->
        val pct = color.alphaPercent ?: return@let c
        val alpha = ((c ushr 24) and 0xFF) * pct / 100.0
        (alpha.roundToLong() shl 24) or (c and 0xFFFFFF)
    }
}

sealed interface SkinResolve {
    data class Ok(val spec: ResolvedSkinSpec) : SkinResolve
    data class MissingParent(val name: String) : SkinResolve
    data class Cycle(val names: List<String>) : SkinResolve
    data object TooDeep : SkinResolve
}

object SkinResolver {
    /** The most skins in one chain, the skin itself included. */
    const val MAX_LEVELS = 4
    const val MATERIAL = "Material"
    const val DEFAULT_CORNER = 12f
    const val DEFAULT_TITLE_WEIGHT = 600

    /** [lookup] finds a parent by name: built-ins first, then user skins. `"Material"` (any case) is no parent. */
    fun resolve(file: SkinFile, dark: Boolean, lookup: (name: String) -> SkinFile?): SkinResolve {
        val chain = mutableListOf(file)
        var current = file
        while (true) {
            val parentName = current.extends?.takeUnless { it.equals(MATERIAL, ignoreCase = true) } ?: break
            if (chain.any { it.name.equals(parentName, ignoreCase = true) }) {
                return SkinResolve.Cycle(chain.map { it.name } + parentName)
            }
            val parent = lookup(parentName) ?: return SkinResolve.MissingParent(parentName)
            chain += parent
            if (chain.size > MAX_LEVELS) return SkinResolve.TooDeep
            current = parent
        }
        val layers = chain.asReversed()

        val ownPalette = layers.any { "background" in it.colors || "surface" in it.colors }
        val hasDark = layers.any { it.darkColors != null }
        val light = layers.fold(MaterialBase.light) { acc, s -> acc + s.colors.plain() }
        val colors = when {
            !dark -> light
            hasDark -> layers.fold(light) { acc, s -> acc + s.darkColors.orEmpty().plain() }
            !ownPalette -> layers.fold(MaterialBase.dark) { acc, s -> acc + s.colors.plain() }
            else -> light
        }

        val recipes = mutableMapOf<SkinSlot, Recipe>()
        for (s in layers) {
            for ((slot, r) in s.components) recipes[slot] = recipes[slot]?.overlay(r) ?: r
        }
        val type = layers.fold(SkinType(titleWeight = DEFAULT_TITLE_WEIGHT, scale = 1f)) { acc, s ->
            SkinType(
                font = s.type.font ?: acc.font,
                display = s.type.display ?: acc.display,
                titleWeight = s.type.titleWeight ?: acc.titleWeight,
                scale = s.type.scale ?: acc.scale,
            )
        }
        return SkinResolve.Ok(
            ResolvedSkinSpec(
                name = file.name,
                colors = colors,
                type = type,
                corner = layers.lastOrNull { it.corner != null }?.corner ?: DEFAULT_CORNER,
                recipes = recipes,
                oneLook = ownPalette && !hasDark,
                dark = dark,
                setRoles = layers.flatMapTo(mutableSetOf()) { s ->
                    s.colors.keys + if (dark && hasDark) s.darkColors.orEmpty().keys else emptySet()
                },
            ),
        )
    }

    /** Palette values are hex or transparent only (the parser refuses tokens there). */
    private fun Map<String, SkinColor>.plain(): Map<String, Long> = mapNotNull { (k, v) ->
        when (v) {
            is SkinColor.Hex -> k to v.argb
            SkinColor.Transparent -> k to 0L
            is SkinColor.Token -> null
        }
    }.toMap()
}
