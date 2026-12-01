package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

data class StorageData(
    val usedBytes: Long?,
    val totalBytes: Long?,
    val categories: List<Pair<String, Long>>,
    val largestApps: List<Pair<String, Long>>,
)

private val dataFree = Regex("^\\s*Data-Free:\\s*([\\d,]+)K\\s*/\\s*([\\d,]+)K")
private val sizeLine = Regex("^\\s*(App|App Data|Photos|Videos|Audio|Downloads|System|Other) Size:\\s*(\\d+)")
private val namesLine = Regex("^\\s*Package Names:\\s*\\[(.*)]")
private val sizesLine = Regex("^\\s*App Sizes:\\s*\\[(.*)]")

private fun String.kbToBytes(): Long? = replace(",", "").toLongOrNull()?.times(1024)

/** Storage use from `dumpsys diskstats`. Null without the section. */
fun readStorage(file: BugReportFile): StorageData? {
    val section = file.dumpsys("diskstats") ?: return null
    var total: Long? = null
    var free: Long? = null
    val categories = mutableListOf<Pair<String, Long>>()
    var names = emptyList<String>()
    var sizes = emptyList<Long>()
    file.useLines(section) { lines ->
        for (line in lines) {
            if (total == null) dataFree.find(line)?.let { m ->
                free = m.groupValues[1].kbToBytes()
                total = m.groupValues[2].kbToBytes()
            }
            sizeLine.find(line)?.let { m ->
                m.groupValues[2].toLongOrNull()?.let { categories += m.groupValues[1] to it }
            }
            namesLine.find(line)?.let { m -> names = m.groupValues[1].split(",").map { it.trim().trim('"') } }
            sizesLine.find(line)?.let { m ->
                sizes = m.groupValues[1].split(",").mapNotNull { it.trim().toLongOrNull() }
            }
        }
    }
    val largest = names.zip(sizes).sortedByDescending { it.second }.take(10)
    val t = total
    val f = free
    return StorageData(if (t != null && f != null) t - f else null, t, categories, largest)
}
