package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.int
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.serialOr
import com.programmersbox.scrcpyviewer.logcat.EntryInfo
import com.programmersbox.scrcpyviewer.logcat.LineSplitter
import com.programmersbox.scrcpyviewer.logcat.LogcatEntry
import com.programmersbox.scrcpyviewer.logcat.LogcatLine
import com.programmersbox.scrcpyviewer.logcat.LogcatQuery
import com.programmersbox.scrcpyviewer.logcat.packageOf
import com.programmersbox.scrcpyviewer.logcat.parsePs
import com.programmersbox.scrcpyviewer.logcat.parseThreadtime
import com.programmersbox.scrcpyviewer.logcat.sinceFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable
data class LogLineDto(val time: String, val pid: Int, val pkg: String?, val level: String, val tag: String, val message: String)

/** [source] is "mirror" (the window's Logcat tab) or "device" (read from the phone). */
@Serializable
data class LogPageDto(val source: String, val lines: List<LogLineDto>, val note: String? = null)

@Serializable
data class LogWaitDto(val line: LogLineDto?, val timedOut: Boolean)

private const val DEFAULT_LIMIT = 200
private const val MAX_LIMIT = 1000
private const val DEVICE_TAIL = 5000
private const val MAX_MESSAGE = 2000
private const val DEFAULT_WAIT_MS = 30_000L
private const val MAX_WAIT_MS = 120_000L
private const val PS_COMMAND = "ps -A -o PID,NAME"
private const val DATE_COMMAND = "date '+%m-%d %H:%M:%S.000'"

private fun LogcatLine.dto(pkg: String?) = LogLineDto(
    time = timestamp, pid = pid, pkg = pkg, level = level.word, tag = tag,
    message = if (message.length > MAX_MESSAGE) message.take(MAX_MESSAGE) + "…" else message,
)

/** Pid to process name; empty when `ps` fails, so a log read still answers (without packages). */
private suspend fun PhoneDeps.processes(serial: String): Map<Int, String> = try {
    parsePs(adb.shell(serial, PS_COMMAND))
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    emptyMap()
}

