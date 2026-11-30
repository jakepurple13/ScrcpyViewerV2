package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

data class AppInfo(
    val pkg: String,
    val versionName: String?,
    val versionCode: Long?,
    val lastUpdate: String?,
    val targetSdk: Int?,
    val debuggable: Boolean,
    val system: Boolean,
)

private val packageHeader = Regex("^\\s{2}Package \\[([^\\]]+)]")
private val versionCodeRe = Regex("\\bversionCode=(\\d+)")
private val targetSdkRe = Regex("\\btargetSdk=(\\d+)")
private val flagsRe = Regex("^\\s*(flags|pkgFlags)=\\[([^\\]]*)]")
private val spaces = Regex("\\s+")

private class AppBuilder(val pkg: String) {
    var versionName: String? = null
    var versionCode: Long? = null
    var lastUpdate: String? = null
    var targetSdk: Int? = null
    var debuggable = false
    var system = false

    fun build() = AppInfo(pkg, versionName, versionCode, lastUpdate, targetSdk, debuggable, system)
}

/** Installed apps from `dumpsys package`, user apps first then system, each by package. Null without the section. */
fun readApps(file: BugReportFile): List<AppInfo>? {
    val section = file.dumpsys("package") ?: return null
    val apps = mutableListOf<AppInfo>()
    file.useLines(section) { lines ->
        var inPackages = false
        var cur: AppBuilder? = null
        for (line in lines) {
            if (!inPackages) {
                if (line.trim() == "Packages:") inPackages = true
                continue
            }
            if (line.isNotBlank() && !line[0].isWhitespace()) break
            val header = packageHeader.find(line)
            if (header != null) {
                cur?.let { apps += it.build() }
                cur = AppBuilder(header.groupValues[1])
                continue
            }
            val b = cur ?: continue
            val t = line.trim()
            when {
                t.startsWith("versionCode=") -> {
                    versionCodeRe.find(t)?.let { b.versionCode = it.groupValues[1].toLongOrNull() }
                    targetSdkRe.find(t)?.let { b.targetSdk = it.groupValues[1].toIntOrNull() }
                }
                t.startsWith("versionName=") -> b.versionName = t.removePrefix("versionName=").ifBlank { null }
                t.startsWith("lastUpdateTime=") -> b.lastUpdate = t.removePrefix("lastUpdateTime=").ifBlank { null }
                else -> flagsRe.find(line)?.let { m ->
                    val flags = m.groupValues[2].trim().split(spaces)
                    if ("SYSTEM" in flags) b.system = true
                    if (m.groupValues[1] == "flags" && "DEBUGGABLE" in flags) b.debuggable = true
                }
            }
        }
        cur?.let { apps += it.build() }
    }
    return apps.sortedWith(compareBy<AppInfo>({ it.system }, { it.pkg }))
}
