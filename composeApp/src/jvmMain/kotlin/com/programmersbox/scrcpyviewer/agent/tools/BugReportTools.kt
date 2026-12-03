package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.bugreport.ReportOrigin
import com.programmersbox.scrcpyviewer.bugreport.StartResult
import com.programmersbox.scrcpyviewer.bugreport.reportZone
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.buildTimeline
import com.programmersbox.scrcpyviewer.bugreport.sections.readCrashes
import com.programmersbox.scrcpyviewer.bugreport.sections.readDropbox
import com.programmersbox.scrcpyviewer.bugreport.sections.readOverview
import com.programmersbox.scrcpyviewer.bugreport.sections.readProperties
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate

/** [state] is none, collecting, copying, opening, failed or done. [path] is the saved zip (done), or the newest one when [state] is none. */
@Serializable
data class BugReportStatusDto(val state: String, val fraction: Float? = null, val path: String? = null, val message: String? = null)

@Serializable
data class CrashDto(val type: String, val at: String, val pkg: String, val message: String, val trace: List<String>)

@Serializable
data class TimelineDto(val at: String, val lane: String, val title: String, val detail: String?)

@Serializable
data class BugReportSummaryDto(
    val path: String,
    val device: String?,
    val model: String?,
    val android: String?,
    val build: String?,
    val takenAt: String?,
    val crashes: List<CrashDto>,
    val timeline: List<TimelineDto>,
    val note: String? = null,
)

private const val MAX_CRASHES = 20
private const val MAX_TRACE_LINES = 15
private const val MAX_TIMELINE = 30
private const val MAX_CRASH_MESSAGE = 500
private const val MAX_SUMMARY_CHARS = 64 * 1024
private const val UNAVAILABLE = "Bug reports aren't available in this build."

private fun newestZip(dir: Path): Path? = try {
    Files.newDirectoryStream(dir, "*.zip").use { entries ->
        entries.filter { Files.isRegularFile(it) }.maxByOrNull { Files.getLastModifiedTime(it).toMillis() }
    }
} catch (_: NoSuchFileException) {
    null
}

/** [dto] cut to fit [MAX_SUMMARY_CHARS] once encoded: the timeline goes first, then the crash traces; [BugReportSummaryDto.note] says what went. */
internal fun fitSummary(dto: BugReportSummaryDto): BugReportSummaryDto {
    fun size(d: BugReportSummaryDto) = AgentToolsImpl.json.encodeToString(BugReportSummaryDto.serializer(), d).length
    if (size(dto) <= MAX_SUMMARY_CHARS) return dto
    val noTimeline = dto.copy(timeline = emptyList(), note = "Timeline left out: the summary was too large.")
    if (size(noTimeline) <= MAX_SUMMARY_CHARS) return noTimeline
    val noTraces = noTimeline.copy(
        crashes = dto.crashes.map { it.copy(trace = emptyList()) },
        note = "Timeline and crash traces left out: the summary was too large.",
    )
    if (size(noTraces) <= MAX_SUMMARY_CHARS) return noTraces
    return noTraces.copy(
        crashes = noTraces.crashes.map { it.copy(message = it.message.take(MAX_CRASH_MESSAGE), pkg = it.pkg.take(MAX_CRASH_MESSAGE)) },
        note = "Timeline and crash traces left out, crash messages shortened: the summary was too large.",
    )
}

private fun CrashEvent.dto() = CrashDto(type.name, at.toString(), pkg, message, trace.take(MAX_TRACE_LINES))

private fun TimelineEvent.dto() = TimelineDto(
    at = Instant.ofEpochMilli(atMillis).atZone(reportZone()).toLocalDateTime().toString(),
    lane = lane.label,
    title = title,
    detail = detail.takeIf { it.isNotBlank() },
)

private fun readSummary(zip: Path, file: BugReportFile): BugReportSummaryDto {
    val overview = readOverview(file, readProperties(file))
    val takenAt = file.header.takenAt
    val zone = reportZone()
    val crashes = readCrashes(file, takenAt?.year ?: LocalDate.now().year).sortedByDescending { it.at }.take(MAX_CRASHES)
    val taken = takenAt?.atZone(zone)?.toInstant()?.toEpochMilli()
    val events = buildTimeline(null, crashes, emptyList(), emptyList(), readDropbox(file, zone), taken, zone).events
    val timeline = events.sortedWith(compareByDescending<TimelineEvent> { it.hot }.thenByDescending { it.atMillis }).take(MAX_TIMELINE)
    return BugReportSummaryDto(
        path = zip.toString(),
        device = overview.deviceName,
        model = overview.model,
        android = overview.software,
        build = overview.build ?: file.header.build,
        takenAt = takenAt?.toString(),
        crashes = crashes.map { it.dto() },
        timeline = timeline.map { it.dto() },
    )
}

