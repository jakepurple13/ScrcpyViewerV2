package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

/** A Perfetto trace file in the zip: its full [entry] name, bare [name] and size. */
data class TraceFile(val entry: String, val name: String, val bytes: Long)

/** Why a report has no trace: the save failed, the step ran but kept nothing, or it never ran. */
enum class NoTraceReason { SaveFailed, NothingRecorded, NotCollected }

/** The report's traces, newest-looking first. [reason] is set only when [traces] is empty. */
data class TraceData(val traces: List<TraceFile>, val reason: NoTraceReason?)

private const val TraceDir = "FS/data/misc/perfetto-traces/"
private val traceExtensions = listOf(".pftrace", ".perfetto-trace", ".trace")

/** Finds Perfetto traces in the zip; with none, says why. Never null. */
fun readTraces(file: BugReportFile): TraceData {
    val traces = file.items
        .filter { it.name.startsWith(TraceDir) && traceExtensions.any { ext -> it.name.endsWith(ext) } }
        .map { TraceFile(it.name, it.name.substringAfterLast('/'), it.size) }
        // The report's own snapshot (bugreport/ folder) first, then the rest by name, latest first.
        .sortedWith(
            compareByDescending<TraceFile> { it.entry.startsWith(TraceDir + "bugreport/") }
                .thenByDescending { it.name },
        )
    if (traces.isNotEmpty()) return TraceData(traces, null)
    val log = file.entryText("dumpstate_log.txt")
    val saveFailed = log != null && parseDumpstateLog(log, hasBoardDump = true).items.any {
        it.level == HealthLevel.Failed && it.title == PerfettoNotSaved
    }
    val reason = when {
        saveFailed -> NoTraceReason.SaveFailed
        file.section("SERIALIZE PERFETTO TRACE") != null -> NoTraceReason.NothingRecorded
        else -> NoTraceReason.NotCollected
    }
    return TraceData(emptyList(), reason)
}
