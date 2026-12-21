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
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.SkinBorder
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinImageFiles
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import com.programmersbox.scrcpyviewer.skins.usesImages
import com.programmersbox.scrcpyviewer.state.AppSettings
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import java.nio.file.Files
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
import kotlinx.coroutines.flow.first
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
    /**
     * The last draft that parsed, as written: an image that is missing or fails the checks stays in it (the preview
     * leaves it out, the text keeps it). [notes] are the parser's notes about it and the image check's.
     */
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
    /** The editor's own copy of the skin's `images/` (the `.edit-<uuid>` folder); null until it is made. */
    val staging: Path? = null,
    /** Making [staging] failed ([failure] says why): image picks end at once. */
    val stagingFailed: Boolean = false,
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
    private val settings: AppSettings,
    scope: CoroutineScope = defaultViewModelScope(),
) : ViewModel(scope) {
    private val scope = scope
    private val _state = MutableStateFlow(SkinEditorState())
    val state: StateFlow<SkinEditorState> get() = _state

    /** Test seam: how the draft's images are checked (off the main thread). */
    internal var imageCheck: (SkinFile, Path) -> Pair<SkinFile, List<String>> = { f, staging -> skins.draftImages(f, staging) }

    /** Test seam: runs on the IO thread just before [save] writes, so a test can hold a save running. */
    internal var beforeWrite: () -> Unit = {}

    /** Test seam: makes the staging folder for a skin (off the main thread). */
    internal var stageSeam: (SkinId) -> Path = { skins.stageImages(it) }

    /** Names (`a.png`) of the pictures this session brought in: their staged copy is the truth, never the disk's. */
    private val added = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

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

    /** Counts [open] calls: a staging folder made for an earlier open is discarded, whatever skin it was for. */
    private var openToken = 0

    /** Counts [reparse] calls: a slow image check for an older draft is dropped. */
    private var generation = 0

    /** The running image check of the latest [reparse], if any. */
    private var checking: Job? = null

    /** Each part's fill and border from before it switched to an image, by `slot/state`: Recipe puts them back. Not undone. */
    private val remembered = HashMap<String, Pair<SkinFill?, SkinBorder?>>()

    /** Image sizes by staged path; a staged file never changes. */
    private val sizes = HashMap<String, Pair<Long, Long>>()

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
        val token = ++openToken
        before.staging?.let(::discardAsync)
        remembered.clear()
        added.clear()
        sizes.clear()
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
        stagingJobs += scope.launch {
            // Not cancellable: a staging folder that was made must be handed on or deleted, never lost.
            val made = try {
                withContext(Dispatchers.IO + NonCancellable) { stageSeam(id) }
            } catch (e: Exception) {
                if (isActive && token == openToken) {
                    _state.update { it.copy(stagingFailed = true, failure = "Couldn't open the skin's images: ${e.message ?: "Unknown error"}") }
                }
                return@launch
            }
            stagedTotal.incrementAndGet()
            if (!isActive || token != openToken) {
                discardAsync(made)
            } else {
                _state.update { it.copy(staging = made) }
                reparse()
            }
        }
    }

    override fun onCleared() {
        _state.value.staging?.let(::discardAsync)
    }

    /** Waits for the preview's image check of the latest draft. */
    internal suspend fun settle() {
        checking?.join()
    }

    /** Every [open]'s staging work, and every discard thread: tests await them instead of sleeping. */
    private val stagingJobs = java.util.concurrent.CopyOnWriteArrayList<Job>()

    /** How many staging folders [open] made so far, kept or not: lets a test see that work really happened. */
    internal val stagedTotal = java.util.concurrent.atomic.AtomicInteger()
    private val discards = java.util.concurrent.CopyOnWriteArrayList<Thread>()

    /** Waits until every staging folder made so far was adopted or deleted. */
    internal suspend fun awaitStagingIdle() {
        stagingJobs.toList().forEach { it.join() }
        withContext(Dispatchers.IO) { discards.toList().forEach { it.join() } }
    }

    private fun discardAsync(staging: Path) {
        val t = Thread { runCatching { skins.discardStaging(staging) } }.apply { isDaemon = true }
        discards += t
        t.start()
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
        if (savedToo) refreshStaging()
    }

    /**
     * The file on disk was accepted: its pictures may differ from the staged ones. Copies them over the staged ones the
     * session didn't add (nothing is deleted, so undo still draws), then re-checks the draft so the preview redraws.
     */
    private fun refreshStaging() {
        val id = _state.value.id ?: return
        val staging = _state.value.staging ?: return
        val token = openToken
        stagingJobs += scope.launch {
            withContext(Dispatchers.IO + NonCancellable) { runCatching { skins.refreshStaging(id, staging, added.toSet()) } }
            if (token == openToken) {
                sizes.clear()
                reparse()
            }
        }
    }

    /**
     * Writes the draft. False when a save is already running, the draft has an error, the skin is a sample, or the
     * write failed ([failure] says why).
     */
    suspend fun save(): Boolean {
        if (_state.value.saving) return false
        endBurst()
        reparse()
        checking?.join()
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
        val staging = s.staging
        val withImages = staging != null && (file?.usesImages() == true || skins.folderOf(id) != null)
        val result = withContext(Dispatchers.IO) {
            beforeWrite()
            if (withImages) skins.saveWithImages(id, out, staging!!, added.toSet()) else skins.save(id, out).map { id }
        }
        return if (result.isSuccess) {
            val saved = result.getOrThrow()
            if (saved != id) {
                // A loose skin became a folder skin: follow it, keeping the history, and the picked skin with it.
                diskText = out
                val fileName = skins.entries.value.firstOrNull { it.id == saved }?.fileName
                _state.update { it.copy(saving = false, disk = null, id = saved, fileName = fileName) }
                onEntries(skins.entries.value)
                withContext(Dispatchers.IO) {
                    settings.update { if (it.customSkin == id.value) it.copy(customSkin = saved.value) else it }
                }
            } else {
                _state.update { it.copy(saving = false, disk = null) }
                onEntries(skins.entries.value)
            }
            true
        } else {
            _state.update { it.copy(saving = false, savedText = previous, failure = failed("save", result.exceptionOrNull())) }
            onEntries(skins.entries.value)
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

    /**
     * Draws [slot] (or its [state] variant) with the picture at [source]: it is copied into the staging folder and the
     * fill set to it. A new image fill takes a slice of a quarter of the picture's short side and no border; replacing
     * keeps the fill's slice (clamped), repeat, pixelated and dark. A file that fails the checks changes nothing and
     * sets [SkinEditorState.failure]. Join the job to wait for it.
     */
    fun useImage(slot: SkinSlot, state: SkinState?, source: Path): Job = scope.launch {
        ready() ?: return@launch
        val path = stage(source) ?: return@launch
        val file = _state.value.file ?: return@launch
        val size = sizeOf(path)
        val existing = file.imageAt(slot, state)
        val fill = if (existing != null) {
            existing.copy(path = path, slice = clamp(existing.slice, size), base = null, stamp = 0L)
        } else {
            val q = size?.let { (w, h) -> (minOf(w, h) / 4).toInt() } ?: 0
            SkinFill.Image(path, slice = listOf(q, q, q, q))
        }
        var next = file.withImage(slot, state, fill)
        if (existing == null) {
            val own = file.recipeAt(slot, state)
            remembered[keyOf(slot, state)] = own.fill to own.border
            next = next.withRecipe(slot, state, next.recipeAt(slot, state).copy(border = SkinBorder(kind = BorderKind.None)))
        }
        editFile(next)
        settle()
    }

    /** Sets the dark-mode picture; null goes back to "Same image". The part must already use an image. */
    fun useDarkImage(slot: SkinSlot, state: SkinState?, source: Path?): Job = scope.launch {
        ready() ?: return@launch
        val path = if (source == null) null else stage(source) ?: return@launch
        val file = _state.value.file ?: return@launch
        val existing = file.imageAt(slot, state) ?: return@launch
        editFile(file.withImage(slot, state, existing.copy(dark = path)))
        settle()
    }

    /**
     * Gets the editor ready for an image pick: ends a typing burst, refuses a draft with a code error (failure says
     * so), and waits for the staging folder. Null when the pick can't go on.
     */
    private suspend fun ready(): Unit? {
        if (_state.value.readOnly) return null
        if (burst) {
            endBurst()
            reparse()
        }
        if (_state.value.error != null) {
            _state.update { it.copy(failure = "Fix the code error to use images.") }
            return null
        }
        _state.first { it.staging != null || it.stagingFailed }
        return if (_state.value.staging != null) Unit else null
    }

    /** Back to a Recipe fill: the part's earlier fill and border return, or both clear when nothing was remembered. */
    fun useRecipe(slot: SkinSlot, state: SkinState?) {
        val file = _state.value.file ?: return
        if (file.imageAt(slot, state) == null) return
        val (fill, border) = remembered[keyOf(slot, state)] ?: (null to null)
        editFile(file.withRecipe(slot, state, file.recipeAt(slot, state).copy(fill = fill, border = border)))
    }

    /**
     * Sets the 9-slice insets [top, right, bottom, left], clamped to the picture: each opposite pair leaves at least
     * one pixel between its guides. The edge that moved gives way; the other stays. A drag shares one [gesture].
     */
    fun setSlice(slot: SkinSlot, state: SkinState?, slice: List<Int>, gesture: Any?) {
        require(slice.size == 4) { "A slice has four insets." }
        changeImage(slot, state, gesture) { it.copy(slice = clamp(slice, sizeOf(it.path), it.slice)) }
    }

    fun setRepeat(slot: SkinSlot, state: SkinState?, repeat: SliceRepeat) = changeImage(slot, state, null) { it.copy(repeat = repeat) }

    fun setPixelated(slot: SkinSlot, state: SkinState?, on: Boolean) = changeImage(slot, state, null) { it.copy(pixelated = on) }

    /** The staged file for draft path [path] (`images/a.png`), or null when there is none. */
    fun imageFile(path: String): Path? {
        val root = _state.value.staging?.resolve("images")?.toAbsolutePath()?.normalize() ?: return null
        if (!path.startsWith("images/")) return null
        val file = root.resolve(path.removePrefix("images/")).normalize()
        return file.takeIf { it.startsWith(root) && Files.isRegularFile(it) }
    }

    private fun changeImage(slot: SkinSlot, state: SkinState?, gesture: Any?, change: (SkinFill.Image) -> SkinFill.Image) {
        val file = _state.value.file ?: return
        val image = file.imageAt(slot, state) ?: return
        editFile(file.withImage(slot, state, change(image)), gesture)
    }

    /** Copies [source] into staging; the draft path, or null with [SkinEditorState.failure] set. */
    private suspend fun stage(source: Path): String? {
        val staging = _state.value.staging ?: return null
        val result = withContext(Dispatchers.IO) { skins.addImage(staging, source) }
        result.exceptionOrNull()?.let { e ->
            _state.update { it.copy(failure = "Couldn't use that image: ${e.message ?: "Unknown error"}") }
        }
        result.getOrNull()?.let { added += it.removePrefix("images/") }
        return result.getOrNull()
    }

    private fun keyOf(slot: SkinSlot, state: SkinState?) = "${slot.json}/${state?.json.orEmpty()}"

    private fun sizeOf(path: String): Pair<Long, Long>? = sizes[path] ?: imageFile(path)?.let(SkinImageFiles::size)?.also { sizes[path] = it }

    /**
     * [slice] with negatives at 0 and each opposite pair fitted to leave a pixel of the picture between its guides.
     * A pair where only one edge differs from [previous] gives way on that edge; else both scale down, keeping their ratio.
     */
    private fun clamp(slice: List<Int>, size: Pair<Long, Long>?, previous: List<Int>? = null): List<Int> {
        val (top, right, bottom, left) = slice.map { it.coerceAtLeast(0) }
        if (size == null) return listOf(top, right, bottom, left)
        val (v1, v2) = fit(top, bottom, size.second - 1, previous?.get(0), previous?.get(2))
        val (h1, h2) = fit(left, right, size.first - 1, previous?.get(3), previous?.get(1))
        return listOf(v1, h2, v2, h1)
    }

    private fun fit(a: Int, b: Int, limit: Long, oldA: Int?, oldB: Int?): Pair<Int, Int> {
        val room = limit.coerceAtLeast(0)
        val sum = a.toLong() + b
        if (sum <= room) return a to b
        if (oldA != null && oldB != null) {
            // The moved edge gives way; when the other alone is too wide (crossed in the file), the moved edge keeps its place.
            if (a != oldA && b == oldB) return moved(a, b, room)
            if (b != oldB && a == oldA) return moved(b, a, room).let { (mb, ma) -> ma to mb }
        }
        return (a * room / sum).toInt() to (b * room / sum).toInt()
    }

    /** [moved] and [other] fitted to [room]: the moved edge gives way, unless [other] alone overflows; then [other] gives way. */
    private fun moved(moved: Int, other: Int, room: Long): Pair<Int, Int> {
        if (other <= room) return (room - other).toInt() to other
        val kept = moved.toLong().coerceAtMost(room)
        return kept.toInt() to (room - kept).toInt()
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
            // A loose skin that becomes a folder skin vanishes under its old id for a moment: our own save, not a deletion.
            // Whatever is still missing when the save ends is checked again there.
            if (s.saving) return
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

    /**
     * Parses the draft now (text, file, notes and syntax errors land at once) and resolves the preview. A draft with
     * images is resolved after its images are checked off the main thread ([settle] waits); a newer call drops an
     * older check. Keeps the last good looks when the draft fails.
     */
    private fun reparse() {
        val gen = ++generation
        checking?.cancel()
        checking = null
        when (val parsed = SkinParser.parse(_state.value.text)) {
            is SkinParse.Failed -> _state.update { it.copy(error = DraftError(parsed.message, parsed.line)) }
            is SkinParse.Ok -> {
                val file = parsed.file
                val staging = _state.value.staging
                _state.update { it.copy(file = file, notes = parsed.notes) }
                if (staging == null || !file.usesImages()) {
                    resolveLooks(file, file)
                } else {
                    checking = scope.launch {
                        val (checked, notes) = withContext(Dispatchers.IO) { imageCheck(file, staging) }
                        if (gen != generation) return@launch
                        _state.update { it.copy(notes = parsed.notes + notes) }
                        resolveLooks(file, checked)
                    }
                }
            }
        }
    }

    /** Resolves [drawn] (the draft with its unusable images left out) into the preview; [file] names the skin. */
    private fun resolveLooks(file: SkinFile, drawn: SkinFile) {
        val lookup = skins.lookup()
        val light = SkinResolver.resolve(drawn, false, lookup)
        val dark = SkinResolver.resolve(drawn, true, lookup)
        val failed = listOf(light, dark).firstOrNull { it !is SkinResolve.Ok }
        if (failed != null) {
            _state.update { it.copy(name = file.name, error = DraftError(failed.toError().label(), null)) }
        } else {
            val looks = SkinLooks((light as SkinResolve.Ok).spec, (dark as SkinResolve.Ok).spec)
            _state.update { it.copy(name = file.name, looks = looks, error = null) }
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
