package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.delay

/** [millis] as `m:ss` under an hour ("2:41"), `h:mm:ss` from an hour ("1:02:05"). Negative counts as 0. */
fun formatElapsed(millis: Long): String {
    val total = millis.coerceAtLeast(0L) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Milliseconds until the elapsed time next shows a new whole second. Always 1..1000. */
internal fun millisToNextSecond(elapsedMillis: Long): Long = 1000L - Math.floorMod(elapsedMillis, 1000L)

/** Where the timers read the time, and how long they wait for the next tick. Tests provide their own. */
internal class ElapsedClock(
    val now: () -> Long = System::currentTimeMillis,
    val tickDelay: (elapsedMillis: Long) -> Long = ::millisToNextSecond,
)

internal val LocalElapsedClock = compositionLocalOf { ElapsedClock() }

/**
 * The current time, refreshed once a second on the whole second of [startedAt], only while [active]. One of these
 * serves every timer in a composition; none runs when nothing is.
 */
@Composable
internal fun rememberTickingNow(active: Boolean, startedAt: Long): State<Long> {
    val clock = LocalElapsedClock.current
    return produceState(clock.now(), active, startedAt, clock) {
        value = clock.now()
        if (!active) return@produceState
        while (true) {
            delay(clock.tickDelay(value - startedAt))
            value = clock.now()
        }
    }
}

/** Digits of equal width, so a ticking time doesn't jitter. */
internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")
