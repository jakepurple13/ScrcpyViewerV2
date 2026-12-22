package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.media.VideoFrame
import androidx.compose.ui.graphics.ImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.math.roundToInt

/** [screenW] × [screenH] in the frame's orientation: a landscape frame of a portrait-natural screen swaps its sides. */
private fun oriented(screenW: Int, screenH: Int, frameW: Int, frameH: Int): Pair<Int, Int> =
    if ((frameW > frameH) != (screenW > screenH)) screenH to screenW else screenW to screenH

/** Tree bounds (screen pixels) on a [frameW] × [frameH] mirror frame of a [screenW] × [screenH] screen (`wm size`). */
fun treeToFrame(b: Bounds, screenW: Int, screenH: Int, frameW: Int, frameH: Int): Bounds {
    val (w, h) = oriented(screenW, screenH, frameW, frameH)
    val sx = frameW.toDouble() / w
    val sy = frameH.toDouble() / h
    return Bounds((b.left * sx).roundToInt(), (b.top * sy).roundToInt(), (b.right * sx).roundToInt(), (b.bottom * sy).roundToInt())
}

/** A frame pixel back to the screen pixel the tree measures in: [treeToFrame]'s inverse. */
fun frameToTree(x: Int, y: Int, screenW: Int, screenH: Int, frameW: Int, frameH: Int): Pair<Int, Int> {
    val (w, h) = oriented(screenW, screenH, frameW, frameH)
    return (x.toDouble() * w / frameW).roundToInt() to (y.toDouble() * h / frameH).roundToInt()
}

/**
 * The whole frame's pixels as ARGB, or null when it was already released. Only the raw byte copy runs inside the
 * frame's lock, which the video decoder waits on; the per-pixel conversion runs after it.
 */
fun VideoFrame.grab(): Pixels? = use { it.readBgra() }?.toPixels()

/** A bitmap's pixels as BGRA bytes: one fast copy, converted later. */
private class BgraBytes(val w: Int, val h: Int, val bytes: ByteArray)

private fun Bitmap.readBgra(): BgraBytes? {
    val w = width
    val h = height
    val bytes = readPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL), w * 4, 0, 0) ?: return null
    return BgraBytes(w, h, bytes)
}

/** [this] bitmap's pixels as ARGB, or null when they can't be read. */
fun Bitmap.toPixels(): Pixels? = readBgra()?.toPixels()

private fun BgraBytes.toPixels(): Pixels {
    return Pixels(w, h, IntArray(w * h) { i ->
        val o = i * 4
        (bytes[o + 3].toInt() and 0xFF shl 24) or (bytes[o + 2].toInt() and 0xFF shl 16) or
            (bytes[o + 1].toInt() and 0xFF shl 8) or (bytes[o].toInt() and 0xFF)
    })
}

/** An [ImageBitmap]'s pixels as ARGB (the mirror window's frame copy, for agents). */
fun ImageBitmap.toPixels(): Pixels {
    val argb = IntArray(width * height)
    readPixels(argb)
    return Pixels(width, height, argb)
}

/** A PNG's pixels (`screencap -p`); null when [bytes] is empty or isn't an image. */
fun pixelsFromPng(bytes: ByteArray): Pixels? {
    if (bytes.isEmpty()) return null
    val image = runCatching { Image.makeFromEncoded(bytes) }.getOrNull() ?: return null
    return image.use { img ->
        Bitmap().use { bitmap ->
            if (!bitmap.allocN32Pixels(img.width, img.height) || !img.readPixels(bitmap, 0, 0)) null else bitmap.toPixels()
        }
    }
}

/** The pixels inside [b] (frame pixels), clamped to the frame: empty when it lies outside. */
fun Pixels.region(b: Bounds): Pixels {
    val l = b.left.coerceIn(0, width)
    val t = b.top.coerceIn(0, height)
    val r = b.right.coerceIn(l, width)
    val bt = b.bottom.coerceIn(t, height)
    val w = r - l
    val h = bt - t
    return Pixels(w, h, IntArray(w * h) { i -> argb[(t + i / w) * width + l + i % w] })
}
