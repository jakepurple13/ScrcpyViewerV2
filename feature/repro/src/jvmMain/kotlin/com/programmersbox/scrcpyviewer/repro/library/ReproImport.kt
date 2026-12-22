package com.programmersbox.scrcpyviewer.repro.library

import java.nio.file.Files
import java.nio.file.Path

/** Where [importRepro] put a repro; [copied] when it was copied in from elsewhere. */
data class ImportedRepro(val file: Path, val copied: Boolean)

/**
 * A repro opened or dropped from outside [dir] is copied into it (the user's choice: "Copy in"), so it stays listed when
 * the original moves. A taken name gets " (2)", " (3)", …. A file already in [dir] stays where it is.
 */
fun importRepro(file: Path, dir: Path, copy: (Path, Path) -> Unit = { from, to -> Files.copy(from, to) }): ImportedRepro {
    val src = file.toAbsolutePath().normalize()
    val home = dir.toAbsolutePath().normalize()
    if (runCatching { Files.isSameFile(src.parent, home) }.getOrDefault(false)) return ImportedRepro(src, copied = false)
    Files.createDirectories(home)
    val name = src.fileName.toString()
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.substring(0, dot)
    val ext = name.substring(dot)
    // Copied to a hidden part file first, so a copy that fails (a full disk) never leaves a cut-off repro in the list.
    val part = home.resolve(".$name.part")
    try {
        Files.deleteIfExists(part)
        copy(src, part)
        var n = 1
        while (true) {
            val target = home.resolve(if (n == 1) name else "$stem ($n)$ext")
            try {
                Files.move(part, target)
                return ImportedRepro(target, copied = true)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                n++
            }
        }
    } finally {
        runCatching { Files.deleteIfExists(part) }
    }
}

