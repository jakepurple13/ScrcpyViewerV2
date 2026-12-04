package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.files.FileTransferQueue
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.files.TransferJob
import com.programmersbox.scrcpyviewer.files.TransferKind
import com.programmersbox.scrcpyviewer.files.TransferProgress
import com.programmersbox.scrcpyviewer.files.isInsideHostDir
import com.programmersbox.scrcpyviewer.files.transferCacheRoot
import com.programmersbox.scrcpyviewer.files.pushTarget
import com.programmersbox.scrcpyviewer.files.requestsFor
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.NativeFileDialogs
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.nativeFileDialogs
import com.programmersbox.scrcpyviewer.ui.common.onPickerThread
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.nio.file.Files
import java.net.URI
import java.nio.file.Path
import java.nio.file.Paths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Native file pickers for Install APK… and Push file…, behind an interface so tests never open a window. */
interface TransferFileDialogs {
    /** APKs to install (multi-select); empty when cancelled. */
    suspend fun chooseApks(): List<Path>

    /** Files to push (multi-select); empty when cancelled. */
    suspend fun chooseFiles(pushTarget: String): List<Path>

    /** A computer folder to pull into; null when cancelled. */
    suspend fun chooseFolder(title: String): Path? = null
}

/** The platform's own open dialog through [NativeFileDialogs]; never touches the AWT toolkit. */
class NativeTransferFileDialogs(private val dialogs: NativeFileDialogs = nativeFileDialogs()) : TransferFileDialogs {
    override suspend fun chooseApks(): List<Path> = onPickerThread { dialogs.open("Install APK", listOf("apk"), multiple = true) }

    override suspend fun chooseFiles(pushTarget: String): List<Path> =
        onPickerThread { dialogs.open("Push to $pushTarget", emptyList(), multiple = true) }

    override suspend fun chooseFolder(title: String): Path? =
        onPickerThread { dialogs.open(title, emptyList(), multiple = false, directories = true).firstOrNull() }
}

/**
 * The window's install / push state: the queue (null without adb), the drag in progress and the progress label.
 * Snapshot state is written on the UI thread only (Compose drag-and-drop callbacks, effects).
 */
@Stable
class FileTransfers internal constructor(
    val queue: FileTransferQueue?,
    val pushTarget: String,
    /** Where files dragged out of the window wait ([transferCacheRoot]): such files are never taken back in. */
    private val cacheRoot: Path = transferCacheRoot(),
    /**
     * Where the drop hint is worked out ([drag]): launched on [hintScope] (the UI thread), the disk lookups on
     * [hintIo]. The defaults work it out at once, on the caller's thread (tests).
     */
    private val hintScope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
    private val hintIo: CoroutineContext = EmptyCoroutineContext,
    private val isDirectory: (Path) -> Boolean = Files::isDirectory,
    private val notify: (String) -> Unit,
) {
    /** The session is not Disconnected or Failed. */
    var connected by mutableStateOf(true)
        internal set

    /** Rows of the Files tab are being dragged out of the window (the OS drag runs). Plain: read by drop callbacks. */
    @Volatile
    var draggingOut = false
        internal set

    /**
     * A drag of [paths] is this window's own drag out (it runs, or every path is in the cache): dropping it back in
     * would push the cached copies onto the device, so drop targets refuse it.
     */
    fun isOwnDragOut(paths: List<Path>?): Boolean =
        draggingOut || !paths.isNullOrEmpty() && paths.all { isInsideHostDir(it, cacheRoot) }

    /** Files are being dragged over the window. */
    var dragging by mutableStateOf(false)
        internal set

    /** The dragged files, or null while the platform does not tell them before the drop. */
    var dragPaths by mutableStateOf<List<Path>?>(null)
        internal set

    /** "Installing app.apk…" / "Pushing 2 of 3: photo.jpg…" while the queue runs. */
    var progressLabel by mutableStateOf<String?>(null)
        internal set

    /** Install APK… / Push file… can be used and drops are accepted. */
    val enabled: Boolean get() = queue != null && connected

    /** The hint for [dragPaths] while transfers are enabled, worked out once per drag ([drag]); null until it is. */
    private var readyHint by mutableStateOf<DropHint?>(null)
    private var hintJob: Job? = null

    /**
     * The overlay to show, or null when nothing is dragged. Read in composition: never touches the disk (whether a
     * dragged path is a folder is looked up once, in [drag]).
     */
    val hint: DropHint?
        get() = when {
            !dragging -> null
            !enabled -> dropHint(null, pushTarget, connected = false)
            else -> readyHint
        }

    /**
     * A drag of [paths] is over the window: shows the overlay, its hint once worked out off the UI thread (it looks at
     * the disk). The same files again keep the hint they have.
     */
    internal fun drag(paths: List<Path>?) {
        dragging = true
        if (paths == dragPaths && (readyHint != null || hintJob?.isActive == true)) return
        dragPaths = paths
        readyHint = null
        hintJob?.cancel()
        hintJob = hintScope.launch {
            readyHint = withContext(hintIo) { dropHint(paths, pushTarget, connected = true, isDirectory) }
        }
    }

    /** The drag left, ended or dropped: no overlay. */
    internal fun endDrag() {
        dragging = false
        dragPaths = null
        hintJob?.cancel()
        hintJob = null
        readyHint = null
    }

    /** Queues [paths]; false when nothing was queued (no adb, device disconnected, empty list). */
    fun start(paths: List<Path>): Boolean {
        if (paths.isEmpty()) return false
        val q = queue
        if (q == null) {
            notify("adb is not available")
            return false
        }
        return q.enqueuePaths(paths).isNotEmpty()
    }

    /** Mirror of the queue's jobs (newest last), for the transfer tray. */
    var jobs by mutableStateOf<List<TransferJob>>(emptyList())
        internal set

    /** Jobs queued or running. */
    val runningCount: Int get() = jobs.count { it.active }
}

