package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.deleteIfExists
import kotlin.io.path.outputStream

/** Writes one mp4 from kept packets ([writeReproVideo] in the app); false when it failed. */
typealias ReproVideoWriter = (video: KeptStream, meta: VideoCodecMeta?, audio: KeptStream?, audioCodec: Int?, out: Path) -> Boolean

/** What [ReproWriter.writeDetailed] wrote: the [file], the parts in it, and the parts left out with why. */
data class WrittenRepro(val file: Path, val sources: Set<ReproPart>, val skipped: Map<ReproPart, String>)

/** Writes a `.vwrrepro` zip. */
object ReproWriter {
    private val json = Json { prettyPrint = true; encodeDefaults = true }
    private val NAME_STAMP = DateTimeFormatter.ofPattern("MMdd-HHmm").withZone(ZoneId.systemDefault())

    /**
     * Writes [parts] to [file] through `<file>.tmp`, moved into place once complete, so the folder never shows a
     * half-written repro. A video the [video] writer fails on is left out and named in `skipped`.
     */
    fun write(file: Path, parts: ReproParts, video: ReproVideoWriter): Path = writeDetailed(file, parts, video).file

    /** [write], answering the manifest's sources and skipped, so what is reported matches what is in the file. */
    fun writeDetailed(file: Path, parts: ReproParts, video: ReproVideoWriter): WrittenRepro {
        val snap = parts.snapshot
        // Its own temporary file, beside the target so the move is atomic, never shared with another save.
        val tmp = Files.createTempFile(file.toAbsolutePath().parent, "${file.fileName}.", ".tmp")
        val skipped = parts.skipped.mapKeys { it.key.name }.toMutableMap()
        val sources = mutableListOf<String>()
        val segments = mutableListOf<String>()
        val segmentStarts = mutableListOf<Long>()
        try {
            ZipOutputStream(tmp.outputStream()).use { zip ->
                fun entry(name: String, bytes: ByteArray) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                fun mp4(name: String, v: KeptStream, meta: VideoCodecMeta?, audio: KeptStream?, codec: Int?): Boolean {
                    val out = Files.createTempFile("repro-video", ".mp4")
                    try {
                        if (!video(v, meta, audio, codec, out)) return false
                        entry(name, Files.readAllBytes(out))
                        segments += name
                        segmentStarts += v.startMs
                        return true
                    } finally {
                        out.deleteIfExists()
                    }
                }
                var wroteVideo = false
                snap.previous?.video?.let { wroteVideo = mp4("video-before.mp4", it, snap.previous.videoMeta, snap.previous.audio, snap.previous.audioCodec) or wroteVideo }
                snap.video?.let { wroteVideo = mp4("video.mp4", it, snap.videoMeta, snap.audio, snap.audioCodec) or wroteVideo }
                if (wroteVideo) sources += ReproPart.Video.name
                else if (snap.video != null || snap.previous?.video != null) skipped[ReproPart.Video.name] = "The video couldn't be written"
                val stamp = NAME_STAMP.format(Instant.ofEpochMilli(snap.takenAtMs))
                reproStepsJson(snap.steps, "Repro $stamp", parts.hideTypedText)?.let {
                    entry("steps.json", it.encodeToByteArray()); sources += ReproPart.Steps.name
                }
                parts.logcat?.let { entry("logcat.txt", it.text.encodeToByteArray()); sources += ReproPart.Logcat.name }
                parts.har?.let { entry("network.har", it.encodeToByteArray()); sources += ReproPart.Network.name }
                parts.screenshotPng?.let { entry("screenshot.png", it); sources += ReproPart.Screenshot.name }
                parts.deviceJson?.let { entry("device.json", it.encodeToByteArray()); sources += ReproPart.Device.name }
                parts.layoutXml?.let { entry("layout.xml", it.encodeToByteArray()); sources += ReproPart.Layout.name }
                val starts = listOfNotNull(snap.previous?.video?.startMs, snap.previous?.audio?.startMs, snap.video?.startMs, snap.audio?.startMs, snap.steps.firstOrNull()?.atMs)
                val ends = listOfNotNull(snap.previous?.video?.endMs, snap.previous?.audio?.endMs, snap.video?.endMs, snap.audio?.endMs, snap.steps.lastOrNull()?.atMs)
                val manifest = ReproManifest(
                    appVersion = parts.appVersion, savedAtMs = snap.takenAtMs,
                    startMs = starts.minOrNull() ?: snap.takenAtMs, endMs = ends.maxOrNull() ?: snap.takenAtMs,
                    phoneOffsetMs = parts.phoneOffsetMs, note = parts.note?.takeIf { it.isNotBlank() },
                    sources = sources, skipped = skipped, logcatFromMs = parts.logcat?.fromMs, segments = segments,
                    serial = snap.serial, model = parts.model, segmentStartsMs = segmentStarts,
                )
                entry("manifest.json", json.encodeToString(ReproManifest.serializer(), manifest).encodeToByteArray())
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.deleteIfExists()
        }
        return WrittenRepro(
            file,
            sources.mapNotNull { n -> ReproPart.entries.firstOrNull { it.name == n } }.toSet(),
            skipped.mapNotNull { (n, why) -> ReproPart.entries.firstOrNull { it.name == n }?.let { it to why } }.toMap(),
        )
    }
}
