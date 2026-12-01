package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.AnnotatedString
import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.decodeForDisplay
import com.programmersbox.scrcpyviewer.capture.responseText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import kotlin.coroutines.CoroutineContext

/** Which detail tab a body is worked out for: they decode, parse and show it differently. */
internal enum class BodyMode {
    /** The request body, pretty when it is JSON. */
    Payload,

    /** The response as a JSON tree, an image, or text. */
    Preview,

    /** The response text in its charset, pretty when it is JSON. */
    Response,
}

/**
 * A body as a detail tab shows it, worked out once ([renderBody]): decoded, parsed, pretty-printed and highlighted.
 * [chunks] are the shown text (at most [SHOWN_CHARS]) in pieces of whole lines, so a list lays out only those on
 * screen; null when the body is binary. [cut] says the text went past [SHOWN_CHARS].
 */
internal class RenderedBody(
    val type: String?,
    val note: String?,
    val size: Int,
    val json: Boolean,
    val chunks: List<AnnotatedString>?,
    val cut: Boolean,
    /** Preview: the parsed JSON and its lines with nothing folded. */
    val root: JsonElement? = null,
    val treeLines: List<JsonLine> = emptyList(),
    /** Preview: the decoded image, or null when the body is not an image or didn't decode. */
    val image: ImageBitmap? = null,
    val imageType: Boolean = false,
    /** Preview: why the image wasn't decoded, when it was too big. */
    val imageNote: String? = null,
)

/** Most pixels Preview decodes: a 2 MB body can declare 20,000 × 20,000 (1.6 GB once decoded). */
internal const val MAX_PREVIEW_PIXELS = 50_000_000L

/** A decoded preview [image], or null with a [note] saying why when it was too big to decode. */
internal class PreviewImage(val image: ImageBitmap?, val note: String?)

/** Decodes [bytes] for Preview, after reading the declared size: images over [MAX_PREVIEW_PIXELS] aren't decoded. */
internal fun previewImage(bytes: ByteArray): PreviewImage = try {
    val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
    if (codec.width.toLong() * codec.height > MAX_PREVIEW_PIXELS) {
        PreviewImage(null, "Too large to preview: ${codec.width} × ${codec.height}")
    } else {
        PreviewImage(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap(), null)
    }
} catch (_: Exception) {
    PreviewImage(null, null)
}

/** Text views show at most this much of a body; Copy response has all of it. */
internal const val SHOWN_CHARS = 256 * 1024

/**
 * Plain (not gzip or deflate encoded) bodies up to this size are worked out in composition (well under a millisecond);
 * bigger or encoded ones off the UI thread: a 15 KB gzip body can decode to 150 KB or more.
 */
internal const val SYNC_BODY_BYTES = 16 * 1024

/** Characters per [RenderedBody.chunks] piece (cut at a line break when there is one). */
private const val CHUNK_CHARS = 4 * 1024

/**
 * Where bodies are worked out off the UI thread, and a hook tests use to see which thread worked out each body (with
 * its decoded size), on either path. Only tests change them.
 */
internal object BodyWork {
    @Volatile var context: CoroutineContext = Dispatchers.Default

    @Volatile var observer: ((decodedSize: Int, thread: Thread) -> Unit)? = null
}

/** A body's rendering: by the tap itself (its identity), how much of it had arrived, the mode and the colors. */
internal class BodyKey(val tap: BodyTap, val total: Long, val mode: BodyMode, val dark: Boolean, val literal: Color) {
    override fun equals(other: Any?) = other is BodyKey && other.tap === tap && other.total == total && other.mode == mode &&
        other.dark == dark && other.literal == literal

    override fun hashCode() = ((System.identityHashCode(tap) * 31 + total.hashCode()) * 31 + mode.hashCode()) * 31 + dark.hashCode()
}

/**
 * The last few renderings, so showing a tab again (the sheet's Data ⇄ Network, or a detail tab) reuses them instead
 * of decoding and laying out a big body again. The Network tab [forget]s an exchange's taps when it lets the
 * exchange go (Clear, the body budget, a disconnect, the window closing), so up to 2 MB a tap doesn't linger here.
 */
internal object BodyCache {
    private const val MAX = 6
    private val map = object : LinkedHashMap<BodyKey, RenderedBody>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BodyKey, RenderedBody>?) = size > MAX
    }

    @Synchronized fun get(key: BodyKey): RenderedBody? = map[key]

    @Synchronized fun put(key: BodyKey, body: RenderedBody) {
        map[key] = body
    }

    /** Drops every rendering of [taps]. */
    @Synchronized fun forget(taps: Collection<BodyTap>) {
        if (taps.isEmpty() || map.isEmpty()) return
        map.keys.removeAll { key -> taps.any { it === key.tap } }
    }

    /** Drops [e]'s request and response renderings. */
    fun forget(e: Exchange) = forget(listOfNotNull(e.requestBody, e.responseBody))

    @Synchronized fun holds(tap: BodyTap): Boolean = map.keys.any { it.tap === tap }

    @Synchronized fun clear() = map.clear()
}

