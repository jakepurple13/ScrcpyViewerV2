package com.programmersbox.scrcpyviewer.skins.editor

import androidx.lifecycle.ViewModel
import com.programmersbox.scrcpyviewer.skins.SkinEntry
import com.programmersbox.scrcpyviewer.skins.SkinError
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinJson
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.label
import com.programmersbox.scrcpyviewer.ui.common.defaultViewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.annotation.KoinViewModel
import java.nio.file.Path

/** What the preview shows: every part at once, or the Devices screen. */
enum class PreviewMode { AllParts, DevicesScreen }

/** Under 840 dp: what shows under the preview. */
enum class InspectOrCode { Inspect, Code }

/** Why the draft can't be used. [line] is null for an error that isn't in one place (a missing parent). */
data class DraftError(val message: String, val line: Int?)

/** The file changed under the editor (or went away). */
enum class DiskNotice { Changed, Deleted }

/** What the editor's parts list has picked. */
sealed interface SkinPart {
    data object ColorsAndType : SkinPart
    data class Slot(val slot: SkinSlot, val state: SkinState? = null) : SkinPart
}

/**
 * [looks] is the last draft that parsed and resolved; [error] says why the newest text didn't. [failure] says which of
 * save, duplicate or export failed last and why ("Couldn't save: <reason>"), until [SkinEditorViewModel.clearFailure].
 */
data class SkinEditorState(
    val id: SkinId? = null,
    val name: String = "",
    val fileName: String? = null,
    val readOnly: Boolean = false,
    val text: String = "",
    val savedText: String = "",
    val looks: SkinLooks? = null,
    /** The last draft that parsed; [notes] are the parser's notes about it (unknown keys and slots). */
    val file: SkinFile? = null,
    val notes: List<String> = emptyList(),
    val error: DraftError? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val previewDark: Boolean = false,
    val showCode: Boolean = false,
    val picked: SkinPart = SkinPart.ColorsAndType,
    val disk: DiskNotice? = null,
    val saving: Boolean = false,
    val failure: String? = null,
    /** The preview forces the picked slot and state. */
    val forcePreview: Boolean = true,
    val previewMode: PreviewMode = PreviewMode.AllParts,
    val inspectOrCode: InspectOrCode = InspectOrCode.Inspect,
) {
    val dirty: Boolean get() = text != savedText

    /** Save works: edits exist, it is no sample and no save is running. */
    val canSave: Boolean get() = dirty && !readOnly && !saving
}

/**
 * The draft of one skin: its text, a preview that follows it after a short pause, undo and redo, save, and the file
 * changing on disk. Call [open] once.
 */
