package com.programmersbox.scrcpyviewer.repro.open

import com.programmersbox.scrcpyviewer.media.RecordingFrames
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path

/**
 * A repro video's frames for its window: the mp4's first [maxSeconds] (2 minutes: a repro keeps about one, but a file
 * from elsewhere may hold hours, and every frame stays in memory) decoded once by the bundled FFmpeg into
 * small JPEGs held in memory (about 30 KB each), so the playhead can land anywhere at once. The video plays without
 * sound. Frame `i` is at `i * 1000 / fps` ms from the mp4's start.
 */
class ReproFrames(
    private val input: Path,
    private val fps: Int = 15,
    private val width: Int = 480,
    val maxSeconds: Int = 120,
    private val decode: suspend (Path, Int, Int) -> List<ByteArray> = { p, f, w -> RecordingFrames().jpegFrames(p, f, w, maxSeconds) },
) {
    @Volatile
    private var frames: List<ByteArray> = emptyList()
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** The video's length as decoded, ms (0 until loaded). */
    val durationMs: Long get() = if (frames.isEmpty()) 0 else ((frames.size - 1) * 1000L + fps - 1) / fps // the last frame's time, rounded up

    /** True when the mp4 lasts longer than [maxSeconds], so frames past the cap are not held (set once loaded). */
    @Volatile
    var capped: Boolean = false
        private set

    /** Decodes the video; throws when FFmpeg can't read it. */
    suspend fun load() {
        val all = decode(input, fps, width)
        // The decoder stops at the cap itself, so a full-size list means the video may go on past it.
        capped = all.size >= maxSeconds * fps
        frames = if (all.size > maxSeconds * fps) all.subList(0, maxSeconds * fps).toList() else all
        _loaded.value = true
    }

    /** The last frame at or before [offsetMs] from the mp4's start; null before loading or with no frames. */
    fun frameAt(offsetMs: Long): ByteArray? {
        val f = frames
        if (f.isEmpty()) return null
        return f[(offsetMs.coerceAtLeast(0) * fps / 1000).toInt().coerceAtMost(f.size - 1)]
    }
}
