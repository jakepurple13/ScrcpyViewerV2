package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.media.loadH264Sample
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import com.programmersbox.scrcpyviewer.scrcpy.StreamProtocol
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.fileSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReproVideoTest {
    private val dir = Files.createTempDirectory("repro-video")
    private val meta = VideoCodecMeta(StreamProtocol.CODEC_H264, 320, 240)

    private fun kept(startMs: Long): KeptStream {
        val s = loadH264Sample()
        val packets = s.frames.mapIndexed { n, f -> KeptPacket(MediaPacket(n * 100_000L, false, n == 0, f), startMs + n * 100) }
        return KeptStream(MediaPacket(0, true, false, s.config), packets, startMs, startMs + (s.frames.size - 1) * 100)
    }

    /**
     * The width in the mp4's `avc1` sample entry (the last `avc1` before `avcC`: the first is the `ftyp` brand),
     * 24 bytes after its type, two bytes big-endian.
     */
    private fun width(file: Path): Int {
        val b = Files.readAllBytes(file)
        fun at(tag: String, i: Int) = tag.indices.all { b[i + it] == tag[it].code.toByte() }
        val avcC = (0..b.size - 4).first { at("avcC", it) }
        val at = (avcC downTo 0).first { at("avc1", it) }
        return ((b[at + 28].toInt() and 0xff) shl 8) or (b[at + 29].toInt() and 0xff)
    }

    @Test
    fun writesAPlayableMp4() {
        val out = dir.resolve("v.mp4")
        assertTrue(writeReproVideo(kept(0), meta, null, null, out))
        assertTrue(out.fileSize() > 1_000, "${out.fileSize()} bytes")
        assertEquals(320, width(out))
    }

    @Test
    fun rawAudioStillGivesTheVideo() {
        // MP4 cannot hold raw audio: the video is written without it rather than not at all.
        val out = dir.resolve("raw.mp4")
        val audio = KeptStream(null, listOf(KeptPacket(MediaPacket(0, false, true, ByteArray(64)), 0)), 0, 0)
        assertTrue(writeReproVideo(kept(0), meta, audio, StreamProtocol.CODEC_RAW, out))
        assertEquals(320, width(out))
    }

    @Test
    fun previousSegmentGetsItsOwnFile() {
        val snap = ReproSnapshot(
            "S", kept(10_000), null, meta, null, listOf(KeptMessage(ControlMessage.BackOrScreenOn(0), 10_200)), 11_000,
            previous = ReproSegment(kept(1_000), null, meta, null),
        )
        val parts = ReproParts(snap, null, null, null, null, null, null, null, true, emptyMap(), "1.0")
        val file = ReproWriter.write(dir.resolve("p.vwrrepro"), parts, ::writeReproVideo)
        ZipFile(file.toFile()).use { z ->
            val names = z.entries().toList().map { it.name }
            assertTrue("video-before.mp4" in names && "video.mp4" in names, names.toString())
            assertTrue(names.indexOf("video-before.mp4") < names.indexOf("video.mp4"))
        }
    }
}
