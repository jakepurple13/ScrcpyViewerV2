package com.programmersbox.scrcpyviewer.repro.open

import com.programmersbox.scrcpyviewer.media.loadH264Sample
import com.programmersbox.scrcpyviewer.repro.KeptPacket
import com.programmersbox.scrcpyviewer.repro.KeptStream
import com.programmersbox.scrcpyviewer.repro.writeReproVideo
import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import com.programmersbox.scrcpyviewer.scrcpy.StreamProtocol
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ReproFramesTest {
    @Test
    fun decodesTheSample() = runBlocking {
        val s = loadH264Sample()
        val packets = s.frames.mapIndexed { n, f -> KeptPacket(MediaPacket(n * 100_000L, false, n == 0, f), n * 100L) }
        val out = Files.createTempDirectory("repro-frames").resolve("v.mp4")
        assertTrue(writeReproVideo(KeptStream(MediaPacket(0, true, false, s.config), packets, 0, 0), VideoCodecMeta(StreamProtocol.CODEC_H264, 320, 240), null, null, out))
        val frames = ReproFrames(out)
        frames.load()
        assertTrue(frames.loaded.value)
        val first = assertNotNull(frames.frameAt(0))
        assertEquals(480, Image.makeFromEncoded(first).use { it.width })
        assertTrue(frames.durationMs > 0)
        assertContentEquals(frames.frameAt(frames.durationMs), frames.frameAt(frames.durationMs + 1_000))
    }

    @Test
    fun aVeryLongVideoIsCapped() = runBlocking {
        val seen = mutableListOf<Int>()
        // 10 s of frames asked at 10 fps with a 2 s cap: 20 frames are kept.
        val frames = ReproFrames(java.nio.file.Path.of("x.mp4"), fps = 10, maxSeconds = 2, decode = { _, _, _ -> seen += 1; List(100) { byteArrayOf(it.toByte()) } })
        frames.load()
        assertEquals(1_900, frames.durationMs)
        assertEquals(19, frames.frameAt(60_000)!![0].toInt())
    }

    @Test
    fun cappedSaysWhetherTheCapCutTheVideo() = runBlocking {
        val long = ReproFrames(java.nio.file.Path.of("x.mp4"), fps = 10, maxSeconds = 2, decode = { _, _, _ -> List(20) { byteArrayOf(0) } })
        long.load()
        assertTrue(long.capped)
        val short = ReproFrames(java.nio.file.Path.of("x.mp4"), fps = 10, maxSeconds = 2, decode = { _, _, _ -> List(5) { byteArrayOf(0) } })
        short.load()
        assertEquals(false, short.capped)
        assertEquals("2 min", shortenedLabel(120))
        assertEquals("90 s", shortenedLabel(90))
    }
}