/**
 * Runs [pick] (Install APK... / Push file...) and queues what it returns on [transfers] as they are once the picker
 * closes, not at the click: a Reconnect while the picker is open replaces the transfers and cancels the old queue,
 * which would drop the files without a word.
 */
internal suspend fun pickAndStart(transfers: () -> FileTransfers, pick: suspend (pushTarget: String) -> List<Path>): Boolean {
    val paths = pick(transfers().pushTarget)
    return transfers().start(paths)
}

/**
 * The install / push queue of [session] (v5.0 `file_pusher.c`): one per session, cancelled (the running adb killed,
 * the rest dropped) when the window closes or a Reconnect replaces the session. Results go to [notify].
 */
@Composable
fun rememberFileTransfers(
    serial: String,
    session: ScrcpySession,
    adb: AdbClient?,
    notify: (String) -> Unit,
    telemetry: Telemetry = Telemetry.Noop,
): FileTransfers {
    val currentNotify by rememberUpdatedState(notify)
    val scope = remember(session) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    DisposableEffect(scope) { onDispose { scope.cancel() } }
    // The drop hint is written on the UI thread; its disk lookups run on IO.
    val uiScope = rememberCoroutineScope()
    val transfers = remember(session, adb) {
        val target = pushTarget(session.values)
        val queue = adb?.let {
            FileTransferQueue(
                serial, it, target,
                canTransfer = { session.status.value.isConnected() },
                scanFile = { path -> session.send(ControlMessage.ScanFile(path)) },
                scope = scope,
                telemetry = telemetry,
            )
        }
        FileTransfers(queue, target, hintScope = uiScope, hintIo = Dispatchers.IO) { currentNotify(it) }
    }
    LaunchedEffect(transfers) { session.status.collect { transfers.connected = it.isConnected() } }
    transfers.queue?.let { queue ->
        LaunchedEffect(queue) { queue.progress.collect { transfers.progressLabel = progressLabelOf(it) } }
        LaunchedEffect(queue) { queue.jobs.collect { transfers.jobs = it } }
        LaunchedEffect(queue) { queue.results.collect { currentNotify(it.message) } }
    }
    return transfers
}

/** The window's progress label for [progress]: none for a drag-out pull, which shows on the Files tab's drag ghost. */
internal fun progressLabelOf(progress: TransferProgress?): String? = progress?.takeUnless { it.request.dragOut }?.label

/** The session is neither Disconnected nor Failed. */
internal fun SessionStatus.isConnected() = this != SessionStatus.Disconnected && this != SessionStatus.Failed