private fun List<Pair<String, String>>.header(name: String) = firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

/** The tap [mode] shows for [e]. */
internal fun bodyTap(e: Exchange, mode: BodyMode): BodyTap? = if (mode == BodyMode.Payload) e.requestBody else e.responseBody

/**
 * [e]'s body for [mode], worked out: small plain ones at once, big or encoded ones off the UI thread. The result is
 * kept for the next show. While a body is worked out, null (the view shows that it is working), except when the same
 * body was shown a moment ago (a live body that grew, a theme change): that rendering stays until the new one lands.
 */
@Composable
internal fun rememberRenderedBody(e: Exchange, mode: BodyMode): RenderedBody? {
    val tap = bodyTap(e, mode) ?: return null
    val p = netPalette()
    val literal = MaterialTheme.colorScheme.primary
    val total = tap.total
    val key = remember(tap, total, mode, p.dark, literal) { BodyKey(tap, total, mode, p.dark, literal) }
    val encoding = (if (mode == BodyMode.Payload) e.requestHeaders else e.responseHeaders).header("Content-Encoding")?.trim()?.lowercase()
    val plain = encoding == null || encoding == "" || encoding == "identity"
    val now = remember(key) {
        BodyCache.get(key) ?: if (plain && total <= SYNC_BODY_BYTES) renderBody(e, mode, p, literal).also { BodyCache.put(key, it) } else null
    }
    // The last off-thread rendering, with the key it was worked out for: a newer key never shows an older body as its own.
    val worked = remember { mutableStateOf<Pair<BodyKey, RenderedBody>?>(null) }
    LaunchedEffect(key) {
        if (now != null) return@LaunchedEffect
        // A newer key cancels this effect; the render checks for that between pieces and stops rather than finish.
        val body = withContext(BodyWork.context) {
            renderBody(e, mode, p, literal) { ensureActive() }.also { BodyCache.put(key, it) }
        }
        worked.value = key to body
    }
    // A plain holder (read and written in composition only): what this view showed last, for the stale case above.
    val shown = remember { arrayOfNulls<Pair<BodyKey, RenderedBody>>(1) }
    val current = now ?: worked.value?.takeIf { it.first == key }?.second
    if (current != null) {
        shown[0] = key to current
        return current
    }
    return shown[0]?.takeIf { it.first.tap === key.tap && it.first.mode == key.mode }?.second
}

/**
 * Works out [e]'s body for [mode]: the decode, JSON parse, pretty print, highlight and image decode. Reports its
 * thread and the decoded size to [BodyWork.observer]. [check] runs between steps and pieces; a superseded render
 * throws a CancellationException from it and stops there.
 */
internal fun renderBody(e: Exchange, mode: BodyMode, p: NetPalette, literal: Color, check: () -> Unit = {}): RenderedBody =
    formatOrPlain({ renderBodyNow(e, mode, p, literal, check) }) { plainBody(e, mode, p, literal, check) }
        .also { BodyWork.observer?.invoke(it.size, Thread.currentThread()) }

/**
 * [format], or [plain] when formatting traffic fails in any way (a stack overflow on deeply nested JSON included): a
 * body that can't be pretty printed shows as text instead of closing the app.
 */
internal inline fun <T> formatOrPlain(format: () -> T, plain: () -> T): T = try {
    format()
} catch (t: Throwable) {
    if (t is kotlinx.coroutines.CancellationException) throw t
    plain()
}

/** [e]'s body for [mode] as plain UTF-8 text (decoded when that works): what a body that failed to format shows. */
private fun plainBody(e: Exchange, mode: BodyMode, p: NetPalette, literal: Color, check: () -> Unit): RenderedBody {
    val tap = requireNotNull(bodyTap(e, mode))
    val headers = if (mode == BodyMode.Payload) e.requestHeaders else e.responseHeaders
    val bytes = runCatching { decodeForDisplay(tap.bytes, headers.header("Content-Encoding")).bytes }.getOrDefault(tap.bytes)
    check()
    val text = String(bytes, Charsets.UTF_8)
    return RenderedBody(headers.header("Content-Type"), null, text.length, false, chunked(text, false, p, literal, check), text.length > SHOWN_CHARS)
}

