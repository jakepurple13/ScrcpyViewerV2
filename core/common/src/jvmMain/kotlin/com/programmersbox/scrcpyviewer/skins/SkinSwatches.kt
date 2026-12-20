package com.programmersbox.scrcpyviewer.skins

/**
 * The five colors a skin's row shows, as ARGB: window, panel, primary, secondary container, on surface. A window or
 * panel fill that isn't one plain color (a gradient, a pattern) falls back to `background` or `surface`.
 */
fun skinSwatches(spec: ResolvedSkinSpec): List<Long> {
    fun fill(slot: SkinSlot, fallback: String): Long {
        val solid = spec.recipes[slot]?.fill as? SkinFill.Solid
        return solid?.let { spec.argb(it.color) } ?: spec.colors[fallback] ?: 0L
    }
    return listOf(
        fill(SkinSlot.Window, "background"),
        fill(SkinSlot.Panel, "surface"),
        spec.colors["primary"] ?: 0L,
        spec.colors["secondaryContainer"] ?: 0L,
        spec.colors["onSurface"] ?: 0L,
    )
}
