package com.programmersbox.scrcpyviewer.capture

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExportsTest {
    private fun tap(bytes: ByteArray, cap: Int = 2 * 1024 * 1024) = BodyTap(cap).also { it.append(bytes, 0, bytes.size) }

    private fun ex(
        method: String = "GET",
        url: String = "https://api.example.com/v1/items?x=1&y=two",
        kind: Kind = Kind.Http,
        reqHeaders: List<Pair<String, String>> = emptyList(),
        resHeaders: List<Pair<String, String>> = emptyList(),
        req: BodyTap? = null,
        res: BodyTap? = null,
        ws: List<WsMessage> = emptyList(),
        status: Int? = 200,
    ) = Exchange(
        id = 1, uid = 10, method = method, url = url, host = "api.example.com", status = status, kind = kind,
        requestHeaders = reqHeaders, responseHeaders = resHeaders, requestBody = req, responseBody = res,
        wsMessages = ws, startedAt = 1_700_000_000_000, timing = Timing(5, 7, 40, 90), bytesUp = 10, bytesDown = 20,
        error = null,
    )

    @Test
    fun getWithQuery() {
        val e = ex(
            reqHeaders = listOf(
                "Host" to "api.example.com", "Accept" to "application/json", "Content-Length" to "0",
                "Connection" to "keep-alive", "Accept-Encoding" to "gzip",
            ),
        )
        assertEquals(
            "curl 'https://api.example.com/v1/items?x=1&y=two' \\\n  -H 'Accept: application/json' \\\n  --compressed",
            curlBash(e),
        )
        assertEquals(
            "curl.exe ^\"https://api.example.com/v1/items?x=1^&y=two^\" ^\n  -H ^\"Accept: application/json^\" ^\n  --compressed",
            curlCmd(e),
        )
    }

    @Test
    fun postQuotingBothShells() {
        val body = "{\"t\":\"it's \\\"ok\\\" 100% ^x\\nnext\"}"
        val e = ex(
            method = "POST",
            reqHeaders = listOf("Content-Type" to "application/json", "X-Q" to "it's"),
            req = tap(body.toByteArray()),
        )
        assertEquals(
            "curl -X POST 'https://api.example.com/v1/items?x=1&y=two' \\\n" +
                "  -H 'Content-Type: application/json' \\\n" +
                "  -H 'X-Q: it'\\''s' \\\n" +
                "  --data-raw '{\"t\":\"it'\\''s \\\"ok\\\" 100% ^x\\nnext\"}'",
            curlBash(e),
        )
        assertEquals(
            "curl.exe -X POST ^\"https://api.example.com/v1/items?x=1^&y=two^\" ^\n" +
                "  -H ^\"Content-Type: application/json^\" ^\n" +
                "  -H ^\"X-Q: it's^\" ^\n" +
                "  --data-raw ^\"^{\\^\"t\\^\":\\^\"it's ^\\^\\\\^\"ok^\\^\\\\^\" 100^% ^^x^\\nnext\\^\"^}^\"",
            curlCmd(e),
        )
    }

    @Test
    fun cmdAmpersandBodyStaysInsideEscapes() {
        val e = ex(method = "POST", req = tap("{\"a\":\"x&y\"}".toByteArray()))
        val out = curlCmd(e)
        assertTrue(out.endsWith("--data-raw ^\"^{\\^\"a\\^\":\\^\"x^&y\\^\"^}^\""), out)
        assertNoBareMetachars(out)
    }

    @Test
    fun cmdMetacharactersAreCaretEscaped() {
        val e = ex(method = "POST", req = tap("^x %PATH% <b> a|b !x!".toByteArray()))
        val out = curlCmd(e)
        assertTrue(out.endsWith("--data-raw ^\"^^x %^PATH^% ^<b^> a^|b ^!x^!^\""), out)
        assertNoBareMetachars(out)
    }

    private fun assertNoBareMetachars(out: String) {
        for (line in out.lines()) {
            val body = line.removeSuffix(" ^")
            var i = 0
            while (i < body.length) {
                val c = body[i]
                if (c == '^') { i += 2; continue }
                assertTrue(c !in "&|<>", "bare $c in: $line")
                i++
            }
        }
    }

    @Test
    fun realNewlineBodyInlineInBashButFileInCmd() {
        val e = ex(method = "POST", req = tap("a'b \"c\" 100% ^x\nnext".toByteArray()))
        assertTrue(curlBash(e).endsWith("--data-raw 'a'\\''b \"c\" 100% ^x\nnext'"))
        val cmd = curlCmd(e)
        assertTrue(cmd.startsWith("REM body not included: "), cmd)
        assertTrue(cmd.contains("--data-binary @body.bin"))
    }

    @Test
    fun binaryAndTruncatedBodiesAreNeverInlined() {
        val bin = ex(method = "POST", req = tap(byteArrayOf(0x1f, 0x8b.toByte(), 0xff.toByte(), 0xc3.toByte(), 0x28)))
        val b = curlBash(bin)
        assertTrue(b.startsWith("# body not included: binary body\n"), b)
        assertTrue(b.contains("--data-binary @body.bin"))
        assertTrue(!b.contains("--data-raw"))
        val trunc = ex(method = "POST", req = tap("x".repeat(20).toByteArray(), cap = 10))
        val t = curlBash(trunc)
        assertTrue(t.startsWith("# body not included: truncated at 2 MB\n"), t)
        assertTrue(t.contains("--data-binary @body.bin"))
    }

    @Test
    fun encryptedExchangeGivesComment() {
        val e = ex(kind = Kind.Encrypted, url = "api.example.com:443", status = null)
        assertEquals("# encrypted tunnel: request not visible\ncurl 'https://api.example.com/'", curlBash(e))
    }

    @Test
    fun bashOutputRunsAndSendsExactBytes() {
        if (!File("/bin/bash").exists()) return
        var got: ByteArray? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            got = x.requestBody.readBytes()
            x.sendResponseHeaders(200, -1)
            x.close()
        }
        server.start()
        try {
            val body = "it's \"ok\" 100% ^x\nnext \$HOME `id` \\n"
            val url = "http://127.0.0.1:${server.address.port}/p?a=1&b=2"
            val e = ex(
                method = "POST", url = url, reqHeaders = listOf("Content-Type" to "text/plain"),
                req = tap(body.toByteArray()),
            )
            val script = File.createTempFile("curl", ".sh").apply { deleteOnExit() }
            script.writeText(curlBash(e) + " --max-time 5 -s\n")
            val syntax = ProcessBuilder("bash", "-n", script.path).redirectErrorStream(true).start()
            assertTrue(syntax.waitFor(10, TimeUnit.SECONDS))
            assertEquals(0, syntax.exitValue(), syntax.inputStream.readBytes().decodeToString())
            if (ProcessBuilder("bash", "-c", "command -v curl").start().waitFor() != 0) return
            val run = ProcessBuilder("bash", script.path).redirectErrorStream(true).start()
            assertTrue(run.waitFor(20, TimeUnit.SECONDS))
            assertEquals(0, run.exitValue(), run.inputStream.readBytes().decodeToString())
            assertContentEquals(body.toByteArray(), got)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun bashSyntaxWithUnreachableUrl() {
        // Like bashOutputRunsAndSendsExactBytes: only where a real /bin/bash runs. On Windows `bash` on the PATH is the
        // WSL launcher or Git Bash, which can't take the Windows temp path (and WSL may have no distro at all).
        if (!File("/bin/bash").exists()) return
        val e = ex(method = "POST", url = "http://127.0.0.1:1/", req = tap("it's".toByteArray()))
        val script = File.createTempFile("curl", ".sh").apply { deleteOnExit() }
        script.writeText(curlBash(e) + " --max-time 1\n")
        val p = ProcessBuilder("bash", "-n", script.path).redirectErrorStream(true).start()
        assertTrue(p.waitFor(10, TimeUnit.SECONDS))
        assertEquals(0, p.exitValue(), p.inputStream.readBytes().decodeToString())
    }

    @Test
    fun harHasHttpAndWebSocketEntries() {
        val http = ex(
            method = "POST", reqHeaders = listOf("Content-Type" to "application/json"),
            resHeaders = listOf("Content-Type" to "application/json; charset=utf-8"),
            req = tap("{\"a\":1}".toByteArray()), res = tap("{\"ok\":true}".toByteArray()),
        )
        val ws = ex(
            kind = Kind.WebSocket, url = "wss://api.example.com/socket", status = 101,
            ws = listOf(
                WsMessage(true, 1, "hi", 2, 1_700_000_001_500),
                WsMessage(false, 2, null, 4, 1_700_000_002_000),
            ),
        ).copy(id = 2)
        val root = Json.parseToJsonElement(harJson(listOf(http, ws), "1.2.3")).jsonObject
        val log = root["log"]!!.jsonObject
        assertEquals("1.2", log["version"]!!.jsonPrimitive.content)
        assertEquals("Scrcpy Vwr", log["creator"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("1.2.3", log["creator"]!!.jsonObject["version"]!!.jsonPrimitive.content)
        val entries = log["entries"]!!.jsonArray
        assertEquals(2, entries.size)
        val e0 = entries[0].jsonObject
        for (k in listOf("startedDateTime", "time", "request", "response", "cache", "timings")) assertNotNull(e0[k], k)
        assertTrue(e0["startedDateTime"]!!.jsonPrimitive.content.matches(Regex("""\d{4}-\d\d-\d\dT.*([+-]\d\d:\d\d|Z)""")))
        assertEquals("{\"a\":1}", e0["request"]!!.jsonObject["postData"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("{\"ok\":true}", e0["response"]!!.jsonObject["content"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("40", e0["timings"]!!.jsonObject["wait"]!!.jsonPrimitive.content)
        assertEquals("-1", e0["timings"]!!.jsonObject["dns"]!!.jsonPrimitive.content)
        assertNull(e0["_webSocketMessages"])
        val msgs = entries[1].jsonObject["_webSocketMessages"]!!.jsonArray
        assertEquals(2, msgs.size)
        val m0 = msgs[0].jsonObject
        assertEquals("send", m0["type"]!!.jsonPrimitive.content)
        assertEquals(1_700_000_001.5, m0["time"]!!.jsonPrimitive.content.toDouble())
        assertEquals("1", m0["opcode"]!!.jsonPrimitive.content)
        assertEquals("hi", m0["data"]!!.jsonPrimitive.content)
        assertEquals("receive", msgs[1].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun harTruncatedCommentAndBase64() {
        val big = ex(res = tap("x".repeat(30).toByteArray(), cap = 10), resHeaders = listOf("Content-Type" to "text/plain"))
        val c = Json.parseToJsonElement(harJson(listOf(big), "1")).jsonObject["log"]!!.jsonObject["entries"]!!
            .jsonArray[0].jsonObject["response"]!!.jsonObject["content"]!!.jsonObject
        assertEquals("truncated at 2 MB", c["comment"]!!.jsonPrimitive.content)
        val bin = ex(res = tap(byteArrayOf(0, 1, 2, 0xff.toByte())), resHeaders = listOf("Content-Type" to "image/png"))
        val c2 = Json.parseToJsonElement(harJson(listOf(bin), "1")).jsonObject["log"]!!.jsonObject["entries"]!!
            .jsonArray[0].jsonObject["response"]!!.jsonObject["content"]!!.jsonObject
        assertEquals("base64", c2["encoding"]!!.jsonPrimitive.content)
        assertEquals("AAEC/w==", c2["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun responseTextRules() {
        val gz = java.io.ByteArrayOutputStream().also { o ->
            java.util.zip.GZIPOutputStream(o).use { it.write("héllo".toByteArray()) }
        }
        assertEquals(
            "héllo",
            responseText(
                ex(
                    res = tap(gz.toByteArray()),
                    resHeaders = listOf("Content-Type" to "text/plain", "Content-Encoding" to "gzip"),
                ),
            ),
        )
        assertEquals(
            "h\u00e9",
            responseText(
                ex(
                    res = tap("h\u00e9".toByteArray(Charsets.ISO_8859_1)),
                    resHeaders = listOf("Content-Type" to "text/plain; charset=ISO-8859-1"),
                ),
            ),
        )
        assertNull(responseText(ex(res = tap(byteArrayOf(1, 2)), resHeaders = listOf("Content-Type" to "image/png"))))
        assertNull(responseText(ex(res = tap(byteArrayOf(1, 2)), resHeaders = listOf("Content-Type" to "application/x-protobuf"))))
        assertNull(responseText(ex(kind = Kind.Encrypted, res = tap("x".toByteArray()))))
        assertNull(responseText(ex()))
    }

    @Test
    fun harCarriesTheThrottledTime() {
        val shaped = ex().copy(timing = Timing(5, 7, 40, 90, addedMs = 544))
        val plain = ex().copy(id = 2)
        val entries = Json.parseToJsonElement(harJson(listOf(shaped, plain), "1.2.3")).jsonObject["log"]!!.jsonObject["entries"]!!.jsonArray
        assertEquals("544", entries[0].jsonObject["timings"]!!.jsonObject["_throttled"]!!.jsonPrimitive.content)
        assertNull(entries[1].jsonObject["timings"]!!.jsonObject["_throttled"])
    }
}
