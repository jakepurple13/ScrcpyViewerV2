package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

/** The report's traces, newest-looking first. [reason] is set only when [traces] is empty. */
data class TraceData(val traces: List<TraceFile>, val reason: NoTraceReason?)

/** Finds Perfetto traces in the zip; with none, says why. Never null. */
fun readTraces(file: BugReportFile): TraceData {
    val traces = traceFilesIn(file.items)
    if (traces.isNotEmpty()) return TraceData(traces, null)
    return noTraceReason(file)
}

private fun noTraceReason(file: BugReportFile): TraceData {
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
