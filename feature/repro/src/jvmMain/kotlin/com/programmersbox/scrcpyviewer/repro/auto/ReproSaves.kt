package com.programmersbox.scrcpyviewer.repro.auto

import androidx.compose.ui.graphics.ImageBitmap
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.repro.ReproKeepers
import com.programmersbox.scrcpyviewer.repro.ReproPart
import com.programmersbox.scrcpyviewer.repro.ReproSaver
import com.programmersbox.scrcpyviewer.repro.ReproSnapshot
import com.programmersbox.scrcpyviewer.repro.ui.ReproSaveState
import com.programmersbox.scrcpyviewer.state.ReproSettings
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import kotlinx.coroutines.flow.StateFlow
import java.nio.file.Path

/** A saved repro: its file, the parts in it, the parts left out (and why), and its size. */
data class SavedRepro(val file: Path, val parts: Set<ReproPart>, val skipped: Map<ReproPart, String>, val bytes: Long)

/** Everything one save writes. */
data class ReproRequest(
    val serial: String,
    val model: String,
    val snapshot: ReproSnapshot,
    val ticked: Set<ReproPart>,
    val note: String?,
    val settings: ReproSettings,
    val exchanges: List<Exchange>?,
    val screenshot: ImageBitmap?,
)

/** Writes a [ReproRequest]; [ReproSaver.saveDetailed] in the app. */
fun interface ReproWrite {
    suspend fun write(request: ReproRequest): SavedRepro
}

/** [saver] as a [ReproWrite]. */
fun ReproSaver.asWrite(): ReproWrite = ReproWrite { r ->
    saveDetailed(r.serial, r.model, r.snapshot, r.ticked, r.note, r.settings, r.exchanges, r.screenshot)
}

/**
 * Saves a phone's repro without the save sheet (auto-save, the `save_repro` agent tool), from its mirror window's
 * keeper. The parts are the sheet's own default ticks, never a bug report (it takes minutes).
 */
class ReproSaves(
    private val keepers: ReproKeepers,
    private val settings: StateFlow<ReproSettings>,
    private val captures: CaptureRegistry?,
    private val write: ReproWrite,
) {
    /** Whether [serial] has a mirror window keeping its repro. */
    fun isOpen(serial: String): Boolean = keepers.keeper(serial) != null

    /**
     * Saves [serial]'s repro; null without a mirror window. [include] narrows the parts to those of it that are on
     * (null: every part that is on). [hideTypedText] overrides the setting (agents always hide typed text).
     */
    suspend fun save(serial: String, note: String?, include: Set<ReproPart>?, hideTypedText: Boolean? = null): SavedRepro? {
        val keeper = keepers.keeper(serial) ?: return null
        val controller = captures?.controllers?.value?.get(serial)
        val snapshot = keeper.snapshot()
        val base = settings.value
        val defaults = ReproSaveState(snapshot, base, networkCapturing = controller != null).ticked() - ReproPart.BugReport
        val ticked = if (include == null) defaults else defaults intersect include
        val exchanges = if (ReproPart.Network in ticked) controller?.snapshot()?.map { it.exchange } else null
        val shot = if (ReproPart.Screenshot in ticked) keeper.frame() else null
        val s = if (hideTypedText == null) base else base.copy(hideTypedText = hideTypedText)
        return write.write(ReproRequest(serial, keeper.model(), snapshot, ticked, note, s, exchanges, shot))
    }
}
