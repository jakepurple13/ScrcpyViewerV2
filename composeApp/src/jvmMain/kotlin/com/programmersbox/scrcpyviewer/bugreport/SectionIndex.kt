package com.programmersbox.scrcpyviewer.bugreport

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Thrown when a file can't be opened as a bug report zip. */
class NotABugReport(message: String = "This file isn't a bug report Scrcpy Vwr can read.") : Exception(message)

/** One titled block of the main report text. [start] and [end] are byte offsets; the header line is excluded. */
data class Section(val title: String, val command: String?, val start: Long, val end: Long)

/**
 * Facts from the top of the main report text; any of them can be missing. [network] is the `Network:` line's carrier
 * names (comma-separated per SIM, empty ones dropped), null when it lists none (`Network: ,`). [kernel] is the release
 * from `Kernel: Linux version 4.19.191 (…)`; [radio] the `Radio:` line's distinct basebands; [bootloader] the
 * `Bootloader:` line, null when `unknown`. [boot] holds the [BootKeys] found on the `Command line:` (`key=value`) or in
 * the Android 12+ `Bootconfig:` block (`key = "value"`, one per line); the bootconfig wins when both have a key.
 */
data class ReportHeader(
    val takenAt: LocalDateTime?,
    val build: String?,
    val fingerprint: String?,
    val uptime: String?,
    val network: String? = null,
    val kernel: String? = null,
    val radio: String? = null,
    val bootloader: String? = null,
    val boot: Map<String, String> = emptyMap(),
)

/** The kernel command line and bootconfig keys [ReportHeader.boot] keeps; the rest (serial numbers among them) is dropped. */
internal val BootKeys = setOf(
    "androidboot.verifiedbootstate",
    "androidboot.vbmeta.device_state",
    "androidboot.bootreason",
    "androidboot.hardware",
    "maxcpus",
    "nr_cpus",
)

/** One entry in the report zip. */
data class ZipItem(val name: String, val size: Long)

private val sectionOpen = Regex("^------ (.+?) \\((.*)\\) ------$")
private val sectionClose = Regex("^------ .* was the duration of '.*' ------$")
// Android 11+ names the priority in the line: `DUMP OF SERVICE HIGH meminfo:`.
private val serviceOpen = Regex("^DUMP OF SERVICE (?:(?:CRITICAL|HIGH|NORMAL) )?(\\S.*?):$")
private val dashLine = Regex("^-{20,}$")
private val dumpstateTime = Regex("^== dumpstate: (\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d)")
private val dumpstateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private val kernelVersion = Regex("^Linux version (\\S+)")

// `androidboot.verifiedbootstate = "green"`; a list value (`"a", "b"`) keeps its first item.
private val bootconfigLine = Regex("^([\\w.-]+) = (.*)$")
private val quoted = Regex("\"([^\"]*)\"")

private const val DUMPSYS = "DUMPSYS"

/** `DUMPSYS`, or one of the priority parts Android 11+ splits it into (`DUMPSYS CRITICAL`, `HIGH`, `NORMAL`). */
private fun isDumpsys(title: String?): Boolean =
    title == DUMPSYS || title == "$DUMPSYS CRITICAL" || title == "$DUMPSYS HIGH" || title == "$DUMPSYS NORMAL"

/**
 * Reads the main report text once and returns its header and sections.
 * Splits on `\n` itself so byte offsets stay exact. DUMPSYS (and each of its priority parts) also gets one child
 * section per `DUMP OF SERVICE`, titled `DUMPSYS <name>`.
 */
