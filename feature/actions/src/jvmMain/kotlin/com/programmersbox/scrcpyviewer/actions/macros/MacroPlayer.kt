package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import kotlinx.coroutines.delay

/** How long a step looks for its element before the macro stops. */
const val FIND_TIMEOUT_MS = 5_000L

/** How a play ended. [Failed.step] is 1-based; [Failed.reason] is the whole message, step number included. */
sealed interface PlayResult {
    data object Done : PlayResult
    data class Failed(val step: Int, val reason: String) : PlayResult
}

/** The steps adb can't type (1-based): text with emoji or characters outside ASCII. Text left out counts by [texts]. */
fun overAdbProblems(steps: List<MacroStep>, texts: Map<Int, String> = emptyMap()): List<Int> =
    steps.mapIndexedNotNull { i, step ->
        val text = (step as? Type)?.let { it.text ?: texts[i + 1] } ?: return@mapIndexedNotNull null
        (i + 1).takeIf { text.any { c -> c !in ' '..'~' } }
    }

/**
 * Plays a macro's steps. A step with an element finds it again with a layout read, waiting up to [FIND_TIMEOUT_MS];
 * it never taps where the element used to be. Cancelling the play stops it.
 */
class MacroPlayer(private val tree: TreeSource, private val clock: () -> Long) {
    /** The size of the latest screen this player read, for input that needs pixels. */
    var latestScreen: IntSize? = null
        private set

    private class StepFailed(val reason: String) : Exception(reason)

    suspend fun play(
        serial: String,
        steps: List<MacroStep>,
        timing: PlayTiming,
        input: StepInput,
        texts: Map<Int, String> = emptyMap(),
        onStep: (Int) -> Unit = {},
    ): PlayResult {
        steps.forEachIndexed { i, step ->
            val n = i + 1
            onStep(n)
            try {
                when (timing) {
                    PlayTiming.KeepMyTiming -> delay(step.delayMs)
                    PlayTiming.WaitForScreen -> input.settle()
                }
                run(serial, step, n, input, texts)
            } catch (e: StepFailed) {
                return PlayResult.Failed(n, "Step $n: ${e.reason}")
            } catch (_: InputClosedException) {
                return PlayResult.Failed(n, "Step $n: the mirror window closed")
            }
        }
        return PlayResult.Done
    }

    private suspend fun run(serial: String, step: MacroStep, n: Int, input: StepInput, texts: Map<Int, String>) {
        when (step) {
            is Tap -> input.tap(where(serial, step.target, step.at))
            is LongPress -> input.longPress(where(serial, step.target, step.at), step.durationMs)
            is Swipe -> input.swipe(step.from, step.to, step.durationMs)
            is Key -> input.key(step.keycode)
            is Type -> {
                val text = step.text ?: texts[n] ?: throw StepFailed("the text was left out of this macro")
                if (!input.canType(text)) {
                    throw StepFailed("adb can't type this text (emoji or accents). Open the mirror window to play it.")
                }
                input.type(text)
            }
            is WaitForText -> {
                val timeout = step.timeout
                readUntil(serial, timeout) { it.findText(step.text) }
                    ?: throw StepFailed("“${step.text}” didn't show in ${(timeout + 999) / 1000} s")
            }
            is WaitFor -> delay(step.ms)
        }
    }

    /** Where a tap goes: its element's center now, or the recorded point for a step with nothing to find. */
    private suspend fun where(serial: String, target: StepTarget?, at: Point): Point {
        if (target.positionOnly) return at
        target!!
        var tree: ScreenTree? = null
        val node = readUntil(serial, FIND_TIMEOUT_MS) { t -> t.find(target, at)?.also { tree = t } }
            ?: throw StepFailed("couldn't find “${target.label()}”")
        return checkNotNull(tree).centerOf(node) ?: at
    }

    /**
     * Reads the screen until [match] finds something, or until [timeoutMs] has passed since the first read began (a
     * read already started finishes). When the last read failed, the failure names why.
     */
    private suspend fun readUntil(serial: String, timeoutMs: Long, match: (ScreenTree) -> ScreenNode?): ScreenNode? {
        val start = clock()
        while (true) {
            var lastError: TreeReadException? = null
            try {
                val t = tree.read(serial)
                latestScreen = t.size?.let { IntSize(it.width, it.height) }
                match(t)?.let { return it }
            } catch (e: TreeReadException) {
                lastError = e
            }
            if (clock() - start >= timeoutMs) {
                if (lastError != null) throw StepFailed("couldn't read the screen (${lastError.reason})")
                return null
            }
        }
    }
}
