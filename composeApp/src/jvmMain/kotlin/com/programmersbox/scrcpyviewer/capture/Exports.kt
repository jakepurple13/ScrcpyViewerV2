package com.programmersbox.scrcpyviewer.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64

/*
 * Exports of captured exchanges: cURL for bash and cmd, HAR 1.2, and the response text for copying.
 * Nothing here reads anything from the desktop (no CA, no paths); output is built only from the exchange.
 */

private const val TruncatedNote = "truncated at 2 MB"

private val hopByHop = setOf(
    "connection", "keep-alive", "proxy-connection", "proxy-authenticate", "proxy-authorization", "te", "trailer",
    "transfer-encoding", "upgrade",
)

private fun List<Pair<String, String>>.header(name: String): String? =
    firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

private fun authorityOf(url: String): String? = try {
    URI(url).rawAuthority?.lowercase()
} catch (_: Exception) {
    null
}

/** Headers worth replaying: no Content-Length, no hop-by-hop, no Host that just repeats the URL, no Accept-Encoding. */
private fun replayHeaders(e: Exchange): List<Pair<String, String>> {
    val authority = authorityOf(e.url)
    return e.requestHeaders.filter { (k, v) ->
        val key = k.lowercase()
        key != "content-length" && key !in hopByHop && key != "accept-encoding" &&
            !(key == "host" && v.trim().lowercase() == authority)
    }
}

private sealed interface CurlBody {
    data object None : CurlBody
    class Inline(val text: String) : CurlBody
    class File(val reason: String) : CurlBody
}

private fun utf8OrNull(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
}

private fun curlBody(e: Exchange): CurlBody {
    val tap = e.requestBody ?: return CurlBody.None
    val bytes = tap.bytes
    if (bytes.isEmpty() && !tap.truncated) return CurlBody.None
    if (tap.truncated) return CurlBody.File(TruncatedNote)
    val text = utf8OrNull(bytes)
    if (text == null || text.contains('\u0000')) return CurlBody.File("binary body")
    return CurlBody.Inline(text)
}

private fun bashQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

private fun isCmdSafe(c: Char) =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == ' ' || c == '\t' || c in "_-:=+~'/.,?;()*`"

/**
 * cmd.exe quoting for one argument, for the interactive prompt (where people paste), not for a .bat file.
 * This is the scheme of Chrome DevTools' "Copy as cURL (cmd)": the argument is wrapped as `^"..^"` so cmd
 * never enters its quote state, a `"` inside becomes `\^"` (curl sees `\"`), and every character outside
 * `[A-Za-z0-9 \t_\-:=+~'/.,?;()*`]` gets a `^` in front, so `& | < > ^ ! %` and `{ }` are literal. A `%` before an
 * identifier character becomes `%^c` so `%VAR%` cannot expand. Backslashes before a quote (or the closing
 * quote) are doubled for curl's argument parser. CR and LF cannot be carried in an argument and become a space;
 * [curlCmd] sends bodies containing them through a file instead.
 */
private fun cmdQuote(s: String): String {
    val sb = StringBuilder("^\"")
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c == '\\' -> {
                var n = 0
                while (i < s.length && s[i] == '\\') { n++; i++ }
                val beforeQuote = i == s.length || s[i] == '"'
                repeat(if (beforeQuote) n * 2 else n) { sb.append("^\\") }
                continue
            }
            c == '"' -> sb.append("\\^\"")
            c == '\r' || c == '\n' -> sb.append(' ')
            c == '%' -> {
                val next = s.getOrNull(i + 1)
                if (next != null && ((next in 'a'..'z') || (next in 'A'..'Z') || (next in '0'..'9') || next == '_')) {
                    sb.append("%^").append(next)
                    i++
                } else {
                    sb.append("^%")
                }
            }
            isCmdSafe(c) -> sb.append(c)
            else -> sb.append('^').append(c)
        }
        i++
    }
    return sb.append("^\"").toString()
}

/** The URL curl should fetch. An encrypted tunnel only has "host:port", so it becomes `https://host/`. */
private fun curlUrl(e: Exchange): String =
    if (e.kind == Kind.Encrypted) "https://${e.host}/" else e.url

/**
 * A bash command that repeats the request. `-X` is left out for GET (unless a body is sent), bodies use
 * `--data-raw` in single quotes (`'` becomes `'\''`). A binary or truncated body is never inlined: the command
 * reads `--data-binary @body.bin` and a `# body not included: <reason>` line comes first. An encrypted tunnel
 * gives a comment line and a request for the host only, since nothing else was visible.
 */
fun curlBash(e: Exchange): String = curlBuild(
    e = e, quote = ::bashQuote, program = "curl", comment = "# ", cont = " \\\n  ", inlineOk = { true },
)

