package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.CpuData
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.GraphicsData
import com.programmersbox.scrcpyviewer.bugreport.sections.PowerData
import com.programmersbox.scrcpyviewer.bugreport.sections.RadiosData
import com.programmersbox.scrcpyviewer.bugreport.sections.SetupData
import com.programmersbox.scrcpyviewer.bugreport.sections.RunningData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.bugreport.sections.readCrashes
import com.programmersbox.scrcpyviewer.bugreport.sections.readKernelLog
import com.programmersbox.scrcpyviewer.bugreport.sections.readLastKmsg
import com.programmersbox.scrcpyviewer.bugreport.sections.readOverview
import com.programmersbox.scrcpyviewer.bugreport.sections.readProperties
import com.programmersbox.scrcpyviewer.bugreport.sections.readReportEntries
import com.programmersbox.scrcpyviewer.bugreport.sections.readReportHealth
import com.programmersbox.scrcpyviewer.bugreport.sections.readTraces
import com.programmersbox.scrcpyviewer.logcat.LogcatQuery
import kotlinx.coroutines.CancellationException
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
 * only the sources behind the sidebar sections plus the zip's entry names (Files) and the report's entry names (All
 * services); text in other dumpsys sections is not searched. Counts are rows: health rows, crash cards, log entries,
 * properties, files, trace names, All services entries, and lines of the dumpsys text behind the other sections.
 * Logcat counts [log]'s entries when it is built, else the lines of the log sections.
 * Timeline, What was running, CPU, Graphics, Power & Doze, Radios and Device setup are not emitted: the caller counts
 * them over the data it built once ([timelineMatches], [runningMatches], [cpuMatches], [graphicsMatches],
 * [powerMatches], [radiosMatches], [setupMatches]).
 * [crashes], when already parsed, saves reading the crash log again. A section that fails to read counts 0 and the
 * rest go on. Runs on the IO dispatcher and stops with its collector; an empty query emits nothing.
 */
fun searchCounts(
    file: BugReportFile,
    log: ReportLog?,
    query: String,
    crashes: List<CrashEvent>? = null,
): Flow<Pair<ReportSection, Int>> = flow {
    if (query.isEmpty()) return@flow
    val job = currentCoroutineContext().job
    // Line counts per source section: one source behind two sections (batterystats) is read once.
    val lineCounts = HashMap<Section, Int>()
    val props by lazy { readProperties(file) }
    for (s in ReportSection.entries) {
        if (s in CallerCounted) continue
        currentCoroutineContext().ensureActive()
        // One section that can't be read counts 0; the others still count.
        val n = try {
            when (s) {
                ReportSection.Overview -> readOverview(file, props).let { o ->
                    listOfNotNull(o.deviceName, o.model, o.software, o.build, o.securityPatch, o.uptime).count { it.has(query) }
                }
                ReportSection.Health -> readReportHealth(file).let { h ->
                    val rows = h.items.map { it.title to it.detail } + listOfNotNull(h.slowestRow)
                    rows.count { (title, detail) -> title.has(query) || detail.has(query) }
                }
                ReportSection.Crashes -> (crashes ?: readCrashes(file, file.header.takenAt?.year ?: LocalDate.now().year))
                    .count { e -> e.pkg.has(query) || e.message.has(query) || e.trace.any { it.has(query) } }
                ReportSection.Logcat -> log?.filter(LogcatQuery.parse(""), null, query)?.size
                    ?: LOG_SECTIONS.mapNotNull(file::section).sumOf { countLines(file, it, query, job, lineCounts) }
                ReportSection.Properties -> props.count { (k, v) -> k.has(query) || v.has(query) }
                ReportSection.Services -> readReportEntries(file).count { it.name.has(query) }
                ReportSection.Files -> file.items.count { it.name.has(query) }
                ReportSection.Trace -> readTraces(file).traces.count { it.name.has(query) }
                else -> sourcesOf(file, s).sumOf { countLines(file, it, query, job, lineCounts) }
            }
        } catch (e: CancellationException) {
            // A real cancel of this search still ends it; a closed log's CancellationException counts 0.
            currentCoroutineContext().ensureActive()
            0
        } catch (e: Exception) {
            0
        }
        emit(s to n)
    }
}.flowOn(Dispatchers.IO)

