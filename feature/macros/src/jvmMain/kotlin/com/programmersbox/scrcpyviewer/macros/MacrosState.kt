package com.programmersbox.scrcpyviewer.macros

import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.MacroRunner
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import com.programmersbox.scrcpyviewer.actions.macros.PlayResult
import com.programmersbox.scrcpyviewer.actions.macros.PlayTiming
import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.actions.macros.WaitForText
import com.programmersbox.scrcpyviewer.actions.macros.overAdbProblems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/** What the Macros tab shows. */
sealed interface MacrosScreen {
    /** No macro saved yet: the guided first screen. */
    data object FirstTime : MacrosScreen
    data class Recording(val recording: MacroRecording) : MacrosScreen
    data class Review(val draft: Draft) : MacrosScreen
    data object Library : MacrosScreen

    /** [step] is 1-based. */
    data class Playing(val macro: StepsAction, val step: Int, val total: Int) : MacrosScreen
}

/** A macro being reviewed: [id] is null until it's saved. */
data class Draft(val id: String?, val name: String, val steps: List<MacroStep>, val timing: PlayTiming)

/**
 * One mirror window's Macros tab: the saved macros (every [StepsAction] in [store]), a recording of this window,
 * the review before saving, and a play. [recordSource] is null when the window has no session to record.
 */
