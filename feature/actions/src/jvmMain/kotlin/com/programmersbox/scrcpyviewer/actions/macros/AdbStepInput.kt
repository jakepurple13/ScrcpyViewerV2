package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Steps over `adb shell input`, for a phone with no mirror session. [screen] is the current screen in pixels, in its
 * current rotation. adb's `input text` types only ASCII.
 */
class AdbStepInput(
    private val shell: suspend (String) -> String,
    private val screen: suspend () -> IntSize,
) : StepInput {
    override val viaSession: Boolean = false

    override fun canType(text: String): Boolean = text.all { it in ' '..'~' }

    override suspend fun tap(at: Point) {
        val (x, y) = px(at)
        shell("input tap $x $y")
    }

    override suspend fun longPress(at: Point, ms: Long) {
        val (x, y) = px(at)
        shell("input swipe $x $y $x $y $ms")
    }

    override suspend fun swipe(from: Point, to: Point, ms: Long) {
        val (x1, y1) = px(from)
        val (x2, y2) = px(to)
        shell("input swipe $x1 $y1 $x2 $y2 $ms")
    }

    override suspend fun key(keycode: Int) {
        shell("input keyevent $keycode")
    }

    /** `input text` reads `%s` as a space; the single quotes keep the shell from reading the rest. */
    override suspend fun type(text: String) {
        val escaped = text.replace(" ", "%s").replace("'", "'\\''")
        shell("input text '$escaped'")
    }

    /** Over adb there's no frame stream to watch: a short pause, then the next read does the waiting. */
    override suspend fun settle() = delay(SETTLE_QUIET_MS)

    private suspend fun px(p: Point): Pair<Int, Int> {
        val size = screen()
        return (p.x * size.width).roundToInt() to (p.y * size.height).roundToInt()
    }
}
