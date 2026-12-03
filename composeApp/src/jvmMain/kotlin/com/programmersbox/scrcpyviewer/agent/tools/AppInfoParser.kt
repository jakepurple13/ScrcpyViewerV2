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
private val USER_LINE = Regex("""^User (\d+):""")
private val SHARED_USER = Regex("""^sharedUser=SharedUserSetting\{\S+ (.+)/\d+}""")

private fun indentOf(line: String) = line.length - line.trimStart().length

/** The lines under [header] (the first line whose trimmed text starts with it): every deeper-indented line after it. */
private fun blockUnder(lines: List<String>, header: (String) -> Boolean): List<String>? {
    val start = lines.indexOfFirst { header(it.trim()) }
    if (start < 0) return null
    val indent = indentOf(lines[start])
    return lines.drop(start + 1).takeWhile { it.isBlank() || indentOf(it) > indent }
}

/**
 * The permission grants in a package or shared-user [block]: install permissions, and the runtime permissions of User 0
 * (or, with no User 0, of the lowest user), as later users may grant differently.
 */
private fun grantsIn(block: List<String>): Map<String, Boolean> {
    val install = mutableMapOf<String, Boolean>()
    val runtime = sortedMapOf<Int, MutableMap<String, Boolean>>()
    var user: Int? = null
    var section: MutableMap<String, Boolean>? = null
    var sectionIndent = 0
    for (line in block) {
        if (line.isBlank()) continue
        val trimmed = line.trim()
        val indent = indentOf(line)
        if (section != null && indent <= sectionIndent) section = null
        val open = section
        if (open != null) {
            GRANT_LINE.find(trimmed)?.let { open[it.groupValues[1]] = it.groupValues[2] == "true" }
            continue
        }
        USER_LINE.find(trimmed)?.let { user = it.groupValues[1].toInt() }
        when (trimmed) {
            "install permissions:" -> { section = install; sectionIndent = indent }
            "runtime permissions:" -> { section = runtime.getOrPut(user ?: 0) { mutableMapOf() }; sectionIndent = indent }
        }
    }
    return install + (runtime[0] ?: runtime.values.firstOrNull()).orEmpty()
}

/**
 * Reads `dumpsys package <pkg>`: the version, install times, flags and requested permissions of [pkg]'s own block.
 * A permission is granted when the install or runtime sections say `granted=true`; an app with a shared user id keeps
 * its runtime grants in its `SharedUser [...]` block, which counts too. Null when [pkg] has no block. Never throws; a
 * field the dump lacks is null.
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
    var sharedUser: String? = null
    var flags = emptyList<String>()
    val requested = mutableListOf<String>()

    var inRequested = false
    var requestedIndent = 0
    for (line in block) {
        if (line.isBlank()) continue
        val trimmed = line.trim()
        val indent = indentOf(line)
        if (inRequested && indent <= requestedIndent) inRequested = false
        if (inRequested) {
            requested += trimmed.substringBefore(':')
            continue
        }
        when {
            trimmed == "requested permissions:" -> { inRequested = true; requestedIndent = indent }
            trimmed.startsWith("versionCode=") -> versionCode = trimmed.removePrefix("versionCode=").substringBefore(' ').toLongOrNull()
            trimmed.startsWith("versionName=") -> versionName = trimmed.removePrefix("versionName=").trim().ifEmpty { null }
            trimmed.startsWith("firstInstallTime=") -> firstInstall = trimmed.removePrefix("firstInstallTime=").trim().ifEmpty { null }
            trimmed.startsWith("lastUpdateTime=") -> lastUpdate = trimmed.removePrefix("lastUpdateTime=").trim().ifEmpty { null }
            trimmed.startsWith("sharedUser=") -> sharedUser = SHARED_USER.find(trimmed)?.groupValues?.get(1)
            trimmed.startsWith("flags=[") -> flags = trimmed.removePrefix("flags=[").substringBeforeLast(']').trim().split(' ')
        }
    }
    val shared = sharedUser?.let { name -> blockUnder(lines) { it.startsWith("SharedUser [$name]") } }
    // Shared-user grants come last, so they override the package's own for the same permission.
    val granted = grantsIn(block) + shared?.let(::grantsIn).orEmpty()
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
