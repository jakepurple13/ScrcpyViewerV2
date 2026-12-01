package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.Section
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One `ApplicationExitInfo` record: the [process] of [pkg] that ended at [atMillis] (null when its time can't be read),
 * why ([reason], in plain words, and the system's own [subreason] word when there is one), the system's [description]
 * and the process's memory ([pssKb]) when it ended. A shared uid lists one exit under each of its packages: it is
 * kept once, under the first, and [sharedWith] names the other packages that listed it.
 */
data class ProcessExit(
    val pkg: String,
    val process: String,
    val atMillis: Long?,
    val reason: String,
    val subreason: String?,
    val description: String?,
    val pssKb: Long?,
    val sharedWith: List<String> = emptyList(),
)

/** Every process exit the report records, and how many ended for each reason, most first. */
data class ExitSummary(val exits: List<ProcessExit>, val byReason: List<Pair<String, Int>>)

/** One `dumpsys dropbox` tag: how many entries it has and when the newest was written. */
data class DropboxTag(val tag: String, val count: Int, val latestMillis: Long)

/** What Crashes shows below its controls: why processes ended (null when the report has no exit info) and dropbox. */
data class CrashSummary(val exits: ExitSummary?, val dropbox: List<DropboxTag>)

private const val EXIT_INFO_HEADER = "ACTIVITY MANAGER PROCESS EXIT INFO"
private val packageLine = Regex("^ {2}package: (\\S+)")
private val recordLine = Regex("^\\s+ApplicationExitInfo #\\d+:")

// The keys `ApplicationExitInfo.dump` writes, one per line (Android 12) or several per line (Android 14+).
private val fieldKey = Regex(
    "(?:^|\\s)(timestamp|pid|realUid|packageUid|definingUid|user|process|reason|subreason|status|importance|" +
        "pss|rss|description|state|trace)=",
)

// `13 (OTHER KILLS BY SYSTEM)`, `4 (APP CRASH(EXCEPTION))`
private val codeAndName = Regex("^(-?\\d+)(?:\\s+\\((.*)\\))?$")
private val exitTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss[.SSS]")
private val memory = Regex("^([\\d.]+)\\s*([KMG]B)?$", RegexOption.IGNORE_CASE)

/** `ApplicationExitInfo.REASON_*` codes with a plain-words label. */
private val reasonWords = mapOf(
    0 to "Other",
    1 to "Exited itself",
    2 to "Killed by a signal",
    3 to "Low memory",
    4 to "Crashed",
    5 to "Native crash",
    6 to "Not responding",
    10 to "Stopped by the user",
    13 to "Trimmed by the system",
)

/**
 * [raw] (`13 (OTHER KILLS BY SYSTEM)`) in plain words: a known code's label, else its name in sentence case like the
 * known labels (`16 (PACKAGE UPDATED)` is "Package updated").
 */
internal fun exitReasonLabel(raw: String): String {
    val m = codeAndName.find(raw.trim()) ?: return sentenceCase(raw).ifEmpty { "Other" }
    val code = m.groupValues[1].toIntOrNull()
    reasonWords[code]?.let { return it }
    val name = m.groupValues[2]
    return if (name.isBlank()) "Other" else sentenceCase(name)
}

private fun sentenceCase(s: String): String =
    s.trim().replace('_', ' ').lowercase(Locale.US).split(' ').filter { it.isNotEmpty() }
        .joinToString(" ").replaceFirstChar { it.titlecase(Locale.US) }

/** `251MB`, `0.00`, `1.2GB`, `512KB` as KB; null when unreadable or 0. */
private fun memoryKb(raw: String): Long? {
    val m = memory.find(raw.trim()) ?: return null
    val n = m.groupValues[1].toDoubleOrNull() ?: return null
    val kb = when (m.groupValues[2].uppercase(Locale.US)) {
        "GB" -> n * 1024 * 1024
        "MB" -> n * 1024
        else -> n
    }.toLong()
    return kb.takeIf { it > 0 }
}

/**
 * Why processes ended, from the `ACTIVITY MANAGER PROCESS EXIT INFO` part of `dumpsys activity`: every
 * `ApplicationExitInfo` record under each `package:`. Fields come one per line (Android 12) or several per line
 * (Android 14+). Times are read in [zone]. A shared uid lists one exit under each of its packages; it counts once
 * (same pid, time and process). When several `dumpsys activity` blocks have exit info, the last one wins. Null when
 * none does.
 */
fun readExitInfo(file: BugReportFile, zone: ZoneId): ExitSummary? {
    val exits = file.dumpsysAll("activity").map { exitsIn(file, it, zone) }.lastOrNull { it.isNotEmpty() } ?: return null
    val byReason = exits.groupingBy { it.reason }.eachCount().toList()
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    return ExitSummary(exits, byReason)
}

private fun exitsIn(file: BugReportFile, s: Section, zone: ZoneId): List<ProcessExit> = file.useLines(s) { lines ->
    val out = ArrayList<ProcessExit>()
    // Where each exit is in [out], so a repeat under another package of the uid adds that package to it.
    val seen = HashMap<Triple<String?, String?, String?>, Int>()
    val shared = HashMap<Int, LinkedHashSet<String>>()
    var inside = false
    var pkg = ""
    var fields: MutableMap<String, String>? = null

    fun flush() {
        val f = fields ?: return
        fields = null
        // A record with neither pid nor time can't be told apart from another: each one counts.
        if (f["pid"] != null || f["timestamp"] != null) {
            val key = Triple(f["pid"], f["timestamp"], f["process"])
            val first = seen[key]
            if (first != null) {
                if (pkg != out[first].pkg) shared.getOrPut(first) { LinkedHashSet() } += pkg
                return
            }
            seen[key] = out.size
        }
        val at = f["timestamp"]?.let { t ->
            runCatching { LocalDateTime.parse(t, exitTime).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        }
        out += ProcessExit(
            pkg = pkg,
            process = f["process"]?.takeIf { it.isNotEmpty() } ?: pkg,
            atMillis = at,
            reason = exitReasonLabel(f["reason"] ?: "0"),
            subreason = f["subreason"]?.let { codeAndName.find(it)?.groupValues?.get(2) }?.takeIf { it.isNotBlank() },
            description = f["description"]?.takeIf { it.isNotEmpty() && it != "null" },
            pssKb = f["pss"]?.let(::memoryKb),
        )
    }

    for (line in lines) {
        if (!inside) {
            if (line.startsWith(EXIT_INFO_HEADER)) inside = true
            continue
        }
        // The part ends at the next `-----` divider or the next unindented heading.
        if (line.startsWith("---") || (line.isNotEmpty() && !line[0].isWhitespace() && !line.startsWith("Last Timestamp"))) {
            break
        }
        packageLine.find(line)?.let {
            flush()
            pkg = it.groupValues[1]
            continue
        }
        if (recordLine.containsMatchIn(line)) {
            flush()
            fields = HashMap()
            continue
        }
        val f = fields ?: continue
        val keys = fieldKey.findAll(line).toList()
        keys.forEachIndexed { i, k ->
            val from = k.range.last + 1
            val to = keys.getOrNull(i + 1)?.range?.first ?: line.length
            f[k.groupValues[1]] = line.substring(from, to).trim()
        }
    }
    flush()
    if (shared.isEmpty()) out else out.mapIndexed { i, e -> shared[i]?.let { e.copy(sharedWith = it.toList()) } ?: e }
}

/** [entries] by tag: count and newest time, most entries first (then newest). */
fun dropboxTags(entries: List<DropboxEntry>): List<DropboxTag> =
    entries.groupBy { it.tag }.map { (tag, es) -> DropboxTag(tag, es.size, es.maxOf { it.atMillis }) }
        .sortedWith(compareByDescending<DropboxTag> { it.count }.thenByDescending { it.latestMillis })

/** Crashes' summary cards: [readExitInfo] and [readDropbox] by tag. */
fun readCrashSummary(file: BugReportFile, zone: ZoneId): CrashSummary =
    CrashSummary(readExitInfo(file, zone), dropboxTags(readDropbox(file, zone)))
