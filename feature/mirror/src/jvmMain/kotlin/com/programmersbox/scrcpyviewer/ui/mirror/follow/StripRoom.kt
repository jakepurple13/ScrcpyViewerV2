package com.programmersbox.scrcpyviewer.ui.mirror.follow

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

/** Strip widths at which the mirror title bar's parts collapse into the overflow menu, without following. */
data class StripMins(val details: Dp, val copy: Dp, val fit: Dp, val zoom: Dp)

/** Measured widths of the model name and the follower chip's parts (pill padding and gaps included). */
data class ChipWidths(val model: Dp, val following: Dp, val differs: Dp, val differsIcon: Dp)

/** Where the "Send input to…" control is. */
enum class SendPlace { None, Words, Icon, Overflow }

/** Where the Arrange button is. */
enum class ArrangePlace { None, Strip, Overflow }

/** Which title bar parts show at one strip width. */
data class StripRoom(
    val details: Boolean,
    val copy: Boolean,
    val fit: Boolean,
    val zoom: Boolean,
    val send: SendPlace,
    /** "Layout differs" is down to its warning icon: even without the controls there is no room for its words. */
    val compactWarning: Boolean,
    val arrange: ArrangePlace = ArrangePlace.None,
    /** The Repro button: in the strip with Fit, else "Save a repro…" in the overflow menu (same places as Arrange). */
    val repro: ArrangePlace = ArrangePlace.None,
) {
    val overflow: Boolean get() = !copy || !fit || !zoom || send == SendPlace.Overflow || arrange == ArrangePlace.Overflow ||
        repro == ArrangePlace.Overflow
}

/** The send button keeps its words from this strip width. */
val SEND_WORDS_MIN = 760.dp

/** Room the button takes from the details (with words) and from the copy button (icon only). */
val SEND_ROOM = 150.dp
val SEND_ICON_ROOM = 60.dp

/** Room the Arrange icon button takes (32 dp and the gap before it); every cutoff above zoom moves up by it. */
val ARRANGE_ROOM = 42.dp

/** Room the Repro icon button takes, as for Arrange. */
val REPRO_ROOM = 42.dp

/** Everything in a follower's strip but the model and the chip once every control is gone: padding, dot, gaps, ⋮. */
val FOLLOWER_FIXED = 98.dp

/** The model keeps at least this much (or its whole name if shorter) before the chip may take more. */
val MODEL_KEEP = 96.dp

private val GAP = 10.dp

/**
 * The title bar's layout at strip width [width].
 *
 * - No other mirror window open ([FollowStrip.others] empty), no [follow], or a `no-control` window
 *   ([FollowStrip.control] off: it has no input to send): exactly [mins], no send control.
 * - Leading or idle with other windows: the button with words from [SEND_WORDS_MIN], icon only down to the Fit
 *   cutoff, then in the overflow menu; the copy button and details give it room first.
 * - Following: no send control. Every cutoff moves up by the chip's width ([chip]), so copy, then Fit, then zoom go
 *   before the chip has to ellipsize; once they are all gone and there is still no room, "Layout differs" turns into
 *   its icon, and only then does the leader's name ellipsize.
 * - [arrange] (two or more mirror windows open, whatever the follow role): the Arrange button sits in the strip down to
 *   the Fit cutoff and goes into the overflow menu with Fit; the details, copy, Fit and the send button's words cutoffs
 *   move up by [ARRANGE_ROOM] so it has room. Without it the cutoffs are exactly the ones above.
 * - [repro] (the window keeps a repro): the Repro button, placed and given room as the Arrange button is.
 * - [agent] (the agent chip's width and the gap before it, zero with no agent on the phone): every cutoff, zoom's
 *   included, moves up by it, as for the chip of a follower.
 */