/** The phone's clock as logcat's `-T` takes it (MM-DD HH:MM:SS.000); null when `date` fails. */
private suspend fun PhoneDeps.deviceTime(serial: String): String? = try {
    adb.shell(serial, DATE_COMMAND).trim().takeIf { sinceFormat.matches(it) }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

/** `logcat_query`, `logcat_wait_for` and `logcat_clear`: a phone's log, from the mirror Logcat tab or the phone. */
internal fun AgentToolsImpl.logTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "logcat_query",
        "Searches a phone's logcat, newest last. Uses the mirror window's Logcat tab while it is running and has lines, " +
            "else reads the phone's log (age: works only on the tab; use since on a phone read). filter is the Logcat tab's search (e.g. \"package:com.example level:warn crash\"); since is a " +
            "device time (MM-DD HH:MM:SS.mmm) and keeps later lines only; limit is 1 to 1000 (default 200).",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "filter" to str("Logcat search: words, package:, tag:, level:, message:, age: (Logcat tab only), is:crash."),
            "since" to str("Only lines after this device time, MM-DD HH:MM:SS.mmm."),
            "limit" to int("Newest lines to return, 1 to 1000 (default 200).", 1, MAX_LIMIT),
        ),
        readOnly = true, switch = AgentSwitch.LogcatRead,
    ) {
        val serial = phoneSerial()
        val query = LogcatQuery.parse(string("filter").orEmpty())
        query.error?.let { return@tool AgentToolsImpl.Reply.Error(it, "$serial · bad filter") }
        val since = string("since")
        if (since != null && !sinceFormat.matches(since)) {
            throw BadArgs("since must look like 12-03 10:00:01.000 (MM-DD HH:MM:SS.mmm).")
        }
        val limit = (int("limit") ?: DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT)
        val now = System.currentTimeMillis()

        val mirror = phone.logcat.lines(serial)
        if (mirror == null && query.ageLimits.isNotEmpty()) {
            return@tool AgentToolsImpl.Reply.Error(
                "age: only works while the mirror window's Logcat tab is running. Use since on a phone read.",
                "$serial · age needs the Logcat tab",
            )
        }
        val rows: List<Pair<LogcatEntry, EntryInfo>> = mirror?.map { it.entry to EntryInfo(it.pkg, it.process) }
            ?: run {
                val command = if (since == null) "logcat -d -v threadtime -t $DEVICE_TAIL" else "logcat -d -v threadtime -T '$since'"
                val ps = phone.processes(serial)
                phone.adb.shell(serial, command).lineSequence().mapNotNull { raw -> parseThreadtime(raw.trimEnd('\r')) }
                    .mapIndexed { i, line ->
                        val process = ps[line.pid]
                        LogcatEntry(i.toLong(), line, now) to EntryInfo(process?.let(::packageOf), process)
                    }.toList()
            }
        val matching = rows.filter { (entry, info) ->
            (since == null || entry.line.timestamp > since) && query.matches(entry, info, null, now)
        }
        val kept = matching.takeLast(limit)
        val capped = mirror == null && since == null && rows.size >= DEVICE_TAIL
        val page = LogPageDto(
            source = if (mirror != null) "mirror" else "device",
            lines = kept.map { (entry, info) -> entry.line.dto(info.pkg) },
            note = when {
                matching.size > kept.size -> "Showing the newest $limit of ${matching.size} matching lines."
                capped && matching.size < limit -> "Searched the newest $DEVICE_TAIL lines."
                else -> null
            },
        )
        ok(page, "$serial · ${page.lines.size} lines")
    }
    reg.tool(
        "logcat_wait_for",
        "Waits for the first new logcat line that matches filter (the Logcat tab's search; leave it out for any " +
            "line), up to timeout_ms (max 120000). A timeout is a normal result (timedOut true), not an error. " +
            "Package names are read once when the wait starts, so a line from an app started later has no package (package: can't match it).",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "filter" to str("Logcat search: words, package:, tag:, level:, message:, is:crash. Leave out for any line."),
            "timeout_ms" to int("Milliseconds to wait, 1 to 120000 (default 30000).", 1, MAX_WAIT_MS.toInt()),
        ),
        readOnly = true, switch = AgentSwitch.LogcatRead,
    ) {
        val serial = phoneSerial()
        val query = LogcatQuery.parse(string("filter").orEmpty())
        query.error?.let { return@tool AgentToolsImpl.Reply.Error(it, "$serial · bad filter") }
        val timeout = (long("timeout_ms") ?: DEFAULT_WAIT_MS).coerceIn(1, MAX_WAIT_MS)
        val ps = phone.processes(serial)
        val splitter = LineSplitter()
        var seq = 0L
        // From the phone's clock now, so the first line after a clear isn't lost. Without the clock, `-T 1` starts with
        // the newest line already in the log; only the lines after it are new.
        val start = phone.deviceTime(serial)
        val hit = withTimeoutOrNull(timeout) {
            phone.adb.stream(serial, if (start != null) "logcat -v threadtime -T '$start'" else "logcat -v threadtime -T 1")
                .transform { chunk -> splitter.feed(chunk).forEach { emit(it) } }
                .mapNotNull { parseThreadtime(it) }
                .drop(if (start != null) 0 else 1)
                // `-T` replays lines stamped at the start time: they were there before the wait. Same day only, so a
                // wait over midnight on New Year's Eve still sees January's lines.
                .filter { start == null || it.timestamp > start || it.timestamp.take(5) != start.take(5) }
                .firstOrNull { line ->
                    val process = ps[line.pid]
                    val now = System.currentTimeMillis()
                    query.matches(LogcatEntry(seq++, line, now), EntryInfo(process?.let(::packageOf), process), null, now)
                }
        }
        val dto = hit?.let { it.dto(ps[it.pid]?.let(::packageOf)) }
        ok(LogWaitDto(dto, timedOut = dto == null), "$serial · ${if (dto == null) "timed out" else "1 line"}")
    }
    reg.tool(
        "logcat_clear",
        "Empties the phone's log buffer (logcat -c), and the mirror window's Logcat tab when it is running. Lines " +
            "already cleared can't be read again.",
        schema(AgentToolsImpl.SERIAL to serialProp),
        readOnly = false, switch = AgentSwitch.LogcatClear,
    ) {
        val serial = change(AgentSwitch.LogcatClear, "clear the log").serialOr { return@tool it }
        val (out, exit) = runWithExit(serial, "logcat -c")
        if (exit != 0) return@tool failed("Couldn't clear the log", out, exit, serial)
        if (phone.logcat.clear(serial)) {
            Reply.Ok("Cleared the phone's log and the Logcat tab.", "$serial · cleared logcat and the tab")
        } else {
            Reply.Ok("Cleared the phone's log.", "$serial · cleared logcat")
        }
    }
}
