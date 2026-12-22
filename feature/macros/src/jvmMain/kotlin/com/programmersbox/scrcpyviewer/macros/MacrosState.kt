package com.programmersbox.scrcpyviewer.macros

import com.programmersbox.scrcpyviewer.actions.ActionCodec
import com.programmersbox.scrcpyviewer.actions.ActionFileException
import com.programmersbox.scrcpyviewer.actions.ActionImportPlan
import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.presets.ConflictChoice
import com.programmersbox.scrcpyviewer.ui.actions.ActionImportUiState
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.MacroRunner
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import com.programmersbox.scrcpyviewer.actions.macros.PlayResult
import com.programmersbox.scrcpyviewer.actions.macros.PlayTiming
import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.actions.macros.MAX_WAIT_MS
import com.programmersbox.scrcpyviewer.actions.macros.MIN_TEXT_WAIT_MS
import com.programmersbox.scrcpyviewer.actions.macros.WaitFor
import com.programmersbox.scrcpyviewer.actions.macros.WaitForText
import com.programmersbox.scrcpyviewer.actions.macros.overAdbProblems
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
    /** [replacing]: the 0-based step a "Record this step again" recording replaces, or null. */
    data class Recording(val recording: MacroRecording, val replacing: Int? = null) : MacrosScreen
    data class Review(val draft: Draft) : MacrosScreen
    data object Library : MacrosScreen

    /** [step] is 1-based. */
    data class Playing(val macro: StepsAction, val step: Int, val total: Int) : MacrosScreen

    /** Play asks for the text [macro] left out: [steps] are 1-based. */
    data class AskText(val macro: StepsAction, val steps: List<Int>) : MacrosScreen
}

/**
 * A macro being reviewed: [id] is null until it's saved. [stepKeys] names each step for the list, one per step: a
 * key stays with its step when others are added or deleted, so a row keeps what's typed in it.
 */
