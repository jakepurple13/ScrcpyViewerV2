package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class ReproWriterTest {
    private val dir = Files.createTempDirectory("repro-writer")
    private val fakeVideo: (KeptStream, VideoCodecMeta?, KeptStream?, Int?, Path) -> Boolean = { _, _, _, _, out -> out.writeText("mp4"); true }

    private fun stream(start: Long, end: Long) = KeptStream(
        MediaPacket(0, true, false, byteArrayOf(1)),
        listOf(KeptPacket(MediaPacket(0, false, true, ByteArray(10)), start), KeptPacket(MediaPacket(0, false, false, ByteArray(10)), end)),
        start, end,
    )

    private fun parts(snapshot: ReproSnapshot, skipped: Map<ReproPart, String> = emptyMap(), full: Boolean = true) = ReproParts(
        snapshot = snapshot, note = "It froze",
        logcat = LogcatPart("1.000 log", 1_000).takeIf { full }, har = "{}".takeIf { full },
        screenshotPng = byteArrayOf(9), deviceJson = "{}".takeIf { full }, layoutXml = "<x/>".takeIf { full },
        phoneOffsetMs = 40, hideTypedText = true, skipped = skipped, appVersion = "1.0",
    )

    private fun manifest(file: Path): ReproManifest = ZipFile(file.toFile()).use { z ->
        Json.decodeFromString(ReproManifest.serializer(), z.getInputStream(z.getEntry("manifest.json")).readBytes().decodeToString())
    }

    private fun entries(file: Path) = ZipFile(file.toFile()).use { z -> z.entries().toList().map { it.name }.toSet() }

    @Test
    fun writesEveryPresentPart() {
        val snap = ReproSnapshot(
            "S", stream(1_000, 50_000), null, VideoCodecMeta(1, 1080, 2400), null,
            listOf(KeptMessage(ControlMessage.BackOrScreenOn(0), 60_000)), 61_000,
        )
        val file = ReproWriter.write(dir.resolve("r.vwrrepro"), parts(snap), fakeVideo)
        assertEquals(
            setOf("manifest.json", "video.mp4", "steps.json", "logcat.txt", "network.har", "screenshot.png", "device.json", "layout.xml"),
            entries(file),
        )
        val m = manifest(file)
        assertEquals(setOf("Video", "Steps", "Logcat", "Network", "Screenshot", "Device", "Layout"), m.sources.toSet())
        assertEquals(1_000, m.startMs)
        assertEquals(60_000, m.endMs)
        assertEquals(61_000, m.savedAtMs)
        assertEquals("It froze", m.note)
        assertEquals(40, m.phoneOffsetMs)
        assertEquals(1_000, m.logcatFromMs)
        assertEquals(listOf("video.mp4"), m.segments)
    }

    @Test
    fun nothingKept() {
        val snap = ReproSnapshot("S", null, null, null, null, emptyList(), 5_000)
        val file = ReproWriter.write(dir.resolve("n.vwrrepro"), parts(snap, full = false), fakeVideo)
        assertEquals(setOf("manifest.json", "screenshot.png"), entries(file))
        val m = manifest(file)
        assertEquals(5_000, m.startMs)
        assertEquals(5_000, m.endMs)
    }

    @Test
    fun skippedIsNamed() {
        val snap = ReproSnapshot("S", null, null, null, null, emptyList(), 5_000)
        val file = ReproWriter.write(dir.resolve("s.vwrrepro"), parts(snap, mapOf(ReproPart.Layout to "The phone didn't answer in 10 s"), full = false), fakeVideo)
        assertEquals(mapOf("Layout" to "The phone didn't answer in 10 s"), manifest(file).skipped)
    }

    @Test
    fun noTempLeftBehind() {
        val out = Files.createTempDirectory("repro-tmp")
        val snap = ReproSnapshot("S", stream(0, 10), null, VideoCodecMeta(1, 10, 10), null, emptyList(), 20)
        val file = ReproWriter.write(out.resolve("t.vwrrepro"), parts(snap), fakeVideo)
        assertEquals(listOf(file), out.listDirectoryEntries())
    }

    @Test
    fun detailedAnswersWhatWentIn() {
        val snap = ReproSnapshot("S", stream(1_000, 50_000), null, VideoCodecMeta(1, 1080, 2400), null, emptyList(), 61_000)
        val failing: (KeptStream, VideoCodecMeta?, KeptStream?, Int?, Path) -> Boolean = { _, _, _, _, _ -> false }
        val w = ReproWriter.writeDetailed(dir.resolve("d.vwrrepro"), parts(snap, mapOf(ReproPart.Layout to "no answer"), full = false), failing)
        assertEquals(setOf(ReproPart.Screenshot), w.sources)
        assertEquals(mapOf(ReproPart.Layout to "no answer", ReproPart.Video to "The video couldn't be written"), w.skipped)
        assertEquals(setOf("Screenshot"), manifest(w.file).sources.toSet())
    }
}
