package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.programmersbox.scrcpyviewer.capture.BodyTap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * JSON highlighting runs on traffic: one long string value (a base64 image, a token, a big MQTT payload) must not
 * overflow the stack, and a formatting failure must leave plain text instead of closing the app.
 */
class JsonHighlightTest {
    private val p = NetPalette(dark = false)
    private val literal = Color.Blue

    /** The regex tokenizer [highlightJson] used to have: the reference for what normal JSON looks like. */
    private val oldToken = Regex(""""(?:[^"\\]|\\.)*"(\s*:)?|\b(true|false|null)\b|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?""")

    private fun oldHighlight(text: String): AnnotatedString = buildAnnotatedString {
        var at = 0
        for (m in oldToken.findAll(text)) {
            append(text, at, m.range.first)
            val color = when {
                m.value.startsWith("\"") -> if (m.groupValues[1].isNotEmpty()) p.key else p.string
                m.groupValues[2].isNotEmpty() -> literal
                else -> p.number
            }
            if (m.groupValues[1].isNotEmpty()) {
                withStyle(SpanStyle(color = color)) { append(m.value.substring(0, m.value.length - m.groupValues[1].length)) }
                append(m.groupValues[1])
            } else {
                withStyle(SpanStyle(color = color)) { append(m.value) }
            }
            at = m.range.last + 1
        }
        append(text, at, text.length)
    }

    private fun tap(text: String) = BodyTap().also { val b = text.toByteArray(); it.append(b, 0, b.size) }

    /** Runs [block] on a thread with a 1 MB stack (half the JVM default), so a per-character recursion shows. */
    private fun <T> onSmallStack(block: () -> T): T {
        var result: Result<T>? = null
        val t = Thread(null, { result = runCatching(block) }, "small-stack", 1024L * 1024)
        t.start()
        t.join()
        return result!!.getOrElse { fail("failed on a 1 MB stack: $it", it) }
    }

    private fun bigString(chars: Int) = "QUJD".repeat(chars / 4)

    @Test
    fun `normal JSON highlights as the regex tokenizer did`() {
        val samples = listOf(
            prettyJson(parseJsonOrNull("""{"a":1,"b":[true,false,null],"c":{"d":"e\"f\\g","n":-1.5e+3,"m":0.25,"z":-7}}""")!!),
            """{"key" : "value", "k2":"v", "escé": "\n\t", "num": 12abc, "w": truex, "x": nullish, "y": -.5}""",
            """["unterminated, "a\""" + "\n" + """b", "\x", 1e, 1.e5, 3E-2, _true, true_, true]""",
            "plain text with 42 and true and \"quoted\"   :  and \"key\"\n:",
            "\"open string never closed",
            "\"esc at end\\",
            "\"line\\\nbreak\"",
            "",
        )
        for (s in samples) {
            val want = oldHighlight(s)
            val got = highlightJson(s, p, literal)
            assertEquals(want.text, got.text, "text of $s")
            assertEquals(want.spanStyles, got.spanStyles, "colors of $s")
        }
    }

    @Test
    fun `a 200 KB and a 2 MB string value highlight without overflowing the stack`() {
        for (size in listOf(200 * 1024, 2 * 1024 * 1024)) {
            val text = "{\n  \"image\": \"${bigString(size)}\",\n  \"n\": 1\n}"
            val start = System.nanoTime()
            val out = onSmallStack { highlightJson(text, p, literal) }
            val ms = (System.nanoTime() - start) / 1_000_000
            assertEquals(text, out.text)
            assertEquals(listOf(p.key, p.string, p.key, p.number), out.spanStyles.map { it.item.color })
            assertTrue(ms < 2_000, "$size chars took $ms ms")
        }
    }

    @Test
    fun `an HTTP body with a 200 KB string value renders highlighted`() {
        val json = "{\"image\":\"${bigString(200 * 1024)}\",\"ok\":true}"
        val e = exchange(1, NOTES_UID).copy(responseBody = tap(json), responseHeaders = listOf("Content-Type" to "application/json"))
        for (mode in listOf(BodyMode.Response, BodyMode.Payload)) {
            val body = onSmallStack {
                renderBody(e.copy(requestBody = tap(json), requestHeaders = listOf("Content-Type" to "application/json")), mode, p, literal)
            }
            assertTrue(body.json, "$mode is JSON")
            val chunks = body.chunks!!
            assertTrue(chunks.joinToString("") { it.text }.contains("QUJDQUJD"), "$mode shows the string")
            assertTrue(chunks.any { c -> c.spanStyles.any { it.item.color == p.key } }, "$mode colors its keys")
        }
    }

    @Test
    fun `a superseded body render stops partway`() {
        // M18: switching exchanges cancels the old render; it must stop working, not run to the end on Default.
        val json = "[" + (1..20_000).joinToString(",\n") { "{\"n\":$it}" } + "]"
        val e = exchange(3, NOTES_UID).copy(responseBody = tap(json), responseHeaders = listOf("Content-Type" to "application/json"))
        var checks = 0
        var finished = false
        BodyWork.observer = { _, _ -> finished = true }
        try {
            kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> {
                renderBody(e, BodyMode.Response, p, literal) {
                    if (++checks == 3) throw kotlinx.coroutines.CancellationException("superseded")
                }
            }
        } finally {
            BodyWork.observer = null
        }
        assertEquals(3, checks)
        assertTrue(!finished, "the render never completed")
    }

    @Test
    fun `an MQTT payload with a 200 KB string value renders highlighted`() {
        val json = "{\"blob\":\"${bigString(200 * 1024)}\",\"n\":3}"
        val out = onSmallStack { renderPayload(tap(json), p, literal) }
        assertTrue(out.json && !out.binary)
        assertTrue(out.chunks!!.any { c -> c.spanStyles.any { it.item.color == p.key } }, "keys are colored")
    }

    @Test
    fun `JSON too deep to pretty print degrades to plain text`() {
        val deep = "[".repeat(100_000) + "]".repeat(100_000)
        val payload = onSmallStack { renderPayload(tap(deep), p, literal) }
        assertTrue(!payload.json && !payload.binary, "payload falls back to plain text")
        assertTrue(payload.chunks!!.first().text.startsWith("[[[["))
        val e = exchange(2, NOTES_UID).copy(responseBody = tap(deep), responseHeaders = listOf("Content-Type" to "application/json"))
        val body = onSmallStack { renderBody(e, BodyMode.Response, p, literal) }
        assertTrue(!body.json, "body falls back to plain text")
        assertTrue(body.chunks!!.first().text.startsWith("[[[["))
    }
}
