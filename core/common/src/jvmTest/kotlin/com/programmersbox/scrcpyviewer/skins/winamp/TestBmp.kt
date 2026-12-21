package com.programmersbox.scrcpyviewer.skins.winamp

import java.io.ByteArrayOutputStream

/** Writes the BMP variants ImageIO can't. A test-only helper; pixels are 0xRRGGBB, rows listed top to bottom. */
object TestBmp {
    class Out {
        val b = ByteArrayOutputStream()
        fun u8(v: Int) = apply { b.write(v and 0xFF) }
        fun u16(v: Int) = apply { u8(v); u8(v shr 8) }
        fun u32(v: Int) = apply { u16(v); u16(v shr 16) }
        fun bytes(a: ByteArray) = apply { b.write(a) }
        fun toBytes(): ByteArray = b.toByteArray()
    }

    /** [rows] are top to bottom; stored bottom-up unless [topDown]. Each row is padded to 4 bytes. */
    fun packed(rows: List<ByteArray>, topDown: Boolean): ByteArray {
        val o = Out()
        for (r in if (topDown) rows else rows.reversed()) {
            o.bytes(r)
            repeat((4 - r.size % 4) % 4) { o.u8(0) }
        }
        return o.toBytes()
    }

    private fun bgr(c: Int, out: Out, alpha: Boolean) {
        out.u8(c).u8(c shr 8).u8(c shr 16)
        if (alpha) out.u8(0)
    }

    /**
     * A whole file. [headerSize] is 12, 40, 52, 56, 108 or 124. [masks] (R, G, B, A) go into the header from 52 up, or
     * right after a 40-byte header. [palette] is 0xRRGGBB, written as BGRX (BGR for the 12-byte header).
     */
    fun file(
        width: Int,
        height: Int,
        bpp: Int,
        data: ByteArray,
        headerSize: Int = 40,
        compression: Int = 0,
        palette: List<Int> = emptyList(),
        masks: IntArray? = null,
        topDown: Boolean = false,
    ): ByteArray {
        val h = Out()
        if (headerSize == 12) {
            h.u32(12).u16(width).u16(height).u16(1).u16(bpp)
        } else {
            h.u32(headerSize).u32(width).u32(if (topDown) -height else height).u16(1).u16(bpp).u32(compression)
            h.u32(data.size).u32(2835).u32(2835).u32(palette.size).u32(0)
            if (headerSize >= 52) {
                val m = masks ?: IntArray(4)
                for (i in 0 until if (headerSize >= 56) 4 else 3) h.u32(m[i])
            }
            while (h.b.size() < headerSize) h.u8(0)
        }
        val extra = Out()
        if (masks != null && headerSize == 40) for (i in 0 until 3) extra.u32(masks[i])
        val pal = Out()
        for (c in palette) bgr(c, pal, headerSize != 12)
        val offset = 14 + h.b.size() + extra.b.size() + pal.b.size()
        val total = offset + data.size
        return Out().u8('B'.code).u8('M'.code).u32(total).u32(0).u32(offset)
            .bytes(h.toBytes()).bytes(extra.toBytes()).bytes(pal.toBytes()).bytes(data).toBytes()
    }

    fun rgb24(rows: List<IntArray>): List<ByteArray> = rows.map { r -> Out().also { o -> r.forEach { bgr(it, o, false) } }.toBytes() }
    fun rgb32(rows: List<IntArray>): List<ByteArray> = rows.map { r -> Out().also { o -> r.forEach { bgr(it, o, true) } }.toBytes() }

    /** 1, 4 or 8 bits per index, high bits first. */
    fun indexed(rows: List<IntArray>, bpp: Int): List<ByteArray> = rows.map { r ->
        val o = Out()
        var acc = 0
        var n = 0
        for (i in r) {
            acc = (acc shl bpp) or i
            n += bpp
            if (n == 8) { o.u8(acc); acc = 0; n = 0 }
        }
        if (n > 0) o.u8(acc shl (8 - n))
        o.toBytes()
    }

    fun words16(rows: List<IntArray>): List<ByteArray> = rows.map { r -> Out().also { o -> r.forEach { o.u16(it) } }.toBytes() }
    fun words32(rows: List<IntArray>): List<ByteArray> = rows.map { r -> Out().also { o -> r.forEach { o.u32(it) } }.toBytes() }
}
