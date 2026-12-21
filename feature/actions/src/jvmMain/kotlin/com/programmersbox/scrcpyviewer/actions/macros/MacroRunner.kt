package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.inspect.UiAutomatorSource
import com.programmersbox.scrcpyviewer.inspect.parseWmSize
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.frameSignature

private val CURRENT_SIZE = Regex("""\bcur=(\d+)x(\d+)""")

/** Steps through this session, or null for a view-only session (it takes no input; the macro plays over adb). */
fun ScrcpySession.stepInputOrNull(): SessionStepInput? = if (!controlEnabled) null else SessionStepInput(
    ::offer,
    { frameSize.value },
    { frames.value?.let(::frameSignature) },
)

/**
 * Plays macros on a phone: through its mirror session when one takes input ([sessionInput]), else over adb
 * ([shell]). The screen is read with `uiautomator dump` either way.
 */
class MacroRunner(
    private val sessionInput: (serial: String) -> StepInput?,
    private val shell: suspend (serial: String, cmd: String) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val source = UiAutomatorSource(shell)

    /** The session path when [serial] has a mirror session that takes input, else adb. */
    fun inputFor(serial: String): StepInput =
        sessionInput(serial) ?: AdbStepInput({ shell(serial, it) }) { display(serial) }

    suspend fun play(
        serial: String,
        steps: List<MacroStep>,
        timing: PlayTiming,
        texts: Map<Int, String> = emptyMap(),
        onStep: (Int) -> Unit = {},
    ): PlayResult = MacroPlayer(source, ::display, clock).play(serial, steps, timing, inputFor(serial), texts, onStep)

    /**
     * [serial]'s display in its current rotation: `dumpsys window displays`' `cur=`, else `wm size` (which doesn't
     * turn with the phone). Read each time, so a rotation mid-macro is followed.
     */
    private suspend fun display(serial: String): IntSize {
        CURRENT_SIZE.find(shell(serial, "dumpsys window displays"))?.let { m ->
            return IntSize(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        val wm = parseWmSize(shell(serial, "wm size")) ?: throw IllegalStateException("couldn't read the screen size")
        return IntSize(wm.first, wm.second)
    }
}
