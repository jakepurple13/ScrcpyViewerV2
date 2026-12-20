package com.programmersbox.scrcpyviewer.skins

import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle

/** A skin resolved for both modes; a one-look skin has the same colors in both. */
data class SkinLooks(val light: ResolvedSkinSpec, val dark: ResolvedSkinSpec)

/**
 * This theme with skin [id] from [skins] when the style is Custom; unchanged for other styles. An id with no look
 * this session (unknown, or a file that never loaded) leaves [AppTheme.skin] null, which draws Material.
 */
fun AppTheme.withSkin(skins: SkinRepository, id: String?): AppTheme {
    if (style != ThemeStyle.Custom) return if (skin == null) this else copy(skin = null)
    val skinId = id?.let(::SkinId) ?: return copy(skin = null)
    val light = skins.resolve(skinId, false)
    val dark = skins.resolve(skinId, true)
    return copy(skin = if (light != null && dark != null) SkinLooks(light, dark) else null)
}
