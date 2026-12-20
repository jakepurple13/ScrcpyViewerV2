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

/** The first editor in [open] whose window has unsaved edits ([unsaved] holds cascades), or null when none has. */
fun firstUnsavedEditor(open: List<OpenEditor>, unsaved: Set<Int>): OpenEditor? = open.firstOrNull { it.cascade in unsaved }

/**
 * The open skin editor windows (hosted in `Main.kt`, one per skin). Opening a skin already open asks its window to
 * come forward ([focusRequests]) instead.
 *
 * Each window reports whether it has unsaved edits ([setUnsaved]). Quitting the app goes through [requestQuit]: each
 * editor with unsaved edits in turn comes forward and asks ([quitAsk]), and the quit goes on once none is left, or
 * stops at a Cancel.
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

    // Cascades of the windows with unsaved edits (or a save still running).
    private val _unsaved = MutableStateFlow<Set<Int>>(emptySet())
    val unsaved: StateFlow<Set<Int>> = _unsaved.asStateFlow()

    private val _quitAsk = MutableStateFlow<Int?>(null)

    /** During a quit, the cascade of the editor that must come forward and ask about its unsaved edits now. */
    val quitAsk: StateFlow<Int?> = _quitAsk.asStateFlow()

    // The quit waiting on the editors' answers.
    private var pendingQuit: (() -> Unit)? = null

    /** The window [cascade] has unsaved edits (or a save running) or not. */
    fun setUnsaved(cascade: Int, unsaved: Boolean) {
        synchronized(lock) { _unsaved.value = if (unsaved) _unsaved.value + cascade else _unsaved.value - cascade }
    }

    /**
     * Quits through [proceed] at once when no editor has unsaved edits. Otherwise the first such editor asks
     * ([quitAsk]); [quitAnswered] goes on to the next, and [proceed] runs once none is left. A request while one is
     * already asking is ignored.
     */
    fun requestQuit(proceed: () -> Unit) {
        synchronized(lock) {
            if (pendingQuit != null) return
            pendingQuit = proceed
        }
        quitStep()
    }

    /**
     * Editor [cascade] answered its quit prompt: saved or discarded ([keepGoing]), so the quit moves on to the next
     * unsaved editor, or cancelled, so the quit stops. An answer from an editor that wasn't asked is ignored.
     */
    fun quitAnswered(cascade: Int, keepGoing: Boolean) {
        synchronized(lock) {
            if (_quitAsk.value != cascade) return
            _quitAsk.value = null
            if (!keepGoing) {
                pendingQuit = null
                return
            }
            _unsaved.value = _unsaved.value - cascade
        }
        quitStep()
    }

    private fun quitStep() {
        val proceed = synchronized(lock) {
            val quit = pendingQuit ?: return
            val next = firstUnsavedEditor(_open.value, _unsaved.value)
            if (next != null) {
                _quitAsk.value = next.cascade
                return
            }
            pendingQuit = null
            quit
        }
        proceed()
    }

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

    /**
     * [editor] finished closing: it leaves the list, unless a new window for its skin has replaced it. When a quit was
     * asking it, the quit moves on to the next unsaved editor (or goes ahead).
     */
    fun closed(editor: OpenEditor) {
        val wasAsked = synchronized(lock) {
            if (_open.value.none { it == editor }) return
            _open.value = _open.value.filterNot { it == editor }
            closing -= editor.id
            _unsaved.value = _unsaved.value - editor.cascade
            (_quitAsk.value == editor.cascade).also { if (it) _quitAsk.value = null }
        }
        if (wasAsked) quitStep()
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
