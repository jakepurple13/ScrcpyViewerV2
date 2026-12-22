package com.programmersbox.scrcpyviewer.repro.open

import com.programmersbox.scrcpyviewer.capture.harJson
import com.programmersbox.scrcpyviewer.repro.KeptMessage
import com.programmersbox.scrcpyviewer.repro.KeptPacket
import com.programmersbox.scrcpyviewer.repro.KeptStream
import com.programmersbox.scrcpyviewer.repro.ReproParts
import com.programmersbox.scrcpyviewer.repro.ReproSnapshot
import com.programmersbox.scrcpyviewer.repro.ReproWriter
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.InputSender
import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import com.programmersbox.scrcpyviewer.ui.mirror.network.exchange
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.outputStream
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OpenedReproTest {
    private val dir = Files.createTempDirectory("repro-open")

    private fun write(): Path {
        val video = KeptStream(MediaPacket(0, true, false, byteArrayOf(1)), listOf(KeptPacket(MediaPacket(0, false, true, ByteArray(10)), 1_000_500)), 1_000_500, 1_000_500)
        val steps = listOf(
            KeptMessage(ControlMessage.BackOrScreenOn(0), 1_000_600),
            KeptMessage(ControlMessage.BackOrScreenOn(0), 1_000_900, InputSender.Agent("Claude")),
        )
        val snap = ReproSnapshot("SER1", video, null, VideoCodecMeta(1, 10, 10), null, steps, 1_001_000)
        val har = harJson(
            listOf(exchange(2, 1, status = 404).copy(startedAt = 1_000_800), exchange(1, 1).copy(startedAt = 1_000_700)), "1.0",
        )
        val layout = """<?xml version="1.0"?><hierarchy rotation="0"><node class="android.widget.FrameLayout" bounds="[0,0][1080,2400]"><node class="android.widget.Button" text="Pay" resource-id="app:id/pay" bounds="[0,0][10,10]"/></node></hierarchy>"""
        val parts = ReproParts(
            snap, "it broke", null, har, null, """{"serial":"SER1","model":"Pixel 8"}""", layout, 0, true, emptyMap(), "1.0",
            model = "Pixel 8",
        )
        return ReproWriter.write(dir.resolve("r.vwrrepro"), parts) { _, _, _, _, out -> out.writeText("mp4"); true }
    }

    @Test
    fun readsWhatTheWriterWrote() = runBlocking {
        val opened = assertIs<ReproOpenResult.Opened>(openRepro(write(), dir.resolve("work"))).repro
        assertEquals("SER1", opened.manifest.serial)
        assertEquals("Pixel 8", opened.manifest.model)
        assertEquals(opened.manifest.segments.size, opened.manifest.segmentStartsMs.size)
        assertEquals(listOf(1_000_500L), opened.videos.map { it.startMs })
        assertEquals(listOf(1_000_700L, 1_000_800L), opened.requests.map { it.atMs })
        assertEquals(listOf("you", "Claude"), opened.steps.map { it.by })
        assertEquals("Pixel 8", opened.device["model"])
        assertEquals(2, opened.layout.size)
        assertEquals("Pay", opened.layout[1].text)
        assertEquals(1, opened.layout[1].depth)
        assertEquals(2, opened.macroSteps.size)
    }

    @Test
    fun epochLinesMoveToTheComputerClock() {
        assertEquals(
            "01-01 00:16:40.000  1 2 E Tag: boom",
            epochLogToThreadtime("1000.250  1 2 E Tag: boom", 250, ZoneOffset.UTC),
        )
        assertEquals("--------- beginning of main", epochLogToThreadtime("--------- beginning of main", 0, ZoneOffset.UTC))
    }

    @Test
    fun failedRequestsAreMarked() {
        val har = harJson(listOf(exchange(1, 1, status = 200), exchange(2, 1, status = 404), exchange(3, 1, status = null)), "1.0")
        assertEquals(listOf(false, true, true), readHar(har).map { it.failed })
    }

    private fun zip(name: String, entries: Map<String, String>): Path {
        val file = dir.resolve(name)
        ZipOutputStream(file.outputStream()).use { z ->
            entries.forEach { (n, text) ->
                z.putNextEntry(ZipEntry(n)); z.write(text.encodeToByteArray()); z.closeEntry()
            }
        }
        return file
    }

    @Test
    fun newerVersionOpensWithWhatItKnows() = runBlocking {
        val file = zip(
            "new.vwrrepro",
            mapOf(
                "manifest.json" to """{"version":2,"appVersion":"9.0","savedAtMs":5,"startMs":1,"endMs":5,"future":true}""",
                "perf2.bin" to "x",
            ),
        )
        val opened = assertIs<ReproOpenResult.Opened>(openRepro(file, dir.resolve("work2"))).repro
        assertTrue(opened.skippedOnOpen.any { "perf2.bin" in it }, opened.skippedOnOpen.toString())
        assertTrue(opened.skippedOnOpen.any { "newer" in it }, opened.skippedOnOpen.toString())
    }

    @Test
    fun notAReproSaysSo() = runBlocking {
        val text = dir.resolve("plain.vwrrepro").also { it.writeText("hello") }
        assertEquals(ReproOpenResult.NotARepro("This isn't a repro file"), openRepro(text, dir.resolve("w3")))
        val noManifest = zip("nomanifest.vwrrepro", mapOf("steps.json" to "{}"))
        assertEquals(ReproOpenResult.NotARepro("This isn't a repro file"), openRepro(noManifest, dir.resolve("w4")))
    }

    /** A zip of [entries] with a manifest naming [segments]. */
    private fun crafted(segments: List<String>, entries: Map<String, ByteArray>): Path {
        val f = dir.resolve("crafted.vwrrepro")
        ZipOutputStream(f.outputStream()).use { z ->
            val manifest = """{"version":1,"appVersion":"1.0","savedAtMs":1,"startMs":0,"endMs":1000,"segments":[${segments.joinToString(",") { kotlinx.serialization.json.JsonPrimitive(it).toString() }}]}"""
            z.putNextEntry(ZipEntry("manifest.json")); z.write(manifest.encodeToByteArray()); z.closeEntry()
            entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
        return f
    }

    @Test
    fun segmentNamesCannotLeaveTheWorkFolder() = runBlocking {
        val work = dir.resolve("deep/a/work")
        val abs = dir.resolve("abs.mp4").toAbsolutePath().toString()
        val f = crafted(
            listOf("../../evil.mp4", abs, "video.mp4"),
            mapOf("../../evil.mp4" to byteArrayOf(1), abs to byteArrayOf(2), "video.mp4" to byteArrayOf(3)),
        )
        val opened = assertIs<ReproOpenResult.Opened>(openRepro(f, work)).repro
        assertTrue(Files.notExists(dir.resolve("deep/evil.mp4")), "wrote outside the work folder")
        assertTrue(Files.notExists(dir.resolve("abs.mp4")), "wrote to an absolute path")
        assertEquals(1, opened.videos.size)
        assertTrue(opened.videos.all { it.path.normalize().startsWith(work.normalize()) })
    }

    @Test
    fun tooLargeATextPartIsLeftOut() = runBlocking {
        val f = crafted(emptyList(), mapOf("logcat.txt" to ByteArray(2_000) { 'a'.code.toByte() }))
        val opened = assertIs<ReproOpenResult.Opened>(openRepro(f, dir.resolve("work2"), maxTextBytes = 1_000)).repro
        assertEquals(null, opened.logFile)
        assertTrue("logcat.txt (too large)" in opened.skippedOnOpen, opened.skippedOnOpen.toString())
    }

    @Test
    fun aBugReportInsideIsNoted() = runBlocking {
        val manifest = """{"version":1,"appVersion":"1.0","savedAtMs":5,"startMs":1,"endMs":5}"""
        val with = zip("with.vwrrepro", mapOf("manifest.json" to manifest, "bugreport.zip" to "PK"))
        val without = zip("without.vwrrepro", mapOf("manifest.json" to manifest))
        assertTrue(assertIs<ReproOpenResult.Opened>(openRepro(with, dir.resolve("w1"))).repro.hasBugReport)
        assertTrue(!assertIs<ReproOpenResult.Opened>(openRepro(without, dir.resolve("w2"))).repro.hasBugReport)
    }
}