/**
 * The window's file drop: file lists start a drag (the overlay shows [FileTransfers.hint]), and a drop feeds
 * [transfers] when [copyDropAction] allows it, as a COPY. While the pointer is [overSheet] it does nothing: no
 * overlay, no drop (the Files tab's own targets take drops there). Equal per [transfers], [overSheet] and [read], so
 * recomposing mid-drag keeps the drop node and its session. Runs on the UI thread.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal data class CopyOnlyFileDropTarget(
    private val transfers: FileTransfers,
    private val overSheet: (Offset) -> Boolean = { false },
    private val read: (DragAndDropEvent) -> DragData? = ::readDragData,
) : DragAndDropTarget {
    /** `shouldStartDragAndDrop`: only drags that carry files. */
    fun accepts(event: DragAndDropEvent): Boolean = hasFiles(event)

    override fun onStarted(event: DragAndDropEvent) = track(event, refresh = true)

    override fun onEntered(event: DragAndDropEvent) = track(event, refresh = true)

    override fun onMoved(event: DragAndDropEvent) = track(event, refresh = false)

    override fun onExited(event: DragAndDropEvent) = endDrag()

    override fun onEnded(event: DragAndDropEvent) = endDrag()

    override fun onDrop(event: DragAndDropEvent): Boolean {
        endDrag()
        if (isOverSheet(event)) return false
        copyDropAction(event.sourceActions(), hasFiles(event), transfers.enabled) ?: return false
        val paths = dropPaths(event, read)
        // The Files tab's own drag out, let go over the mirror: not a push of the cached copies.
        if (transfers.isOwnDragOut(paths)) return false
        event.acceptAsCopy()
        return paths != null && transfers.start(paths)
    }

    private fun hasFiles(event: DragAndDropEvent) = runCatching { read(event) is DragData.FilesList }.getOrDefault(false)

    private fun isOverSheet(event: DragAndDropEvent) = event.rootPosition()?.let(overSheet) == true

    // Over the sheet the overlay hides; back over the stage it shows again (reading the files only when it does).
    private fun track(event: DragAndDropEvent, refresh: Boolean) = when {
        isOverSheet(event) -> endDrag()
        refresh || !transfers.dragging -> startDrag(event)
        else -> Unit
    }

    private fun startDrag(event: DragAndDropEvent) {
        val paths = dropPaths(event, read)
        // No overlay for the window's own drag out: it never drops here.
        if (transfers.isOwnDragOut(paths)) return endDrag()
        transfers.drag(paths)
    }

    private fun endDrag() = transfers.endDrag()
}

/**
 * Makes this (the mirror window's root) a COPY-only drop target for files through Compose drag-and-drop, which the
 * AWT and Tao backends both feed. Drops install APKs and push other files through [transfers]; none while the pointer
 * is [overSheet] (root coordinates; pass a remembered function).
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.fileDropTarget(transfers: FileTransfers, overSheet: (Offset) -> Boolean = NoSheet): Modifier =
    fileDropTarget(transfers, overSheet, ::readDragData)

// One instance, so the target stays equal across recompositions.
private val NoSheet: (Offset) -> Boolean = { false }

/** [fileDropTarget] reading the drag's data through [read] (tests). */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.fileDropTarget(
    transfers: FileTransfers,
    overSheet: (Offset) -> Boolean,
    read: (DragAndDropEvent) -> DragData?,
): Modifier {
    val target = CopyOnlyFileDropTarget(transfers, overSheet, read)
    return dragAndDropTarget(shouldStartDragAndDrop = target::accepts, target = target)
}

/** The last shown [DropHint], kept while the overlay fades out (plain field: no snapshot write in composition). */
class DropHintHolder {
    var hint: DropHint? = null
}

private fun count(n: Int, noun: String) = "$n $noun" + if (n == 1) "" else "s"

/**
 * "Drop to install APK" / "Drop to push to /sdcard/Download/" / "Drop to install 1 APK and push 2 files".
 * [paths] is null when the platform does not tell the files before the drop.
 */
fun dropHint(paths: List<Path>?, pushTarget: String, connected: Boolean, isDirectory: (Path) -> Boolean = Files::isDirectory): DropHint {
    if (!connected) return DropHint("Device not connected", null, allowed = false)
    if (paths.isNullOrEmpty()) return DropHint("Drop to install APKs or push files to $pushTarget", null, allowed = true)
    val requests = requestsFor(paths, isDirectory)
    val apks = requests.count { it.kind == TransferKind.Install }
    val files = requests.size - apks
    return when {
        files == 0 -> DropHint(if (apks == 1) "Drop to install APK" else "Drop to install $apks APKs", TransferKind.Install, true)
        apks == 0 -> DropHint(
            if (files == 1) "Drop to push to $pushTarget" else "Drop to push ${count(files, "file")} to $pushTarget",
            TransferKind.Push, true,
        )
        else -> DropHint("Drop to install ${count(apks, "APK")} and push ${count(files, "file")}", null, true)
    }
}

