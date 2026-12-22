package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.zip.ZipFile
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReproSaverTest {
    private val dir = Files.createTempDirectory("repro-saver")
    private val commands = mutableListOf<String>()
    private val reads = ReproReads({ _, cmd -> commands += cmd; if (cmd.startsWith("date")) "1001000" else "" }, { 1_001_000 })
    private val saver = ReproSaver(reads, dir, video = { _, _, _, _, out: Path -> out.writeText("mp4"); true }, appVersion = "1.0", now = { LocalDateTime.of(2026, 12, 21, 12, 30) })

    private val snap = ReproSnapshot(
        "S",
        KeptStream(MediaPacket(0, true, false, byteArrayOf(1)), listOf(KeptPacket(MediaPacket(0, false, true, ByteArray(10)), 1_000_500)), 1_000_500, 1_000_500),
        null, VideoCodecMeta(1, 10, 10), null, listOf(KeptMessage(ControlMessage.BackOrScreenOn(0), 1_000_600)), 1_001_000,
    )

    private fun names(file: Path) = ZipFile(file.toFile()).use { z -> z.entries().toList().map { it.name }.toSet() }

    @Test
    fun onlyTickedPartsAreWrittenOrRead() = runBlocking {
        val file = saver.save("S", "Pixel 8", snap, setOf(ReproPart.Steps), "note", ReproSettings(), exchanges = null, screenshot = null)
        assertEquals("repro-Pixel_8-1221-1230.vwrrepro", file.fileName.toString())
        assertEquals(setOf("manifest.json", "steps.json"), names(file))
        assertTrue(commands.none { it.startsWith("logcat") || it.contains("uiautomator") }, commands.toString())
    }

    @Test
    fun logcatReachesFiveMinutesBeforeTheWindow() = runBlocking {
        saver.save("S", "Pixel 8", snap, setOf(ReproPart.Logcat), null, ReproSettings(), exchanges = null, screenshot = null)
        // The window starts at 1 000 500; the log reaches 5 minutes before it, on a phone clock with no offset.
        assertTrue(commands.any { it.startsWith("logcat") && it.contains("-T 700.500") }, commands.toString())
    }

    @Test
    fun withNothingKeptNetworkStillReachesBack() = runBlocking {
        // Keep the last is Off: nothing kept, so the window is the save moment; requests still come from before it.
        val empty = ReproSnapshot("S", null, null, null, null, emptyList(), 1_001_000)
        val ex = listOf(com.programmersbox.scrcpyviewer.ui.mirror.network.exchange(1, 1000).copy(startedAt = 1_000_000))
        val off = ReproSettings(window = com.programmersbox.scrcpyviewer.state.KeepWindow.Off)
        val file = saver.save("S", "Pixel 8", empty, setOf(ReproPart.Network), null, off, exchanges = ex, screenshot = null)
        assertTrue("network.har" in names(file), names(file).toString())
    }

    @Test
    fun twoSavesAtOnceGetTheirOwnFiles() = runBlocking {
        val scope = this
        val files = (1..2).map { scope.async(kotlinx.coroutines.Dispatchers.IO) {
            saver.save("S", "Pixel 8", snap, setOf(ReproPart.Steps), "n$it", ReproSettings(), exchanges = null, screenshot = null)
        } }.map { it.await() }
        assertEquals(2, files.toSet().size, files.toString())
        files.forEach { assertEquals(setOf("manifest.json", "steps.json"), names(it)) }
    }

    @Test
    fun aBugReportIsAddedLater() = runBlocking {
        val file = saver.save("S", "Pixel 8", snap, setOf(ReproPart.Steps), null, ReproSettings(), exchanges = null, screenshot = null)
        val report = dir.resolve("br.zip").also { it.writeBytes(byteArrayOf(1, 2, 3)) }
        saver.addBugReport(file, report)
        assertEquals(setOf("manifest.json", "steps.json", "bugreport.zip"), names(file))
    }

    @Test
    fun aSaveTellsWhoListens() = runBlocking {
        val heard = mutableListOf<Path>()
        val s = ReproSaver(reads, dir, video = { _, _, _, _, out: Path -> out.writeText("mp4"); true }, appVersion = "1.0", now = { LocalDateTime.of(2026, 12, 21, 12, 31) }, onSaved = { heard.add(it) })
        val file = s.save("S", "Pixel 8", snap, setOf(ReproPart.Steps), null, ReproSettings(), exchanges = null, screenshot = null)
        assertEquals(listOf(file), heard)
    }

    @Test
    fun partsAndSkippedMatchWhatIsInTheFile() = runBlocking {
        // Network ticked with nothing capturing, Screenshot ticked with no frame, Video whose write fails.
        val failing = ReproSaver(reads, dir, video = { _, _, _, _, _ -> false }, appVersion = "1.0", now = { LocalDateTime.of(2026, 12, 21, 12, 32) })
        val ticked = setOf(ReproPart.Steps, ReproPart.Network, ReproPart.Screenshot, ReproPart.Video)
        val saved = failing.saveDetailed("S", "Pixel 8", snap, ticked, null, ReproSettings(), exchanges = null, screenshot = null)
        assertEquals(setOf(ReproPart.Steps), saved.parts)
        assertEquals(setOf(ReproPart.Network, ReproPart.Screenshot, ReproPart.Video), saved.skipped.keys)
        assertTrue(saved.skipped.values.all { it.isNotBlank() }, saved.skipped.toString())
        assertEquals(setOf("manifest.json", "steps.json"), names(saved.file))
    }

    @Test
    fun aSlowLogcatStillMakesItIn() = runBlocking {
        // Slower than a small read (200 ms), well inside the log's own allowance (600 ms): a slow runner has room.
        val slow = ReproReads({ _, cmd -> if (cmd.startsWith("logcat")) { kotlinx.coroutines.delay(300); "  1000.700  1  1 I T: hi\n" } else "1001000" }, { 1_001_000 }, timeoutMs = 200)
        val s = ReproSaver(slow, dir, video = { _, _, _, _, out: Path -> out.writeText("mp4"); true }, appVersion = "1.0", now = { LocalDateTime.of(2026, 12, 21, 12, 33) })
        val saved = s.saveDetailed("S", "Pixel 8", snap, setOf(ReproPart.Logcat), null, ReproSettings(), exchanges = null, screenshot = null)
        assertEquals(setOf(ReproPart.Logcat), saved.parts, saved.skipped.toString())
    }

    @Test
    fun aReadThatComesBackEmptyIsNamedNotSilentlyDropped() = runBlocking {
        // The shell answers nothing: the layout and the device info read as null, and the file says so.
        val s = ReproSaver(ReproReads({ _, _ -> "" }, { 0 }), dir, video = { _, _, _, _, out: Path -> out.writeText("mp4"); true }, appVersion = "1.0", now = { LocalDateTime.of(2026, 12, 21, 12, 34) })
        val saved = s.saveDetailed("S", "Pixel 8", snap, setOf(ReproPart.Steps, ReproPart.Layout, ReproPart.Device), null, ReproSettings(), exchanges = null, screenshot = null)
        assertEquals(setOf(ReproPart.Layout, ReproPart.Device), saved.skipped.keys)
        val manifest = ZipFile(saved.file.toFile()).use { z -> z.getInputStream(z.getEntry("manifest.json")).readBytes().decodeToString() }
        assertTrue("Layout" in manifest && "Device" in manifest, manifest)
    }
}
