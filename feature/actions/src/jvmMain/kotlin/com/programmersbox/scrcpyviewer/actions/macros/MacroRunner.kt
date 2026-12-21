package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.inspect.UiAutomatorSource
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession

/** Steps through this session: what the mirror window's own input goes through. */
fun ScrcpySession.stepInput(): SessionStepInput = SessionStepInput(::offer, { frameSize.value }, frames)

/**
 * Plays macros on a phone: through its mirror session when one is open ([sessionInput]), else over adb ([shell]).
 * The screen is read with `uiautomator dump` either way.
 */
class MacroRunner(
    private val sessionInput: (serial: String) -> StepInput?,
    private val shell: suspend (serial: String, cmd: String) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val source = UiAutomatorSource(shell)

    /** The session path when [serial] has a mirror session open, else adb. */
    fun inputFor(serial: String): StepInput = sessionInput(serial) ?: adbInput(serial, null)

    suspend fun play(
        serial: String,
        steps: List<MacroStep>,
        timing: PlayTiming,
        texts: Map<Int, String> = emptyMap(),
        onStep: (Int) -> Unit = {},
    ): PlayResult {
        val player = MacroPlayer(source, clock)
        val input = sessionInput(serial) ?: adbInput(serial, player)
        return player.play(serial, steps, timing, input, texts, onStep)
    }

    /**
     * adb needs pixels in the current rotation: the latest screen [player] read, or one read of its own before the
     * first position step, kept for the rest of the play.
     */
    private fun adbInput(serial: String, player: MacroPlayer?): AdbStepInput {
        var own: IntSize? = null
        return AdbStepInput({ shell(serial, it) }) {
            player?.latestScreen ?: own ?: source.read(serial).size
                ?.let { IntSize(it.width, it.height) }
                .also { own = it }
                ?: error("couldn't read the screen size")
        }
    }
}
