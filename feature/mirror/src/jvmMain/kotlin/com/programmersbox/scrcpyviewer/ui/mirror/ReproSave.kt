package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.graphics.ImageBitmap
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.repro.ReproPart
import com.programmersbox.scrcpyviewer.repro.ReproSaver
import com.programmersbox.scrcpyviewer.repro.ui.ReproSaveState
import com.programmersbox.scrcpyviewer.repro.ui.SavePhase
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * Saves [sheet]'s repro: the requests and the screenshot are taken now, the rest is read by [saver]. A ticked bug
 * report is started with [startBugReport] (false: it couldn't start). The sheet moves to Saved or Failed.
 */
internal suspend fun saveRepro(
    sheet: ReproSaveState,
    saver: ReproSaver,
    serial: String,
    model: String,
    captures: CaptureRegistry?,
    screenshot: () -> ImageBitmap?,
    startBugReport: () -> Boolean,
) {
    try {
        val ticked = sheet.ticked()
        val exchanges = if (ReproPart.Network in ticked) captures?.controllers?.value?.get(serial)?.snapshot()?.map { it.exchange } else null
        val shot = if (ReproPart.Screenshot in ticked) screenshot() else null
        val file = saver.save(serial, model, sheet.snapshot, ticked, sheet.note, sheet.settings, exchanges, shot)
        if (ReproPart.BugReport in ticked) {
            sheet.bugReportLine = if (startBugReport()) "Adding the bug report… (1 to 3 min)" else "The bug report couldn't start"
        }
        sheet.phase = SavePhase.Saved(file)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        sheet.phase = SavePhase.Failed(e.message ?: "Couldn't save the repro")
    }
}

/** Waits for [serial]'s bug report to finish and adds it to the saved repro. */
internal suspend fun awaitReproBugReport(sheet: ReproSaveState, saver: ReproSaver, serial: String, finished: Flow<BugReportJob>) {
    if (sheet.bugReportLine?.startsWith("Adding") != true) return
    val file = (sheet.phase as? SavePhase.Saved)?.file ?: return
    val job = finished.first { it.serial == serial }
    sheet.bugReportLine = when (val st = job.state) {
        is JobState.Done -> runCatching { saver.addBugReport(file, st.zip) }.fold({ "Bug report added" }, { "The bug report couldn't be added" })
        is JobState.Failed -> "The bug report failed: ${st.message}"
        else -> null
    }
}
