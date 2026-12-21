package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.ui.geometry.Offset
import com.programmersbox.scrcpyviewer.skins.SkinPackage
import com.programmersbox.scrcpyviewer.ui.bugreport.OtherFilesDrop
import java.nio.file.Path

/**
 * One `.json`, `.vwrskin`, `.wsz` or `.zip` file dropped on the main window while [active] (the Settings screen is shown): [onDrop] imports it as a
 * skin. It shows no overlay of its own; Settings shows the import dialogs.
 */
class SkinFileDrop(
    private val active: () -> Boolean,
    private val onDrop: (Path) -> Unit,
) : OtherFilesDrop {
    private fun takes(paths: List<Path>): Path? {
        if (!active()) return null
        val file = paths.singleOrNull() ?: return null
        return file.takeIf { f -> listOf(".json", ".${SkinPackage.EXTENSION}", ".wsz", ".zip").any { f.fileName?.toString()?.endsWith(it, ignoreCase = true) == true } }
    }

    override fun track(paths: List<Path>, position: Offset?): Boolean = takes(paths) != null

    override fun clear() = Unit

    override fun drop(paths: List<Path>, position: Offset?): Boolean {
        val file = takes(paths) ?: return false
        onDrop(file)
        return true
    }
}

/** Gives [OtherFilesDrop.track] and [OtherFilesDrop.drop] to the first of [drops] that takes the files; clears all. */
fun firstTaking(vararg drops: OtherFilesDrop): OtherFilesDrop = object : OtherFilesDrop {
    override fun track(paths: List<Path>, position: Offset?): Boolean {
        val taker = drops.firstOrNull { it.track(paths, position) } ?: return false
        // The others show nothing for these files: drop any overlay they kept from an earlier drag.
        drops.filter { it !== taker }.forEach { it.clear() }
        return true
    }

    override fun clear() = drops.forEach { it.clear() }

    override fun drop(paths: List<Path>, position: Offset?): Boolean = drops.any { it.drop(paths, position) }
}
