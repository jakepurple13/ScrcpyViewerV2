package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.ZipItem

/** A Perfetto trace file in the zip: its full [entry] name, bare [name] and size. */
data class TraceFile(val entry: String, val name: String, val bytes: Long)

private const val TraceDir = "FS/data/misc/perfetto-traces/"

internal val traceExtensions = listOf(".pftrace", ".perfetto-trace", ".trace")

/** The Perfetto traces among a report's zip [items], the report's own snapshot first. */
fun traceFilesIn(items: List<ZipItem>): List<TraceFile> =
    items
        .filter { it.name.startsWith(TraceDir) && traceExtensions.any { ext -> it.name.endsWith(ext) } }
        .map { TraceFile(it.name, it.name.substringAfterLast('/'), it.size) }
        // The report's own snapshot (bugreport/ folder) first, then the rest by name, latest first.
        .sortedWith(
            compareByDescending<TraceFile> { it.entry.startsWith(TraceDir + "bugreport/") }
                .thenByDescending { it.name },
        )

/** Why a report has no trace: the save failed, the step ran but kept nothing, or it never ran. */
enum class NoTraceReason { SaveFailed, NothingRecorded, NotCollected }
