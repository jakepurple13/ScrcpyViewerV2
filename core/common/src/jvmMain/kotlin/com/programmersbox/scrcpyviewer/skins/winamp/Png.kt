package com.programmersbox.scrcpyviewer.skins.winamp

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/** Writes [Pixels] as an 8-bit RGBA PNG without ImageIO. */
object Png {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun encode(p: Pixels): ByteArray {
        require(p.width > 0 && p.height > 0) { "A PNG needs at least one pixel." }
        val raw = ByteArray((p.width * 4 + 1) * p.height)
        var o = 0
        for (y in 0 until p.height) {
            raw[o++] = 0 // filter: none
            for (x in 0 until p.width) {
                val c = p.argb[y * p.width + x]
                raw[o++] = (c shr 16).toByte()
                raw[o++] = (c shr 8).toByte()
                raw[o++] = c.toByte()
                raw[o++] = (c ushr 24).toByte()
            }
        }
        val out = ByteArrayOutputStream()
        out.write(SIGNATURE)
        val ihdr = ByteArrayOutputStream()
        ihdr.int(p.width)
        ihdr.int(p.height)
        ihdr.write(byteArrayOf(8, 6, 0, 0, 0))
        chunk(out, "IHDR", ihdr.toByteArray())
        chunk(out, "IDAT", deflate(raw))
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun deflate(raw: ByteArray): ByteArray {
        val d = Deflater(Deflater.DEFAULT_COMPRESSION)
        try {
            d.setInput(raw)
            d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            return out.toByteArray()
        } finally {
            d.end()
        }
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        out.int(data.size)
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        out.int(crc.value.toInt())
    }

    private fun ByteArrayOutputStream.int(v: Int) {
        write(v ushr 24)
        write(v ushr 16)
        write(v ushr 8)
        write(v)
    }
}