fun stripRoom(
    width: Dp,
    mins: StripMins,
    hasDetails: Boolean,
    follow: FollowStrip?,
    chip: ChipWidths?,
    arrange: Boolean = false,
    agent: Dp = 0.dp,
    repro: Boolean = false,
): StripRoom {
    val a = (if (arrange) ARRANGE_ROOM else 0.dp) + (if (repro) REPRO_ROOM else 0.dp) + agent
    fun place(shown: Boolean, fit: Boolean) = when {
        !shown -> ArrangePlace.None
        fit -> ArrangePlace.Strip
        else -> ArrangePlace.Overflow
    }
    fun arrangePlace(fit: Boolean) = place(arrange, fit)
    val following = follow?.role is FollowRole.Follower
    if (following && chip != null) {
        val differs = follow.layoutDiffers
        val compact = differs && width < FOLLOWER_FIXED + chip.model + chip.following + chip.differs
        val extra = chip.following + (if (!differs) 0.dp else if (compact) chip.differsIcon else chip.differs) + GAP
        val fit = width >= mins.fit + extra + a
        return StripRoom(
            details = hasDetails && width >= mins.details + extra + a,
            copy = width >= mins.copy + extra + a,
            fit = fit,
            zoom = width >= mins.zoom + extra + agent,
            send = SendPlace.None,
            compactWarning = compact,
            arrange = arrangePlace(fit),
            repro = place(repro, fit),
        )
    }
    val canSend = follow != null && !following && follow.control && follow.others.isNotEmpty()
    if (!canSend) {
        val fit = width >= mins.fit + a
        return StripRoom(
            details = hasDetails && width >= mins.details + a,
            copy = width >= mins.copy + a,
            fit = fit,
            zoom = width >= mins.zoom + agent,
            send = SendPlace.None,
            compactWarning = false,
            arrange = arrangePlace(fit),
            repro = place(repro, fit),
        )
    }
    val fit = width >= mins.fit + a
    return StripRoom(
        details = hasDetails && width >= mins.details + SEND_ROOM + a,
        copy = width >= mins.copy + SEND_ICON_ROOM + a,
        fit = fit,
        zoom = width >= mins.zoom + agent,
        send = when {
            !fit -> SendPlace.Overflow
            width >= SEND_WORDS_MIN + a -> SendPlace.Words
            else -> SendPlace.Icon
        },
        compactWarning = false,
        arrange = arrangePlace(fit),
        repro = place(repro, fit),
    )
}

/** [model]'s width in [modelStyle] and the follower chip's parts for [follow], measured once per text. */
@Composable
fun rememberChipWidths(model: String, modelStyle: TextStyle, follow: FollowStrip?): ChipWidths? {
    val title = follow?.leaderTitle?.takeIf { follow.role is FollowRole.Follower } ?: return null
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val chipStyle = MaterialTheme.typography.labelMedium
    return remember(model, modelStyle, title, chipStyle, density) {
        fun w(text: String, style: TextStyle): Dp =
            with(density) { measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp() }
        ChipWidths(
            model = w(model, modelStyle),
            following = minOf(w(followingText(title), chipStyle) + PILL_PADDING, FOLLOWING_MAX),
            differs = CHIP_GAP + w(LAYOUT_DIFFERS, chipStyle) + PILL_PADDING,
            differsIcon = CHIP_GAP + WARNING_ICON,
        )
    }
}

/** A title bar part appearing or leaving: expand / shrink horizontally + fade, 200 ms (a 150 ms fade when reduced). */
fun stripEnter(reduceMotion: Boolean): EnterTransition =
    if (reduceMotion) fadeIn(tween(FollowMotion.REDUCED_FADE_MILLIS, easing = LinearEasing))
    else expandHorizontally(layoutSpring()) + fadeIn(tween(STRIP_MILLIS, easing = FastOutSlowInEasing))

fun stripExit(reduceMotion: Boolean): ExitTransition =
    if (reduceMotion) fadeOut(tween(FollowMotion.REDUCED_FADE_MILLIS, easing = LinearEasing))
    else shrinkHorizontally(layoutSpring()) + fadeOut(tween(STRIP_MILLIS, easing = FastOutSlowInEasing))

const val STRIP_MILLIS = 200

/** Model titleSmall + Medium, as the title bar shows it. */
@Composable
fun stripModelStyle(): TextStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium)
