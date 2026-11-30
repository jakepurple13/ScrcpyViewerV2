package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.ReportLog

data class ProcessMemory(val process: String, val pssKb: Long)

data class MemoryKill(val atMillis: Long, val process: String, val freedKb: Long?)

data class MemoryData(
    val totalKb: Long?,
    val freeKb: Long?,
    val top: List<ProcessMemory>,
    val kills: List<MemoryKill>,
)

private val pssLine = Regex("^\\s*([\\d,]+)K:\\s+(.+?)\\s+\\(pid\\s+\\d+")
private val totalRam = Regex("^\\s*Total RAM:\\s*([\\d,]+)K")
private val freeRam = Regex("^\\s*Free RAM:\\s*([\\d,]+)K")
private val killFreed = Regex("to free (\\d+)\\s*(MB|kB)")
private val killName = Regex("Kill '(.+?)' \\(\\d+\\)")
// Samsung's memory manager (Chimera) and the cached/empty process limit kill through ActivityManager:
// `Killing 12345:com.example.app/u0a150 (adj 905): Chimera #12`. Other reasons (stop, install) are not memory.
private val amKill = Regex("^Killing \\d+:(\\S+?)/\\S+ \\(adj -?\\d+\\): (.*)$")
private val memoryReason = Regex("^(?:empty #|cached #|Chimera\\b|lmk\\b|low ?mem)", RegexOption.IGNORE_CASE)

private fun String.kb(): Long? = replace(",", "").toLongOrNull()

/**
 * Memory use from `dumpsys meminfo`, and memory kills from [log]: lmkd's, and ActivityManager's for low memory or the
 * cached-process limit. Null when the report has no meminfo.
 */
fun readMemory(file: BugReportFile, log: ReportLog): MemoryData? {
    val section = file.dumpsys("meminfo") ?: return null
    var total: Long? = null
    var free: Long? = null
    val top = mutableListOf<ProcessMemory>()
    file.useLines(section) { lines ->
        var inPss = false
        for (line in lines) {
            when {
                line.trim().startsWith("Total PSS by process") -> inPss = true
                inPss && line.isBlank() -> inPss = false
                inPss -> pssLine.find(line)?.let { m ->
                    m.groupValues[1].kb()?.let { top += ProcessMemory(m.groupValues[2], it) }
                }
                else -> {
                    if (total == null) totalRam.find(line)?.let { total = it.groupValues[1].kb() }
                    if (free == null) freeRam.find(line)?.let { free = it.groupValues[1].kb() }
                }
            }
        }
    }

    val kills = mutableListOf<MemoryKill>()
    for (i in 0 until log.size) {
        val tag = log.tag(i)
        if (tag == "ActivityManager") {
            val m = amKill.find(log.line(i).message) ?: continue
            if (memoryReason.containsMatchIn(m.groupValues[2])) kills += MemoryKill(log.timeMillis(i), m.groupValues[1], null)
            continue
        }
        if (tag != "lowmemorykiller" && tag != "lmkd") continue
        val message = log.line(i).message
        val name = killName.find(message)?.groupValues?.get(1) ?: continue
        val freed = killFreed.find(message)?.let { r ->
            r.groupValues[1].toLongOrNull()?.let { if (r.groupValues[2] == "MB") it * 1024 else it }
        }
        kills += MemoryKill(log.timeMillis(i), name, freed)
    }
    return MemoryData(total, free, top.sortedByDescending { it.pssKb }, kills)
}
