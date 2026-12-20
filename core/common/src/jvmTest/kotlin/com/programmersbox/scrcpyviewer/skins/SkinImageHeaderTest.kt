package com.programmersbox.scrcpyviewer.skins

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SkinImageHeaderTest {
    private val dir: Path = Files.createTempDirectory("skinhdr")

    private fun file(name: String, bytes: ByteArray) = dir.resolve(name).also { Files.write(it, bytes) }

    private fun png(w: Int, h: Int) =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()

    private fun jpeg(w: Int, h: Int, progressive: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val param = writer.defaultWriteParam.apply {
            if (progressive) progressiveMode = ImageWriteParam.MODE_DEFAULT
        }
        writer.output = ImageIO.createImageOutputStream(out)
        writer.write(null, IIOImage(BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), null, null), param)
        writer.dispose()
        return out.toByteArray()
    }

    @Test
    fun pngAndJpegPass() {
        assertNull(SkinImageFiles.check(file("a.png", png(4, 4))))
        assertNull(SkinImageFiles.check(file("a.jpg", jpeg(8, 8, false))))
    }

    @Test
    fun progressiveJpegReportsItsSize() {
        val bytes = jpeg(5000, 8, progressive = true)
        assertEquals("larger than 4096 × 4096 px", SkinImageFiles.check(file("p.jpg", bytes)))
        assertNull(SkinImageFiles.check(file("q.jpg", jpeg(40, 30, progressive = true))))
    }

    @Test
    fun jpegWithAppSegmentsBeforeSof() {
        val b = jpeg(5000, 8, false)
        val app = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 10, 1, 2, 3, 4, 5, 6, 7, 8)
        val withApp = b.copyOfRange(0, 2) + app + app + b.copyOfRange(2, b.size)
        assertEquals("larger than 4096 × 4096 px", SkinImageFiles.check(file("app.jpg", withApp)))
    }

    @Test
    fun jpegWithHugeMetadataBeforeSofStillReportsItsSize() {
        val b = jpeg(5000, 8, false)
        // 200 KB of EXIF and ICC in four segments, as a camera writes it: the SOF is far past the first 64 KB.
        val seg = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0xFF.toByte(), 0xFF.toByte()) + ByteArray(0xFFFF - 2)
        val big = b.copyOfRange(0, 2) + seg + seg + seg + b.copyOfRange(2, b.size)
        assertEquals("larger than 4096 × 4096 px", SkinImageFiles.check(file("exif.jpg", big)))
        val small = b.copyOfRange(0, 2) + seg + seg + seg + jpeg(40, 30, false).let { it.copyOfRange(2, it.size) }
        assertNull(SkinImageFiles.check(file("exif-ok.jpg", small)))
        assertEquals(40L to 30L, SkinImageFiles.size(dir.resolve("exif-ok.jpg")))
    }

    @Test
    fun badFilesAreNotImages() {
        val p = png(4, 4)
        assertEquals("not a PNG or JPEG image", SkinImageFiles.check(file("t.png", p.copyOf(20))))
        assertEquals("not a PNG or JPEG image", SkinImageFiles.check(file("t.jpg", jpeg(8, 8, false).copyOf(6))))
        assertEquals("not a PNG or JPEG image", SkinImageFiles.check(file("t.txt", "hello world, not an image at all".toByteArray())))
        assertEquals("missing", SkinImageFiles.check(dir.resolve("none.png")))
    }

    @Test
    fun sofPastTheHeaderWindowFails() {
        val big = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0xFF.toByte(), 0xFF.toByte()) + ByteArray(70_000)
        assertEquals("not a PNG or JPEG image", SkinImageFiles.check(file("far.jpg", big)))
    }
}