/**
 * Like [curlBash] for the interactive cmd.exe prompt (see [cmdQuote]; not valid in a .bat file because of `%`):
 * `curl.exe`, `^`-escaped arguments, `^` line continuation, `REM` comments. A body with a
 * line break goes through `--data-binary @body.bin` because cmd cannot hold one in an argument.
 */
fun curlCmd(e: Exchange): String = curlBuild(
    e = e, quote = ::cmdQuote, program = "curl.exe", comment = "REM ", cont = " ^\n  ",
    inlineOk = { !it.contains('\n') && !it.contains('\r') },
)

private fun curlBuild(
    e: Exchange,
    quote: (String) -> String,
    program: String,
    comment: String,
    cont: String,
    inlineOk: (String) -> Boolean,
): String {
    val lines = StringBuilder()
    if (e.kind == Kind.Encrypted) lines.append(comment).append("encrypted tunnel: request not visible\n")
    var body = if (e.kind == Kind.Encrypted) CurlBody.None else curlBody(e)
    if (body is CurlBody.Inline && !inlineOk(body.text)) body = CurlBody.File("body contains line breaks")
    if (body is CurlBody.File) lines.append(comment).append("body not included: ").append(body.reason).append('\n')

    val method = e.method.uppercase().filter { it.isLetterOrDigit() || it == '-' }
    val head = StringBuilder(program)
    if (method != "GET" || body !is CurlBody.None) head.append(" -X ").append(method)
    head.append(' ').append(quote(curlUrl(e)))
    val tail = ArrayList<String>()
    if (e.kind != Kind.Encrypted) {
        replayHeaders(e).forEach { (k, v) -> tail += "-H ${quote("$k: $v")}" }
        if (e.requestHeaders.header("Accept-Encoding") != null) tail += "--compressed"
        when (val b = body) {
            CurlBody.None -> {}
            is CurlBody.Inline -> tail += "--data-raw ${quote(b.text)}"
            is CurlBody.File -> tail += "--data-binary @body.bin"
        }
    }
    return lines.append(head).also { sb -> tail.forEach { sb.append(cont).append(it) } }.toString()
}

private fun isBinaryType(contentType: String?): Boolean {
    val t = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return t.startsWith("image/") || t.startsWith("audio/") || t.startsWith("video/") ||
        t == "application/octet-stream" || t.contains("protobuf")
}

private fun charsetOf(contentType: String?): Charset {
    val name = contentType?.split(';')?.drop(1)
        ?.map { it.trim() }?.firstOrNull { it.startsWith("charset=", ignoreCase = true) }
        ?.substringAfter('=')?.trim()?.trim('"')
    return try {
        if (name != null) Charset.forName(name) else Charsets.UTF_8
    } catch (_: Exception) {
        Charsets.UTF_8
    }
}

private fun decodeStrict(bytes: ByteArray, cs: Charset): String? = try {
    cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
}

/**
 * The response body as text for copying, or null when there is none, the exchange is an encrypted tunnel, or the
 * content type is binary (image, audio, video, octet-stream, protobuf). Gzip and deflate are undone; the charset
 * comes from Content-Type and defaults to UTF-8. Bytes that are not valid in that charset become replacement
 * characters rather than failing, since this is for reading.
 */
fun responseText(e: Exchange): String? {
    if (e.kind == Kind.Encrypted) return null
    val tap = e.responseBody ?: return null
    val type = e.responseHeaders.header("Content-Type")
    if (isBinaryType(type)) return null
    val decoded = decodeForDisplay(tap.bytes, e.responseHeaders.header("Content-Encoding"))
    return String(decoded.bytes, charsetOf(type))
}

private val harTime = DateTimeFormatter.ISO_OFFSET_DATE_TIME

private fun headersJson(h: List<Pair<String, String>>): JsonArray = buildJsonArray {
    h.forEach { (k, v) ->
        add(buildJsonObject { put("name", k); put("value", v) })
    }
}

private fun queryJson(url: String): JsonArray = buildJsonArray {
    val q = try {
        URI(url).rawQuery
    } catch (_: Exception) {
        null
    } ?: return@buildJsonArray
    q.split('&').filter { it.isNotEmpty() }.forEach { pair ->
        fun dec(s: String) = try {
            java.net.URLDecoder.decode(s, Charsets.UTF_8)
        } catch (_: Exception) {
            s
        }
        add(buildJsonObject {
            put("name", dec(pair.substringBefore('=')))
            put("value", dec(pair.substringAfter('=', "")))
        })
    }
}

