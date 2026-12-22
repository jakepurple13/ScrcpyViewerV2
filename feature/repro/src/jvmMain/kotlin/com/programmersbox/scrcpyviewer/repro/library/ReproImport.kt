package com.programmersbox.scrcpyviewer.repro.library

import java.nio.file.Files
import java.nio.file.Path

/** Where [importRepro] put a repro; [copied] when it was copied in from elsewhere. */
data class ImportedRepro(val file: Path, val copied: Boolean)

/**
 * A repro opened or dropped from outside [dir] is copied into it (the user's choice: "Copy in"), so it stays listed when
 * the original moves. A taken name gets " (2)", " (3)", …. A file already in [dir] stays where it is.
 */
fun importRepro(file: Path, dir: Path): ImportedRepro {
    val src = file.toAbsolutePath().normalize()
    val home = dir.toAbsolutePath().normalize()
    if (src.parent == home) return ImportedRepro(src, copied = false)
    Files.createDirectories(home)
    val name = src.fileName.toString()
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.substring(0, dot)
    val ext = name.substring(dot)
    var n = 1
    while (true) {
        val target = home.resolve(if (n == 1) name else "$stem ($n)$ext")
        try {
            Files.copy(src, target)
            return ImportedRepro(target, copied = true)
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            n++
        }
    }
}

