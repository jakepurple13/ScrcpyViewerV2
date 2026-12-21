package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** How long to wait for a request body upload to finish after its response ended. */
private const val UploadGraceMs = 2_000L

/**
 * Relays HTTP/1.1 exchanges on one app connection, kept alive, recording each one.
 *
 * With a [fixed] target (inside a `CONNECT` tunnel) every request goes to it. Without one (plain proxy requests)
 * each request names its origin, in absolute form or by its Host header, and the origin connection is reused while
 * the origin stays the same.
 */
internal class HttpSession(
    private val proxy: CaptureProxy,
    private val uid: Int,
    private val client: Socket,
    private val clientIn: CaptureInput,
    private val clientOut: CountingOutputStream,
    private val fixed: Target?,
    /** The full-tunnel flow's attribution, recorded on every exchange. */
    private val reason: UidReason? = null,
    /** An origin connection to [fixed] made before the first request (a full-tunnel flow connects before sniffing). */
    initial: Upstream? = null,
    /** See [Exchange.anyApp]. */
    private val anyApp: Boolean = false,
) {
    private var upstream: Upstream? = initial

    /** True until [initial] carried its first request: it is new, not a kept-alive connection the origin may drop. */
    private var initialUnused = initial != null

    /**
     * True when the app closed or reset the connection before sending a single request byte (not on an idle
     * timeout). Inside a MITM'd TLS tunnel that means the app refused our certificate after the handshake.
     */
    var hungUpBeforeRequest = false
        private set

    /** Serves requests until either side closes. [first] is a head already read, if any. */
    fun run(first: Pair<HttpHead, ByteArray>?) {
        try {
            var next = first ?: readFirstHead()
            while (next != null) {
                if (!exchange(next.first, next.second)) break
                client.soTimeout = proxy.timeouts.keepAliveIdleMs
                next = clientIn.readHeadRaw()
            }
        } finally {
            upstream?.close()
        }
    }

    private fun readFirstHead(): Pair<HttpHead, ByteArray>? {
        val head = try {
            clientIn.readHeadRaw()
        } catch (e: IOException) {
            if (e !is SocketTimeoutException && clientIn.bytesRead == 0L) hungUpBeforeRequest = true
            throw e
        }
        if (head == null && clientIn.bytesRead == 0L) hungUpBeforeRequest = true
        return head
    }

    private class Route(val target: Target, val url: String, val host: String, val forward: ByteArray)

    private fun route(method: String, requestTarget: String, version: String, head: HttpHead, raw: ByteArray): Route? {
        if (fixed != null) {
            val scheme = if (fixed.tls) "https" else "http"
            val name = fixed.sni ?: fixed.host
            val url = if (requestTarget.startsWith("/")) {
                "$scheme://${authority(name, fixed.port, if (fixed.tls) 443 else 80)}$requestTarget"
            } else {
                requestTarget
            }
            return Route(fixed, url, name, raw)
        }
        if (requestTarget.startsWith("http://", ignoreCase = true)) {
            val rest = requestTarget.substring("http://".length)
            val cut = rest.indexOfFirst { it == '/' || it == '?' }
            val auth = if (cut < 0) rest else rest.substring(0, cut)
            val path = when {
                cut < 0 -> "/"
                rest[cut] == '?' -> "/" + rest.substring(cut)
                else -> rest.substring(cut)
            }
            val (host, port) = parseAuthority(auth, 80) ?: return null
            // The one rewrite: absolute form to origin form, keeping the original line ending.
            val lineEnd = raw.indexOf('\n'.code.toByte())
            val ending = if (lineEnd > 0 && raw[lineEnd - 1] == '\r'.code.toByte()) "\r\n" else "\n"
            val forward = "$method $path $version$ending".toByteArray(Charsets.ISO_8859_1) +
                raw.copyOfRange(lineEnd + 1, raw.size)
            return Route(Target(host, port, tls = false, sni = null), requestTarget, host, forward)
        }
        if (requestTarget.startsWith("/")) {
            val hostHeader = head.header("Host") ?: return null
            val (host, port) = parseAuthority(hostHeader, 80) ?: return null
            return Route(Target(host, port, tls = false, sni = null), "http://$hostHeader$requestTarget", host, raw)
        }
        return null
    }

    /** Relays one exchange. Returns true when the connection can carry another. */
    private fun exchange(head: HttpHead, raw: ByteArray): Boolean {
        // The exchange has started: no proxy timeout on the app side (a slow upload is the app's business).
        client.soTimeout = 0
        val parts = head.startLine.split(' ', limit = 3)
        if (parts.size < 3) {
            writeStatus(clientOut, "400 Bad Request")
            return false
        }
        val (method, requestTarget, version) = parts
        val route = route(method, requestTarget, version, head, raw) ?: run {
            writeStatus(clientOut, "400 Bad Request")
            return false
        }
        val rec = proxy.newRecorder(uid, method, route.url, route.host, Kind.Http, reason, anyApp)
        val requestFraming = try {
            framingFor(head, isResponse = false, requestMethod = null)
        } catch (_: IOException) {
            rec.finish("Bad request") { it.copy(requestHeaders = head.headers) }
            writeStatus(clientOut, "400 Bad Request")
            return false
        }
        val requestTap = if (requestFraming == BodyFraming.None) null else BodyTap()
        rec.update { it.copy(requestHeaders = head.headers, requestBody = requestTap) }

        fun connected(u: Upstream) {
            upstream = u
            rec.attach(u.shape)
            rec.update { it.copy(timing = it.timing.copy(connectMs = u.connectMs, tlsMs = u.tlsMs)) }
        }

        val kept = upstream?.takeIf { it.target == route.target && !it.socket.isClosed }
        kept?.let { rec.attach(it.shape) }
        var reused = kept != null && !initialUnused
        if (kept != null && initialUnused) connected(kept)
        initialUnused = false
        var up: Upstream = kept ?: run {
            upstream?.close()
            upstream = null
            try {
                proxy.connectUpstream(route.target).also(::connected)
            } catch (e: IOException) {
                when {
                    e is UpstreamBlockedException -> {
                        rec.finish(BLOCKED_THIS_COMPUTER)
                        writeStatus(clientOut, "403 Forbidden")
                    }
                    // The run ended while connecting: the app's connection is going away too.
                    proxy.closed -> rec.finish("Interrupted")
                    // This computer doesn't trust the origin (corporate TLS inspection, a dev server's private CA),
                    // but the app may. Close without an answer, so the app retries; the retry is tunneled and the
                    // app's own trust decides.
                    fixed?.tls == true && isUntrustedCertificate(e) -> {
                        proxy.passThrough(fixed)
                        rec.finish(UNTRUSTED_ORIGIN) { it.copy(kind = Kind.Encrypted) }
                    }
                    else -> {
                        rec.finish(connectError(e))
                        writeStatus(clientOut, "502 Bad Gateway")
                    }
                }
                return false
            }
        }

        val downStart = clientOut.count
        var upStart = up.output.count
        var upload: Future<*>? = null
        fun bytes(e: Exchange) = e.copy(bytesUp = up.output.count - upStart, bytesDown = clientOut.count - downStart)

        fun send() {
            up.output.write(route.forward)
            up.output.flush()
        }

        // A kept-alive origin connection may have been closed by the origin while idle. Before any response byte,
        // and with no request body sent, redo the request once on a new connection.
        fun retry() {
            up.close()
            up = proxy.connectUpstream(route.target).also(::connected)
            reused = false
            upStart = 0
            send()
            up.socket.soTimeout = 0
        }

        try {
            try {
                send()
            } catch (e: IOException) {
                if (!reused) throw e
                retry()
            }
            if (requestTap != null) {
                val target = up
                upload = try {
                    proxy.executor.submit {
                        try {
                            copyBody(requestFraming, clientIn, target.output, requestTap)
                        } catch (e: IOException) {
                            // Unblocks the response read below, which then records the failure.
                            target.close()
                            throw e
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    // The proxy is closing: the exchange ends "Interrupted" below instead of staying pending.
                    throw IOException("The capture stopped")
                }
            }

            // No proxy timeout while the exchange is in progress: the app's own timeouts govern.
            up.socket.soTimeout = 0
            var ttfbSet = false
            while (true) {
                val canRetry = reused && upload == null && !ttfbSet
                var response = try {
                    up.input.readHeadRaw()
                } catch (e: IOException) {
                    if (!canRetry || e is SocketTimeoutException) throw e
                    null
                }
                if (response == null && canRetry) {
                    retry()
                    response = up.input.readHeadRaw()
                }
                if (response == null) throw IOException("Origin closed the connection")
                val (rh, rraw) = response
                val status = rh.startLine.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("Bad status line")
                if (!ttfbSet) {
                    ttfbSet = true
                    val ttfb = rec.sinceStartMs()
                    rec.update { it.copy(timing = it.timing.copy(ttfbMs = ttfb)) }
                }
                clientOut.write(rraw)
                clientOut.flush()
                if (status == 101) return upgrade(rec, head, rh, up, upload, ::bytes)
                if (status in 100..199) continue

                val responseTap = BodyTap()
                rec.update {
                    it.copy(status = status, responseHeaders = rh.headers, responseBody = responseTap)
                }
                val framing = framingFor(rh, isResponse = true, requestMethod = method)
                copyBody(framing, up.input, clientOut, responseTap)
                val uploadDone = awaitUpload(upload)
                rec.finish { bytes(it) }
                return uploadDone && framing != BodyFraming.UntilClose &&
                    !wantsClose(version, head) && !wantsClose(rh.startLine.substringBefore(' '), rh)
            }
        } catch (e: IOException) {
            upload?.cancel(true)
            rec.finish(if (e is SocketTimeoutException) "Timed out" else "Interrupted") { bytes(it) }
            return false
        }
    }

    /** Waits briefly for the request body to finish. False when it is still going (the connection must close). */
    private fun awaitUpload(upload: Future<*>?): Boolean {
        if (upload == null) return true
        return try {
            upload.get(UploadGraceMs, TimeUnit.MILLISECONDS)
            true
        } catch (_: TimeoutException) {
            upload.cancel(true)
            false
        } catch (e: ExecutionException) {
            throw (e.cause as? IOException) ?: IOException(e.cause)
        }
    }

    /** After a 101: relays both ways until either side closes, tapping websocket frames. Always ends the connection. */
    private fun upgrade(
        rec: ExchangeRecorder,
        request: HttpHead,
        response: HttpHead,
        up: Upstream,
        upload: Future<*>?,
        bytes: (Exchange) -> Exchange,
    ): Boolean {
        val websocket = request.header("Upgrade")?.contains("websocket", ignoreCase = true) == true
        rec.update {
            it.copy(
                status = 101,
                kind = if (websocket) Kind.WebSocket else Kind.Http,
                responseHeaders = response.headers,
            )
        }
        awaitUpload(upload)
        val extensions = response.header("Sec-WebSocket-Extensions").orEmpty()
        val deflate = extensions.contains("permessage-deflate", ignoreCase = true)
        val clock = System::currentTimeMillis
        // MQTT over websocket (`mqtt`, or `mqttv3.1` for 3.1): binary message payloads are MQTT packets.
        val mqtt = if (websocket && response.header("Sec-WebSocket-Protocol")?.trim()?.startsWith("mqtt", ignoreCase = true) == true) {
            mqttTaps(rec)
        } else {
            null
        }
        val outTap = if (websocket) {
            WsTap(
                outgoing = true, clock = clock,
                noContextTakeover = deflate && extensions.contains("client_no_context_takeover", ignoreCase = true),
                onBinary = mqtt?.let { it::feedUp },
                onBinaryBroken = mqtt?.let { it::breakUp },
                onMessage = rec::addMessage,
            )
        } else {
            null
        }
        val inTap = if (websocket) {
            WsTap(
                outgoing = false, clock = clock,
                noContextTakeover = deflate && extensions.contains("server_no_context_takeover", ignoreCase = true),
                onBinary = mqtt?.let { it::feedDown },
                onBinaryBroken = mqtt?.let { it::breakDown },
                onMessage = rec::addMessage,
            )
        } else {
            null
        }
        try {
            val clean = proxy.pipe(
                client, clientIn, clientOut, up.socket, up.input, up.output,
                onUp = outTap?.let { it::feed }, onDown = inTap?.let { it::feed },
            )
            rec.finish(if (clean) null else "Interrupted") { bytes(it) }
        } finally {
            outTap?.close()
            inTap?.close()
        }
        return false
    }

    private fun wantsClose(version: String, head: HttpHead): Boolean {
        val connection = head.headers.filter { it.first.equals("Connection", ignoreCase = true) }
            .flatMap { it.second.split(',') }.map { it.trim().lowercase() }
        if ("close" in connection) return true
        return version.equals("HTTP/1.0", ignoreCase = true) && "keep-alive" !in connection
    }
}
