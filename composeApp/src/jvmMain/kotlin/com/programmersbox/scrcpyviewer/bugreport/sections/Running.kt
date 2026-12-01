package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.WindowDump
import com.programmersbox.scrcpyviewer.bugreport.readVisibleWindows

/**
 * What was on screen when the report was taken: the focused app and its [activity] (the resumed one when [resumed],
 * else the focused window's), its task, how many notifications were posted, and each visible window's view tree.
 */
data class RunningData(
    val focusedPackage: String?,
    val activity: String?,
    val taskId: Int?,
    val resumed: Boolean,
    val notifications: Int?,
    val windows: List<WindowDump>,
)

// `mResumedActivity: ActivityRecord{721ea7c u0 pkg/act t9}`, or Android 10+'s `topResumedActivity=ActivityRecord{…}`.
private val resumedLine =
    Regex("(?<![A-Za-z])(?:mResumedActivity|topResumedActivity|ResumedActivity)[:=]\\s*ActivityRecord\\{\\S+ u\\d+ ([^/\\s}]+)/([^\\s}]+)(?: t(-?\\d+))?")
private val focusLine = Regex("mCurrentFocus=Window\\{\\S+ u\\d+ ([^\\s}]+)}")

/**
 * The report's "What was running": the resumed activity from `dumpsys activity` (or `APP ACTIVITIES`), else the
 * focused window from `dumpsys window`; the `NotificationRecord(` lines of `dumpsys notification`; and every window
 * of `visible_windows.zip`, decoded. Null only when the report has none of these.
 */
fun readRunning(file: BugReportFile): RunningData? {
    val activitySection = file.dumpsys("activity") ?: file.section("APP ACTIVITIES")
    val windowSection = file.dumpsys("window")
    val notificationSection = file.dumpsys("notification")
    val windows = readVisibleWindows(file)
    if (activitySection == null && windowSection == null && notificationSection == null && windows.isEmpty()) return null

    val resumed = activitySection?.let { s ->
        file.useLines(s) { lines -> lines.firstNotNullOfOrNull { resumedLine.find(it) } }
    }
    val focus = if (resumed == null) {
        windowSection?.let { s -> file.useLines(s) { lines -> lines.firstNotNullOfOrNull { focusLine.find(it) } } }
    } else {
        null
    }
    val (pkg, activity) = when {
        resumed != null -> resumed.groupValues[1] to expand(resumed.groupValues[1], resumed.groupValues[2])
        focus != null -> focus.groupValues[1].split('/', limit = 2).let { p ->
            p[0] to p.getOrNull(1)?.let { expand(p[0], it) }
        }
        else -> null to null
    }
    val notifications = notificationSection?.let { s ->
        file.useLines(s) { lines -> lines.count { "NotificationRecord(" in it } }
    }
    return RunningData(
        focusedPackage = pkg,
        activity = activity,
        taskId = resumed?.groupValues?.get(3)?.toIntOrNull(),
        resumed = resumed != null,
        notifications = notifications,
        windows = windows,
    )
}

/** [name] as a full class name: Android's `.Main` short form is relative to [pkg]. */
private fun expand(pkg: String, name: String): String = if (name.startsWith(".")) pkg + name else name
