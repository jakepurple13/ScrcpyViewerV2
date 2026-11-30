package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.readCrashes
import com.programmersbox.scrcpyviewer.bugreport.sections.readOverview
import com.programmersbox.scrcpyviewer.bugreport.sections.readProperties
import com.programmersbox.scrcpyviewer.logcat.LogcatQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import java.time.LocalDate

/**
 * Matches of [query] (ignoring case) per sidebar section, emitted in sidebar order as each is counted. The scope is
 * only the sources behind the 13 sections plus the zip's entry names (Files); text in other dumpsys sections is not
 * searched. Counts are rows: crash cards, log entries, properties, files, and lines of the dumpsys text behind the
 * other sections. Logcat counts [log]'s entries when it is built, else the lines of the log sections. [crashes], when
 * already parsed, saves reading the crash log again. Runs on the IO dispatcher and stops with its collector; an empty
 * query emits nothing.
 */
fun searchCounts(
    file: BugReportFile,
    log: ReportLog?,
    query: String,
    crashes: List<CrashEvent>? = null,
): Flow<Pair<ReportSection, Int>> = flow {
    if (query.isEmpty()) return@flow
    val job = currentCoroutineContext().job
    val props = readProperties(file)
    val o = readOverview(file, props)
    emit(ReportSection.Overview to listOfNotNull(o.deviceName, o.model, o.software, o.build, o.securityPatch, o.uptime).count { it.has(query) })
    val events = crashes ?: readCrashes(file, file.header.takenAt?.year ?: LocalDate.now().year)
    emit(ReportSection.Crashes to events.count { e -> e.pkg.has(query) || e.message.has(query) || e.trace.any { it.has(query) } })
    emit(ReportSection.Logcat to (log?.filter(LogcatQuery.parse(""), null, query)?.size ?: countLines(file, LOG_SECTIONS.mapNotNull(file::section), query, job)))
    for (s in ReportSection.entries.drop(3)) {
        currentCoroutineContext().ensureActive()
        val n = when (s) {
            ReportSection.Properties -> props.count { (k, v) -> k.has(query) || v.has(query) }
            ReportSection.Files -> file.items.count { it.name.has(query) }
            else -> countLines(file, sourcesOf(file, s), query, job)
        }
        emit(s to n)
    }
}.flowOn(Dispatchers.IO)

private fun String.has(query: String) = contains(query, ignoreCase = true)

private val LOG_SECTIONS = listOf("SYSTEM LOG", "EVENT LOG", "RADIO LOG")

/** The text the section's parser reads, for sections other than Overview, Crashes, Logcat, Properties and Files. */
private fun sourcesOf(file: BugReportFile, s: ReportSection): List<Section> = when (s) {
    ReportSection.Battery -> listOfNotNull(file.dumpsys("batterystats"))
    ReportSection.Memory -> listOfNotNull(file.dumpsys("meminfo"))
    ReportSection.KeptAwake -> listOfNotNull(file.dumpsys("alarm"))
    ReportSection.Apps -> listOfNotNull(file.dumpsys("package"))
    ReportSection.Network -> listOf("connectivity", "wifi", "netstats").mapNotNull(file::dumpsys)
    ReportSection.Storage -> listOfNotNull(file.dumpsys("diskstats"))
    ReportSection.Heat -> listOfNotNull(file.dumpsys("thermalservice"))
    ReportSection.KernelLog -> listOfNotNull(file.section("KERNEL LOG"))
    else -> emptyList()
}

/** Lines of [sections] holding [query], streamed; checks [job] for cancellation every 4,096 lines. */
private fun countLines(file: BugReportFile, sections: List<Section>, query: String, job: Job): Int {
    var n = 0
    for (section in sections) {
        file.useLines(section) { lines ->
            var i = 0
            for (line in lines) {
                if (++i % 4_096 == 0) job.ensureActive()
                if (line.has(query)) n++
            }
        }
    }
    return n
}
