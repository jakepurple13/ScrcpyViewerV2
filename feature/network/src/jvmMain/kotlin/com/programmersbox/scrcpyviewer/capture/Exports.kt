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
private const val RawTruncatedNote = "first 64 KB only"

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
 * The response body as text for copying, or null when there is none, the exchange is not HTTP (an encrypted tunnel,
 * or a full-tunnel TCP, MQTT, UDP or DNS flow), or the
 * content type is binary (image, audio, video, octet-stream, protobuf). Gzip and deflate are undone; the charset
 * comes from Content-Type and defaults to UTF-8. Bytes that are not valid in that charset become replacement
 * characters rather than failing, since this is for reading.
 */
fun responseText(e: Exchange): String? {
    if (e.kind != Kind.Http && e.kind != Kind.WebSocket) return null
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

/**
 * Puts [bytes] as `text`, or as base64 with `encoding` when they are not text in [cs] (or, with [nulIsBinary], hold
 * a NUL, as raw protocol bytes usually do).
 */
private fun kotlinx.serialization.json.JsonObjectBuilder.putBody(
    bytes: ByteArray,
    cs: Charset,
    binaryType: Boolean,
    nulIsBinary: Boolean = false,
) {
    val text = (if (binaryType) null else decodeStrict(bytes, cs))?.takeUnless { nulIsBinary && it.contains('\u0000') }
    if (text != null) {
        put("text", text)
    } else {
        put("text", Base64.getEncoder().encodeToString(bytes))
        put("encoding", "base64")
    }
}

/** Whether [e] is a full-tunnel flow that is not HTTP: TCP, MQTT, UDP or DNS. */
private fun isNonHttp(e: Exchange) = e.kind == Kind.Tcp || e.kind == Kind.Mqtt || e.kind == Kind.Udp || e.kind == Kind.Dns

/** HAR's request.method for a non-HTTP flow; HTTP keeps its own. */
private fun harMethod(e: Exchange): String = when (e.kind) {
    Kind.Tcp -> "CONNECT"
    Kind.Mqtt -> "MQTT"
    Kind.Udp -> "UDP"
    Kind.Dns -> "DNS"
    else -> e.method
}

/** The entry's comment for a non-HTTP flow: what it is and where its details went. */
private fun kindComment(e: Exchange): String? = when (e.kind) {
    Kind.Tcp -> "Raw TCP flow (not HTTP): the first 64 KB each way are request.postData and response.content."
    Kind.Mqtt -> "MQTT connection: its packets are in _mqttMessages."
    Kind.Udp -> "UDP flow: datagram counts in _udp; the first 64 KB each way are request.postData and response.content."
    Kind.Dns -> "DNS query: question, answers and rcode in _dns."
    else -> null
}

private fun entryJson(e: Exchange): JsonObject = buildJsonObject {
    val raw = isNonHttp(e)
    val started = OffsetDateTime.ofInstant(Instant.ofEpochMilli(e.startedAt), ZoneId.systemDefault())
    put("startedDateTime", harTime.format(started))
    put("time", e.timing.totalMs ?: -1L)
    put("request", buildJsonObject {
        put("method", harMethod(e))
        put("url", curlUrl(e))
        put("httpVersion", if (raw) "" else "HTTP/1.1")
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
                put("mimeType", type ?: if (raw) "application/octet-stream" else "")
                putBody(decoded.bytes, charsetOf(type), isBinaryType(type), nulIsBinary = raw)
                if (tap.truncated || decoded.truncated) put("comment", if (raw) RawTruncatedNote else TruncatedNote)
            })
        }
    })
    put("response", buildJsonObject {
        put("status", e.status ?: 0)
        put("statusText", "")
        put("httpVersion", if (raw) "" else "HTTP/1.1")
        put("cookies", JsonArray(emptyList()))
        put("headers", headersJson(e.responseHeaders))
        val tap = e.responseBody
        val type = e.responseHeaders.header("Content-Type")
        val decoded = tap?.let { decodeForDisplay(it.bytes, e.responseHeaders.header("Content-Encoding")) }
        put("content", buildJsonObject {
            put("size", decoded?.bytes?.size?.toLong() ?: 0L)
            put("mimeType", type ?: if (raw && tap != null) "application/octet-stream" else "")
            if (decoded != null && decoded.bytes.isNotEmpty()) {
                putBody(decoded.bytes, charsetOf(type), isBinaryType(type), nulIsBinary = raw)
            }
            if ((tap?.truncated == true) || decoded?.truncated == true) put("comment", if (raw) RawTruncatedNote else TruncatedNote)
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
        // Time the network condition added (HAR custom fields start with an underscore).
        t.addedMs?.let { put("_throttled", it) }
    })
    val comment = listOfNotNull(e.error, kindComment(e)).joinToString(" ")
    if (comment.isNotEmpty()) put("comment", comment)
    if (raw) put("_kind", e.kind.name.lowercase())
    e.note?.let { put("_note", it) }
    e.udp?.let { u ->
        put("_udp", buildJsonObject {
            put("packetsUp", u.packetsUp)
            put("packetsDown", u.packetsDown)
            put("dropped", u.dropped)
        })
    }
    e.dns?.let { d ->
        put("_dns", buildJsonObject {
            put("question", buildJsonObject {
                put("name", d.question.name)
                put("type", dnsTypeName(d.question.type))
            })
            put("answers", buildJsonArray {
                d.answers.forEach { a ->
                    add(buildJsonObject {
                        put("name", a.name)
                        put("type", dnsTypeName(a.type))
                        put("ttl", a.ttl)
                        put("data", a.data)
                    })
                }
            })
            put("rcode", d.rcode)
            put("server", d.server)
        })
    }
    if (e.mqtt.isNotEmpty()) put("_mqttMessages", buildJsonArray { e.mqtt.forEach { add(mqttJson(it)) } })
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
 *
 * Full-tunnel flows that are not HTTP are entries too, with every HAR 1.2 required field present (`httpVersion` is
 * "" and `status` 0, since neither applies). The fields starting with `_` are extensions, which HAR allows; tools
 * that don't know them ignore them:
 * - `_kind`: "tcp", "mqtt", "udp" or "dns". `request.method` is "CONNECT", "MQTT", "UDP" or "DNS", and
 *   `request.url` is `tcp://host:port`, `mqtt://host:port` (`mqtts://` over TLS), `udp://host:port` or
 *   `dns://resolver/name`. `comment` says what the entry is.
 * - TCP and UDP: the first 64 KB each way are `request.postData` and `response.content` (base64 unless they are
 *   NUL-free text), with `comment = "first 64 KB only"` when there was more. UDP adds `_udp`
 *   (`packetsUp`, `packetsDown`, `dropped`).
 * - `_mqttMessages` (MQTT, or a websocket speaking MQTT): each packet's `type` ("PUBLISH", ...), `direction`
 *   ("send" from the app, "receive"), `time` (epoch seconds), and when set `topic`, `qos`, `retain`, `packetId`,
 *   `reasonCode`, `payload` (text, or base64 with `payloadEncoding: "base64"`; `payloadTruncated` when cut). The
 *   CONNECT password is never written.
 * - `_dns`: `question` (`name`, `type`), `answers` (`name`, `type`, `ttl`, `data`), `rcode` (null until
 *   answered) and `server`.
 * - `_note`: a remark such as "QUIC".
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

/** One MQTT packet for HAR's `_mqttMessages` (see [harJson]). */
private fun mqttJson(p: MqttPacket): JsonObject = buildJsonObject {
    put("type", p.type.name.uppercase())
    put("direction", if (p.outgoing) "send" else "receive")
    put("time", p.at / 1000.0)
    p.topic?.let { put("topic", it) }
    p.qos?.let { put("qos", it) }
    p.retain?.let { put("retain", it) }
    p.packetId?.let { put("packetId", it) }
    p.reasonCode?.let { put("reasonCode", it) }
    p.payload?.let { tap ->
        val bytes = tap.bytes
        val text = utf8OrNull(bytes)?.takeUnless { it.contains('\u0000') }
        if (text != null) {
            put("payload", text)
        } else {
            put("payload", Base64.getEncoder().encodeToString(bytes))
            put("payloadEncoding", "base64")
        }
        if (tap.truncated) put("payloadTruncated", true)
    }
}

/**
 * The broker port mosquitto_pub should use for [url], and whether the connection was TLS. A websocket's own port
 * is not an MQTT port, so `ws://` gives 1883 and `wss://` 8883; otherwise the URL's port, else 8883 over TLS or 1883.
 */
private fun mqttPort(url: String): Pair<Int, Boolean> {
    val uri = try {
        URI(url)
    } catch (_: Exception) {
        null
    }
    val scheme = uri?.scheme?.lowercase()
    val tls = scheme == "mqtts" || scheme == "wss"
    val own = uri?.port?.takeIf { it > 0 && scheme != "ws" && scheme != "wss" }
    val port = own ?: if (tls) 8883 else 1883
    return port to (tls || port == 8883)
}

/**
 * A bash command that publishes [packet] (a PUBLISH of [e]) again with mosquitto_pub. Arguments are single-quoted
 * like [curlBash] (`'` becomes `'\''`), so a topic or payload with quotes, line breaks, `$` or any Unicode arrives
 * unchanged:
 *
 * `mosquitto_pub -h '<host>' -p <port> -t '<topic>' -q <qos> [-r] -V <mqttv31|mqttv311|mqttv5> [-u '<user>']`
 * then `-m '<payload>'` for a text payload, `-n` for an empty one, or `-f payload.bin` with a
 * `# payload not included: <reason>` line first when it is binary, truncated or was not captured.
 *
 * The protocol version comes from the exchange's CONNECT (3.1.1 when it was not captured). Comment lines come
 * first: a TLS note (`mqtts://`, `wss://` or port 8883) saying to add `--cafile` or `--insecure`; for MQTT over a
 * websocket, that mosquitto_pub sends plain MQTT; and with a username, that the password is not included. The
 * password is never part of the command.
 */
fun mosquittoPub(e: Exchange, packet: MqttPacket): String {
    require(packet.type == MqttType.Publish) { "Only a PUBLISH can be sent again, not ${packet.type}" }
    val connect = e.mqtt.firstOrNull { it.type == MqttType.Connect }?.connect
    val version = when (connect?.level) {
        3 -> "mqttv31"
        5 -> "mqttv5"
        else -> "mqttv311"
    }
    val (port, tls) = mqttPort(e.url)
    val comments = StringBuilder()
    if (tls) comments.append("# TLS: add --cafile <broker CA file>, or --insecure to skip certificate checks\n")
    if (e.kind == Kind.WebSocket) {
        comments.append("# captured over a websocket (").append(e.url).append("); mosquitto_pub sends plain MQTT\n")
    }
    val user = connect?.username
    if (user != null) comments.append("# password not included\n")
    // MQTT 5 topic alias set before the capture saw it: the PUBLISH carries no topic of its own.
    val topic = packet.topic?.takeIf { it.isNotEmpty() } ?: "TOPIC".also {
        val alias = packet.properties["Topic Alias"]
        comments.append(if (alias != null) "# topic alias $alias: " else "# ")
            .append("its topic was not captured; put the topic in -t\n")
    }

    val tap = packet.payload
    val payload: String = when {
        tap == null -> "-f payload.bin".also { comments.append("# payload not included: payload not captured\n") }
        tap.truncated -> "-f payload.bin".also { comments.append("# payload not included: ").append(TruncatedNote).append('\n') }
        else -> {
            val bytes = tap.bytes
            val text = utf8OrNull(bytes)?.takeUnless { it.contains('\u0000') }
            when {
                bytes.isEmpty() -> "-n"
                text == null -> "-f payload.bin".also { comments.append("# payload not included: binary payload\n") }
                else -> "-m ${bashQuote(text)}"
            }
        }
    }
    val cmd = StringBuilder("mosquitto_pub -h ").append(bashQuote(e.host)).append(" -p ").append(port)
        .append(" -t ").append(bashQuote(topic))
        .append(" -q ").append((packet.qos ?: 0).coerceIn(0, 2))
    if (packet.retain == true) cmd.append(" -r")
    cmd.append(" -V ").append(version)
    if (user != null) cmd.append(" -u ").append(bashQuote(user))
    cmd.append(" \\\n  ").append(payload)
    return comments.append(cmd).toString()
}
