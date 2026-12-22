package com.programmersbox.scrcpyviewer.repro.open

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteRecursively

/**
 * One open repro window: [file], at cascade step [cascade] so it never lands on an open one. [id] tells windows of the
 * same file apart; [closing] is set while the window fades out, when opening the file again gives a new window.
 */
data class OpenReproWindow(val file: Path, val cascade: Int, val id: Int = 0, val closing: Boolean = false)

/**
 * The open repro windows, one per file; `Main.kt` shows one window per entry. Each window extracts its repro under
 * [cacheDir] and deletes that folder when it closes.
 */
class ReproWindows(val cacheDir: Path) {
    private val _open = MutableStateFlow<List<OpenReproWindow>>(emptyList())
    val open: StateFlow<List<OpenReproWindow>> = _open.asStateFlow()

    private val _focusRequests = MutableSharedFlow<Path>(extraBufferCapacity = 16)

    /** A file asked to open again: its window comes to the front. */
    val focusRequests: SharedFlow<Path> = _focusRequests.asSharedFlow()

    private var nextCascade = 0
    private var nextId = 0

    /** Opens [file] in its own window, or brings its open window to the front. */
    fun open(file: Path) {
        val key = file.toAbsolutePath().normalize()
        var added = false
        _open.update { list ->
            if (list.any { it.file == key && !it.closing }) list else {
                added = true
                list + OpenReproWindow(key, nextCascade++, nextId++)
            }
        }
        if (!added) _focusRequests.tryEmit(key)
    }

    /** [window] began fading out: opening its file again now gives a new window rather than focusing this one. */
    fun markClosing(window: OpenReproWindow) {
        _open.update { list -> list.map { if (it.id == window.id) it.copy(closing = true) else it } }
    }

    fun close(window: OpenReproWindow) {
        _open.update { list -> list.filterNot { it.id == window.id } }
        if (_open.value.isEmpty()) nextCascade = 0
    }

    init {
        // Folders left by a crash, or by a delete the system refused (a video still held open on Windows).
        @OptIn(kotlin.io.path.ExperimentalPathApi::class)
        runCatching { if (Files.exists(cacheDir)) cacheDir.deleteRecursively() }
    }

    /** A new, empty folder for one window to extract its repro into; it deletes the folder when it closes. */
    fun newWorkDir(): Path {
        Files.createDirectories(cacheDir)
        return Files.createTempDirectory(cacheDir, "open-")
    }

}

/**
 * Runs [block], which extracts into [workDir]; when it is cancelled or fails, [workDir] is deleted after [block] has
 * finished (blocking reads go on past a cancel and may write there late), and the error is thrown again.
 */
suspend fun <T> cleanedUpIfCancelled(workDir: Path, block: suspend () -> T): T = try {
    block()
} catch (e: Throwable) {
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    runCatching { workDir.deleteRecursively() }
    throw e
}