fun buildSectionIndex(input: InputStream): Pair<ReportHeader, List<Section>> {
    val sections = mutableListOf<Section>()
    var takenAt: LocalDateTime? = null
    var build: String? = null
    var fingerprint: String? = null
    var uptime: String? = null
    var network: String? = null
    var kernel: String? = null
    var radio: String? = null
    var bootloader: String? = null
    val boot = mutableMapOf<String, String>()
    var inBootconfig = false

    var seenSection = false
    var openTitle: String? = null
    var openCommand: String? = null
    var openStart = 0L
    var childTitle: String? = null
    var childStart = 0L
    var dashStart = -1L // start of a separator line right before the current line, or -1

    fun closeChild(end: Long) {
        childTitle?.let { sections += Section(it, null, childStart, end) }
        childTitle = null
    }

    fun closeSection(end: Long, childEnd: Long) {
        closeChild(childEnd)
        openTitle?.let { sections += Section(it, openCommand, openStart, end) }
        openTitle = null
    }

    var offset = 0L
    val buf = ByteArrayOutputStream()
    val stream = BufferedInputStream(input)

    fun handle(line: String, lineStart: Long, lineEnd: Long) {
        val open = sectionOpen.matchEntire(line)
        when {
            sectionClose.matches(line) -> closeSection(lineStart, if (dashStart >= 0) dashStart else lineStart)
            open != null -> {
                closeSection(lineStart, lineStart)
                seenSection = true
                openTitle = open.groupValues[1]
                openCommand = open.groupValues[2]
                openStart = lineEnd
            }
            !seenSection -> {
                dumpstateTime.find(line)?.let {
                    takenAt = runCatching { LocalDateTime.parse(it.groupValues[1], dumpstateFormat) }.getOrNull()
                }
                line.removePrefixOrNull("Build: ")?.let { build = it }
                line.removePrefixOrNull("Build fingerprint: ")?.let { fingerprint = it.trim('\'') }
                line.removePrefixOrNull("Uptime: ")?.let { uptime = it }
                line.removePrefixOrNull("Network: ")?.let { n ->
                    network = n.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }
                }
                line.removePrefixOrNull("Kernel: ")?.let { kernel = kernelVersion.find(it)?.groupValues?.get(1) }
                line.removePrefixOrNull("Radio: ")?.let { r ->
                    radio = r.split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "unknown" }.distinct()
                        .joinToString(", ").ifEmpty { null }
                }
                line.removePrefixOrNull("Bootloader: ")?.let { b -> bootloader = b.trim().takeIf { it.isNotEmpty() && it != "unknown" } }
                line.removePrefixOrNull("Command line: ")?.let { cmdline ->
                    for (arg in cmdline.split(' ', '\t')) {
                        val key = arg.substringBefore('=', "")
                        if (key in BootKeys) boot.putIfAbsent(key, arg.substringAfter('='))
                    }
                }
                val config = line.removePrefixOrNull("Bootconfig: ")
                if (config != null) inBootconfig = true
                if (inBootconfig) {
                    val kv = bootconfigLine.matchEntire(config ?: line)
                    if (kv == null) {
                        inBootconfig = false
                    } else if (kv.groupValues[1] in BootKeys) {
                        val raw = kv.groupValues[2]
                        boot[kv.groupValues[1]] = quoted.find(raw)?.groupValues?.get(1) ?: raw.trim()
                    }
                }
            }
            isDumpsys(openTitle) -> {
                val svc = serviceOpen.matchEntire(line)
                if (svc != null) {
                    closeChild(if (dashStart >= 0) dashStart else lineStart)
                    childTitle = "$DUMPSYS ${svc.groupValues[1]}"
                    childStart = lineEnd
                }
            }
        }
        dashStart = if (dashLine.matches(line)) lineStart else -1
    }

    while (true) {
        val b = stream.read()
        if (b == -1) break
        if (b == '\n'.code) {
            val lineStart = offset - buf.size()
            handle(buf.toString(Charsets.UTF_8).trimEnd('\r'), lineStart, offset + 1)
            buf.reset()
        } else {
            buf.write(b)
        }
        offset++
    }
    if (buf.size() > 0) {
        handle(buf.toString(Charsets.UTF_8).trimEnd('\r'), offset - buf.size(), offset)
    }
    closeSection(offset, offset)

    // Children close before their parent; order by start so a parent comes first.
    return ReportHeader(takenAt, build, fingerprint, uptime, network, kernel, radio, bootloader, boot) to sections.sortedBy { it.start }
}

private fun String.removePrefixOrNull(prefix: String): String? =
    if (startsWith(prefix)) removePrefix(prefix) else null
