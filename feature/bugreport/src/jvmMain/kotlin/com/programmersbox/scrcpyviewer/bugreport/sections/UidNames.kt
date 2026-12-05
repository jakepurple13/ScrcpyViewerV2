package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

/**
 * Readable names for the raw uids a report prints: `u0a150` and `10150` become the app's package, `1000` "Android
 * system", `0` "root". A uid of another user gets " (user N)". Anything else stays as given.
 */
class UidNames(private val packages: Map<Int, String>) {
    fun name(raw: String): String {
        val uid = appUid.matchEntire(raw)?.let { m ->
            val user = m.groupValues[1].toIntOrNull() ?: return raw
            val app = m.groupValues[2].toIntOrNull() ?: return raw
            user * PER_USER + FIRST_APP + app
        } ?: raw.toIntOrNull() ?: return raw
        if (uid < 0) return raw
        val user = uid / PER_USER
        val appId = uid % PER_USER
        val known = systemNames[appId] ?: packages[appId] ?: return raw
        return if (user == 0) known else "$known (user $user)"
    }

    companion object {
        val Empty = UidNames(emptyMap())

        private const val PER_USER = 100_000
        private const val FIRST_APP = 10_000
        private val appUid = Regex("u(\\d+)a(\\d+)")

        // AOSP fixed uids (android_filesystem_config.h) a report shows most.
        private val systemNames = mapOf(
            0 to "root",
            1000 to "Android system",
            1001 to "Phone",
            1002 to "Bluetooth",
            1010 to "Wi-Fi",
            1013 to "Media",
            1021 to "GPS",
            1041 to "Audio",
            1047 to "Camera",
            1073 to "Network stack",
            2000 to "Shell (adb)",
        )
    }
}

private val packageHeader = Regex("^\\s{2}Package \\[([^\\]]+)]")
private val appIdLine = Regex("^\\s*(?:appId|userId)=(\\d+)")

/**
 * The report's app ids and their packages, from `dumpsys package` (`appId=` on Android 13+, `userId=` before) or,
 * when that is missing, the `pkg,` lines of `CHECKIN PACKAGE`. The first package seen keeps a shared app id.
 */
fun readUidNames(file: BugReportFile): UidNames {
    val packages = HashMap<Int, String>()
    file.dumpsys("package")?.let { section ->
        file.useLines(section) { lines ->
            var inPackages = false
            var cur: String? = null
            for (line in lines) {
                if (!inPackages) {
                    if (line.trim() == "Packages:") inPackages = true
                    continue
                }
                if (line.isNotBlank() && !line[0].isWhitespace()) break
                packageHeader.find(line)?.let { cur = it.groupValues[1] }
                val pkg = cur ?: continue
                appIdLine.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { packages.putIfAbsent(it, pkg) }
            }
        }
    }
    if (packages.isEmpty()) {
        for (p in readCheckinPackages(file).orEmpty()) packages.putIfAbsent(p.appId, p.pkg)
    }
    return UidNames(packages)
}
