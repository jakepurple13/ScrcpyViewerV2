package com.programmersbox.scrcpyviewer.ui.theme.skin

import com.programmersbox.scrcpyviewer.skins.BuiltinSkins
import com.programmersbox.scrcpyviewer.skins.ResolvedSkinSpec
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle

/** A sample skin's file (`equalizer`, `brutal`, `candy`, `mainframe`). */
fun sampleFile(slug: String): SkinFile =
    BuiltinSkins.files.single { it.first.value == "builtin:$slug" }.second.second

/** [text] parsed and resolved with no parents but Material. */
fun looksOf(text: String): SkinLooks = looksOf((SkinParser.parse(text) as SkinParse.Ok).file)

fun looksOf(file: SkinFile): SkinLooks {
    fun spec(dark: Boolean): ResolvedSkinSpec = (SkinResolver.resolve(file, dark) { null } as SkinResolve.Ok).spec
    return SkinLooks(spec(false), spec(true))
}

fun sampleLooks(slug: String): SkinLooks = looksOf(sampleFile(slug))

/** Custom drawing [looks] in [mode]. */
fun customTheme(looks: SkinLooks?, mode: ThemeMode = ThemeMode.Light): AppTheme =
    AppTheme(mode = mode, style = ThemeStyle.Custom, skin = looks)