@KoinViewModel
class SkinEditorViewModel(
    private val skins: SkinRepository,
    scope: CoroutineScope = defaultViewModelScope(),
) : ViewModel(scope) {
    private val scope = scope
    private val _state = MutableStateFlow(SkinEditorState())
    val state: StateFlow<SkinEditorState> get() = _state

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var pause: Job? = null

    /** The drag whose [editFile] calls make the current undo step. */
    private var gesture: Any? = null

    /** True from a burst's first keystroke until its re-parse; the burst's undo step is pushed at the start. */
    private var burst = false

    /** The text the repository last had for this skin: tells our own save from a change by someone else. */
    private var diskText = ""

    private var collector: Job? = null

    /** Whether [startPreviewIn] already set the preview's mode. */
    private var previewSeeded = false

    /**
     * Opens skin [id]. Called again with another id (Duplicate to edit moves a sample's window to its copy), it
     * starts over on that skin: text, history, notices and any pending re-parse are reset. The preview's mode and the
     * code view (and the narrow Inspect / Code choice) stay. The same id again does nothing.
     */
    fun open(id: SkinId) {
        val before = _state.value
        if (before.id == id) return
        collector?.cancel()
        pause?.cancel()
        burst = false
        undoStack.clear()
        redoStack.clear()
        val entry = skins.entries.value.firstOrNull { it.id == id }
        val text = entry?.text.orEmpty()
        diskText = text
        _state.value = SkinEditorState(
            id = id, name = displayName(entry, id), fileName = entry?.fileName, readOnly = id.isBuiltin,
            text = text, savedText = text, disk = if (entry == null) DiskNotice.Deleted else null,
            previewDark = before.previewDark, showCode = before.showCode, inspectOrCode = before.inspectOrCode,
            forcePreview = before.forcePreview, previewMode = before.previewMode,
        )
        reparse()
        collector = scope.launch { skins.entries.collect(::onEntries) }
    }

    /** Sets the text now; the preview follows after 300 ms of quiet. One undo step per burst of typing. */
    fun edit(text: String) {
        val s = _state.value
        if (s.readOnly || text == s.text) return
        gesture = null
        if (!burst) {
            burst = true
            push(undoStack, s.text)
            redoStack.clear()
        }
        _state.update { it.copy(text = text) }
        syncHistory()
        pause?.cancel()
        pause = scope.launch {
            delay(PAUSE_MS)
            burst = false
            reparse()
        }
    }

    /**
     * Sets the draft to [file], re-encoded, and resolves it at once. Calls with the same non-null [gesture] make one
     * undo step until [endGesture] or another gesture; a null gesture is a step per call. Refused for a sample or a
     * draft with an error.
     */
    fun editFile(file: SkinFile, gesture: Any? = null) {
        val s = _state.value
        if (s.readOnly || s.error != null) return
        if (burst) {
            // The caller's file predates typed text that hasn't parsed yet: show the typed draft, apply nothing.
            endBurst()
            reparse()
            return
        }
        val text = SkinJson.encode(file)
        if (text == s.text) return
        pause?.cancel()
        pause = null
        burst = false
        if (gesture == null || gesture != this.gesture) {
            push(undoStack, s.text)
            redoStack.clear()
        }
        this.gesture = gesture
        _state.update { it.copy(text = text) }
        syncHistory()
        reparse()
    }

    /** Ends the current drag, so the next [editFile] starts a new undo step. */
    fun endGesture() {
        gesture = null
    }

    fun toggleForcePreview() = _state.update { it.copy(forcePreview = !it.forcePreview) }

    fun setPreviewMode(mode: PreviewMode) = _state.update { it.copy(previewMode = mode) }

    fun setInspectOrCode(value: InspectOrCode) = _state.update {
        // Choosing Code also shows the wide code view; choosing Inspect leaves it as it was (the two are separate states).
        it.copy(inspectOrCode = value, showCode = it.showCode || value == InspectOrCode.Code)
    }

    /** The skins the inspector reads inherited values from (`extends`). */
    fun lookup(): (String) -> SkinFile? = skins.lookup()

    fun undo() = move(undoStack, redoStack)

    fun redo() = move(redoStack, undoStack)

    private fun move(from: ArrayDeque<String>, to: ArrayDeque<String>) {
        val next = from.removeLastOrNull() ?: return
        endBurst()
        push(to, _state.value.text)
        _state.update { it.copy(text = next) }
        syncHistory()
        reparse()
    }

    /** Back to the saved text, as one undo step. */
    fun revert() = replace(_state.value.savedText, savedToo = false)

    /** Takes the file's text as both the draft and the saved text (undoable). */
    fun reloadFromDisk() = replace(diskText, savedToo = true)

    /** Keeps the draft; the file's text becomes the saved text, so Revert goes there. */
    fun keepMine() {
        _state.update { it.copy(disk = null, savedText = if (_state.value.disk == DiskNotice.Changed) diskText else it.savedText) }
    }

    private fun replace(text: String, savedToo: Boolean) {
        endBurst()
        val old = _state.value.text
        if (old != text) {
            push(undoStack, old)
            redoStack.clear()
        }
        _state.update { it.copy(text = text, savedText = if (savedToo) text else it.savedText, disk = if (savedToo) null else it.disk) }
        syncHistory()
        reparse()
    }

    /**
     * Writes the draft. False when a save is already running, the draft has an error, the skin is a sample, or the
     * write failed ([failure] says why).
     */
    suspend fun save(): Boolean {
        if (_state.value.saving) return false
        endBurst()
        reparse()
        val s = _state.value
        val id = s.id
        if (id == null || s.readOnly || s.error != null) return false
        val previous = s.savedText
        // Pretty JSON when nothing would be lost; the text as typed when the draft holds entries the file model drops.
        val file = s.file
        val out = if (s.notes.isEmpty() && file != null) SkinJson.encode(file) else s.text
        if (out != s.text) {
            push(undoStack, s.text)
            redoStack.clear()
            syncHistory()
        }
        // Marked saved before the write, so the rescan it triggers reads as our own change.
        _state.update { it.copy(saving = true, text = out, savedText = out, failure = null) }
        val result = withContext(Dispatchers.IO) { skins.save(id, out) }
        return if (result.isSuccess) {
            _state.update { it.copy(saving = false, disk = null) }
            true
        } else {
            _state.update { it.copy(saving = false, savedText = previous, failure = failed("save", result.exceptionOrNull())) }
            false
        }
    }

    fun togglePreviewDark() = _state.update { it.copy(previewDark = !it.previewDark) }

    /** The preview's first mode (the user's own, light or dark): only the first call counts, so a toggle sticks. */
    fun startPreviewIn(dark: Boolean) {
        if (previewSeeded) return
        previewSeeded = true
        _state.update { it.copy(previewDark = dark) }
    }

    /** Shows the code view (a refused save opens it, so its error shows). */
    fun showCode() = _state.update { it.copy(showCode = true) }

    fun toggleCode() = _state.update { it.copy(showCode = !it.showCode) }

    fun pick(part: SkinPart) = _state.update { it.copy(picked = part) }

    fun clearFailure() = _state.update { it.copy(failure = null) }

    /** Copies the SAVED skin (not unsaved edits) as "<name> copy"; its id, or null with [SkinEditorState.failure] set. */
    suspend fun duplicate(): SkinId? {
        val id = _state.value.id ?: return null
        val result = withContext(Dispatchers.IO) { skins.duplicate(id) }
        result.exceptionOrNull()?.let { e -> _state.update { it.copy(failure = failed("duplicate", e)) } }
        return result.getOrNull()
    }

    /** `"vwrskin"` when the saved skin exports as a package (it uses images), else `"json"`. */
    fun exportExtension(): String = _state.value.id?.let(skins::exportExtension) ?: "json"

    /**
     * Writes the SAVED skin to [to], with user parents folded in by the repository. Unsaved edits are not exported;
     * a failure lands in [SkinEditorState.failure].
     */
    suspend fun export(to: Path) {
        val id = _state.value.id ?: return
        val result = withContext(Dispatchers.IO) { skins.export(id, to) }
        result.exceptionOrNull()?.let { e -> _state.update { it.copy(failure = failed("export", e)) } }
    }

    private fun failed(what: String, e: Throwable?) = "Couldn't $what: ${e?.message ?: "Unknown error"}"

    /** The skin's name; with none (the file is missing or unnamed), its file name, else its id. */
    private fun displayName(entry: SkinEntry?, id: SkinId) =
        entry?.name?.takeIf { it.isNotBlank() } ?: entry?.fileName ?: id.value

    private fun onEntries(entries: List<SkinEntry>) {
        val s = _state.value
        val id = s.id ?: return
        val entry = entries.firstOrNull { it.id == id }
        if (entry == null) {
            if (s.disk != DiskNotice.Deleted) _state.update { it.copy(disk = DiskNotice.Deleted) }
            return
        }
        val wasDeleted = s.disk == DiskNotice.Deleted
        if (entry.text == diskText && !wasDeleted) return
        diskText = entry.text
        when {
            entry.text == s.savedText -> if (wasDeleted) _state.update { it.copy(disk = null) }
            !s.dirty -> replace(entry.text, savedToo = true)
            else -> _state.update { it.copy(disk = DiskNotice.Changed) }
        }
    }

    private fun endBurst() {
        gesture = null
        pause?.cancel()
        pause = null
        burst = false
    }

    private fun push(stack: ArrayDeque<String>, text: String) {
        stack.addLast(text)
        if (stack.size > MAX_HISTORY) stack.removeFirst()
    }

    private fun syncHistory() = _state.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }

    /** Parses and resolves the draft now; keeps the last good looks when it fails. */
    private fun reparse() {
        val text = _state.value.text
        when (val parsed = SkinParser.parse(text)) {
            is SkinParse.Failed -> _state.update { it.copy(error = DraftError(parsed.message, parsed.line)) }
            is SkinParse.Ok -> {
                _state.update { it.copy(file = parsed.file, notes = parsed.notes) }
                val lookup = skins.lookup()
                val light = SkinResolver.resolve(parsed.file, false, lookup)
                val dark = SkinResolver.resolve(parsed.file, true, lookup)
                val failed = listOf(light, dark).firstOrNull { it !is SkinResolve.Ok }
                if (failed != null) {
                    _state.update { it.copy(name = parsed.file.name, error = DraftError(failed.toError().label(), null)) }
                } else {
                    val looks = SkinLooks((light as SkinResolve.Ok).spec, (dark as SkinResolve.Ok).spec)
                    _state.update { it.copy(name = parsed.file.name, looks = looks, error = null) }
                }
            }
        }
    }

    private fun SkinResolve.toError(): SkinError = when (this) {
        is SkinResolve.MissingParent -> SkinError.MissingParent(name)
        is SkinResolve.Cycle -> SkinError.Cycle(names)
        SkinResolve.TooDeep -> SkinError.TooDeep
        is SkinResolve.Ok -> error("not an error")
    }

    private companion object {
        const val PAUSE_MS = 300L
        const val MAX_HISTORY = 200
    }
}
