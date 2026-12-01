package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

/** One permission an app asked for, and whether it was granted. */
data class AppPermission(val name: String, val granted: Boolean)

/** One app op of an app whose mode is not the default ([mode] as the report writes it: `ignore`, `allow`, …). */
data class AppOp(val op: String, val mode: String)

/**
 * Everything the report knows about [app], gathered from the other sections: its [crashes] (crashes, ANRs and native
 * crashes), process [exits] (newest first), Graphics' [jank], Memory's PSS ([pssKb]) and [memoryKills], Battery's
 * share ([batteryPercent]), Kept awake's [wakeLocks] and [alarms] wakeups, Network's [dataBytes], and from
 * `dumpsys package` and `dumpsys appops` its [permissions] (runtime first) and non-default [appOps]. A null or empty
 * value is one the report doesn't have for this app. Package-level data only: no account names or other user data.
 */
data class AppDetail(
    val app: AppInfo,
    val crashes: List<CrashEvent>,
    val exits: List<ProcessExit>,
    val jank: AppJank?,
    val pssKb: Long?,
    val memoryKills: Int,
    val batteryPercent: Double?,
    val wakeLocks: List<WakeLock>,
    val alarms: Int?,
    val dataBytes: Long?,
    val permissions: List<AppPermission>,
    val appOps: List<AppOp>,
) {
    /** True when no section has anything about this app (permissions and app ops aside). */
    val noActivity: Boolean
        get() = crashes.isEmpty() && exits.isEmpty() && jank == null && pssKb == null && memoryKills == 0 &&
            batteryPercent == null && wakeLocks.isEmpty() && alarms == null && dataBytes == null
}

/** True when [name] (a package or process) is [pkg] or one of its processes (`pkg:remote`). */
fun belongsTo(name: String, pkg: String): Boolean = name == pkg || name.startsWith("$pkg:")

/**
 * [app]'s page from data the other sections already parsed (a null section is one the report lacks). Names were
 * resolved through [UidNames] by those sections. Several processes of the app add up: PSS, battery, alarms and data;
 * jank is the matching process with the most frames.
 */
fun buildAppDetail(
    app: AppInfo,
    crashes: List<CrashEvent>,
    exits: List<ProcessExit>,
    graphics: GraphicsData?,
    memory: MemoryData?,
    battery: BatteryData?,
    keptAwake: KeptAwakeData?,
    network: NetworkData?,
    permissions: List<AppPermission>,
    appOps: List<AppOp>,
): AppDetail {
    val pkg = app.pkg
    fun mine(name: String) = belongsTo(name, pkg)
    val pss = memory?.top.orEmpty().filter { mine(it.process) }
    val use = battery?.use.orEmpty().filter { mine(it.name) }
    val alarms = keptAwake?.alarms.orEmpty().filter { mine(it.app) }
    val data = network?.dataUse.orEmpty().filter { mine(it.first) }
    return AppDetail(
        app = app,
        crashes = crashes.filter { mine(it.pkg) },
        exits = exits.filter { it.pkg == pkg || pkg in it.sharedWith || mine(it.process) }
            .sortedByDescending { it.atMillis ?: Long.MIN_VALUE },
        jank = graphics?.apps.orEmpty().filter { mine(it.pkg) }.maxByOrNull { it.frames },
        pssKb = pss.takeIf { it.isNotEmpty() }?.sumOf { it.pssKb },
        memoryKills = memory?.kills.orEmpty().count { mine(it.process) },
        batteryPercent = use.takeIf { it.isNotEmpty() }?.sumOf { it.percent },
        wakeLocks = keptAwake?.wakeLocks.orEmpty().filter { mine(it.app) },
        alarms = alarms.takeIf { it.isNotEmpty() }?.sumOf { it.wakeups },
        dataBytes = data.takeIf { it.isNotEmpty() }?.sumOf { it.second },
        permissions = permissions,
        appOps = appOps,
    )
}

private val packageBlock = Regex("^ {2}Package \\[([^\\]]+)]")
private val permissionLine = Regex("^\\s+([\\w.]+): granted=(true|false)")

/**
 * [pkg]'s permissions from the `Packages:` part of one `dumpsys package` block ([lines]): runtime permissions first,
 * then install permissions, each named once (the first user's grant wins). Null when the block doesn't list [pkg].
 */
