package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class BodiesTest {
    private val text = "hello hello hello body".toByteArray()

    @Test
    fun gzipDecodes() {
        val o = ByteArrayOutputStream()
        GZIPOutputStream(o).use { it.write(text) }
        assertContentEquals(text, decodeForDisplay(o.toByteArray(), "gzip").bytes)
        assertContentEquals(text, decodeForDisplay(o.toByteArray(), "GZIP").bytes)
    }

    @Test
    fun deflateDecodes() {
        val o = ByteArrayOutputStream()
        DeflaterOutputStream(o).use { it.write(text) }
        assertContentEquals(text, decodeForDisplay(o.toByteArray(), "deflate").bytes)
    }

    @Test
    fun unknownOrNullReturnsRaw() {
        assertContentEquals(text, decodeForDisplay(text, null).bytes)
        assertContentEquals(text, decodeForDisplay(text, "br").bytes)
        assertContentEquals(text, decodeForDisplay(text, "identity").bytes)
    }

    @Test
    fun corruptGzipReturnsRaw() {
        assertContentEquals(text, decodeForDisplay(text, "gzip").bytes)
    }

    @Test
    fun tapSnapshotsAreIndependentCopies() {
        val tap = BodyTap(cap = 4)
        tap.append(byteArrayOf(1, 2, 3), 0, 3)
        val snap = tap.bytes
        tap.append(byteArrayOf(4, 5, 6), 0, 3)
        assertEquals(3, snap.size)
        assertEquals(4, tap.bytes.size)
        assertEquals(6L, tap.total)
    }

    @Test
    fun brHasNote() {
        assertEquals("br-encoded body (not decoded)", decodeForDisplay(text, "br").note)
    }

    @Test
    fun gzipBombIsCapped() {
        val o = ByteArrayOutputStream()
        GZIPOutputStream(o).use { g ->
            val zeros = ByteArray(1 shl 20)
            repeat(256) { g.write(zeros) }
        }
        val d = decodeForDisplay(o.toByteArray(), "gzip")
        assertEquals(MaxDecodedBytes, d.bytes.size)
        assertEquals(true, d.truncated)
    }
}
