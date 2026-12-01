package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.LogBuffer
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** A row of the Timeline section; events of one kind share a lane. */
enum class TimelineLane(val label: String) {
    Screen("Screen"),
    AppsEnded("App processes ended"),
    Crashes("Crashes & ANRs"),
    Warnings("System warnings"),
    Battery("Battery"),
    Report("Report"),
}

/** The title of the event at the report's own time. */
const val REPORT_TAKEN = "Report taken"

/** One timed event. [hot] marks the ones worth a look; [crash] is set when it came from the Crashes section. */
data class TimelineEvent(
    val atMillis: Long,
    val lane: TimelineLane,
    val title: String,
    val detail: String,
    val hot: Boolean = false,
    val crash: CrashEvent? = null,
)

/**
 * Events from [startMillis] (the log's first entry; without a log, the first crash, kill or report time) to
 * [endMillis], sorted by time. [before] holds the older ones (dropbox entries, crashes) that happened before the start,
 * also sorted; battery points never go there.
 */
data class TimelineData(
    val events: List<TimelineEvent>,
    val startMillis: Long,
    val endMillis: Long,
    val before: List<TimelineEvent>,
)

/** One `dumpsys dropbox` entry: `2026-12-01 03:06:33 system_server_wtf (text, 945 bytes)`. */
data class DropboxEntry(val atMillis: Long, val tag: String, val detail: String)

private val dropboxLine = Regex("""^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)(?:\.\d+)?\s+(\S+)(?:\s+\((.*)\))?\s*$""")
private val dropboxTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/** Every entry `dumpsys dropbox` lists, in its order, times read in [zone]. Empty without that section. */
fun readDropbox(file: BugReportFile, zone: ZoneId): List<DropboxEntry> {
    val section = file.dumpsys("dropbox") ?: return emptyList()
    return file.useLines(section) { lines ->
        lines.mapNotNull { line ->
            val m = dropboxLine.find(line) ?: return@mapNotNull null
            val at = runCatching { LocalDateTime.parse(m.groupValues[1], dropboxTime) }.getOrNull() ?: return@mapNotNull null
            DropboxEntry(at.atZone(zone).toInstant().toEpochMilli(), m.groupValues[2], m.groupValues[3])
        }.toList()
    }
}

private val EVENT_TAGS =
    setOf("am_kill", "am_proc_died", "am_crash", "am_anr", "am_low_memory", "screen_toggled", "boot_progress_start")

// An am_proc_died this soon after an am_kill of the same pid is that kill's echo.
private const val DEATH_AFTER_KILL_MS = 2_000L
// A memory kill this close to an ended event of the same process is that event.
private const val KILL_MATCH_MS = 2_000L
// An am_crash or am_anr this close to a CrashEvent of the same package is already shown by it.
private const val CRASH_MATCH_MS = 5_000L

/**
 * Merges a report's timed events into lanes: the event log ([log], may be null), [crashes], low memory [kills],
 * battery level changes, warning-like [dropbox] entries, and the report time. A memory kill within 2 s of the same
 * process's ended event from the log is merged into it. Battery points before the start collapse into one at the
 * start: the level the strip starts at. Event log times and crash times are
 * read in [zone], which must be the zone [log] was built in ([com.programmersbox.scrcpyviewer.bugreport.reportZone]).
 */
