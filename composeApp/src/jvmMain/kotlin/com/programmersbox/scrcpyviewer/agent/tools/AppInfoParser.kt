package com.programmersbox.scrcpyviewer.agent.tools

import kotlinx.serialization.Serializable

@Serializable
data class PermissionDto(val name: String, val granted: Boolean)

@Serializable
data class AppInfoDto(
    val pkg: String,
    val versionName: String?,
    val versionCode: Long?,
    val firstInstall: String?,
    val lastUpdate: String?,
    val debuggable: Boolean,
    val system: Boolean,
    val permissions: List<PermissionDto>,
)

private val GRANT_LINE = Regex("""^(\S+): granted=(true|false)""")

private fun indentOf(line: String) = line.length - line.trimStart().length

/**
 * Reads `dumpsys package <pkg>`: the version, install times, flags and requested permissions of [pkg]'s own block.
 * A permission is granted when the install or runtime sections say `granted=true`. Null when [pkg] has no block.
 * Never throws; a field the dump lacks is null.
 */
fun parseAppInfo(dump: String, pkg: String): AppInfoDto? {
    val lines = dump.replace("\r", "").lines()
    val start = lines.indexOfFirst { it.startsWith("  Package [$pkg]") && indentOf(it) == 2 }
    if (start < 0) return null
    val block = lines.drop(start + 1).takeWhile { it.isBlank() || indentOf(it) > 2 }

    var versionCode: Long? = null
    var versionName: String? = null
    var firstInstall: String? = null
    var lastUpdate: String? = null
    var flags = emptyList<String>()
    val requested = mutableListOf<String>()
    val granted = mutableMapOf<String, Boolean>()

    var section: String? = null
    var sectionIndent = 0
    for (line in block) {
        if (line.isBlank()) continue
        val trimmed = line.trim()
        val indent = indentOf(line)
        if (section != null && indent <= sectionIndent) section = null
        if (section != null) {
            when (section) {
                "requested" -> requested += trimmed.substringBefore(':')
                else -> GRANT_LINE.find(trimmed)?.let { granted[it.groupValues[1]] = it.groupValues[2] == "true" }
            }
            continue
        }
        when {
            trimmed == "requested permissions:" -> { section = "requested"; sectionIndent = indent }
            trimmed == "install permissions:" || trimmed == "runtime permissions:" -> { section = "granted"; sectionIndent = indent }
            trimmed.startsWith("versionCode=") -> versionCode = trimmed.removePrefix("versionCode=").substringBefore(' ').toLongOrNull()
            trimmed.startsWith("versionName=") -> versionName = trimmed.removePrefix("versionName=").trim().ifEmpty { null }
            trimmed.startsWith("firstInstallTime=") -> firstInstall = trimmed.removePrefix("firstInstallTime=").trim().ifEmpty { null }
            trimmed.startsWith("lastUpdateTime=") -> lastUpdate = trimmed.removePrefix("lastUpdateTime=").trim().ifEmpty { null }
            trimmed.startsWith("flags=[") -> flags = trimmed.removePrefix("flags=[").substringBeforeLast(']').trim().split(' ')
        }
    }
    return AppInfoDto(
        pkg = pkg,
        versionName = versionName,
        versionCode = versionCode,
        firstInstall = firstInstall,
        lastUpdate = lastUpdate,
        debuggable = "DEBUGGABLE" in flags,
        system = "SYSTEM" in flags,
        permissions = requested.distinct().map { PermissionDto(it, granted[it] == true) },
    )
}
