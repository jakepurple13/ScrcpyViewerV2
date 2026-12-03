package com.programmersbox.scrcpyviewer.ui.common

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
import com.programmersbox.scrcpyviewer.files.ensurePrivateDir
import com.programmersbox.scrcpyviewer.files.transferCacheRoot
import dev.nucleusframework.application.NucleusWindow
import dev.nucleusframework.application.share
import dev.nucleusframework.application.shareAnchor
import dev.nucleusframework.share.ShareAnchor
import dev.nucleusframework.share.ShareError
import dev.nucleusframework.share.ShareException
import dev.nucleusframework.share.ShareRequest
import dev.nucleusframework.share.ShareRequestBuilder
import dev.nucleusframework.share.ShareSheet
import dev.nucleusframework.share.shareRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.UUID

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
    fun share(anchor: ShareAnchorRef? = null, prepare: suspend ShareRequestBuilder.() -> Unit) {
        if (busy || !supported) return
        busy = true
        // Read here, on the main thread, before the sheet or the layout can change.
        val point = anchor?.current()
        scope.launch {
            try {
                sharer.share(buildRequest(prepare), point)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ShareException) {
                onFailed(shareErrorText(e))
            } catch (e: IOException) {
                onFailed("Couldn't prepare the file to share")
            } finally {
                busy = false
            }
        }
    }
}

/**
 * [shareRequest] takes a plain lambda and its builder cannot be made outside the library, so the suspending [prepare]
 * runs inside it through [runBlocking] in the caller's own context: [prepare] stays on the caller's dispatcher, and the
 * thread that waits is a pool thread, not the UI one.
 */
private suspend fun buildRequest(prepare: suspend ShareRequestBuilder.() -> Unit): ShareRequest {
    val caller = currentCoroutineContext()
    return withContext(Dispatchers.Default) {
        shareRequest { runBlocking(caller) { prepare() } }
    }
}

@Composable
fun rememberShareLauncher(onFailed: (String) -> Unit = {}): ShareLauncher {
    val sharer = LocalSharer.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onFailed)
    return remember(sharer, scope) { ShareLauncher(sharer, scope) { latest(it) } }
}

/** Files handed to the share sheet. Each sits in its own folder so the recipient sees the real file name. */
object ShareFiles {
    fun dir(): Path = ensurePrivateDir(transferCacheRoot()).resolve("share").also { Files.createDirectories(it) }

    fun newFile(name: String): Path {
        val folder = dir().resolve(UUID.randomUUID().toString().take(8))
        Files.createDirectories(folder)
        return folder.resolve(name)
    }

    /** Empties the share folder: what was shared in an earlier run is no longer needed. Errors are ignored. */
    fun clearStale() {
        runCatching {
            Files.list(dir()).use { it.toList() }.forEach { entry ->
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
    else -> "Couldn't share: ${e.message}"
}
