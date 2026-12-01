package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile

/** One partial wake lock; [name] is the full name as the report gives it. */
data class WakeLock(val app: String, val name: String, val heldMillis: Long)

data class AlarmWakeups(val app: String, val wakeups: Int)

data class KeptAwakeData(
    val sinceUnplugMillis: Long?,
    val wakeLocks: List<WakeLock>,
    val alarms: List<AlarmWakeups>,
)

private val durationPart = Regex("(\\d+)(ms|d|h|m|s)")
private val timeOnBattery = Regex("^\\s*Time on battery:\\s*(.+?)\\s*\\(")
private val wakeLockLine = Regex("^\\s*Wake lock (\\S+) (.+?): ((?:\\d+(?:ms|d|h|m|s) ?)+) \\(\\d+ times\\)")
private val alarmLine = Regex("^\\s*(\\S+) \\+.*? running, (\\d+) wakeups:")
private val userPrefix = Regex("^u\\d+[a-z]?\\d*:")

/** Parses `1h 23m 45s 678ms` (spaces optional) to milliseconds; null if [text] holds no unit. */
internal fun parseDurationMillis(text: String): Long? {
    var total = 0L
    var found = false
    for (m in durationPart.findAll(text)) {
        val n = m.groupValues[1].toLongOrNull() ?: continue
        total += n * when (m.groupValues[2]) {
            "d" -> 86_400_000L
            "h" -> 3_600_000L
            "m" -> 60_000L
            "s" -> 1_000L
            else -> 1L
        }
        found = true
    }
    return if (found) total else null
}

/**
 * Wake locks (their uids named by [names]) and time on battery from `dumpsys batterystats`, alarm wakeups from
 * `dumpsys alarm`.
 * Null when the report has neither section.
 */
fun readKeptAwake(file: BugReportFile, names: UidNames = UidNames.Empty): KeptAwakeData? {
    val stats = file.dumpsys("batterystats")
    val alarm = file.dumpsys("alarm")
    if (stats == null && alarm == null) return null

    var since: Long? = null
    val locks = mutableListOf<WakeLock>()
    if (stats != null) file.useLines(stats) { lines ->
        var inLocks = false
        for (line in lines) {
            if (since == null) timeOnBattery.find(line)?.let { since = parseDurationMillis(it.groupValues[1]) }
            when {
                line.trim().startsWith("All partial wake locks") -> inLocks = true
                !inLocks -> {}
                line.isBlank() -> inLocks = false
                else -> wakeLockLine.find(line)?.let {
                    val held = parseDurationMillis(it.groupValues[3]) ?: return@let
                    locks += WakeLock(names.name(it.groupValues[1]), it.groupValues[2], held)
                }
            }
        }
    }

    val alarms = mutableListOf<AlarmWakeups>()
    if (alarm != null) file.useLines(alarm) { lines ->
        for (line in lines) {
            val m = alarmLine.find(line) ?: continue
            val count = m.groupValues[2].toIntOrNull() ?: continue
            if (count > 0) alarms += AlarmWakeups(m.groupValues[1].replace(userPrefix, ""), count)
        }
    }
    return KeptAwakeData(
        since,
        locks.sortedByDescending { it.heldMillis },
        alarms.sortedByDescending { it.wakeups },
    )
}
