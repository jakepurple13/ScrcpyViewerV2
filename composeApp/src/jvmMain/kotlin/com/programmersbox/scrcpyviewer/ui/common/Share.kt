package com.programmersbox.scrcpyviewer.ui.common

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.files.DRAG_SWEEP_MIN_AGE_MILLIS
import com.programmersbox.scrcpyviewer.files.ensurePrivateDir
import com.programmersbox.scrcpyviewer.files.transferCacheRoot
import dev.nucleusframework.application.NucleusWindow
import dev.nucleusframework.application.share
import dev.nucleusframework.application.shareAnchor
import dev.nucleusframework.share.ShareAnchor
import dev.nucleusframework.share.ShareError
import dev.nucleusframework.share.ShareException
import dev.nucleusframework.share.ShareRequest
import dev.nucleusframework.share.ShareItem
import dev.nucleusframework.share.ShareSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Locale
import java.util.UUID

private val log = System.getLogger("Share")

/** Opens the system share sheet. A seam, so tests can record what would be shared. */
interface Sharer {
    val supported: Boolean
    suspend fun share(request: ShareRequest, anchor: ShareAnchor?)
}

/** Where there is no window to share from (previews, tests): not [supported], and [share] always fails. */
object UnsupportedSharer : Sharer {
    override val supported: Boolean = false
    override suspend fun share(request: ShareRequest, anchor: ShareAnchor?) {
        throw ShareException(ShareError.Unsupported)
    }
}

class NucleusSharer(private val window: NucleusWindow) : Sharer {
    override val supported: Boolean get() = ShareSheet.isSupported
    override suspend fun share(request: ShareRequest, anchor: ShareAnchor?) = window.share(request, anchor)
}

/** Provided by every [AppWindow][com.programmersbox.scrcpyviewer.ui.window.AppWindow]. */
val LocalSharer = staticCompositionLocalOf<Sharer> { UnsupportedSharer }

/** Keeps a button's position so the share sheet can point at it (macOS and Windows anchor the picker to it). */
class ShareAnchorRef internal constructor(private val density: Density) {
    private var coordinates: LayoutCoordinates? = null

    val modifier: Modifier = Modifier.onGloballyPositioned { coordinates = it }

    fun current(): ShareAnchor? = coordinates?.takeIf { it.isAttached }?.shareAnchor(density)
}

@Composable
fun rememberShareAnchor(): ShareAnchorRef {
    val density = LocalDensity.current
    return remember(density) { ShareAnchorRef(density) }
}

class ShareLauncher internal constructor(
    private val sharer: Sharer,
    private val scope: CoroutineScope,
    private val onFailed: (String) -> Unit,
) {
    val supported: Boolean get() = sharer.supported

    /** True from the click until the sheet is handed over (or fails): a second click meanwhile does nothing. */
    var busy: Boolean by mutableStateOf(false)
        private set

    /**
     * Builds the request with [prepare] (on the composition's dispatcher: do file work inside
     * `withContext(Dispatchers.IO)`) and opens the sheet. Ignored while [busy] or when not [supported].
     */
    fun share(anchor: ShareAnchorRef? = null, prepare: suspend ShareContent.() -> Unit) {
        if (busy || !supported) return
        busy = true
        // Read here, on the main thread, before the sheet or the layout can change.
        val point = anchor?.current()
        scope.launch {
            try {
                sharer.share(ShareContent().apply { prepare() }.build(), point)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ShareException) {
                onFailed(shareErrorText(e))
            } catch (e: IOException) {
                onFailed("Couldn't prepare the file to share")
            } catch (e: Exception) {
                log.log(System.Logger.Level.WARNING, "Sharing failed", e)
                onFailed("Couldn't share")
            } finally {
                busy = false
            }
        }
    }
}

/** What to share. Member names match Nucleus's builder; an empty one is rejected by the sharer (`ShareError.Empty`). */
class ShareContent {
    var title: String? = null
    private val items = mutableListOf<ShareItem>()

    fun text(text: String) {
        items += ShareItem.Text(text)
    }

    fun file(path: String, mimeType: String? = null) {
        items += ShareItem.File(path, mimeType)
    }

    internal fun build(): ShareRequest = ShareRequest(items.toList(), title)
}

@Composable
fun rememberShareLauncher(onFailed: (String) -> Unit = {}): ShareLauncher {
    val sharer = LocalSharer.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onFailed)
    return remember(sharer, scope) { ShareLauncher(sharer, scope) { latest(it) } }
}

/**
 * Fades a Share button's icon while [busy] (150 ms), so the disabled look doesn't snap. Snaps under reduce motion
 * ([motion] false); by default it follows [LocalReduceMotion].
 */
@Composable
fun Modifier.shareBusyFade(busy: Boolean, motion: Boolean = !LocalReduceMotion.current): Modifier {
    val alpha by animateFloatAsState(if (busy) 0.6f else 1f, if (motion) tween(150) else snap(), label = "shareBusy")
    return graphicsLayer { this.alpha = alpha }
}

/** Files handed to the share sheet. Each sits in its own folder so the recipient sees the real file name. */
object ShareFiles {
    fun dir(): Path = ensurePrivateDir(transferCacheRoot()).resolve("share").also { Files.createDirectories(it) }

    fun newFile(name: String): Path {
        val folder = dir().resolve(UUID.randomUUID().toString().take(8))
        Files.createDirectories(folder)
        return folder.resolve(name)
    }

    /**
     * Removes what was shared in an earlier run, keeping entries younger than [minAgeMillis]: another running
     * instance may have just handed them to a share sheet. Errors are ignored.
     */
    fun clearStale(minAgeMillis: Long = DRAG_SWEEP_MIN_AGE_MILLIS, now: Long = System.currentTimeMillis()) {
        runCatching {
            Files.list(dir()).use { it.toList() }.forEach { entry ->
                val modified = runCatching { Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toMillis() }
                    .getOrDefault(now)
                if (now - modified < minAgeMillis) return@forEach
                runCatching {
                    Files.walk(entry).use { walk -> walk.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
                }
            }
        }
    }
}

fun mimeFor(path: Path): String = when (path.fileName.toString().substringAfterLast('.', "").lowercase(Locale.ROOT)) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "mp4" -> "video/mp4"
    "zip" -> "application/zip"
    "txt" -> "text/plain"
    "logcat", "har", "json" -> "application/json"
    else -> "application/octet-stream"
}

fun shareErrorText(e: ShareException): String = when (e.error) {
    ShareError.NoHandler -> "No app can receive this"
    ShareError.Unsupported -> "Sharing isn't available here"
    ShareError.Io -> "Couldn't read the file to share"
    ShareError.AlreadyOpen -> "A share sheet is already open"
    else -> "Couldn't share: ${e.message}"
}
