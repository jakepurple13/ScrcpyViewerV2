package com.programmersbox.scrcpyviewer.repro.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile
import kotlin.io.path.nameWithoutExtension

/**
 * Unpacks the bug report [repro] holds into [dir] as `<repro>-bugreport.zip`, for the bug report window; null when it
 * holds none or can't be read. An earlier copy of the same repro's report is replaced.
 */
suspend fun extractBugReport(repro: Path, dir: Path): Path? = withContext(Dispatchers.IO) {
    runCatching {
        ZipFile(repro.toFile()).use { zip ->
            val entry = zip.getEntry("bugreport.zip") ?: return@runCatching null
            Files.createDirectories(dir)
            val out = dir.resolve("${repro.nameWithoutExtension}-bugreport.zip")
            val part = Files.createTempFile(dir, ".bugreport", ".part")
            try {
                zip.getInputStream(entry).use { Files.copy(it, part, StandardCopyOption.REPLACE_EXISTING) }
                Files.move(part, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(part)
            }
            out
        }
    }.getOrNull()
}

/**
 * Opens the bug report [repro] holds in the bug report window, unpacked under [cacheDir]; false when there is none or
 * it can't be read (the caller says so).
 */
suspend fun openReproBugReport(
    repro: Path,
    cacheDir: com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir,
    windows: com.programmersbox.scrcpyviewer.bugreport.BugReportWindows,
): Boolean {
    val zip = extractBugReport(repro, cacheDir.path.resolve("repro-bugreports")) ?: return false
    windows.open(zip)
    return true
}
