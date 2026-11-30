package com.programmersbox.scrcpyviewer.capture.protocol

/**
 * The companion APK's versionCode for an app version: `major * 1_000_000 + minor * 1_000 + patch`.
 * `companion/build.gradle.kts` and `composeApp/build.gradle.kts` repeat this formula (Gradle scripts cannot call it).
 */
fun companionVersionCode(appVersion: String): Int {
    val parts = appVersion.split('.').map {
        requireNotNull(it.toIntOrNull()) { "appVersion must be numeric major.minor.patch, got \"$appVersion\"" }
    }
    require(parts.size == 3) { "appVersion must be numeric major.minor.patch, got \"$appVersion\"" }
    return parts[0] * 1_000_000 + parts[1] * 1_000 + parts[2]
}