/** Sections whose search counts the caller works out over the data it built once (see [searchCounts]). */
private val CallerCounted = setOf(
    ReportSection.Timeline, ReportSection.Running, ReportSection.Cpu, ReportSection.Graphics, ReportSection.Power,
    ReportSection.Radios, ReportSection.Setup,
)

private fun String.has(query: String) = contains(query, ignoreCase = true)

/** The Timeline rows a search for [query] matches: events whose title or detail holds it (ignoring case). */
fun timelineMatches(timeline: TimelineData, query: String): Int =
    timeline.events.count { it.title.has(query) || it.detail.has(query) }

/**
 * The What was running rows a search for [query] matches (ignoring case): the focused app and activity facts, and
 * each window whose entry name holds it.
 */
fun runningMatches(running: RunningData, query: String): Int =
    listOfNotNull(running.focusedPackage, running.activity).count { it.has(query) } +
        running.windows.count { it.name.has(query) }

/** The CPU rows a search for [query] matches (ignoring case): the busiest processes whose name holds it. */
fun cpuMatches(cpu: CpuData, query: String): Int = cpu.top.count { it.name.has(query) }

/** The Graphics rows a search for [query] matches (ignoring case): the apps whose package name holds it. */
fun graphicsMatches(graphics: GraphicsData, query: String): Int = graphics.apps.count { it.pkg.has(query) }

/** The Power & Doze rows a search for [query] matches (ignoring case): the kernel wake sources whose name holds it. */
fun powerMatches(power: PowerData, query: String): Int = power.wakeSources.count { it.name.has(query) }

/**
 * The Radios rows a search for [query] matches (ignoring case): the carrier. The private details (Wi-Fi network name,
 * addresses, Bluetooth name, paired device names) are never counted, shown or not, so a count never hints at them.
 */
fun radiosMatches(radios: RadiosData, query: String): Int = if (radios.cell?.carrier?.has(query) == true) 1 else 0

/**
 * The Device setup rows a search for [query] matches (ignoring case): account types, the device owner, profile
 * owners, admins, allowed launchers, keyboards and changed setting keys. Account names are never read, so never
 * counted.
 */
fun setupMatches(setup: SetupData, query: String): Int =
    (setup.accountTypes.keys.toList() + listOfNotNull(setup.deviceOwner) + setup.profileOwners + setup.admins +
        setup.launchers + setup.keyboards + setup.changedSettings.map { it.first })
        .count { it.has(query) }

private val LOG_SECTIONS = listOf("SYSTEM LOG", "EVENT LOG", "RADIO LOG")

/**
 * The text the section's parser reads, for sections other than Overview, Health, Crashes, Logcat, All services,
 * Properties and Files.
 */
private fun sourcesOf(file: BugReportFile, s: ReportSection): List<Section> = when (s) {
    ReportSection.Battery -> listOfNotNull(file.dumpsys("batterystats"))
    ReportSection.Memory -> listOfNotNull(file.dumpsys("meminfo"))
    ReportSection.KeptAwake -> listOf("batterystats", "alarm").mapNotNull(file::dumpsys)
    ReportSection.Apps -> listOfNotNull(file.dumpsys("package") ?: file.section("CHECKIN PACKAGE"))
    ReportSection.Network -> listOf("connectivity", "wifi", "netstats", "dnsresolver").mapNotNull(file::dumpsys) +
        listOfNotNull(file.section("CHECKIN NETSTATS"))
    ReportSection.Storage -> listOfNotNull(file.dumpsys("diskstats"))
    ReportSection.Heat -> listOfNotNull(file.dumpsys("thermalservice"))
    ReportSection.KernelLog -> listOfNotNull(readKernelLog(file), readLastKmsg(file))
    else -> emptyList()
}

/**
 * Lines of [section] holding [query], streamed once and kept in [seen]; checks [job] for cancellation every 4,096
 * lines.
 */
private fun countLines(file: BugReportFile, section: Section, query: String, job: Job, seen: MutableMap<Section, Int>): Int =
    seen.getOrPut(section) {
        var n = 0
        file.useLines(section) { lines ->
            var i = 0
            for (line in lines) {
                if (++i % 4_096 == 0) job.ensureActive()
                if (line.has(query)) n++
            }
        }
        n
    }
