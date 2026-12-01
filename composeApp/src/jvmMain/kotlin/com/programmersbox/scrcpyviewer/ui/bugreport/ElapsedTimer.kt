package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.produceState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.delay
import java.util.Locale

/** [millis] as `m:ss` under an hour ("2:41"), `h:mm:ss` from an hour ("1:02:05"). Negative counts as 0. */
fun formatElapsed(millis: Long): String {
    val total = millis.coerceAtLeast(0L) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    // Locale.ROOT: always ASCII digits.
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}

/** Milliseconds until the elapsed time next shows a new whole second. Always 1..1000. */
internal fun millisToNextSecond(elapsedMillis: Long): Long = 1000L - Math.floorMod(elapsedMillis, 1000L)

/**
 * Where the timers read the time ([now]) and how they wait for the next tick ([awaitTick], given the elapsed time so
 * far: by default until the next whole second). Tests provide their own, so no real time passes.
 */
internal class ElapsedClock(
    val now: () -> Long = System::currentTimeMillis,
    val awaitTick: suspend (elapsedMillis: Long) -> Unit = { delay(millisToNextSecond(it)) },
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
            clock.awaitTick(value - startedAt)
            value = clock.now()
        }
    }
}

/**
 * The elapsed time as its own [Text]. [now] is read only here, so a tick recomposes this and nothing around it.
 * [prefix] goes before the time ("Elapsed ", "· ").
 */
@Composable
internal fun ElapsedText(
    now: State<Long>,
    startedAt: Long,
    prefix: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        prefix + formatElapsed(now.value - startedAt),
        style = style.tabular(),
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

/** Digits of equal width, so a ticking time doesn't jitter. */
internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")
