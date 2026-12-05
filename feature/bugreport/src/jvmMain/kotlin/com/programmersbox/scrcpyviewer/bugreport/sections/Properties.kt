package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

private val propStart = Regex("^\\[([^\\]]+)]: \\[(.*)$")

/** Parses getprop output (`[key]: [value]`). A value may span lines; lines are joined with `\n`. Other lines are skipped. */
fun parseProperties(lines: Sequence<String>): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    var key: String? = null
    val value = StringBuilder()
    for (line in lines) {
        val open = key
        if (open == null) {
            val m = propStart.matchEntire(line) ?: continue
            val rest = m.groupValues[2]
            if (rest.endsWith("]")) {
                out[m.groupValues[1]] = rest.dropLast(1)
            } else {
                key = m.groupValues[1]
                value.clear().append(rest)
            }
        } else {
            value.append('\n').append(line)
            if (line.endsWith("]")) {
                out[open] = value.toString().dropLast(1)
                key = null
            }
        }
    }
    return out
}

/** Properties of the report's `SYSTEM PROPERTIES` section; empty when it is missing. */
fun readProperties(file: BugReportFile): Map<String, String> {
    val section = file.section("SYSTEM PROPERTIES") ?: return emptyMap()
    return file.useLines(section, ::parseProperties)
}
