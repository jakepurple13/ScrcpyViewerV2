package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** How long a step looks for its element before the macro stops. */
const val FIND_TIMEOUT_MS = 5_000L

/** Pause after a read that failed, before the next: a read that fails at once must not be retried in a tight loop. */
private const val RETRY_PAUSE_MS = 250L

/** A read gets at least this long even when little of the find window is left, so a short window can still succeed. */
private const val MIN_READ_MS = 3_000L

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
/**
 * [display] is [serial]'s display in pixels, in its current rotation: what layout bounds are measured against.
 */
class MacroPlayer(
    private val tree: TreeSource,
    private val display: suspend (serial: String) -> IntSize,
    private val clock: () -> Long,
) {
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
            } catch (e: InputRefusedException) {
                return PlayResult.Failed(n, "Step $n: the phone refused the input (${e.message})")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return PlayResult.Failed(n, "Step $n: couldn't reach the phone (${e.message ?: e::class.simpleName})")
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
                val screen = display(serial)
                readUntil(serial, timeout) { it.findText(step.text, screen) }
                    ?: throw StepFailed("“${step.text}” didn't show in ${(timeout + 999) / 1000} s")
            }
            is WaitFor -> delay(step.ms)
        }
    }

    /** Where a tap goes: its element's center now, or the recorded point for a step with nothing to find. */
    private suspend fun where(serial: String, target: StepTarget?, at: Point): Point {
        if (target.positionOnly) return at
        target!!
        val screen = display(serial)
        var tree: ScreenTree? = null
        val node = readUntil(serial, FIND_TIMEOUT_MS) { t -> t.find(target, at, screen)?.also { tree = t } }
            ?: throw StepFailed("couldn't find “${target.label()}”")
        return checkNotNull(tree).centerOf(node, screen)
    }

    /**
     * Reads the screen until [match] finds something, or until [timeoutMs] has passed since the first read began.
     * A slow read is cut off at the deadline, but gets at least [MIN_READ_MS] so a layout dump that normally takes a
     * second or two can still land in a short window: the find ends within [timeoutMs] plus that. After a failed
     * read it pauses [RETRY_PAUSE_MS]. When the last read failed, the failure names why.
     */
    private suspend fun readUntil(serial: String, timeoutMs: Long, match: (ScreenTree) -> ScreenNode?): ScreenNode? {
        val start = clock()
        while (true) {
            var lastError: TreeReadException? = null
            try {
                val limit = (timeoutMs - (clock() - start)).coerceAtLeast(MIN_READ_MS)
                val read = withTimeoutOrNull(limit) { tree.read(serial) }
                if (read == null) lastError = TreeReadException("the phone took too long to answer") else match(read)?.let { return it }
            } catch (e: TreeReadException) {
                lastError = e
            }
            if (clock() - start >= timeoutMs) {
                if (lastError != null) throw StepFailed("couldn't read the screen (${lastError.reason})")
                return null
            }
            if (lastError != null) delay(RETRY_PAUSE_MS)
        }
    }
}
