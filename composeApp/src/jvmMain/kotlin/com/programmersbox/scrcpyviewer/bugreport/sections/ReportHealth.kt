package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

/** How much a health item matters: [Failed] lost data, [Partial] cut data short, [Info] is only worth knowing. */
enum class HealthLevel { Failed, Partial, Info }

data class HealthItem(val level: HealthLevel, val title: String, val detail: String)

/** What the device could not collect, plus the slowest step as (name, seconds). */
data class ReportHealth(val items: List<HealthItem>, val slowest: Pair<String, Double>?) {
    /** Items that are not just [HealthLevel.Info]. */
    val problems: Int get() = items.count { it.level != HealthLevel.Info }
}

private val commandLine = Regex("^\\*\\*\\* command '(.+?)' (failed|timed out after)\\s*(.*)$")
private val timeoutSeconds = Regex("^([\\d.]+s?)")
private val serviceLine = Regex("^Error dumping service info\\b.*?(\\S+)\\s*$")
private val skippedLine = Regex("^Warning: Skipping \"")
private val durationLine = Regex("^Duration of '(.+)': ([\\d.]+)s")

private val commandTitles = listOf(
    "perfetto" to "Perfetto trace not saved",
    "logcat -L" to "Previous boot's log missing",
    "librank" to "Per-library memory (librank) cut off",
    "iotop" to "Disk activity (iotop) missing",
)

/** Health of the report from `dumpstate_log.txt` and the zip's contents. Never null: no log means zip-only checks. */
fun readReportHealth(file: BugReportFile): ReportHealth = parseDumpstateLog(
    file.entryText("dumpstate_log.txt") ?: "",
    hasBoardDump = file.items.any { it.name == "dumpstate_board.txt" },
)

/** Turns `dumpstate_log.txt` text into plain-language items. Unrecognized lines are ignored. */
internal fun parseDumpstateLog(text: String, hasBoardDump: Boolean): ReportHealth {
    val byTitle = LinkedHashMap<String, HealthItem>()
    val services = mutableListOf<String>()
    var skipped = 0
    var slowest: Pair<String, Double>? = null

    for (raw in text.lineSequence()) {
        val line = raw.trim()
        val command = commandLine.find(line)
        val service = serviceLine.find(line)
        val duration = durationLine.find(line)
        when {
            command != null -> {
                val cmd = command.groupValues[1]
                val failed = command.groupValues[2] == "failed"
                val known = commandTitles.firstOrNull { it.first in cmd }?.second
                val title = known ?: if (failed) "$cmd failed" else "$cmd timed out"
                val rest = command.groupValues[3]
                val detail = if (failed) {
                    val r = rest.removePrefix(":").trim().trimEnd('.')
                    if (r.isEmpty()) "Failed." else r.replaceFirstChar { it.uppercase() } + "."
                } else {
                    "Timed out after ${timeoutSeconds.find(rest)?.value ?: "?"}."
                }
                val level = if (failed) HealthLevel.Failed else HealthLevel.Partial
                byTitle.putIfAbsent(title, HealthItem(level, title, detail))
            }
            service != null -> services += service.groupValues[1].substringAfterLast('.')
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
        items += HealthItem(HealthLevel.Partial, title, services.joinToString(", ") + ": FAILED_TRANSACTION.")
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
