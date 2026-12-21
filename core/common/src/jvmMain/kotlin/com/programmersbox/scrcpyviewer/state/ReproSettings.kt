package com.programmersbox.scrcpyviewer.state

import kotlinx.serialization.Serializable

/** How much a mirror window keeps for a repro: Off keeps nothing, so a repro holds only what is read at save. */
@Serializable
enum class KeepWindow(val seconds: Int, val label: String) {
    Off(0, "Off"),
    S30(30, "30 s"),
    S60(60, "60 s"),
    M2(120, "2 min"),
}

/**
 * Settings › Repro: what every mirror window keeps in memory ([window], [video], [steps]) and what a repro reads when
 * it is saved. Device info has no switch: every repro has it, and the save sheet can leave it out of one file.
 */
@Serializable
data class ReproSettings(
    val window: KeepWindow = KeepWindow.S60,
    val video: Boolean = true,
    val steps: Boolean = true,
    /** Typed text in the kept steps is left out of saved files. */
    val hideTypedText: Boolean = true,
    val logcat: Boolean = true,
    val network: Boolean = true,
    val screenshot: Boolean = true,
    val layout: Boolean = false,
    val bugReport: Boolean = false,
    /** Saves a repro on its own when an app crashes or stops responding. */
    val autoSaveOnCrash: Boolean = false,
)

fun ReproSettings.keepsVideo(): Boolean = window != KeepWindow.Off && video

fun ReproSettings.keepsSteps(): Boolean = window != KeepWindow.Off && steps

/** About 1 MB a second of video at 8 Mbps plus 16 KB of audio, and up to 64 KB of steps; 0 when nothing is kept. */
fun ReproSettings.memoryBytesPerPhone(): Long {
    if (window == KeepWindow.Off) return 0
    return window.seconds * (if (video) VIDEO_BYTES_PER_SECOND else 0L) + (if (steps) STEPS_BYTES else 0L)
}

/** Above this many bytes kept across the open windows, Settings › Repro warns. */
const val REPRO_WARN_BYTES = 500_000_000L

private const val VIDEO_BYTES_PER_SECOND = 1_000_000L + 16_000L
private const val STEPS_BYTES = 64_000L
