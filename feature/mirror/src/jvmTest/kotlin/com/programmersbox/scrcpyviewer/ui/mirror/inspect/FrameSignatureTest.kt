package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.media.VideoFrame
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class FrameSignatureTest {
    private fun frame(color: Int, block: Int? = null) = VideoFrame.of(
        Bitmap().apply {
            allocN32Pixels(320, 640)
            erase(color)
            if (block != null) erase(block, org.jetbrains.skia.IRect.makeXYWH(0, 0, 160, 320))
        },
    )

    @Test
    fun signatureStableForSameFrame() = assertEquals(frameSignature(frame(0xFF336699.toInt())), frameSignature(frame(0xFF336699.toInt())))

    @Test
    fun signatureChangesWithContent() =
        assertNotEquals(frameSignature(frame(0xFF336699.toInt())), frameSignature(frame(0xFF336699.toInt(), block = 0xFFFFFFFF.toInt())))
}
