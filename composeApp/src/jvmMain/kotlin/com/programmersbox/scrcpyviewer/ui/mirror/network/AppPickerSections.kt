package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.capture.InstalledPackage

/** The Network app picker's groups, in the order it shows them. */
enum class PickerGroup(val title: String) {
    Debug("Debug builds"),

    /** Launchable user apps. */
    Apps("Apps"),

    /** Launchable system apps. */
    System("System apps"),

    /** Installed packages the Apps tab doesn't list: services, providers, overlays, the `android` package. */
    Background("Background and system services"),
}

data class PickerSection(val group: PickerGroup, val apps: List<DeviceApp>)

/**
 * The picker's non-empty sections: [launchable] (the Apps tab's list, with labels and flags) plus every other
 * [installed] package under [PickerGroup.Background], labelled by its package name. The companion is never listed.
 * [query] (trimmed, any case) keeps apps whose label or package contains it. Each section is sorted by label.
 *
 * Before the Apps tab has listed its apps ([launchable] null), launchability is unknown: user packages go under
 * [PickerGroup.Apps] and system ones under [PickerGroup.System]. Without [installed], only [launchable] shows.
 */
internal fun pickerSections(launchable: List<DeviceApp>?, installed: List<InstalledPackage>?, query: String): List<PickerSection> {
    val known = launchable.orEmpty().associateBy { it.packageName }
    val entries = buildList {
        launchable.orEmpty().forEach { app ->
            val group = when {
                app.debuggable -> PickerGroup.Debug
                app.system -> PickerGroup.System
                else -> PickerGroup.Apps
            }
            add(group to app)
        }
        installed.orEmpty().filter { it.name !in known }.forEach { p ->
            val group = when {
                launchable != null -> PickerGroup.Background
                p.system -> PickerGroup.System
                else -> PickerGroup.Apps
            }
            add(group to DeviceApp(p.name, p.name, p.system, null, null))
        }
    }
    val q = query.trim()
    val order = compareBy(String.CASE_INSENSITIVE_ORDER) { a: DeviceApp -> a.label }.thenBy { it.packageName }
    return entries
        .filter { (_, a) -> a.packageName != COMPANION_PACKAGE }
        .filter { (_, a) -> q.isEmpty() || a.label.contains(q, ignoreCase = true) || a.packageName.contains(q, ignoreCase = true) }
        .groupBy({ it.first }, { it.second })
        .toSortedMap()
        .map { (group, apps) -> PickerSection(group, apps.distinctBy { it.packageName }.sortedWith(order)) }
}
