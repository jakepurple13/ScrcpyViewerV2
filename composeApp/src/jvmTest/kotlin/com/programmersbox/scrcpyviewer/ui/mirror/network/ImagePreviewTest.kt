package com.programmersbox.scrcpyviewer.ui.mirror.network

import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImagePreviewTest {
    /** A PNG that declares [w] × [h] pixels: a valid header and nothing else (2 MB could say the same). */
    private fun pngDeclaring(w: Int, h: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        val ihdr = ByteArrayOutputStream().also {
            DataOutputStream(it).apply {
                writeInt(w)
                writeInt(h)
                writeByte(8) // bit depth
                writeByte(6) // RGBA
                writeByte(0)
                writeByte(0)
                writeByte(0)
            }
        }.toByteArray()
        fun chunk(type: String, data: ByteArray) = DataOutputStream(out).apply {
            writeInt(data.size)
            val typed = type.toByteArray() + data
            write(typed)
            writeInt(CRC32().apply { update(typed) }.value.toInt())
        }
        chunk("IHDR", ihdr)
        // A few compressed bytes: nowhere near the declared pixels, which is the point.
        val idat = ByteArrayOutputStream().also { DeflaterOutputStream(it).use { z -> z.write(ByteArray(64)) } }.toByteArray()
        chunk("IDAT", idat)
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    @Test
    fun aHugeDeclaredImageIsNotDecoded() {
        val preview = previewImage(pngDeclaring(20_000, 20_000))
        assertNull(preview.image)
        assertEquals("Too large to preview: 20000 × 20000", preview.note)
    }

    @Test
    fun aSmallImageDecodes() {
        val surface = Surface.makeRasterN32Premul(3, 2)
        val png = assertNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
        val preview = previewImage(png)
        val image = assertNotNull(preview.image)
        assertEquals(3, image.width)
        assertEquals(2, image.height)
        assertNull(preview.note)
    }

    @Test
    fun garbageIsNoImage() {
        val preview = previewImage(byteArrayOf(1, 2, 3))
        assertNull(preview.image)
        assertTrue(preview.note == null)
    }
}
