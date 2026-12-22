package com.programmersbox.scrcpyviewer.repro

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.harJson
import com.programmersbox.scrcpyviewer.inspect.uiDumpCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Why a read at save was left out: the phone stopped answering. */
const val REPRO_READ_TIMEOUT_TEXT = "The phone didn't answer in 10 s"

/** [REPRO_READ_TIMEOUT_TEXT] for a read allowed [ms]. */
fun reproReadTimeoutText(ms: Long): String = "The phone didn't answer in ${ms / 1_000} s"

private const val READ_TIMEOUT_MS = 10_000L

/** `-v epoch` lines start with seconds since the epoch: `  1734800000.123  1000  1001 I Tag: …`. */
private val EPOCH_LINE = Regex("""^\s*(\d+)\.(\d{3})\s""")

private val TOP_ACTIVITY = Regex("""ActivityRecord\{\S+ u\d+ ([^/\s}]+)/""")

/**
 * What a repro reads from the phone when it is saved, through [shell] (`adb shell` on that phone). [nowMs] is the
 * computer's clock. Each read is wrapped in [read], which gives up after [timeoutMs] so a silent phone never holds
 * up the save.
 */
class ReproReads(
    private val shell: suspend (serial: String, cmd: String) -> String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val timeoutMs: Long = READ_TIMEOUT_MS,
    /** The screen's layout: the app's dumper, live when the companion's service is on. */
    private val dump: suspend (serial: String) -> String = { shell(it, uiDumpCommand()) },
) {
    /**
     * How long the log may take: three times a small read, because over Remote ADB a big `logcat -d` (a few MB) takes
     * longer to arrive than `date` or a layout dump (30 s with the default).
     */
    val logcatTimeoutMs: Long get() = timeoutMs * 3

    /**
     * The phone's clock minus the computer's, in ms, measured at half the round trip of one `date` call. Old toybox
     * `date` has no `%3N` (it prints the letters back), so then the whole seconds are used, centred in their second.
     */
    suspend fun phoneOffsetMs(serial: String): Long? {
        val before = nowMs()
        var phone = shell(serial, "date +%s%3N").trim().toLongOrNull()
        if (phone == null) phone = shell(serial, "date +%s").trim().toLongOrNull()?.let { it * 1_000 + 500 }
        if (phone == null) return null
        val after = nowMs()
        return phone - (before + after) / 2
    }

    /**
     * The phone's log from [fromMs] to [toMs] (computer clock), read from its buffer as `-v epoch` lines. The part's
     * start is the first line's time: later than [fromMs] when the buffer held less.
     */
    suspend fun logcat(serial: String, fromMs: Long, toMs: Long, offsetMs: Long): LogcatPart? {
        val since = fromMs + offsetMs
        val out = shell(serial, "logcat -d -v epoch -T %d.%03d".format(since / 1_000, since % 1_000))
        var first: Long? = null
        val kept = out.lineSequence().filter { line ->
            val m = EPOCH_LINE.find(line) ?: return@filter line.isNotBlank()
            val at = m.groupValues[1].toLong() * 1_000 + m.groupValues[2].toLong() - offsetMs
            if (at > toMs) return@filter false
            if (first == null) first = at
            true
        }.toList()
        if (kept.isEmpty()) return null
        return LogcatPart(kept.joinToString("\n", postfix = "\n"), first ?: fromMs)
    }

    /** One `uiautomator dump` of the screen, as XML. */
    suspend fun layout(serial: String): String? = dump(serial).takeIf { it.trimStart().startsWith("<?xml") || it.trimStart().startsWith("<hierarchy") }

    /** Model, Android version, the app on screen and its version, screen size, language and serial, as JSON. */
    suspend fun device(serial: String): String? {
        val out = shell(serial, DEVICE_COMMAND)
        val fields = out.lines().mapNotNull { line ->
            val i = line.indexOf('=').takeIf { it > 0 } ?: return@mapNotNull null
            line.substring(0, i) to line.substring(i + 1).trim()
        }.toMap()
        if (fields.isEmpty()) return null
        return buildJsonObject {
            put("serial", serial)
            fields["model"]?.let { put("model", it) }
            fields["release"]?.let { put("android", it) }
            fields["locale"]?.takeIf { it.isNotEmpty() }?.let { put("language", it) }
            fields["size"]?.substringAfterLast(':')?.trim()?.takeIf { it.isNotEmpty() }?.let { put("screen", it) }
            fields["top"]?.let { TOP_ACTIVITY.find(it)?.groupValues?.get(1) }?.let { put("app", it) }
            fields["version"]?.substringAfter("versionName=", "")?.trim()?.takeIf { it.isNotEmpty() }?.let { put("appVersion", it) }
        }.toString()
    }

    /** The captured requests that started in the window, as HAR (secrets stay hidden, as the Network tab exports). */
    fun har(exchanges: List<Exchange>, fromMs: Long, toMs: Long, appVersion: String = ""): String? =
        exchanges.filter { it.startedAt in fromMs..toMs }.takeIf { it.isNotEmpty() }?.let { harJson(it, appVersion) }

    /** [bitmap] (the mirror's latest frame, full size) as PNG. */
    fun screenshotPng(bitmap: ImageBitmap?): ByteArray? = bitmap?.let {
        Image.makeFromBitmap(it.asSkiaBitmap()).use { img -> img.encodeToData(EncodedImageFormat.PNG)?.bytes }
    }

    /**
     * Runs [block] within the timeout. A read that times out or fails returns null and is named in [skipped], with
     * why, for the manifest.
     */
    suspend fun <T> read(part: ReproPart, skipped: MutableMap<ReproPart, String>, limitMs: Long = timeoutMs, block: suspend () -> T?): T? = try {
        withTimeout(limitMs) { block() }
    } catch (_: TimeoutCancellationException) {
        skipped[part] = if (limitMs == timeoutMs) REPRO_READ_TIMEOUT_TEXT else reproReadTimeoutText(limitMs)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        skipped[part] = e.message ?: e.toString()
        null
    }

    private companion object {
        const val DEVICE_COMMAND = "echo model=\$(getprop ro.product.model); echo release=\$(getprop ro.build.version.release); " +
            "echo locale=\$(getprop persist.sys.locale); echo size=\$(wm size | tail -1); " +
            "top=\$(dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'); echo \"top=\$top\"; " +
            "pkg=\$(echo \"\$top\" | sed -E 's/.* u[0-9]+ ([^/ ]+)\\/.*/\\1/'); " +
            "[ -n \"\$pkg\" ] && echo version=\$(dumpsys package \"\$pkg\" | grep -m1 versionName)"
    }
}
