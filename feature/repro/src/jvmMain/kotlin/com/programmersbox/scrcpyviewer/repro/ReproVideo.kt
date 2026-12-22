package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.media.Recorder
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import java.nio.file.Path

/** How long a repro's video may take to write. */
private const val WRITE_TIMEOUT_MS = 30_000L

/**
 * Writes [video] (and [audio], when kept) to the mp4 [out] by stream copy through [Recorder]: the config packets
 * first, then the packets in arrival order, audio interleaved by time. True only when the file was saved.
 */
fun writeReproVideo(video: KeptStream, meta: VideoCodecMeta?, audio: KeptStream?, audioCodec: Int?, out: Path): Boolean {
    if (meta == null || video.packets.isEmpty()) return false
    val keptAudio = audio?.takeIf { audioCodec != null && it.packets.isNotEmpty() }
    // MP4 can't hold every audio codec (raw PCM): then the video goes without its sound rather than not at all.
    val (recorder, withAudio) = try {
        Recorder(out, "mp4", meta, if (keptAudio != null) audioCodec else null, orientation = 0) to keptAudio
    } catch (_: IllegalArgumentException) {
        if (keptAudio == null) return false
        try {
            Recorder(out, "mp4", meta, null, orientation = 0) to null
        } catch (_: IllegalArgumentException) {
            return false
        }
    }
    var timedOut = false
    try {
        video.config?.let(recorder::onVideo)
        withAudio?.config?.let(recorder::onAudio)
        val v = video.packets
        val a = withAudio?.packets.orEmpty()
        var i = 0
        var j = 0
        while (i < v.size || j < a.size) {
            if (j >= a.size || (i < v.size && v[i].atMs <= a[j].atMs)) recorder.onVideo(v[i++].packet)
            else recorder.onAudio(a[j++].packet)
        }
        recorder.stop()
        if (!recorder.join(WRITE_TIMEOUT_MS)) {
            timedOut = true
            return false
        }
        return recorder.result is RecordResult.Saved
    } finally {
        // close() joins the thread without a limit: after a timeout the thread is stuck, so only ask it to stop.
        if (timedOut) recorder.stop() else recorder.close()
    }
}
