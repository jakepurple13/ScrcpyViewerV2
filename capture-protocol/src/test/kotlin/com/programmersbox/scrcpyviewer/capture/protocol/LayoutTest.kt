package com.programmersbox.scrcpyviewer.capture.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class LayoutTest {
    @Test
    fun everyMessageRoundTrips() {
        val all = listOf(
            LayoutMessage.Hello("1.35.0", computer = "Studio Mac", offOnDisconnect = true),
            LayoutMessage.Dump(7),
            LayoutMessage.DumpResult(7, "<hierarchy rotation=\"0\"/>"),
            LayoutMessage.DumpFailed(8, "null root node"),
            LayoutMessage.Changed(1_234),
        )
        val out = ByteArrayOutputStream()
        all.forEach { writeLayout(out, it) }
        val input = ByteArrayInputStream(out.toByteArray())
        all.forEach { assertEquals(it, readLayout(input)) }
        assertNull(readLayout(input))
    }

    @Test
    fun aLineOverTheLimitIsRefused() {
        val line = ByteArray(MAX_LAYOUT_LINE + 1) { 'a'.code.toByte() } + '\n'.code.toByte()
        assertFailsWith<IOException> { readLayout(ByteArrayInputStream(line)) }
    }

    @Test
    fun aLargeDumpFitsUnderTheLimit() {
        val xml = "x".repeat(1024 * 1024)
        val out = ByteArrayOutputStream()
        writeLayout(out, LayoutMessage.DumpResult(1, xml))
        assertEquals(LayoutMessage.DumpResult(1, xml), readLayout(ByteArrayInputStream(out.toByteArray())))
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val line = """{"type":"Hello","appVersion":"1.35.0","later":1}""" + "\n"
        assertEquals(LayoutMessage.Hello("1.35.0"), readLayout(ByteArrayInputStream(line.toByteArray())))
    }

    @Test
    fun anUnknownTypeThrowsSerializationAndTheNextLineStillReads() {
        val input = """{"type":"FromTheFuture"}""" + "\n" + layoutLine(LayoutMessage.Changed(5)) + "\n"
        val s = input.byteInputStream()
        kotlin.test.assertFailsWith<kotlinx.serialization.SerializationException> { readLayout(s) }
        kotlin.test.assertEquals(LayoutMessage.Changed(5), readLayout(s))
    }
}
