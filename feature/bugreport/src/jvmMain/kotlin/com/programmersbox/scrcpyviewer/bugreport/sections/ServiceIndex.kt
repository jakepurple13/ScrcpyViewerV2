package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.Section

/** What a [ReportEntry] is. Declared in list order; [label] heads its group on the All services screen. */
enum class EntryKind(val label: String) {
    Critical("Critical"),
    High("High"),
    Service("Services"),
    Section("Sections"),
    File("Files"),
}

/**
 * One thing in a report: a dumpsys service ([section] set), a top-level report section ([section] set) or a zip file
 * ([zipEntry] set). [size] is in bytes.
 */
data class ReportEntry(val name: String, val kind: EntryKind, val section: Section?, val zipEntry: String?, val size: Long)

private const val DUMPSYS = "DUMPSYS"

/** The priority a DUMPSYS parent section stands for; plain `DUMPSYS` and `DUMPSYS NORMAL` are both Service. */
private fun dumpsysKind(title: String): EntryKind? = when (title) {
    "$DUMPSYS CRITICAL" -> EntryKind.Critical
    "$DUMPSYS HIGH" -> EntryKind.High
    DUMPSYS, "$DUMPSYS NORMAL" -> EntryKind.Service
    else -> null
}

/** Each DUMPSYS parent section of [sections] with the kind its services get. */
internal fun dumpsysParents(sections: List<Section>): Map<Section, EntryKind> =
    sections.mapNotNull { s -> dumpsysKind(s.title)?.let { s to it } }.toMap()

/** The kind of the parent (from [dumpsysParents]) whose range holds [s]; null when none does. */
internal fun Map<Section, EntryKind>.kindOf(s: Section): EntryKind? =
    entries.firstOrNull { (p, _) -> p.start <= s.start && s.end <= p.end }?.value

/**
 * Every dumpsys service (with its priority), top-level section and zip file of [file], except the main report text.
 * The DUMPSYS parents themselves are not listed; their services are. Ordered by kind, then name (case-insensitive).
 */
fun readReportEntries(file: BugReportFile): List<ReportEntry> {
    val parents = dumpsysParents(file.sections)
    val entries = mutableListOf<ReportEntry>()
    for (s in file.sections) {
        if (s in parents) continue
        val size = s.end - s.start
        val kind = if (s.title.startsWith("$DUMPSYS ")) {
            parents.kindOf(s)
        } else null
        entries += if (kind != null) {
            ReportEntry(s.title.removePrefix("$DUMPSYS "), kind, s, null, size)
        } else {
            ReportEntry(s.title, EntryKind.Section, s, null, size)
        }
    }
    file.items
        .filter { it.name != file.mainName && it.name != "main_entry.txt" }
        .mapTo(entries) { ReportEntry(it.name, EntryKind.File, null, it.name, it.size) }
    return entries.sortedWith(compareBy({ it.kind }, { it.name.lowercase() }))
}

/** Extensions of zip entries never shown as text. */
private val BinaryExtensions = setOf("zip", "gz", "pb", "proto", "png", "jpg")

/** True when zip entry [name] is binary: a [BinaryExtensions] extension, or a 0 byte in its [head]. */
fun isBinaryEntry(name: String, head: ByteArray): Boolean =
    name.substringAfterLast('/').substringAfterLast('.', "").lowercase() in BinaryExtensions || head.any { it == 0.toByte() }