internal fun parseAppPermissions(lines: Sequence<String>, pkg: String): List<AppPermission>? {
    val runtime = LinkedHashMap<String, Boolean>()
    val install = LinkedHashMap<String, Boolean>()
    var inPackages = false
    var mine = false
    var found = false
    var inRuntime = false
    for (line in lines) {
        if (!inPackages) {
            if (line.trim() == "Packages:") inPackages = true
            continue
        }
        if (line.isNotBlank() && !line[0].isWhitespace()) break
        val header = packageBlock.find(line)
        if (header != null) {
            mine = header.groupValues[1] == pkg
            if (mine) found = true
            inRuntime = false
            continue
        }
        if (!mine) continue
        val t = line.trim()
        if (t.endsWith("permissions:")) {
            inRuntime = t == "runtime permissions:"
            continue
        }
        // Only grant lines are read: requested and declared permissions have no `granted=`.
        val m = permissionLine.find(line) ?: continue
        (if (inRuntime) runtime else install).putIfAbsent(m.groupValues[1], m.groupValues[2] == "true")
    }
    if (!found) return null
    val out = runtime.map { (n, g) -> AppPermission(n, g) }.toMutableList()
    install.forEach { (n, g) -> if (n !in runtime) out += AppPermission(n, g) }
    return out
}

private val uidBlock = Regex("^\\s+Uid (\\S+):\\s*$")
private val opsPackage = Regex("^\\s+Package (\\S+):\\s*$")

// `RUN_IN_BACKGROUND: mode=ignore; time=…` (older, and uid-level) or `READ_CONTACTS (allow):` (Android 11+).
private val opLine = Regex("^\\s+([A-Z][A-Z0-9_]+)(?:: mode=(\\w+)| \\((\\w+)\\):)")

/**
 * [pkg]'s app ops from one `dumpsys appops` block ([lines]): the ops listed under `Package <pkg>:`, and those set for
 * its whole uid (listed under `Uid …:` before its packages), the uid's mode winning unless it only allows. Ops in their
 * default mode are left out. Null when the block doesn't list [pkg].
 */
internal fun parseAppOps(lines: Sequence<String>, pkg: String): List<AppOp>? {
    var inUids = false
    var uidOps = LinkedHashMap<String, String>()
    var packageSeen = false
    var mine = false
    var uid: Map<String, String>? = null
    val own = LinkedHashMap<String, String>()
    for (line in lines) {
        if (uidBlock.matches(line)) {
            // The next uid: the one holding [pkg] is done.
            if (uid != null) break
            inUids = true
            uidOps = LinkedHashMap()
            packageSeen = false
            mine = false
            continue
        }
        if (!inUids) continue
        if (line.isNotBlank() && !line[0].isWhitespace()) break
        val p = opsPackage.find(line)
        if (p != null) {
            packageSeen = true
            mine = p.groupValues[1] == pkg
            if (mine) uid = uidOps
            continue
        }
        val m = opLine.find(line) ?: continue
        val op = m.groupValues[1]
        val mode = m.groupValues[2].ifEmpty { m.groupValues[3] }
        when {
            !packageSeen -> uidOps.putIfAbsent(op, mode)
            mine -> own.putIfAbsent(op, mode)
        }
    }
    val uidModes = uid ?: return null
    val merged = LinkedHashMap(own)
    // A uid-level op in its default mode says nothing: it must not hide the package's own mode.
    for ((op, mode) in uidModes) if (mode != "default" && (op !in merged || mode != "allow")) merged[op] = mode
    return merged.filterValues { it != "default" }.map { (op, mode) -> AppOp(op, mode) }
}

/** [pkg]'s permissions from `dumpsys package`; of several blocks the last that lists [pkg] wins. Empty without any. */
fun readAppPermissions(file: BugReportFile, pkg: String): List<AppPermission> =
    file.dumpsysAll("package").map { s -> file.useLines(s) { parseAppPermissions(it, pkg) } }.lastOrNull { it != null }.orEmpty()

/** [pkg]'s non-default app ops from `dumpsys appops`; of several blocks the last that lists [pkg] wins. */
fun readAppOps(file: BugReportFile, pkg: String): List<AppOp> =
    file.dumpsysAll("appops").map { s -> file.useLines(s) { parseAppOps(it, pkg) } }.lastOrNull { it != null }.orEmpty()
