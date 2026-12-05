package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.APP_VERSION
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Where saved companion APKs go: `~/Downloads/Scrcpy Vwr/Companion`. */
@JvmInline
value class CompanionSaveDir(val path: Path)

/** Copies a bundled companion APK to [dir] under a versioned name, for the user to install or share. */
class CompanionApkSaver(
    private val source: (CompanionEdition) -> Path?,
    private val dir: Path,
    private val version: String = APP_VERSION,
) {
    /** False when this build does not include the APK. */
    fun available(edition: CompanionEdition): Boolean = source(edition)?.let { Files.isRegularFile(it) } == true

    /** The file name [edition] is saved as. */
    fun fileName(edition: CompanionEdition): String = when (edition) {
        CompanionEdition.PhoneTablet -> "scrcpy-vwr-companion-$version.apk"
        CompanionEdition.Wear -> "scrcpy-vwr-companion-wear-$version.apk"
    }

    /** Saves [edition], replacing an earlier save of the same version. Throws [IOException] on failure. */
    suspend fun save(edition: CompanionEdition): Path = withContext(Dispatchers.IO) {
        val from = source(edition)?.takeIf { Files.isRegularFile(it) } ?: throw IOException("Not included in this build")
        Files.createDirectories(dir)
        val target = dir.resolve(fileName(edition))
        val temp = Files.createTempFile(dir, "companion-", ".part")
        try {
            Files.copy(from, temp, StandardCopyOption.REPLACE_EXISTING)
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
        target
    }
}

/** One companion card's save, as Settings › Tools shows it. */
sealed interface ApkSaveState {
    data object Idle : ApkSaveState
    data object Saving : ApkSaveState
    data class Saved(val path: Path) : ApkSaveState
    data class Failed(val message: String) : ApkSaveState
}