/** `bugreport_start`, `bugreport_status` and `bugreport_summary`: take a bug report and read what it holds. */
internal fun AgentToolsImpl.bugReportTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "bugreport_start",
        "Starts a bug report on a phone. It takes a few minutes and is saved in the Bug reports folder; poll " +
            "bugreport_status until the state is done, then read it with bugreport_summary. No window opens.",
        schema(AgentToolsImpl.SERIAL to serialProp),
        readOnly = false, switch = AgentSwitch.BugReports,
    ) {
        val serial = phoneSerial()
        val jobs = phone.bugReports ?: return@tool AgentToolsImpl.Reply.Error(UNAVAILABLE, "$serial · unavailable")
        val device = phone.devices().firstOrNull { it.serial == serial }
            ?: return@tool AgentToolsImpl.Reply.Error("$serial isn't attached any more.", "$serial · gone")
        when (val result = jobs.start(device, ReportOrigin.Agent)) {
            is StartResult.Refused -> AgentToolsImpl.Reply.Error(result.message, "$serial · refused")
            StartResult.Started -> ok(
                BugReportStatusDto("collecting", message = "Started. It takes a few minutes: poll bugreport_status."),
                "$serial · started",
            )
        }
    }
    reg.tool(
        "bugreport_status",
        "A phone's bug report job: state (none, collecting, copying, opening, failed, done), fraction when " +
            "collecting, and path of the saved zip. With no job, state is none and path is the newest saved report.",
        schema(AgentToolsImpl.SERIAL to serialProp),
        readOnly = true, switch = AgentSwitch.BugReports,
    ) {
        val serial = phoneSerial()
        val jobs = phone.bugReports ?: return@tool AgentToolsImpl.Reply.Error(UNAVAILABLE, "$serial · unavailable")
        // A finished job leaves jobs at once, so an agent's last Done or Failed comes from lastAgentFinished.
        val state = jobs.jobs.value[serial]?.state ?: jobs.lastAgentFinished.value[serial]?.state
        val dto = when (state) {
            null -> BugReportStatusDto("none", path = newestZip(phone.bugReportDir())?.toString())
            is JobState.Collecting -> BugReportStatusDto("collecting", fraction = state.fraction)
            is JobState.Copying -> BugReportStatusDto("copying")
            JobState.Opening -> BugReportStatusDto("opening")
            is JobState.Failed -> BugReportStatusDto("failed", message = state.message)
            is JobState.Done -> BugReportStatusDto("done", path = state.zip.toString())
        }
        ok(dto, "$serial · ${dto.state}")
    }
    reg.tool(
        "bugreport_summary",
        "Summarises a saved bug report: device, Android and build, when it was taken, the newest crashes and ANRs " +
            "(up to 20, traces cut to 15 lines) and a timeline of notable events (up to 30). path is a zip in the Bug " +
            "reports folder; leave it out for the newest. Reads a file on this computer, so it takes no serial.",
        schema("path" to str("A bug report .zip in the Bug reports folder (default: the newest).")),
        readOnly = true, switch = AgentSwitch.BugReports,
    ) {
        if (phone.bugReports == null) return@tool AgentToolsImpl.Reply.Error(UNAVAILABLE, "unavailable")
        val dir = phone.bugReportDir()
        val given = string("path")
        val zip: Path = if (given == null) {
            newestZip(dir) ?: return@tool AgentToolsImpl.Reply.Error(
                "No bug report in $dir yet. Call bugreport_start first.", "no reports",
            )
        } else {
            val refusal = BadArgs("Pass a bug report from $dir, or leave path out for the newest.")
            val real = try {
                val realDir = dir.toRealPath()
                dir.resolve(given).toRealPath().also { if (!it.startsWith(realDir)) throw refusal }
            } catch (_: NoSuchFileException) {
                throw refusal
            } catch (_: InvalidPathException) {
                throw refusal
            }
            if (!real.fileName.toString().endsWith(".zip") || !Files.isRegularFile(real)) throw refusal
            real
        }
        val dto = try {
            BugReportFile.open(zip, phone.cacheDir()).use { readSummary(zip, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@tool AgentToolsImpl.Reply.Error("${zip.fileName} isn't a readable bug report.", "${zip.fileName} · unreadable")
        }
        pruneAgentCache(phone.cacheDir(), BugReportFile.cacheKey(zip))
        ok(fitSummary(dto), "${zip.fileName} · ${dto.crashes.size} crashes")
    }
}

private const val CACHED_SUMMARIES = 2

/** Each summary extracts a report's main text (50 to 200 MB): keeps [current]'s folder and the newest other, deletes the rest. */
private fun pruneAgentCache(cacheDir: Path, current: String) {
    runCatching {
        if (!Files.isDirectory(cacheDir)) return
        val others = Files.list(cacheDir).use { it.toList() }
            .filter { it.fileName.toString() != current }
            .sortedByDescending { runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L) }
        others.drop(CACHED_SUMMARIES - 1).forEach { it.toFile().deleteRecursively() }
    }
}
