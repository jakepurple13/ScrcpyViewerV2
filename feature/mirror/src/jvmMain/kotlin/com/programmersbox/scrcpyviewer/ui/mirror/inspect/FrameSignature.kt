package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.media.VideoFrame

/** Samples per side of the grid [frameSignature] reads. */
private const val GRID = 16

/**
 * A cheap fingerprint of [frame]: a 16 × 16 grid of luminance, 4 bits each, hashed. Two frames that look the same give
 * the same value; null when the frame was already released.
 */
fun frameSignature(frame: VideoFrame): Long? = frame.use { bitmap ->
    var hash = -0x340d631b7bdddcdbL // FNV-1a 64 offset basis
    for (gy in 0 until GRID) {
        for (gx in 0 until GRID) {
            val c = bitmap.getColor((gx * 2 + 1) * bitmap.width / (GRID * 2), (gy * 2 + 1) * bitmap.height / (GRID * 2))
            val luma = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            hash = (hash xor (luma shr 4).toLong()) * 0x100000001b3L
        }
    }
    hash
}
