package com.programmersbox.scrcpyviewer.traces.record

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

/**
 * What the Traces list shows of a recorded trace, kept next to it as `<trace>.json`: the phone's name as the user
 * saw it, the [TracePreset] enum name (mapped to its label when shown) and how many seconds were recorded. Renaming a
 * trace never changes this file. [incomplete] when `perfetto` hadn't finished writing the trace when it was copied.
 */
@Serializable
data class TraceSidecar(
    val device: String,
    val preset: String,
    val lengthSeconds: Int,
    val app: String? = null,
    val incomplete: Boolean = false,
)

/** The sidecar of [trace]: its file name plus `.json`, in the same folder. */
fun sidecarPath(trace: Path): Path = trace.resolveSibling(trace.fileName.toString() + ".json")

private val SidecarJson = Json { ignoreUnknownKeys = true; prettyPrint = true }

fun writeSidecar(trace: Path, sidecar: TraceSidecar) {
    Files.writeString(sidecarPath(trace), SidecarJson.encodeToString(TraceSidecar.serializer(), sidecar))
}

/** [trace]'s sidecar, or null when it is missing or unreadable. */
fun readSidecar(trace: Path): TraceSidecar? = runCatching {
    SidecarJson.decodeFromString(TraceSidecar.serializer(), Files.readString(sidecarPath(trace)))
}.getOrNull()
