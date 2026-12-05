package com.programmersbox.scrcpyviewer.agent.tools

import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface

/** A PNG over this many bytes is sent as JPEG instead. */
internal const val MAX_PNG_BYTES = 1_000_000
private const val JPEG_QUALITY = 85

/** [image] scaled so its longest side is at most [maxSize] (never enlarged), keeping its aspect ratio. */
internal fun scaleToFit(image: Image, maxSize: Int): Image {
    val longest = maxOf(image.width, image.height)
    if (longest <= maxSize) return image
    val factor = maxSize.toDouble() / longest
    val w = (image.width * factor).toInt().coerceAtLeast(1)
    val h = (image.height * factor).toInt().coerceAtLeast(1)
    Surface.makeRasterN32Premul(w, h).use { surface ->
        surface.canvas.drawImageRect(
            image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()),
            SamplingMode.LINEAR, null, true,
        )
        return surface.makeImageSnapshot()
    }
}

/** The bytes and mime type to send an agent: PNG, or JPEG when the PNG is over [MAX_PNG_BYTES]. */
fun encodeForAgent(image: Image, maxSize: Int): Pair<ByteArray, String> {
    val scaled = scaleToFit(image, maxSize)
    try {
        val png = checkNotNull(scaled.encodeToData(EncodedImageFormat.PNG)) { "PNG encoding failed" }.bytes
        if (png.size <= MAX_PNG_BYTES) return png to "image/png"
        val jpeg = checkNotNull(scaled.encodeToData(EncodedImageFormat.JPEG, JPEG_QUALITY)) { "JPEG encoding failed" }.bytes
        return jpeg to "image/jpeg"
    } finally {
        if (scaled !== image) scaled.close()
    }
}
