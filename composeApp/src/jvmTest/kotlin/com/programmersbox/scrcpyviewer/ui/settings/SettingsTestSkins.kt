package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.skins.SkinRepository
import kotlinx.coroutines.CoroutineScope
import java.nio.file.Files
import java.nio.file.Path

/** A skin repository on an empty temp folder that doesn't depend on the machine's fonts. */
fun testSkins(scope: CoroutineScope, dir: Path = Files.createTempDirectory("settings-skins")) =
    SkinRepository(dir, scope, installedFonts = { emptySet() })

/** File dialogs that are never opened: every picker is cancelled. */
object NoSettingsDialogs : SettingsFileDialogs {
    override suspend fun chooseAdbFile(): Path? = null
    override suspend fun chooseFolder(initial: Path?): Path? = null
    override suspend fun chooseFolder(title: String): Path? = null
    override suspend fun chooseSkinFile(): Path? = null
    override suspend fun chooseSkinExport(suggestedName: String, extension: String): Path? = null
}
