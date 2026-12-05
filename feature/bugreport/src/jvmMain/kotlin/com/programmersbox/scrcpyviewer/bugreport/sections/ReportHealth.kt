package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import java.util.Locale

/** How much a health item matters: [Failed] lost data, [Partial] cut data short, [Info] is only worth knowing. */
enum class HealthLevel { Failed, Partial, Info }

data class HealthItem(val level: HealthLevel, val title: String, val detail: String)

/** What the device could not collect, plus the slowest step as (name, seconds). */
data class ReportHealth(val items: List<HealthItem>, val slowest: Pair<String, Double>?) {
    /** Items that are not just [HealthLevel.Info]. */
    val problems: Int get() = items.count { it.level != HealthLevel.Info }

    /** The slowest step's row as (title, seconds text), as Report health shows and search counts it; null if none. */
    val slowestRow: Pair<String, String>?
        get() = slowest?.let { (name, seconds) -> "Slowest step: $name" to String.format(Locale.US, "%.2f s", seconds) }
}

private val commandLine = Regex("^\\*\\*\\* command '(.+?)' (failed|timed out after)\\s*(.*)$")
private val execvpLine = Regex("^execvp on command '(.+?)' failed\\s*(.*)$")
private val timeoutSeconds = Regex("^([\\d.]+s?)")
private val serviceLine = Regex("^Error dumping service info\\b.*?([A-Z][A-Z_]+)\\s+(\\S+)\\s*$")
private val skippedLine = Regex("^Warning: Skipping \"")
private val durationLine = Regex("^Duration of '(.+)': ([\\d.]+)s")

internal const val PerfettoNotSaved = "Perfetto trace not saved"

private val commandTitles = listOf(
    "perfetto" to PerfettoNotSaved,
    "logcat -L" to "Previous boot's log missing",
    "librank" to "Per-library memory (librank) cut off",
    "iotop" to "Disk activity (iotop) missing",
)

/** Shown when the zip has no `dumpstate_log.txt`, so a short list is not read as "everything was collected". */
internal val NoDumpstateLog = HealthItem(
    HealthLevel.Info, "No dumpstate log in this report", "Failed or timed-out steps can't be checked.",
)

/**
 * Health of the report from `dumpstate_log.txt` and the zip's contents. Never null. No log means zip-only checks plus
 * [NoDumpstateLog].
 */
fun readReportHealth(file: BugReportFile): ReportHealth {
    val log = file.entryText("dumpstate_log.txt")
    val health = parseDumpstateLog(log ?: "", hasBoardDump = file.items.any { it.name == "dumpstate_board.txt" })
    return if (log != null) health else health.copy(items = health.items + NoDumpstateLog)
}

/** The plain title for a failed or timed-out [cmd]: a known command's name, else the command line itself. */
private fun commandTitle(cmd: String, failed: Boolean): String =
    commandTitles.firstOrNull { it.first in cmd }?.second ?: if (failed) "$cmd failed" else "$cmd timed out"

/** Turns `dumpstate_log.txt` text into plain-language items. Unrecognized lines are ignored. */
internal fun parseDumpstateLog(text: String, hasBoardDump: Boolean): ReportHealth {
    val byTitle = LinkedHashMap<String, HealthItem>()
    // (service short name, status token such as FAILED_TRANSACTION or DEAD_OBJECT), in log order
    val services = mutableListOf<Pair<String, String>>()
    var skipped = 0
    var slowest: Pair<String, Double>? = null

    for (raw in text.lineSequence()) {
        val line = raw.trim()
        val command = commandLine.find(line)
        val execvp = execvpLine.find(line)
        val service = serviceLine.find(line)
        val duration = durationLine.find(line)
        when {
            command != null -> {
                val cmd = command.groupValues[1]
                val failed = command.groupValues[2] == "failed"
                val title = commandTitle(cmd, failed)
                val rest = command.groupValues[3]
                val detail = if (failed) {
                    val r = rest.removePrefix(":").trim().trimEnd('.')
                    if (r.isEmpty()) "Failed." else r.replaceFirstChar { it.uppercase() } + "."
                } else {
                    timeoutSeconds.find(rest)?.value?.let { "Timed out after $it." } ?: "Timed out."
                }
                val level = if (failed) HealthLevel.Failed else HealthLevel.Partial
                byTitle.putIfAbsent(title, HealthItem(level, title, detail))
            }
            // The command could not start. A `*** command` line usually follows, but not always.
            execvp != null -> {
                val title = commandTitle(execvp.groupValues[1], failed = true)
                val why = execvp.groupValues[2].trim().removePrefix("(").removeSuffix(")")
                    .removePrefix("error:").trim().trimEnd('.')
                val detail = if (why.isEmpty()) "Could not start." else "Could not start: $why."
                byTitle.putIfAbsent(title, HealthItem(HealthLevel.Failed, title, detail))
            }
            service != null -> services += service.groupValues[2].substringAfterLast('.') to service.groupValues[1]
            skippedLine.containsMatchIn(line) -> skipped++
            duration != null -> {
                val secs = duration.groupValues[2].toDoubleOrNull()
                if (secs != null && secs > (slowest?.second ?: -1.0)) slowest = duration.groupValues[1] to secs
            }
        }
    }

    val items = byTitle.values.toMutableList()
    if (services.isNotEmpty()) {
        val n = services.size
        val title = if (n == 1) "1 service did not answer" else "$n services did not answer"
        // Services that share a status are listed together: "A, B: FAILED_TRANSACTION. C: DEAD_OBJECT."
        val detail = services.groupBy({ it.second }, { it.first }).entries
            .joinToString(" ") { (status, names) -> names.joinToString(", ") + ": $status." }
        items += HealthItem(HealthLevel.Partial, title, detail)
    }
    if (skipped > 0) {
        items += HealthItem(
            HealthLevel.Info,
            if (skipped == 1) "1 hardware service skipped" else "$skipped hardware services skipped",
            "These hardware services could not be fetched from the service manager.",
        )
    }
    if (!hasBoardDump) {
        items += HealthItem(HealthLevel.Partial, "No vendor board dump", "dumpstate_board.txt is not in this zip.")
    }
    return ReportHealth(items, slowest)
}