fun buildTimeline(
    log: ReportLog?,
    crashes: List<CrashEvent>,
    kills: List<MemoryKill>,
    battery: List<BatteryLevelPoint>,
    dropbox: List<DropboxEntry>,
    takenAtMillis: Long?,
    zone: ZoneId,
): TimelineData {
    val out = ArrayList<TimelineEvent>()
    val crashTimes = crashes.map { it.pkg to it.at.atZone(zone).toInstant().toEpochMilli() }
    crashes.forEachIndexed { i, c ->
        out += TimelineEvent(crashTimes[i].second, TimelineLane.Crashes, c.pkg, c.message, hot = true, crash = c)
    }
    var logStart: Long? = null
    if (log != null) {
        for (i in 0 until log.size) logStart = minOf(logStart ?: Long.MAX_VALUE, log.timeMillis(i))
        out += logEvents(log) { pkg, at -> crashTimes.any { (p, t) -> p == pkg && abs(t - at) <= CRASH_MATCH_MS } }
    }
    // Without a log, only crashes, kills and the report time set the start: one old dropbox entry or battery point
    // must not stretch the strip.
    val start = logStart
        ?: (crashTimes.map { it.second } + kills.map { it.atMillis } + listOfNotNull(takenAtMillis)).minOrNull()
        ?: (dropbox.map { it.atMillis } + battery.map { it.atMillis }).minOrNull()
        ?: 0L
    // A memory kill the event log already shows as ended (am_kill, am_proc_died) adds only what it freed.
    val ended = HashMap<String, MutableList<Int>>()
    out.forEachIndexed { i, e -> if (e.lane == TimelineLane.AppsEnded) ended.getOrPut(e.title) { mutableListOf() } += i }
    for (k in kills) {
        val freed = k.freedKb?.let { " · freed ${it / 1024} MB" }.orEmpty()
        val same = ended[k.process]?.firstOrNull { abs(out[it].atMillis - k.atMillis) <= KILL_MATCH_MS }
        if (same == null) {
            out += TimelineEvent(k.atMillis, TimelineLane.AppsEnded, k.process, "Low memory kill$freed")
        } else if (freed.isNotEmpty() && !out[same].detail.contains(" · freed ")) {
            out[same] = out[same].copy(detail = out[same].detail + freed)
        }
    }
    // Battery history can reach back days before the log: only the level at the start is kept, placed at the start.
    var lastLevel: Int? = null
    var startLevel: BatteryLevelPoint? = null
    for (p in battery) {
        if (p.atMillis < start) {
            startLevel = p
            continue
        }
        startLevel?.let { s ->
            out += batteryEvent(start, s)
            lastLevel = s.level
            startLevel = null
        }
        if (p.level == lastLevel) continue
        lastLevel = p.level
        out += batteryEvent(p.atMillis, p)
    }
    startLevel?.let { out += batteryEvent(start, it) }
    for (d in dropbox) {
        val hot = when {
            d.tag.endsWith("_wtf") || d.tag == "watchdog" || d.tag.endsWith("_watchdog") -> true
            d.tag.startsWith("SYSTEM_TOMBSTONE") || d.tag == "SYSTEM_LAST_KMSG" || d.tag == "SYSTEM_BOOT" -> false
            else -> continue
        }
        out += TimelineEvent(d.atMillis, TimelineLane.Warnings, d.tag, d.detail, hot = hot)
    }
    if (takenAtMillis != null) out += TimelineEvent(takenAtMillis, TimelineLane.Report, REPORT_TAKEN, "")

    out.sortBy { it.atMillis }
    val (before, events) = out.partition { it.atMillis < start }
    val end = maxOf(events.lastOrNull()?.atMillis ?: start, takenAtMillis ?: start)
    return TimelineData(events, start, end, before)
}

private fun batteryEvent(at: Long, p: BatteryLevelPoint) =
    TimelineEvent(at, TimelineLane.Battery, "Battery ${p.level}%", if (p.charging) "Charging" else "On battery")

/** Events from the event log buffer. [covered] tells whether a crash already shows an am_crash or am_anr. */
private fun logEvents(log: ReportLog, covered: (pkg: String, atMillis: Long) -> Boolean): List<TimelineEvent> {
    val out = ArrayList<TimelineEvent>()
    val killedAt = HashMap<Int, Long>()
    for (i in 0 until log.size) {
        if (log.buffer(i) != LogBuffer.Events) continue
        val tag = log.tag(i)
        if (tag !in EVENT_TAGS) continue
        val at = log.timeMillis(i)
        val msg = log.line(i).message.trim()
        val fields = msg.removePrefix("[").removeSuffix("]").split(',')
        when (tag) {
            "am_kill" -> {
                if (fields.size < 5) continue
                fields[1].trim().toIntOrNull()?.let { killedAt[it] = at }
                // Android 12+ appends the rss in kB after the reason.
                val tail = fields.subList(4, fields.size)
                val reason = (if (tail.size > 1 && tail.last().trim().all(Char::isDigit)) tail.dropLast(1) else tail)
                    .joinToString(",").trim()
                val detail = if (reason.startsWith("empty")) "Cached app trimmed ($reason)" else "Killed ($reason)"
                out += TimelineEvent(at, TimelineLane.AppsEnded, fields[2].trim(), detail)
            }
            "am_proc_died" -> {
                if (fields.size < 3) continue
                val pid = fields[1].trim().toIntOrNull()
                val killed = pid?.let(killedAt::get)
                if (killed != null && at - killed in 0..DEATH_AFTER_KILL_MS) continue
                out += TimelineEvent(at, TimelineLane.AppsEnded, fields[2].trim(), "Process ended")
            }
            "am_crash", "am_anr" -> {
                if (fields.size < 3) continue
                val process = fields[2].trim()
                if (covered(process.substringBefore(':'), at)) continue
                // am_crash: [user,pid,process,flags,exception,…]; am_anr: [user,pid,process,flags,reason].
                val why = if (fields.size > 4) {
                    if (tag == "am_crash") fields[4].trim() else fields.subList(4, fields.size).joinToString(",").trim()
                } else {
                    ""
                }
                val head = if (tag == "am_crash") "App crashed" else "App not responding"
                val detail = if (why.isEmpty()) head else "$head ($why)"
                out += TimelineEvent(at, TimelineLane.Crashes, process, detail, hot = true)
            }
            "am_low_memory" ->
                out += TimelineEvent(at, TimelineLane.Warnings, "Low memory", "$msg processes running", hot = true)
            "screen_toggled" -> when (msg) {
                "1" -> out += TimelineEvent(at, TimelineLane.Screen, "Screen on", "")
                "0" -> out += TimelineEvent(at, TimelineLane.Screen, "Screen off", "")
            }
            "boot_progress_start" -> out += TimelineEvent(at, TimelineLane.Report, "Phone started", "")
        }
    }
    return out
}
