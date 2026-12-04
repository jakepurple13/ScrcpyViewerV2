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
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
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

/** [at] is the latest time (null when the crash named none); [count] is how many times the same crash happened. */
@Serializable
data class CrashDto(val type: String, val at: String?, val pkg: String, val message: String, val trace: List<String>, val count: Int = 1)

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
private const val MAX_SUMMARY_BYTES = 64 * 1024
private const val UNAVAILABLE = "Bug reports aren't available in this build."

private fun newestZip(dir: Path): Path? = try {
    Files.newDirectoryStream(dir, "*.zip").use { entries ->
        entries.filter { Files.isRegularFile(it) }.maxByOrNull { Files.getLastModifiedTime(it).toMillis() }
    }
} catch (_: NoSuchFileException) {
    null
}

/** How far [fitSummary] cuts: lines per trace, characters per line or title, timeline entries, characters per message. */
private class Cut(val traceLines: Int, val lineChars: Int, val timeline: Int, val messageChars: Int?)

private val CUTS = listOf(
    Cut(traceLines = 5, lineChars = 300, timeline = MAX_TIMELINE, messageChars = null),
    Cut(traceLines = 3, lineChars = 200, timeline = 15, messageChars = MAX_CRASH_MESSAGE),
    Cut(traceLines = 1, lineChars = 200, timeline = 5, messageChars = MAX_CRASH_MESSAGE),
    Cut(traceLines = 0, lineChars = 0, timeline = 0, messageChars = MAX_CRASH_MESSAGE),
)

private fun String.cut(max: Int) = if (length > max) take(max) + "…" else this

/**
 * [dto] cut to fit [MAX_SUMMARY_BYTES] of UTF-8 once encoded, a step at a time: traces keep their top frames, the timeline its
 * first entries, long lines and messages get shorter. [BugReportSummaryDto.note] says what was cut.
 */
internal fun fitSummary(dto: BugReportSummaryDto): BugReportSummaryDto {
    fun size(d: BugReportSummaryDto) =
        AgentToolsImpl.json.encodeToString(BugReportSummaryDto.serializer(), d).toByteArray(Charsets.UTF_8).size
    if (size(dto) <= MAX_SUMMARY_BYTES) return dto
    var fitted = dto
    for (cut in CUTS) {
        val crashes = dto.crashes.map { c ->
            c.copy(
                trace = c.trace.take(cut.traceLines).map { it.cut(cut.lineChars) },
                message = cut.messageChars?.let(c.message::take) ?: c.message,
                pkg = cut.messageChars?.let(c.pkg::take) ?: c.pkg,
            )
        }
        val timeline = dto.timeline.take(cut.timeline).map { t ->
            t.copy(title = t.title.cut(cut.lineChars), detail = t.detail?.cut(cut.lineChars))
        }
        val cuts = buildList {
            if (cut.traceLines == 0 && dto.crashes.any { it.trace.isNotEmpty() }) add("crash traces left out")
            else if (dto.crashes.any { it.trace.size > cut.traceLines }) add("crash traces cut to their top ${cut.traceLines} lines")
            if (timeline.isEmpty() && dto.timeline.isNotEmpty()) add("timeline left out")
            else if (timeline.size < dto.timeline.size) add("timeline cut to its first ${timeline.size} of ${dto.timeline.size} entries")
            val longLines = dto.crashes.any { c -> c.trace.take(cut.traceLines).any { it.length > cut.lineChars } } ||
                dto.timeline.take(cut.timeline).any { it.title.length > cut.lineChars || it.detail.orEmpty().length > cut.lineChars }
            if (longLines) add("lines over ${cut.lineChars} characters shortened")
            val max = cut.messageChars
            if (max != null && dto.crashes.any { it.message.length > max || it.pkg.length > max }) {
                add("crash messages over $max characters shortened")
            }
        }
        // A step that changes nothing is skipped: it can't make the summary smaller.
        if (cuts.isEmpty()) continue
        val said = "The summary was too large: " + cuts.joinToString("; ") + "."
        fitted = dto.copy(crashes = crashes, timeline = timeline, note = listOfNotNull(dto.note, said).joinToString(" "))
        if (size(fitted) <= MAX_SUMMARY_BYTES) return fitted
    }
    return fitted
}