/** Puts [bytes] as `text`, or as base64 with `encoding` when they are not text in [cs]. */
private fun kotlinx.serialization.json.JsonObjectBuilder.putBody(bytes: ByteArray, cs: Charset, binaryType: Boolean) {
    val text = if (binaryType) null else decodeStrict(bytes, cs)
    if (text != null) {
        put("text", text)
    } else {
        put("text", Base64.getEncoder().encodeToString(bytes))
        put("encoding", "base64")
    }
}

private fun entryJson(e: Exchange): JsonObject = buildJsonObject {
    val started = OffsetDateTime.ofInstant(Instant.ofEpochMilli(e.startedAt), ZoneId.systemDefault())
    put("startedDateTime", harTime.format(started))
    put("time", e.timing.totalMs ?: -1L)
    put("request", buildJsonObject {
        put("method", e.method)
        put("url", curlUrl(e))
        put("httpVersion", "HTTP/1.1")
        put("cookies", JsonArray(emptyList()))
        put("headers", headersJson(e.requestHeaders))
        put("queryString", queryJson(e.url))
        put("headersSize", -1)
        val tap = e.requestBody
        put("bodySize", tap?.total ?: if (e.kind == Kind.Encrypted) -1L else 0L)
        if (tap != null && (tap.total > 0)) {
            val type = e.requestHeaders.header("Content-Type")
            val decoded = decodeForDisplay(tap.bytes, e.requestHeaders.header("Content-Encoding"))
            put("postData", buildJsonObject {
                put("mimeType", type ?: "")
                putBody(decoded.bytes, charsetOf(type), isBinaryType(type))
                if (tap.truncated || decoded.truncated) put("comment", TruncatedNote)
            })
        }
    })
    put("response", buildJsonObject {
        put("status", e.status ?: 0)
        put("statusText", "")
        put("httpVersion", "HTTP/1.1")
        put("cookies", JsonArray(emptyList()))
        put("headers", headersJson(e.responseHeaders))
        val tap = e.responseBody
        val type = e.responseHeaders.header("Content-Type")
        val decoded = tap?.let { decodeForDisplay(it.bytes, e.responseHeaders.header("Content-Encoding")) }
        put("content", buildJsonObject {
            put("size", decoded?.bytes?.size?.toLong() ?: 0L)
            put("mimeType", type ?: "")
            if (decoded != null && decoded.bytes.isNotEmpty()) {
                putBody(decoded.bytes, charsetOf(type), isBinaryType(type))
            }
            if ((tap?.truncated == true) || decoded?.truncated == true) put("comment", TruncatedNote)
        })
        put("redirectURL", e.responseHeaders.header("Location") ?: "")
        put("headersSize", -1)
        put("bodySize", tap?.total ?: if (e.kind == Kind.Encrypted) -1L else 0L)
    })
    put("cache", JsonObject(emptyMap()))
    val t = e.timing
    put("timings", buildJsonObject {
        put("blocked", -1L)
        put("dns", -1L)
        put("connect", t.connectMs?.let { it + (t.tlsMs ?: 0L) } ?: -1L)
        put("send", 0L)
        put("wait", t.ttfbMs ?: -1L)
        put("receive", if (t.totalMs != null && t.ttfbMs != null) (t.totalMs - t.ttfbMs).coerceAtLeast(0L) else -1L)
        put("ssl", t.tlsMs ?: -1L)
    })
    if (e.error != null) put("comment", e.error)
    if (e.kind == Kind.WebSocket) {
        put("_webSocketMessages", buildJsonArray {
            e.wsMessages.forEach { m ->
                add(buildJsonObject {
                    put("type", if (m.outgoing) "send" else "receive")
                    put("time", m.at / 1000.0)
                    put("opcode", m.opcode)
                    put("data", m.text ?: "")
                })
            }
        })
    }
}

private val harPretty = Json { prettyPrint = true }

/**
 * HAR 1.2 for [exchanges]. Request and response bodies are text when they decode, else base64 with
 * `encoding: "base64"`; a truncated body carries `comment = "truncated at 2 MB"`. Unknown timings are -1; `connect`
 * includes the TLS handshake as HAR defines it. Websocket exchanges add Chrome's `_webSocketMessages` (time in
 * seconds; binary messages have empty `data` because only their size is kept).
 */
fun harJson(exchanges: List<Exchange>, creatorVersion: String): String {
    val root: JsonElement = buildJsonObject {
        put("log", buildJsonObject {
            put("version", "1.2")
            put("creator", buildJsonObject {
                put("name", "Scrcpy Vwr")
                put("version", creatorVersion)
            })
            put("entries", JsonArray(exchanges.map(::entryJson)))
        })
    }
    return harPretty.encodeToString(JsonElement.serializer(), root)
}
