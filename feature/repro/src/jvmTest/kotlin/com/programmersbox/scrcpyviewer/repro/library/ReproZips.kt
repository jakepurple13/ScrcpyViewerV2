package com.programmersbox.scrcpyviewer.repro.library

import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.outputStream

/** Writes a small repro zip at [file]: a manifest with these values, and [entries] as they are. */
fun writeTestRepro(
    file: Path,
    savedAtMs: Long,
    model: String? = "Pixel 8",
    note: String? = null,
    startMs: Long = savedAtMs - 60_000,
    entries: Map<String, String> = emptyMap(),
    segments: List<String> = emptyList(),
): Path {
    val fields = buildList {
        add("\"version\":1"); add("\"appVersion\":\"1.0\""); add("\"savedAtMs\":$savedAtMs")
        add("\"startMs\":$startMs"); add("\"endMs\":$savedAtMs"); add("\"phoneOffsetMs\":0")
        model?.let { add("\"model\":${JsonPrimitive(it)}") }
        note?.let { add("\"note\":${JsonPrimitive(it)}") }
        add("\"segments\":[${segments.joinToString(",") { JsonPrimitive(it).toString() }}]")
    }
    ZipOutputStream(file.outputStream()).use { z ->
        z.putNextEntry(ZipEntry("manifest.json")); z.write("{${fields.joinToString(",")}}".encodeToByteArray()); z.closeEntry()
        entries.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.encodeToByteArray()); z.closeEntry() }
    }
    return file
}
