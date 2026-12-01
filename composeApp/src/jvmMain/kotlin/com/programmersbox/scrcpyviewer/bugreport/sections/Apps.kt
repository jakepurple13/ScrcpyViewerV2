package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class AppInfo(
    val pkg: String,
    val versionName: String?,
    val versionCode: Long?,
    val lastUpdate: String?,
    val targetSdk: Int?,
    /** Null when the report doesn't say (apps read from `CHECKIN PACKAGE`). */
    val debuggable: Boolean?,
    /** Null when the report doesn't say. */
    val system: Boolean?,
)

// Yours, then unknown, then the system's; each by package.
private val appOrder = compareBy<AppInfo>({ when (it.system) { false -> 0; null -> 1; true -> 2 } }, { it.pkg })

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

/**
 * Installed apps from `dumpsys package`, user apps first then system, each by package. Without that section (a
 * report whose dumpsys ran out of time), the shorter `CHECKIN PACKAGE` list; null when neither is there.
 */
fun readApps(file: BugReportFile): List<AppInfo>? {
    val section = file.dumpsys("package") ?: return readCheckinApps(file)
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
    return apps.sortedWith(appOrder)
}

/** One `pkg,` line of `dumpsys package --checkin`: `pkg,<name>,<appId>,<versionCode>,<lastUpdateMs>,…`. */
internal data class CheckinPackage(val pkg: String, val appId: Int, val versionCode: Long?, val lastUpdateMillis: Long?)

private class CheckinList(val packages: List<CheckinPackage>, val updatedSystem: Set<String>, val dataPackages: Set<String>?)

// Samsung lists the APKs under /data/app: `path: /data/app/~~<rand>==/<package>-<rand>==/base.apk`.
private val dataAppPath = Regex("^\\s*path: /data/app/[^/]+/([^/]+)/")

private fun readCheckinList(file: BugReportFile): CheckinList? {
    val section = file.section("CHECKIN PACKAGE") ?: return null
    val packages = mutableListOf<CheckinPackage>()
    val updated = HashSet<String>()
    val data = HashSet<String>()
    file.useLines(section) { lines ->
        for (line in lines) {
            dataAppPath.find(line)?.let { data += it.groupValues[1].substringBefore('-') }
            val fields = line.split(',')
            when (fields[0]) {
                "pkg" -> fields.getOrNull(2)?.toIntOrNull()?.let { appId ->
                    packages += CheckinPackage(
                        fields[1],
                        appId,
                        fields.getOrNull(3)?.toLongOrNull(),
                        fields.getOrNull(4)?.toLongOrNull()?.takeIf { it > 0 },
                    )
                }
                // The system copy of an app updated since: the app is the system's.
                "dis" -> fields.getOrNull(1)?.let { updated += it }
            }
        }
    }
    return CheckinList(packages, updated, data.takeIf { it.isNotEmpty() })
}

internal fun readCheckinPackages(file: BugReportFile): List<CheckinPackage>? = readCheckinList(file)?.packages

private val updateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/**
 * Apps from `CHECKIN PACKAGE`: package, version code and last update only. It has no flags: debuggable is unknown, and
 * an app is the system's when its uid is below 10000 or it updates a system app. Where the report lists /data/app
 * (Samsung), an app outside it is the system's and one inside it is yours; elsewhere the rest stay unknown.
 */
private fun readCheckinApps(file: BugReportFile): List<AppInfo>? {
    val list = readCheckinList(file)?.takeIf { it.packages.isNotEmpty() } ?: return null
    val zone = ZoneId.systemDefault()
    return list.packages.map { p ->
        val system = when {
            p.appId < 10_000 || p.pkg in list.updatedSystem -> true
            list.dataPackages == null -> null
            else -> p.pkg !in list.dataPackages
        }
        AppInfo(
            pkg = p.pkg,
            versionName = null,
            versionCode = p.versionCode,
            lastUpdate = p.lastUpdateMillis?.let { Instant.ofEpochMilli(it).atZone(zone).format(updateFormat) },
            targetSdk = null,
            debuggable = null,
            system = system,
        )
    }.sortedWith(appOrder)
}