private fun renderBodyNow(e: Exchange, mode: BodyMode, p: NetPalette, literal: Color, check: () -> Unit): RenderedBody {
    val tap = requireNotNull(bodyTap(e, mode))
    val headers = if (mode == BodyMode.Payload) e.requestHeaders else e.responseHeaders
    val type = headers.header("Content-Type")
    val t = type?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (mode == BodyMode.Response) {
        // Response: the text in its charset, as Copy response gives it.
        val text = responseText(e) ?: return RenderedBody(type, null, tap.total.toInt(), false, null, false, imageType = t.startsWith("image/"))
        check()
        val element = parseJsonOrNull(text)
        check()
        val shown = element?.let(::prettyJson) ?: text
        return RenderedBody(type, null, text.length, element != null, chunked(shown, element != null, p, literal, check), shown.length > SHOWN_CHARS)
    }
    val decoded = decodeForDisplay(tap.bytes, headers.header("Content-Encoding"))
    check()
    val notes = listOfNotNull(decoded.note, if (tap.truncated || decoded.truncated) "Truncated at 2 MB" else null)
    val note = notes.joinToString(" · ").ifEmpty { null }
    val image = t.startsWith("image/")
    val binary = image || t.startsWith("audio/") || t.startsWith("video/") || t == "application/octet-stream" ||
        t.contains("protobuf") || decoded.note != null
    if (binary) {
        val preview = if (mode == BodyMode.Preview && image) previewImage(decoded.bytes) else null
        return RenderedBody(
            type, note, decoded.bytes.size, false, null, false,
            image = preview?.image, imageType = image, imageNote = preview?.note,
        )
    }
    val text = String(decoded.bytes, Charsets.UTF_8)
    val element = parseJsonOrNull(text)
    check()
    val shown = element?.let(::prettyJson) ?: text
    check()
    return RenderedBody(
        type, note, decoded.bytes.size, element != null,
        // The tree replaces the text in Preview: no need to lay it out.
        if (mode == BodyMode.Preview && element != null) emptyList() else chunked(shown, element != null, p, literal, check),
        shown.length > SHOWN_CHARS,
        root = element.takeIf { mode == BodyMode.Preview },
        treeLines = if (mode == BodyMode.Preview && element != null) jsonLines(element, emptySet()) else emptyList(),
    )
}

/**
 * [text] cut at [SHOWN_CHARS], in pieces of whole lines (or [CHUNK_CHARS] when a line is longer), highlighted when
 * [json]. [check] runs before each piece (see [renderBody]).
 */
internal fun chunked(text: String, json: Boolean, p: NetPalette, literal: Color, check: () -> Unit = {}): List<AnnotatedString> {
    val shown = if (text.length > SHOWN_CHARS) text.substring(0, SHOWN_CHARS) else text
    val out = ArrayList<AnnotatedString>()
    var start = 0
    while (start < shown.length) {
        check()
        var end = minOf(start + CHUNK_CHARS, shown.length)
        if (end < shown.length) {
            val nl = shown.lastIndexOf('\n', end - 1)
            if (nl >= start) end = nl + 1
        }
        // A piece's last line break is the gap to the next piece, which starts on its own line.
        val piece = shown.substring(start, if (shown[end - 1] == '\n') end - 1 else end)
        // Pretty JSON never breaks a token across lines, so each piece highlights on its own.
        out += if (json) formatOrPlain({ highlightJson(piece, p, literal) }) { AnnotatedString(piece) } else AnnotatedString(piece)
        start = end
    }
    if (out.isEmpty()) out += AnnotatedString("")
    return out
}

/** Most characters a payload's one-line preview keeps. */
internal const val PAYLOAD_PREVIEW_CHARS = 300

/**
 * A message payload (an MQTT PUBLISH's) as a timeline row shows it, worked out off the UI thread ([renderPayload]):
 * a one-line [preview] (JSON compacted, other text with its line breaks as spaces, at most [PAYLOAD_PREVIEW_CHARS];
 * binary as its size and first bytes in hex), and the whole text for the expanded row ([chunks]: pretty and
 * highlighted when [json]; a hex dump of the first [PAYLOAD_HEX_BYTES] when [binary]). [total] counts every byte the
 * payload had; [captured] is what was kept.
 */
internal class RenderedPayload(
    val preview: String,
    val binary: Boolean,
    val json: Boolean,
    val total: Long,
    val captured: Int,
    val chunks: List<AnnotatedString>?,
)

/**
 * Works out [tap] for a timeline row: decodes it as UTF-8 (binary when it isn't, or holds control characters other
 * than tabs and line breaks), parses JSON, compacts the preview and pretty-prints the rest. Reports its thread and
 * the captured size to [BodyWork.observer].
 */
