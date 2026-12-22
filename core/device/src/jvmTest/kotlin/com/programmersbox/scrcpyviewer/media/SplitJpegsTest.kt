package com.programmersbox.scrcpyviewer.media

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class SplitJpegsTest {
    private fun jpeg(vararg body: Int) = (listOf(0xFF, 0xD8) + body.toList() + listOf(0xFF, 0xD9)).map { it.toByte() }.toByteArray()

    @Test
    fun twoWholeImagesAndACutOne() {
        val a = jpeg(1, 2, 0xFF, 0x00, 3)
        val b = jpeg(4)
        val cut = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 9, 9)
        val parts = splitJpegs(a + b + cut)
        assertEquals(2, parts.size)
        assertContentEquals(a, parts[0])
        assertContentEquals(b, parts[1])
    }
}
