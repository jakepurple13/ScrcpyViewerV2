package com.programmersbox.scrcpyviewer.repro.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.repro.ReproPart
import com.programmersbox.scrcpyviewer.repro.ReproSnapshot
import com.programmersbox.scrcpyviewer.repro.reproStepsJson
import com.programmersbox.scrcpyviewer.state.KeepWindow
import com.programmersbox.scrcpyviewer.state.ReproSettings
import java.nio.file.Path

/** A source turned off in Settings › Repro; the row adds a "Turn on" link. */
const val OFF_IN_SETTINGS = "Off in Settings."

/** One source in the save sheet. [sizeBytes] is its size in this file, or null for a part read at save ([cost] then). */
data class SourceRow(
    val part: ReproPart,
    val label: String,
    val ticked: Boolean,
    val enabled: Boolean,
    val sizeBytes: Long?,
    val cost: String?,
    val reason: String?,
    val turnOn: Boolean = false,
)

/** Where a save is. */
sealed interface SavePhase {
    data object Editing : SavePhase
    data object Saving : SavePhase
    data class Saved(val file: Path) : SavePhase
    data class Failed(val message: String) : SavePhase
}

/**
 * The save sheet's state. [snapshot] is the keeper's minute, taken when the sheet opened, so it doesn't slide away
 * while the user decides. Unticking leaves a part out of this file only.
 */
class ReproSaveState(val snapshot: ReproSnapshot, val settings: ReproSettings, val networkCapturing: Boolean) {
    private val kept = settings.window != KeepWindow.Off
    private val ticks = mutableStateMapOf<ReproPart, Boolean>()

    var note by mutableStateOf("")
    var phase by mutableStateOf<SavePhase>(SavePhase.Editing)

    /** False while saving: Esc must not close the sheet over a save in progress. */
    val canDismiss: Boolean get() = phase != SavePhase.Saving

    /** "Adding the bug report… (1 to 3 min)", then its outcome; null when none was ticked. */
    var bugReportLine by mutableStateOf<String?>(null)

    private val videoBytes = listOfNotNull(snapshot.video, snapshot.audio, snapshot.previous?.video, snapshot.previous?.audio)
        .sumOf { s -> s.packets.sumOf { it.packet.data.size.toLong() } + (s.config?.data?.size ?: 0) }
    private val stepsBytes = reproStepsJson(snapshot.steps, "Repro", settings.hideTypedText)?.length?.toLong()

    private fun base(part: ReproPart): SourceRow = when (part) {
        ReproPart.Video -> when {
            !settings.video || !kept -> off(part, "Screen video")
            snapshot.video == null && snapshot.previous?.video == null -> SourceRow(part, "Screen video", false, false, null, null, "Nothing kept yet")
            else -> SourceRow(part, "Screen video", true, true, videoBytes, null, null)
        }
        ReproPart.Steps -> when {
            !settings.steps || !kept -> off(part, "Taps and keys")
            stepsBytes == null -> SourceRow(part, "Taps and keys", false, false, null, null, "No taps or keys yet")
            else -> SourceRow(part, "Taps and keys", true, true, stepsBytes, if (settings.hideTypedText) "Typed text left out" else null, null)
        }
        ReproPart.Logcat -> if (!settings.logcat) off(part, "Logcat") else on(part, "Logcat", "About 2 MB, read now")
        ReproPart.Network -> when {
            !settings.network -> off(part, "Network requests")
            !networkCapturing -> SourceRow(part, "Network requests", false, false, null, null, "The Network tab isn't capturing")
            else -> on(part, "Network requests", "The requests in the window")
        }
        ReproPart.Screenshot -> if (!settings.screenshot) off(part, "Screenshot") else on(part, "Screenshot", "Taken now")
        ReproPart.Device -> on(part, "Device info", "Model, Android version, the app on screen, serial")
        ReproPart.Layout -> if (!settings.layout) off(part, "Screen layout") else on(part, "Screen layout", "0.5 to 2 s, read now")
        ReproPart.BugReport -> if (!settings.bugReport) off(part, "Bug report") else on(part, "Bug report", "1 to 3 minutes, about 20 MB")
    }

    private fun off(part: ReproPart, label: String) = SourceRow(part, label, false, false, null, null, OFF_IN_SETTINGS, turnOn = true)
    private fun on(part: ReproPart, label: String, cost: String) = SourceRow(part, label, true, true, null, cost, null)

    val rows: List<SourceRow>
        get() = ReproPart.entries.map { p ->
            val row = base(p)
            if (!row.enabled) row else row.copy(ticked = ticks[p] ?: row.ticked)
        }

    fun toggle(part: ReproPart) {
        val row = rows.single { it.part == part }
        if (row.enabled) ticks[part] = !row.ticked
    }

    fun ticked(): Set<ReproPart> = rows.filter { it.ticked }.mapTo(mutableSetOf()) { it.part }

    /** The ticked parts' known sizes. */
    val totalBytes: Long get() = rows.filter { it.ticked }.sumOf { it.sizeBytes ?: 0 }
}
