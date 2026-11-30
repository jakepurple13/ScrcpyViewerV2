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
        assertContentEquals(text, decodeForDisplay(o.toByteArray(), "gzip"))
        assertContentEquals(text, decodeForDisplay(o.toByteArray(), "GZIP"))
    }

    @Test
    fun deflateDecodes() {
        val o = ByteArrayOutputStream()
        DeflaterOutputStream(o).use { it.write(text) }
        assertContentEquals(text, decodeForDisplay(o.toByteArray(), "deflate"))
    }

    @Test
    fun unknownOrNullReturnsRaw() {
        assertContentEquals(text, decodeForDisplay(text, null))
        assertContentEquals(text, decodeForDisplay(text, "br"))
        assertContentEquals(text, decodeForDisplay(text, "identity"))
    }

    @Test
    fun corruptGzipReturnsRaw() {
        assertContentEquals(text, decodeForDisplay(text, "gzip"))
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
}
