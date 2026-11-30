package com.programmersbox.scrcpyviewer.bugreport

import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.outputStream

/** Writes a zip at [path] from (entry name to content) pairs. */
fun writeFixtureZip(path: Path, vararg entries: Pair<String, String>): Path {
    ZipOutputStream(path.outputStream()).use { zip ->
        for ((name, content) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(content.toByteArray())
            zip.closeEntry()
        }
    }
    return path
}

/** Reads a bundled fixture from `resources/bugreport`. */
fun bugReportFixture(name: String): String =
    object {}.javaClass.getResourceAsStream("/bugreport/$name")!!.readBytes().decodeToString()
