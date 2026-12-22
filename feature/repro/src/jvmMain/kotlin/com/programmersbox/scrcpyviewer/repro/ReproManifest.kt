package com.programmersbox.scrcpyviewer.repro

import kotlinx.serialization.Serializable

/**
 * A repro file's `manifest.json`. Times are on the computer's clock, in ms. [segments] lists the video files in order
 * (`video-before.mp4` is the session before a Reconnect). [logcatFromMs] is when the log starts, which may be later
 * than asked when the phone's buffer held less.
 */
@Serializable
data class ReproManifest(
    val version: Int = REPRO_FORMAT_VERSION,
    val appVersion: String,
    val savedAtMs: Long,
    val startMs: Long,
    val endMs: Long,
    val phoneOffsetMs: Long? = null,
    val note: String? = null,
    val sources: List<String> = emptyList(),
    val skipped: Map<String, String> = emptyMap(),
    val logcatFromMs: Long? = null,
    val segments: List<String> = emptyList(),
)

const val REPRO_FORMAT_VERSION = 1