data class Draft(
    val id: String?,
    val name: String,
    val steps: List<MacroStep>,
    val timing: PlayTiming,
    val stepKeys: List<Long> = List(steps.size) { it.toLong() },
)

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
        /** [again]: the draft and the step this recording replaces ("Record this step again"), or null. */
        data class Recording(val recording: MacroRecording, val watch: Job, val again: Pair<Draft, Int>? = null) : Mode
        data class Review(val draft: Draft) : Mode
        data class Playing(val macro: StepsAction, val step: Int) : Mode
        data class AskText(val macro: StepsAction, val steps: List<Int>) : Mode
    }

    private val mode = MutableStateFlow<Mode>(Mode.Idle)
    private var playJob: Job? = null
    private var nextKey = 0L

    private fun freshKey() = nextKey++

    private fun draft(id: String?, name: String, steps: List<MacroStep>, timing: PlayTiming) =
        Draft(id, name, steps, timing, List(steps.size) { freshKey() })

    val macros: StateFlow<List<StepsAction>> = store.actions
        .map { all -> all.filterIsInstance<StepsAction>() }
        .stateIn(scope, SharingStarted.Eagerly, store.actions.value.filterIsInstance<StepsAction>())

    val screen: StateFlow<MacrosScreen> = combine(mode, macros, ::screenOf)
        .stateIn(scope, SharingStarted.Eagerly, screenOf(mode.value, macros.value))

    private val _lastResult = MutableStateFlow<PlayResult?>(null)

    /** How the last play ended; null before one, and after a play the user stopped. */
    val lastResult: StateFlow<PlayResult?> = _lastResult.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)

    /** How long the recording has run, in whole seconds (as ms); ticks once a second. */
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    /** The draft can be saved: it has steps and every wait-until-text has its text. */
    val canSave: Boolean
        get() = (mode.value as? Mode.Review)?.draft?.let { d ->
            d.steps.isNotEmpty() && d.steps.none { it is WaitForText && it.text.isBlank() }
        } ?: false

    /** Why Record can't start in this window, or null. */
    val cantRecord: String?
        get() = recordSource()?.let(::cantRecord) ?: if (recordSource() == null) NO_SESSION else null

    /** A note shown while recording, when typing can't be recorded. */
    val typingNote: String? get() = recordSource()?.let(::typingNote)

    fun record() {
        if (mode.value != Mode.Idle) return
        startRecording(null)
    }

    /** Records one step to replace step [index] of the draft; Review comes back as soon as it's recorded. */
    fun recordStepAgain(index: Int) {
        val d = (mode.value as? Mode.Review)?.draft ?: return
        if (index !in d.steps.indices) return
        startRecording(d to index)
    }

    private fun startRecording(again: Pair<Draft, Int>?) {
        val source = recordSource() ?: return
        if (cantRecord(source) != null) return
        val rec = MacroRecording(source, scope, clock)
        _elapsedMs.value = 0
        val watch = scope.launch {
            // A macro played on this phone from elsewhere (Run on many, an agent) isn't the user's input.
            launch { runner.playing.collect { rec.playing.value = serial in it } }
            launch {
                while (true) {
                    delay(1_000)
                    _elapsedMs.value += 1_000
                }
            }
            if (again != null) {
                // Typing isn't the step: letters go on merging, and only a tap or swipe replaces a position-only tap.
                rec.steps.first { steps -> steps.any(::isTouch) }
                finishAgain()
            }
        }
        mode.value = Mode.Recording(rec, watch, again)
    }

    private fun finishAgain() {
        val r = mode.value as? Mode.Recording ?: return
        val (draft, index) = r.again ?: return
        val step = r.recording.stop().firstOrNull(::isTouch)
        r.watch.cancel()
        mode.value = Mode.Review(
            if (step == null) {
                draft
            } else {
                draft.copy(
                    steps = draft.steps.mapIndexed { i, s -> if (i == index) step else s },
                    stepKeys = draft.stepKeys.mapIndexed { i, k -> if (i == index) freshKey() else k },
                )
            },
        )
    }

    fun addWait(text: String) {
        (mode.value as? Mode.Recording)?.recording?.addWait(text)
    }

    fun undo() {
        (mode.value as? Mode.Recording)?.recording?.undo()
    }

    /** Ends the recording: its steps go to Review, or with none back to where the tab was. */
    fun stopRecording() {
        val r = mode.value as? Mode.Recording ?: return
        if (r.again != null) return finishAgain()
        r.watch.cancel()
        val steps = r.recording.stop()
        mode.value = if (steps.isEmpty()) {
            Mode.Idle
        } else {
            Mode.Review(draft(null, store.uniqueName("Macro ${macros.value.size + 1}"), steps, PlayTiming.WaitForScreen))
        }
    }

    fun edit(id: String) {
        if (mode.value != Mode.Idle) return
        val macro = macros.value.firstOrNull { it.id == id } ?: return
        mode.value = Mode.Review(draft(macro.id, macro.name, macro.steps, macro.timing))
    }

    /** Opens [steps] from elsewhere (a repro) in Review as a new macro named [name]; a recording or a play stops first. */
    fun review(name: String, steps: List<MacroStep>) {
        when (mode.value) {
            is Mode.Playing -> stop()
            is Mode.Recording -> {
                stopRecording()
                // A recording that is still finishing (Record again) keeps the tab.
                if (mode.value is Mode.Recording) return
            }
            else -> Unit
        }
        mode.value = Mode.Review(draft(null, store.uniqueName(name), steps, PlayTiming.WaitForScreen))
    }

    fun updateDraft(d: Draft) = updateReview { d }

    /** The draft's name: changes only the name of the draft as it is now. */
    fun rename(name: String) = updateReview { it.copy(name = name) }

    fun setTiming(timing: PlayTiming) = updateReview { it.copy(timing = timing) }

    /** Inserts a wait-until-text (blank, 10 s) after step [index]. */
    fun addWaitAfter(index: Int) = updateReview { d ->
        val at = (index + 1).coerceIn(0, d.steps.size)
        d.copy(
            steps = d.steps.toMutableList().apply { add(at, WaitForText("", WAIT_TIMEOUT_MS)) },
            stepKeys = d.stepKeys.toMutableList().apply { add(at.coerceAtMost(size), freshKey()) },
        )
    }

    /** Switches wait [index] between "until text shows" and "for N s", keeping its time. */
    fun setWaitUntilText(index: Int, untilText: Boolean) = updateReview { d ->
        d.copy(
            steps = d.steps.mapIndexed { j, s ->
                when {
                    j != index -> s
                    untilText && s is WaitFor -> WaitForText("", s.ms, s.delayMs)
                    !untilText && s is WaitForText -> WaitFor(s.timeoutMs, s.delayMs)
                    else -> s
                }
            },
        )
    }

    /** Wait [index]'s time: a wait-until-text's timeout (1 to 30 s), or a pause. */
    fun setWaitTime(index: Int, ms: Long) = updateReview { d ->
        d.copy(
            steps = d.steps.mapIndexed { j, s ->
                when {
                    j != index -> s
                    s is WaitFor -> s.copy(ms = ms.coerceIn(0, MAX_WAIT_MS))
                    s is WaitForText -> s.copy(timeoutMs = ms.coerceIn(MIN_TEXT_WAIT_MS, MAX_WAIT_MS))
                    else -> s
                }
            },
        )
    }

    /** The macro the last play was of, for the failure's Edit macro. */
    var lastPlayedId: String? = null
        private set

    fun dismissResult() {
        _lastResult.value = null
    }

    fun deleteStep(i: Int) = updateReview { d ->
        d.copy(steps = d.steps.filterIndexed { j, _ -> j != i }, stepKeys = d.stepKeys.filterIndexed { j, _ -> j != i })
    }

    fun setStepText(i: Int, text: String) = updateReview { d ->
        d.copy(steps = d.steps.mapIndexed { j, s -> if (j == i && s is Type) s.copy(text = text) else s })
    }

    /** Wait [i]'s text, keeping its timeout. */
    fun setWaitText(i: Int, text: String) = updateReview { d ->
        d.copy(steps = d.steps.mapIndexed { j, s -> if (j == i && s is WaitForText) s.copy(text = text) else s })
    }

    fun setWait(i: Int, text: String, timeoutMs: Long) = updateReview { d ->
        d.copy(steps = d.steps.mapIndexed { j, s -> if (j == i && s is WaitForText) s.copy(text = text, timeoutMs = timeoutMs) else s })
    }

    /** Saves the draft as a quick action: a new one gets an id, and a taken name becomes "Name (2)". */
    fun save() {
        val d = (mode.value as? Mode.Review)?.draft ?: return
        if (!canSave) return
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

    /** True when [id] left text out and Play asks for it first. */
    fun needsText(id: String): Boolean = macros.value.firstOrNull { it.id == id }?.let { leftOut(it).isNotEmpty() } ?: false

    private fun leftOut(macro: StepsAction) = macro.steps.mapIndexedNotNull { i, s -> (i + 1).takeIf { s is Type && s.text == null } }

    /** Plays [id]; a macro that left text out asks for it first ([MacrosScreen.AskText]) unless [texts] has it. */
    fun play(id: String, texts: Map<Int, String> = emptyMap()) {
        if (mode.value != Mode.Idle) return
        val macro = macros.value.firstOrNull { it.id == id } ?: return
        val missing = leftOut(macro).filter { it !in texts }
        if (missing.isNotEmpty()) {
            mode.value = Mode.AskText(macro, missing)
            return
        }
        _lastResult.value = null
        lastPlayedId = id
        mode.value = Mode.Playing(macro, 1)
        playJob = scope.launch {
            try {
                _lastResult.value = runner.play(serial, macro.steps, macro.timing, texts) { step ->
                    if (mode.value is Mode.Playing) mode.value = Mode.Playing(macro, step)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val step = (mode.value as? Mode.Playing)?.step ?: 1
                _lastResult.value = PlayResult.Failed(step, "Step $step: couldn't reach the phone (${e.message ?: e})")
            } finally {
                if (mode.value is Mode.Playing) mode.value = Mode.Idle
            }
        }
    }

    /** Plays the macro Play asked text for, with [texts] (1-based step number to text). Not kept. */
    fun playWithTexts(texts: Map<Int, String>) {
        val ask = mode.value as? Mode.AskText ?: return
        mode.value = Mode.Idle
        play(ask.macro.id, texts)
    }

    fun cancelAskText() {
        if (mode.value is Mode.AskText) mode.value = Mode.Idle
    }

    private val _import = MutableStateFlow<ActionImportUiState?>(null)

    /** An import waiting for the user's choices, or null. */
    val import: StateFlow<ActionImportUiState?> = _import.asStateFlow()

    /** Reads an actions file (macros, quick actions or both) into the import dialog. */
    fun beginImport(text: String) {
        _import.value = try {
            val file = ActionCodec.decodeAll(text)
            ActionImportUiState(ActionImportPlan.plan(store.actions.value, file.actions), note = file.needsNewer)
        } catch (e: ActionFileException) {
            ActionImportUiState(error = e.message ?: "Not a Scrcpy Vwr actions file")
        }
    }

    fun setImportChoice(i: Int, c: ConflictChoice) = updateImport(i) { it.copy(choice = c) }

    fun setImportInclude(i: Int, b: Boolean) = updateImport(i) { it.copy(include = b) }

    private fun updateImport(i: Int, change: (com.programmersbox.scrcpyviewer.actions.ActionImportItem) -> com.programmersbox.scrcpyviewer.actions.ActionImportItem) {
        val s = _import.value ?: return
        _import.value = s.copy(items = s.items.mapIndexed { j, it -> if (j == i) change(it) else it })
    }

    /** Applies the import; returns what it did ("Imported 2 macros and 1 quick action"), or null for none. */
    fun confirmImport(): String? {
        val s = _import.value ?: return null
        _import.value = null
        if (s.error != null) return null
        val kept = s.items.filter { it.include && !(it.conflictsWith != null && it.choice == ConflictChoice.Skip) }
        store.replaceAll(ActionImportPlan.apply(store.actions.value, s.items))
        val macros = kept.count { it.action is StepsAction }
        val others = kept.size - macros
        val parts = listOfNotNull(
            macros.takeIf { it > 0 }?.let { if (it == 1) "1 macro" else "$it macros" },
            others.takeIf { it > 0 }?.let { if (it == 1) "1 quick action" else "$it quick actions" },
        )
        return if (parts.isEmpty()) null else "Imported " + parts.joinToString(" and ")
    }

    fun cancelImport() {
        _import.value = null
    }

    /** The macros [ids] as an actions file; with [leaveTypedTextOut], Type steps hold no text. */
    fun exportJson(ids: Collection<String>, leaveTypedTextOut: Boolean): String =
        ActionCodec.encode(macros.value.filter { it.id in ids }, leaveTypedTextOut)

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
        is Mode.Recording -> MacrosScreen.Recording(m.recording, m.again?.second)
        is Mode.Review -> MacrosScreen.Review(m.draft)
        is Mode.Playing -> MacrosScreen.Playing(m.macro, m.step, m.macro.steps.size)
        is Mode.AskText -> MacrosScreen.AskText(m.macro, m.steps)
    }

    private fun isTouch(step: MacroStep) =
        step is com.programmersbox.scrcpyviewer.actions.macros.Tap ||
            step is com.programmersbox.scrcpyviewer.actions.macros.LongPress ||
            step is com.programmersbox.scrcpyviewer.actions.macros.Swipe

    private companion object {
        const val WAIT_TIMEOUT_MS = 10_000L
        const val NO_SESSION = "Recording needs this window's mirror session."
    }
}
