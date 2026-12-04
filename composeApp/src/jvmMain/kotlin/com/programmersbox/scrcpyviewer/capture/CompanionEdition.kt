package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.adb.ShellRunner

/** The companion's two builds (spec 3): one for phones and tablets, one for Wear OS watches. Same package and key. */
enum class CompanionEdition(val label: String) {
    PhoneTablet("Phone & tablet"),
    Wear("Wear OS"),
}

/** The Wear OS edition's versionName ends with this; the phone & tablet edition's has no suffix. */
internal const val WEAR_VERSION_SUFFIX = "-wear"

/** The edition a device should get: Wear OS when it reports the watch feature, else phone & tablet (spec 5.2). */
suspend fun detectEdition(runner: ShellRunner): CompanionEdition {
    val features = runCatching { runner.run("pm list features").output }.getOrDefault("")
    return if (features.lineSequence().any { it.trim() == "feature:android.hardware.type.watch" }) CompanionEdition.Wear
    else CompanionEdition.PhoneTablet
}
