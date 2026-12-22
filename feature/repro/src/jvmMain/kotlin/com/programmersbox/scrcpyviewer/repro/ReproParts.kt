package com.programmersbox.scrcpyviewer.repro

/** What a repro file can hold, as the save sheet ticks it and the manifest names it. */
enum class ReproPart { Video, Steps, Logcat, Network, Screenshot, Device, Layout, BugReport }

/** The phone's log for the window: [text] in `-v epoch` lines, starting at [fromMs] on the computer's clock. */
class LogcatPart(val text: String, val fromMs: Long)

/**
 * Everything one save writes. [snapshot] is the keeper's minute, taken when the sheet opened; the rest was read at
 * save (null: not ticked, or nothing there). [skipped] names the parts a read gave up on, with why.
 */
class ReproParts(
    val snapshot: ReproSnapshot,
    val note: String?,
    val logcat: LogcatPart?,
    val har: String?,
    val screenshotPng: ByteArray?,
    val deviceJson: String?,
    val layoutXml: String?,
    val phoneOffsetMs: Long?,
    val hideTypedText: Boolean,
    val skipped: Map<ReproPart, String>,
    val appVersion: String,
    /** The phone's title, as the window shows it. */
    val model: String? = null,
)