/** The crash family [CrashEvent]s share: the same app, kind and signal (native), exception (crash) or reason (ANR). */
private fun CrashEvent.family() = Triple(
    type, pkg,
    when (type) {
        CrashType.Native -> message.substringBefore(", fault addr")
        CrashType.Crash -> message.substringBefore(':')
        CrashType.Anr -> message.substringBefore(" (")
    },
)

/**
 * [crashes] for an agent, newest first: repeats of one crash (see [family]) become one entry with their count, latest
 * time and latest message and trace; crashes with no time of their own come last. At most [MAX_CRASHES].
 */
internal fun crashSummaries(crashes: List<CrashEvent>): List<CrashDto> = crashes
    .sortedWith(compareByDescending<CrashEvent> { it.timed }.thenByDescending { it.at })
    .groupBy { it.family() }.values
    .take(MAX_CRASHES)
    .map { same -> same.first().dto().copy(count = same.size) }

private fun CrashEvent.dto() = CrashDto(type.name, at.toString().takeIf { timed }, pkg, message, trace.take(MAX_TRACE_LINES))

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
    val crashes = readCrashes(file, takenAt?.year ?: LocalDate.now().year)
    val taken = takenAt?.atZone(zone)?.toInstant()?.toEpochMilli()
    // A crash with no time of its own would sit at the report's time: it stays off the timeline.
    val timed = crashes.filter { it.timed }.sortedByDescending { it.at }.take(MAX_CRASHES)
    val events = buildTimeline(null, timed, emptyList(), emptyList(), readDropbox(file, zone), taken, zone).events
    val timeline = events.sortedWith(compareByDescending<TimelineEvent> { it.hot }.thenByDescending { it.atMillis }).take(MAX_TIMELINE)
    return BugReportSummaryDto(
        path = zip.toString(),
        device = overview.deviceName,
        model = overview.model,
        android = overview.software,
        build = overview.build ?: file.header.build,
        takenAt = takenAt?.toString(),
        crashes = crashSummaries(crashes),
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
        "A phone's bug report job: state (none, collecting, copying, opening, failed, done), fraction (0 to 1) while " +
            "collecting once the phone reports progress (some phones report none for minutes, so it can be absent), and " +
            "path of the saved zip. With no job, state is none and path is the newest saved report.",
        schema(AgentToolsImpl.SERIAL to serialProp),
        readOnly = true, switch = AgentSwitch.BugReports,
    ) {
        val serial = phoneSerial()
        val jobs = phone.bugReports ?: return@tool AgentToolsImpl.Reply.Error(UNAVAILABLE, "$serial · unavailable")
        // A finished job leaves jobs at once, so an agent's last Done or Failed comes from lastAgentFinished.
        val state = jobs.jobs.value[serial]?.state ?: jobs.lastAgentFinished.value[serial]?.state
        val dto = when (state) {
            null -> BugReportStatusDto("none", path = newestZip(phone.bugReportDir())?.toString())
            is JobState.Collecting -> BugReportStatusDto(
                "collecting", fraction = state.fraction,
                message = if (state.fraction == null) "The phone has reported no progress yet; some phones only report it late." else null,
            )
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
            "(up to 20, newest first, traces cut to 15 lines; repeats of one crash are one entry with a count and the " +
            "latest time; crashes with no time come last, without at) and a timeline of notable events (up to 30). A " +
            "summary over 64 KB is cut down and note says how. path is a zip in the Bug reports folder; leave it out " +
            "for the newest. Reads a file on this computer, so it takes no serial.",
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
