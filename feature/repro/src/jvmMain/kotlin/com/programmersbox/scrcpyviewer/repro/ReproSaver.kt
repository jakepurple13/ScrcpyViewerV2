package com.programmersbox.scrcpyviewer.repro

import androidx.compose.ui.graphics.ImageBitmap
import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.deleteIfExists
import kotlin.io.path.outputStream

/** How far before the window the log reaches. */
private const val LOG_REACH_MS = 5 * 60_000L

/**
 * Saves repros into [dir] (Downloads/Scrcpy Vwr): reads what was ticked from the phone, then writes the file with
 * [ReproWriter]. A ticked bug report is added later with [addBugReport], once it finishes.
 */
class ReproSaver(
    private val reads: ReproReads,
    private val dir: Path,
    private val video: ReproVideoWriter = ::writeReproVideo,
    private val appVersion: String = APP_VERSION,
    private val now: () -> LocalDateTime = LocalDateTime::now,
    private val onSaved: (Path) -> Unit = {},
) {
    /**
     * Writes the repro of [snapshot] with the [ticked] parts. [exchanges] are the phone's captured requests (null
     * when the Network tab isn't capturing); [screenshot] is the mirror's latest frame.
     */
    suspend fun save(
        serial: String,
        model: String,
        snapshot: ReproSnapshot,
        ticked: Set<ReproPart>,
        note: String?,
        settings: ReproSettings,
        exchanges: List<Exchange>?,
        screenshot: ImageBitmap?,
    ): Path = saveDetailed(serial, model, snapshot, ticked, note, settings, exchanges, screenshot).file

    /** [save], answering what went in, what was left out and why, and the file's size. */
    suspend fun saveDetailed(
        serial: String,
        model: String,
        snapshot: ReproSnapshot,
        ticked: Set<ReproPart>,
        note: String?,
        settings: ReproSettings,
        exchanges: List<Exchange>?,
        screenshot: ImageBitmap?,
    ): com.programmersbox.scrcpyviewer.repro.auto.SavedRepro = withContext(Dispatchers.IO) {
        val skipped = mutableMapOf<ReproPart, String>()
        val kept = keptOnly(snapshot, ticked)
        // The window is what the keeper held, whatever is ticked: the log and requests cover it even without the video.
        val start = listOfNotNull(snapshot.previous?.video?.startMs, snapshot.video?.startMs, snapshot.audio?.startMs, snapshot.steps.firstOrNull()?.atMs).minOrNull()
            ?: (snapshot.takenAtMs - settings.window.seconds * 1_000L)
        val end = snapshot.takenAtMs
        val offset = if (ReproPart.Logcat in ticked) reads.read(ReproPart.Logcat, skipped) { reads.phoneOffsetMs(serial) } else null
        val logcat = if (ReproPart.Logcat in ticked && ReproPart.Logcat !in skipped) {
            reads.read(ReproPart.Logcat, skipped, reads.logcatTimeoutMs) { reads.logcat(serial, start - LOG_REACH_MS, end, offset ?: 0) }
        } else null
        // With nothing kept the window is only the save moment: requests reach back as far as the log does.
        val harFrom = if (start < end) start else end - LOG_REACH_MS
        val har = if (ReproPart.Network in ticked) exchanges?.let { reads.har(it, harFrom, end, appVersion) } else null
        val png = if (ReproPart.Screenshot in ticked) reads.screenshotPng(screenshot) else null
        val device = if (ReproPart.Device in ticked) reads.read(ReproPart.Device, skipped) { reads.device(serial) } else null
        val layout = if (ReproPart.Layout in ticked) reads.read(ReproPart.Layout, skipped) { reads.layout(serial) } else null
        // A ticked read that came back empty (not a timeout or error, which are named already) is named in the file too.
        for ((p, got) in listOf(ReproPart.Logcat to logcat, ReproPart.Network to har, ReproPart.Screenshot to png, ReproPart.Device to device, ReproPart.Layout to layout)) {
            if (p in ticked && got == null && p !in skipped) skipped[p] = whyLeftOut(p)
        }
        Files.createDirectories(dir)
        val parts = ReproParts(
            kept, note, logcat, har, png, device, layout, offset, settings.hideTypedText, skipped, appVersion, model = model,
        )
        val file = claimReproFile(dir, model, now())
        val written = try {
            ReproWriter.writeDetailed(file, parts, video).also { onSaved(it.file) }
        } finally {
            releaseReproFile(file)
        }
        // What is reported is what the file holds; a ticked part that never made it in is named with a reason.
        val left = written.skipped.toMutableMap()
        for (p in ticked - ReproPart.BugReport - written.sources - left.keys) left[p] = whyLeftOut(p)
        com.programmersbox.scrcpyviewer.repro.auto.SavedRepro(
            written.file, written.sources, left, runCatching { Files.size(written.file) }.getOrDefault(0),
        )
    }

    private fun whyLeftOut(part: ReproPart) = when (part) {
        ReproPart.Video -> "No video was kept"
        ReproPart.Steps -> "No taps or keys in the window"
        ReproPart.Logcat -> "The log couldn't be read"
        ReproPart.Network -> "No requests were captured (the Network tab isn't capturing, or nothing in the window)"
        ReproPart.Screenshot -> "There was no frame to capture"
        ReproPart.Device -> "The device info couldn't be read"
        ReproPart.Layout -> "The screen layout couldn't be read"
        ReproPart.BugReport -> "A bug report is added separately"
    }

    /** Adds [report] to [file] as `bugreport.zip`, rewriting the zip through a temporary file. */
    suspend fun addBugReport(file: Path, report: Path): Unit = withContext(Dispatchers.IO) {
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        try {
            ZipFile(file.toFile()).use { src ->
                ZipOutputStream(tmp.outputStream()).use { out ->
                    for (e in src.entries()) {
                        if (e.name == "bugreport.zip") continue
                        out.putNextEntry(ZipEntry(e.name))
                        src.getInputStream(e).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                    out.putNextEntry(ZipEntry("bugreport.zip"))
                    Files.copy(report, out)
                    out.closeEntry()
                }
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.deleteIfExists()
        }
    }

    /** The keeper's minute with the unticked parts left out. */
    private fun keptOnly(s: ReproSnapshot, ticked: Set<ReproPart>): ReproSnapshot {
        val video = ReproPart.Video in ticked
        return ReproSnapshot(
            s.serial, s.video.takeIf { video }, s.audio.takeIf { video }, s.videoMeta, s.audioCodec,
            if (ReproPart.Steps in ticked) s.steps else emptyList(), s.takenAtMs, s.previous.takeIf { video },
        )
    }
}
