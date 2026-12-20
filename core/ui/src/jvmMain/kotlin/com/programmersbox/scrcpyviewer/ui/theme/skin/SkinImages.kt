package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import com.programmersbox.scrcpyviewer.skins.SkinImageFiles
import com.programmersbox.scrcpyviewer.skins.hiDpi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** A decoded skin image. [scale] is 2 when it came from an `@2x` file: one image px of the skin is [scale] bitmap px. */
class SkinBitmap(val image: ImageBitmap, val scale: Int) {
    private val skia: Image by lazy {
        extraPixels.addAndGet(image.width.toLong() * image.height)
        Image.makeFromBitmap(image.asSkiaBitmap())
    }
    private val crops = ConcurrentHashMap<List<Int>, Image>()
    private val extraPixels = AtomicLong(0)

    /** Pixels this bitmap holds: its own, plus the Skia copy and every tile crop made from it. */
    internal fun footprint(): Long = image.width.toLong() * image.height + extraPixels.get()

    /** The (x, y, w, h) part of this bitmap as an image of its own, made once: a tiled region repeats it. */
    internal fun crop(x: Int, y: Int, w: Int, h: Int): Image {
        val key = listOf(x, y, w, h)
        crops[key]?.let { return it }
        val made = crops.getOrPut(key) {
            val source = skia
            val out = Bitmap().apply { allocN32Pixels(w, h) }
            Canvas(out).drawImageRect(source, Rect.makeXYWH(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), FilterMipmap(FilterMode.NEAREST, MipmapMode.NONE), null, true)
            extraPixels.addAndGet(w.toLong() * h * 2)
            Image.makeFromBitmap(out)
        }
        SkinImageCache.trim()
        return made
    }
}

/** Decoded skin images, keyed by file and stamp, dropping the least recently used past [MAX_PIXELS] pixels in all. */
object SkinImageCache {
    const val MAX_PIXELS = 64L * 1024 * 1024

    /** Test hook: runs on the IO thread before a file is decoded, so a test can hold a load open. */
    internal var beforeDecode: (suspend (Path) -> Unit)? = null

    private data class Key(val file: Path, val stamp: Long, val hiDpi: Boolean)

    private val entries = LinkedHashMap<Key, SkinBitmap>(16, 0.75f, true)
    private val inFlight = HashMap<Key, Deferred<SkinBitmap?>>()

    /** Decodes run here, not in the caller: a caller that leaves the composition must not cancel a decode others await. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Pixels held by every cached bitmap, crops and Skia copies included. */
    internal fun totalPixels(): Long = synchronized(this) { entries.values.sumOf { it.footprint() } }

    /** The cached bitmap for these arguments, or null. Never decodes: safe on the main thread. */
    fun peek(file: Path, stamp: Long, hiDpi: Boolean): SkinBitmap? = synchronized(this) { entries[Key(file, stamp, hiDpi)] }

    /**
     * [file] decoded (its `@2x` sibling when [hiDpi] and one exists), or null when it fails [SkinImageFiles.check] or
     * can't be decoded. [stamp] is the file's version: a new stamp is a new decode. Loads of one key that overlap
     * share one decode.
     */
    suspend fun load(file: Path, stamp: Long, hiDpi: Boolean): SkinBitmap? {
        val key = Key(file, stamp, hiDpi)
        val job = synchronized(this) {
            entries[key]?.let { return it }
            inFlight.getOrPut(key) {
                scope.async {
                    try {
                        beforeDecode?.invoke(file)
                        decode(file, hiDpi)?.also { store(key, it) }
                    } finally {
                        synchronized(this@SkinImageCache) { inFlight.remove(key) }
                    }
                }
            }
        }
        return job.await()
    }

    private fun store(key: Key, loaded: SkinBitmap) = synchronized(this) {
        entries[key] = loaded
        trim(keep = loaded)
    }

    /** Drops the least recently used bitmaps while the total is over [MAX_PIXELS]; [keep] is never dropped. */
    internal fun trim(keep: SkinBitmap? = null) = synchronized(this) {
        var total = entries.values.sumOf { it.footprint() }
        val it = entries.entries.iterator()
        while (total > MAX_PIXELS && it.hasNext()) {
            val oldest = it.next()
            if (oldest.value === keep) continue
            total -= oldest.value.footprint()
            it.remove()
        }
    }

    private fun decode(file: Path, hiDpi: Boolean): SkinBitmap? {
        val twice = if (hiDpi) SkinImageFiles.hiDpi(file).takeIf { SkinImageFiles.check(it) == null } else null
        val source = twice ?: file.takeIf { SkinImageFiles.check(it) == null } ?: return null
        return try {
            SkinBitmap(Image.makeFromEncoded(Files.readAllBytes(source)).toComposeImageBitmap(), if (twice != null) 2 else 1)
        } catch (e: Exception) {
            null
        }
    }
}

/** The bitmap for [fill], null while it loads or when it can't be read. Picks `@2x` on a 1.5x or denser display. */
@Composable
fun rememberSkinImage(fill: PartFill.Image): SkinBitmap? {
    val hiDpi = LocalDensity.current.density >= 1.5f
    // A cached image is there on the first composition; only a miss loads, and draws the default fill meanwhile.
    val state by produceState(SkinImageCache.peek(fill.file, fill.stamp, hiDpi), fill.file, fill.stamp, hiDpi) {
        value = SkinImageCache.peek(fill.file, fill.stamp, hiDpi) ?: SkinImageCache.load(fill.file, fill.stamp, hiDpi)
    }
    return state
}