class MacrosState(
    private val serial: String,
    private val store: ActionStore,
    private val runner: MacroRunner,
    private val recordSource: () -> RecordSource?,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private sealed interface Mode {
        data object Idle : Mode
        data class Recording(val recording: MacroRecording) : Mode
        data class Review(val draft: Draft) : Mode
        data class Playing(val macro: StepsAction, val step: Int) : Mode
    }

    private val mode = MutableStateFlow<Mode>(Mode.Idle)
    private var playJob: Job? = null

    val macros: StateFlow<List<StepsAction>> = store.actions
        .map { all -> all.filterIsInstance<StepsAction>() }
        .stateIn(scope, SharingStarted.Eagerly, store.actions.value.filterIsInstance<StepsAction>())

    val screen: StateFlow<MacrosScreen> = combine(mode, macros, ::screenOf)
        .stateIn(scope, SharingStarted.Eagerly, screenOf(mode.value, macros.value))

    private val _lastResult = MutableStateFlow<PlayResult?>(null)

    /** How the last play ended; null before one, and after a play the user stopped. */
    val lastResult: StateFlow<PlayResult?> = _lastResult.asStateFlow()

    /** Why Record can't start in this window, or null. */
    val cantRecord: String?
        get() = recordSource()?.let(::cantRecord) ?: if (recordSource() == null) NO_SESSION else null

    /** A note shown while recording, when typing can't be recorded. */
    val typingNote: String? get() = recordSource()?.let(::typingNote)

    fun record() {
        if (mode.value != Mode.Idle) return
        val source = recordSource() ?: return
        if (cantRecord(source) != null) return
        mode.value = Mode.Recording(MacroRecording(source, scope, clock))
    }

    fun addWait(text: String) {
        (mode.value as? Mode.Recording)?.recording?.addWait(text)
    }

    fun undo() {
        (mode.value as? Mode.Recording)?.recording?.undo()
    }

    /** Ends the recording: its steps go to Review, or with none back to where the tab was. */
    fun stopRecording() {
        val rec = (mode.value as? Mode.Recording)?.recording ?: return
        val steps = rec.stop()
        mode.value = if (steps.isEmpty()) {
            Mode.Idle
        } else {
            Mode.Review(Draft(null, store.uniqueName("Macro ${macros.value.size + 1}"), steps, PlayTiming.WaitForScreen))
        }
    }

    fun edit(id: String) {
        if (mode.value != Mode.Idle) return
        val macro = macros.value.firstOrNull { it.id == id } ?: return
        mode.value = Mode.Review(Draft(macro.id, macro.name, macro.steps, macro.timing))
    }

    fun updateDraft(d: Draft) = updateReview { d }

    fun deleteStep(i: Int) = updateReview { d -> d.copy(steps = d.steps.filterIndexed { j, _ -> j != i }) }

    fun setStepText(i: Int, text: String) = updateReview { d ->
        d.copy(steps = d.steps.mapIndexed { j, s -> if (j == i && s is Type) s.copy(text = text) else s })
    }

    fun setWait(i: Int, text: String, timeoutMs: Long) = updateReview { d ->
        d.copy(steps = d.steps.mapIndexed { j, s -> if (j == i && s is WaitForText) s.copy(text = text, timeoutMs = timeoutMs) else s })
    }

    /** Saves the draft as a quick action: a new one gets an id, and a taken name becomes "Name (2)". */
    fun save() {
        val d = (mode.value as? Mode.Review)?.draft ?: return
        if (d.steps.isEmpty()) return
        val base = d.name.trim().ifEmpty { "Macro ${macros.value.size + 1}" }
        val name = if (d.id != null && !store.isNameTaken(base, exceptId = d.id)) base else store.uniqueName(base)
        val existing = d.id?.let { id -> macros.value.firstOrNull { it.id == id } }
        val macro = existing?.copy(name = name, steps = d.steps, timing = d.timing)
            ?: StepsAction(UUID.randomUUID().toString(), name, steps = d.steps, timing = d.timing)
        store.upsert(macro)
        mode.value = Mode.Idle
    }

    fun discard() {
        if (mode.value is Mode.Review) mode.value = Mode.Idle
    }

    fun play(id: String, texts: Map<Int, String> = emptyMap()) {
        if (mode.value != Mode.Idle) return
        val macro = macros.value.firstOrNull { it.id == id } ?: return
        _lastResult.value = null
        mode.value = Mode.Playing(macro, 1)
        playJob = scope.launch {
            val result = runner.play(serial, macro.steps, macro.timing, texts) { step ->
                if (mode.value is Mode.Playing) mode.value = Mode.Playing(macro, step)
            }
            _lastResult.value = result
            mode.value = Mode.Idle
        }
    }

    /** Cancels a play, or stops a recording into Review. */
    fun stop() {
        when (mode.value) {
            is Mode.Playing -> {
                playJob?.cancel()
                playJob = null
                _lastResult.value = null
                mode.value = Mode.Idle
            }
            is Mode.Recording -> stopRecording()
            else -> Unit
        }
    }

    fun onMinimized() = stopRecording()

    fun onSessionEnded() = stop()

    /** For a play over adb: the steps it can't type, as a sentence; null when the play goes through the session. */
    fun adbWarning(id: String): String? {
        val macro = macros.value.firstOrNull { it.id == id } ?: return null
        if (runner.inputFor(serial).viaSession) return null
        val steps = overAdbProblems(macro.steps).ifEmpty { return null }
        return if (steps.size == 1) {
            "Step ${steps.single()} has text adb can't type. Open the mirror window to play it."
        } else {
            "Steps ${steps.dropLast(1).joinToString(", ")} and ${steps.last()} have text adb can't type. Open the mirror window to play them."
        }
    }

    private fun updateReview(change: (Draft) -> Draft) {
        val r = mode.value as? Mode.Review ?: return
        mode.value = Mode.Review(change(r.draft))
    }

    private fun screenOf(m: Mode, saved: List<StepsAction>): MacrosScreen = when (m) {
        Mode.Idle -> if (saved.isEmpty()) MacrosScreen.FirstTime else MacrosScreen.Library
        is Mode.Recording -> MacrosScreen.Recording(m.recording)
        is Mode.Review -> MacrosScreen.Review(m.draft)
        is Mode.Playing -> MacrosScreen.Playing(m.macro, m.step, m.macro.steps.size)
    }

    private companion object {
        const val NO_SESSION = "Recording needs this window's mirror session."
    }
}
