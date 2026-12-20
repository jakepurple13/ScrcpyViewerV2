package com.programmersbox.scrcpyviewer.skins.editor

import com.programmersbox.scrcpyviewer.skins.SkinId
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.koin.core.annotation.Singleton

/**
 * One open skin editor window: skin [id]'s editor. [cascade] counts up with each window opened, so a new window
 * never lands on an open one's offset.
 */
data class OpenEditor(val id: SkinId, val cascade: Int)

/**
 * The open skin editor windows (hosted in `Main.kt`, one per skin). Opening a skin already open asks its window to
 * come forward ([focusRequests]) instead.
 */
@Singleton
class SkinEditorWindows {
    private val lock = Any()

    // The next window's cascade step.
    private var nextCascade = 0

    private val _open = MutableStateFlow<List<OpenEditor>>(emptyList())
    val open: StateFlow<List<OpenEditor>> = _open.asStateFlow()

    private val _focusRequests = MutableSharedFlow<SkinId>(extraBufferCapacity = 16)

    /** A skin asked to open again: its window comes forward. */
    val focusRequests: SharedFlow<SkinId> = _focusRequests.asSharedFlow()

    // Ids whose window is fading out: opening one again gives it a new window rather than a focus request.
    private val closing = HashSet<SkinId>()

    /**
     * Opens [id] in its own window, or brings its window forward when it is already open. A window still closing is
     * replaced by a new one (a new [OpenEditor], so its host composes a fresh window).
     */
    fun open(id: SkinId) {
        val already = synchronized(lock) {
            val shown = _open.value.firstOrNull { it.id == id }
            when {
                shown == null -> {
                    _open.value = _open.value + OpenEditor(id, nextCascade++)
                    false
                }
                id in closing -> {
                    closing -= id
                    _open.value = _open.value.map { if (it === shown) OpenEditor(id, nextCascade++) else it }
                    false
                }
                else -> true
            }
        }
        if (already) _focusRequests.tryEmit(id)
    }

    /** [id]'s window started to close (its fade-out): an open meanwhile makes a new window. */
    fun closing(id: SkinId) {
        synchronized(lock) { if (_open.value.any { it.id == id }) closing += id }
    }

    /** [editor] finished closing: it leaves the list, unless a new window for its skin has replaced it. */
    fun closed(editor: OpenEditor) {
        synchronized(lock) {
            if (_open.value.none { it == editor }) return
            _open.value = _open.value.filterNot { it == editor }
            closing -= editor.id
        }
    }

    /**
     * [old]'s window now edits [new] (Duplicate to edit replaces a sample's window): the entry keeps its cascade.
     * An editor already open on [new] absorbs it instead, and [old]'s entry leaves.
     */
    fun retarget(old: SkinId, new: SkinId) {
        synchronized(lock) {
            val list = _open.value
            val from = list.firstOrNull { it.id == old } ?: return
            _open.value = if (list.any { it.id == new }) list - from
            else list.map { if (it === from) OpenEditor(new, from.cascade) else it }
            if (closing.remove(old)) closing += new
        }
    }
}
