package com.programmersbox.scrcpyviewer.repro.open

import com.programmersbox.scrcpyviewer.actions.ActionCodec
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import com.programmersbox.scrcpyviewer.actions.macros.stepSummary
import com.programmersbox.scrcpyviewer.repro.REPRO_FORMAT_VERSION
import com.programmersbox.scrcpyviewer.repro.ReproManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneId
import java.util.zip.ZipFile
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

/** One video of a repro, and the computer time of its first frame. */
data class ReproSegmentFile(val path: Path, val startMs: Long)

/** One tap or key of a repro: when, what (as the Macros tab says it) and who sent it. */
data class ReproStep(val atMs: Long, val label: String, val by: String)

/** A `.vwrrepro` read for its window; its files are extracted under the work folder given to [openRepro]. */
class OpenedRepro(
    val file: Path,
    val manifest: ReproManifest,
    val videos: List<ReproSegmentFile>,
    val steps: List<ReproStep>,
    /** The log as threadtime text on the computer's clock, or null when the repro has none. */
    val logFile: Path?,
    val requests: List<ReproRequest>,
    val device: Map<String, String>,
    val screenshot: Path?,
    val layout: List<LayoutRow>,
    /** What this app couldn't read: entries from a newer app's format. */
    val skippedOnOpen: List<String>,
    /** The taps and keys as macro steps, for Open as macro. */
    val macroSteps: List<MacroStep>,
)

sealed interface ReproOpenResult {
    data class Opened(val repro: OpenedRepro) : ReproOpenResult
    data class NotARepro(val reason: String) : ReproOpenResult
}

const val NOT_A_REPRO = "This isn't a repro file"

/** The entries a version 1 repro may hold. */
private val KNOWN = setOf(
    "manifest.json", "video.mp4", "video-before.mp4", "steps.json", "logcat.txt", "network.har",
    "screenshot.png", "device.json", "layout.xml", "bugreport.zip",
)

private val json = Json { ignoreUnknownKeys = true }

/** Reads [file] into [workDir] (created, its parts extracted there). Never throws for a damaged or foreign file. */
suspend fun openRepro(file: Path, workDir: Path, zone: ZoneId = ZoneId.systemDefault()): ReproOpenResult = withContext(Dispatchers.IO) {
    try {
        ZipFile(file.toFile()).use { zip ->
            fun bytes(name: String): ByteArray? = zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
            fun text(name: String): String? = bytes(name)?.decodeToString()
            val manifest = text("manifest.json")?.let { json.decodeFromString(ReproManifest.serializer(), it) }
                ?: return@withContext ReproOpenResult.NotARepro(NOT_A_REPRO)
            Files.createDirectories(workDir)
            val skipped = mutableListOf<String>()
            if (manifest.version > REPRO_FORMAT_VERSION) skipped += "This repro is from a newer app: some parts may be missing"
            zip.entries().asSequence().map { it.name }.filter { it !in KNOWN }.forEach { skipped += "$it (from a newer app)" }
            val videos = manifest.segments.mapIndexedNotNull { i, name ->
                val b = bytes(name) ?: return@mapIndexedNotNull null
                val out = workDir.resolve(name).also { it.writeBytes(b) }
                ReproSegmentFile(out, manifest.segmentStartsMs.getOrNull(i) ?: manifest.startMs)
            }
            val (steps, macro) = text("steps.json")?.let(::readSteps) ?: (emptyList<ReproStep>() to emptyList())
            val log = text("logcat.txt")?.let {
                workDir.resolve("logcat.txt").also { out -> out.writeText(epochLogToThreadtime(it, manifest.phoneOffsetMs ?: 0, zone)) }
            }
            val device = text("device.json")?.let { d ->
                runCatching {
                    json.parseToJsonElement(d).jsonObject.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() }
                }.getOrNull()
            }.orEmpty()
            val shot = bytes("screenshot.png")?.let { b -> workDir.resolve("screenshot.png").also { it.writeBytes(b) } }
            ReproOpenResult.Opened(
                OpenedRepro(
                    file, manifest, videos, steps, log, text("network.har")?.let(::readHar).orEmpty(), device, shot,
                    text("layout.xml")?.let(::layoutRows).orEmpty(), skipped, macro,
                ),
            )
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        ReproOpenResult.NotARepro(NOT_A_REPRO)
    }
}

/** `steps.json` (`{macro, times, by}`): one row per macro step, and the steps themselves. */
private fun readSteps(text: String): Pair<List<ReproStep>, List<MacroStep>> = runCatching {
    val o = json.parseToJsonElement(text).jsonObject
    val macro = ActionCodec.decode(o["macro"]!!.jsonPrimitive.content).filterIsInstance<StepsAction>().firstOrNull()?.steps.orEmpty()
    val times = o["times"]?.jsonArray?.map { it.jsonPrimitive.long }.orEmpty()
    val by = o["by"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
    val rows = macro.indices.mapNotNull { i ->
        val at = times.getOrNull(i) ?: return@mapNotNull null
        ReproStep(at, stepSummary(macro[i]), by.getOrNull(i) ?: "you")
    }
    rows to macro
}.getOrDefault(emptyList<ReproStep>() to emptyList())