internal fun renderPayload(tap: BodyTap, p: NetPalette, literal: Color): RenderedPayload {
    val bytes = tap.bytes
    val total = tap.total
    val text = utf8OrNull(bytes)
    val out = if (text == null) {
        val head = bytes.take(16).joinToString(" ") { "%02x".format(it) }
        val more = if (bytes.size > 16) " …" else ""
        RenderedPayload(
            "Binary · ${sizeText(total)}" + (if (head.isEmpty()) "" else " · $head$more"),
            binary = true, json = false, total = total, captured = bytes.size, chunks = hexChunks(bytes, p, literal),
        )
    } else {
        fun textPayload(element: JsonElement?): RenderedPayload {
            val flat = element?.toString() ?: text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
            val preview = if (flat.length > PAYLOAD_PREVIEW_CHARS) flat.substring(0, PAYLOAD_PREVIEW_CHARS) + "…" else flat
            val shown = element?.let(::prettyJson) ?: text
            return RenderedPayload(
                preview, binary = false, json = element != null, total = total, captured = bytes.size,
                chunks = chunked(shown, element != null, p, literal),
            )
        }
        formatOrPlain({ textPayload(parseJsonOrNull(text)) }) { textPayload(null) }
    }
    BodyWork.observer?.invoke(bytes.size, Thread.currentThread())
    return out
}

/** Most bytes a binary payload's expanded hex dump shows ([hexChunks]). */
internal const val PAYLOAD_HEX_BYTES = 16 * 1024

/**
 * [bytes] as a hex dump ([hexLine], [HexLayout.Compact]) for an opened row whose payload turned out binary: one that
 * starts as text (its cheap preview read only the head) must still show something. At most [PAYLOAD_HEX_BYTES].
 */
internal fun hexChunks(bytes: ByteArray, p: NetPalette, literal: Color): List<AnnotatedString> {
    val shown = if (bytes.size > PAYLOAD_HEX_BYTES) bytes.copyOf(PAYLOAD_HEX_BYTES) else bytes
    val text = (0 until hexLines(shown.size)).joinToString("\n") { hexLine(shown, it, HexLayout.Compact).trimEnd() }
    return chunked(text, json = false, p, literal)
}

/** A payload preview reads at most this many bytes. */
internal const val PREVIEW_BYTES = 1024

/** Payloads up to this size get their JSON compacted in the preview (they are parsed whole). */
private const val PREVIEW_JSON_BYTES = 4 * 1024

/**
 * A timeline row's one-line payload preview: [text] (at most [PAYLOAD_PREVIEW_CHARS]), whether the payload looks
 * [binary], every byte it had ([total]) and how many were kept ([captured]).
 */
internal class PayloadPreview(val text: String, val binary: Boolean, val total: Long, val captured: Int)

/**
 * The cheap preview of [tap] a timeline row shows until it is opened: reads only its first [PREVIEW_BYTES] (all of
 * a payload up to 4 KB, whose JSON is compacted), collapses whitespace, and shows binary as its size and first bytes
 * in hex. Reports its thread and the bytes read to [BodyWork.observer].
 */
internal fun payloadPreview(tap: BodyTap): PayloadPreview {
    val captured = tap.captured
    val total = tap.total
    val whole = captured <= PREVIEW_JSON_BYTES
    val bytes = tap.head(if (whole) captured else PREVIEW_BYTES)
    // A cut preview may end inside a character: drop up to three trailing bytes until it decodes.
    var text: String? = null
    for (drop in 0..(if (bytes.size < captured) 3 else 0)) {
        if (drop > bytes.size) break
        text = utf8OrNull(if (drop == 0) bytes else bytes.copyOf(bytes.size - drop))
        if (text != null) break
    }
    val out = if (text == null) {
        val head = bytes.take(16).joinToString(" ") { "%02x".format(it) }
        val more = if (captured > 16) " …" else ""
        PayloadPreview("Binary · ${sizeText(total)}" + (if (head.isEmpty()) "" else " · $head$more"), true, total, captured)
    } else {
        val flat = (if (whole) parseJsonOrNull(text)?.toString() else null) ?: text.trim().replace(WHITESPACE, " ")
        val cut = flat.length > PAYLOAD_PREVIEW_CHARS || !whole
        PayloadPreview(if (cut) flat.take(PAYLOAD_PREVIEW_CHARS) + "…" else flat, false, total, captured)
    }
    BodyWork.observer?.invoke(bytes.size, Thread.currentThread())
    return out
}

private val WHITESPACE = Regex("\\s+")

/** [bytes] as text when they are UTF-8 with no control characters but tabs and line breaks; else null. */
private fun utf8OrNull(bytes: ByteArray): String? {
    val text = try {
        Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        return null
    }
    return text.takeIf { t -> t.none { (it < ' ' && it != '\t' && it != '\n' && it != '\r') || it == '\u007f' } }
}
