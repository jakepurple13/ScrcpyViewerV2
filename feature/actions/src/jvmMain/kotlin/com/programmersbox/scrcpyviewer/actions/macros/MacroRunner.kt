package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.inspect.DumperSource
import com.programmersbox.scrcpyviewer.inspect.ScreenDumper
import com.programmersbox.scrcpyviewer.inspect.UiAutomatorDumper
import com.programmersbox.scrcpyviewer.inspect.parseWmSize
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.frameSignature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private val CURRENT_SIZE = Regex("""\bcur=(\d+)x(\d+)""")

/** Steps through this session, or null for a view-only session (it takes no input; the macro plays over adb). */
fun ScrcpySession.stepInputOrNull(): SessionStepInput? = if (!controlEnabled) null else SessionStepInput(
    { offer(it, com.programmersbox.scrcpyviewer.scrcpy.InputSender.Macro) },
    { frameSize.value },
    { frames.value?.let(::frameSignature) },
)

/**
 * Plays macros on a phone: through its mirror session when one takes input ([sessionInput]), else over adb
 * ([shell]). The screen is read through [dumper] either way: the app's, live when the companion's service is on.
 */
class MacroRunner(
    private val sessionInput: (serial: String) -> StepInput?,
    private val shell: suspend (serial: String, cmd: String) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
    dumper: ScreenDumper = UiAutomatorDumper(shell),
) {
    private val source = DumperSource(dumper)

    private val _playing = MutableStateFlow<Set<String>>(emptySet())

    /** The phones a macro plays on right now, whoever started it: a recording there ignores the input. */
    val playing: StateFlow<Set<String>> = _playing.asStateFlow()

    /** The session path when [serial] has a mirror session that takes input, else adb. */
    fun inputFor(serial: String): StepInput =
        sessionInput(serial) ?: AdbStepInput({ shell(serial, it) }) { displaySize(serial) }

    suspend fun play(
        serial: String,
        steps: List<MacroStep>,
        timing: PlayTiming,
        texts: Map<Int, String> = emptyMap(),
        onStep: (Int) -> Unit = {},
    ): PlayResult {
        _playing.update { it + serial }
        try {
            return MacroPlayer(source, ::displaySize, clock).play(serial, steps, timing, inputFor(serial), texts, onStep)
        } finally {
            _playing.update { it - serial }
        }
    }

    /**
     * [serial]'s display in its current rotation: `dumpsys window displays`' `cur=`, else `wm size` (which doesn't
     * turn with the phone). Read each time, so a rotation mid-macro is followed.
     */
    suspend fun displaySize(serial: String): IntSize {
        CURRENT_SIZE.find(shell(serial, "dumpsys window displays"))?.let { m ->
            return IntSize(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        val wm = parseWmSize(shell(serial, "wm size")) ?: throw IllegalStateException("couldn't read the screen size")
        return IntSize(wm.first, wm.second)
    }
}
