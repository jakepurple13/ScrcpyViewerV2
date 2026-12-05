package com.programmersbox.scrcpyviewer.capture.wear

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.PagerDefaults
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.PagerScaffoldDefaults
import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.capture.remote.RemoteAction
import com.programmersbox.scrcpyviewer.capture.remote.RemoteView

/**
 * What the watch's pages ask for. [onCloseLink] ends the code, the Linked result or the Unavailable message (Cancel,
 * Done, OK), which brings the Remote page back to its card.
 */
class WearActions(
    val onRemote: (RemoteAction) -> Unit,
    val onLink: () -> Unit,
    val onCloseLink: () -> Unit,
    val onAnswer: (Boolean) -> Unit,
    val onStopCapture: () -> Unit,
    /** **Turn on** remote debugging (no cable). */
    val onTurnOnAdb: () -> Unit = {},
    /** Cancel while a turn-on run waits. */
    val onCancelTurnOn: () -> Unit = {},
    /** **Open Developer options** while a turn-on run waits. */
    val onOpenDeveloperOptions: () -> Unit = {},
    /** **Allow notifications**, instead of Turn on while the pairing notification would be dropped. */
    val onAllowNotifications: () -> Unit = {},
)

/** The watch's colors, from the Watch mockup: teal for on, blue for a session, amber for a code. */
internal val WearColors = ColorScheme(
    primary = Color(0xFF4CDADA),
    onPrimary = Color(0xFF002020),
    primaryContainer = Color(0xFF004F4F),
    onPrimaryContainer = Color(0xFF9CF1F0),
    secondary = Color(0xFFFFB870),
    onSecondary = Color(0xFF4A2800),
    tertiary = Color(0xFFA7C8FF),
    onTertiary = Color(0xFF041C35),
    tertiaryContainer = Color(0xFF233A57),
    onTertiaryContainer = Color(0xFFD3E4FF),
    surfaceContainerLow = Color(0xFF111A19),
    surfaceContainer = Color(0xFF1C2625),
    surfaceContainerHigh = Color(0xFF2B3231),
    onSurface = Color(0xFFECF2F1),
    onSurfaceVariant = Color(0xFFBEC9C8),
    outline = Color(0xFF6F7979),
    outlineVariant = Color(0xFF3F4948),
    background = Color(0xFF000000),
    onBackground = Color(0xFFE9EFEE),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

/**
 * The watch's home: two pages, Remote and Capture, that swipe sideways with a page indicator. [link] is the code
 * linker's state; [clock] gives the time the countdown reads. [initialPage] opens on Capture (1) instead of Remote.
 */
@Composable
fun WearHome(
    view: RemoteView,
    link: CodeLinkState,
    capture: CaptureState,
    actions: WearActions,
    appLabel: (String) -> String = { it },
    clock: () -> Long = System::currentTimeMillis,
    initialPage: Int = 0,
) {
    MaterialTheme(colorScheme = WearColors) {
        AppScaffold {
            val pager = rememberPagerState(initialPage = initialPage, pageCount = { 2 })
            HorizontalPagerScaffold(pagerState = pager) {
                HorizontalPager(
                    state = pager,
                    flingBehavior = PagerDefaults.snapFlingBehavior(
                        state = pager,
                        maxFlingPages = 1,
                        snapPositionalThreshold = PagerScaffoldDefaults.HighSnapPositionalThreshold,
                        snapAnimationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                    ),
                    rotaryScrollableBehavior = null,
                ) { page ->
                    AnimatedPage(pageIndex = page, pagerState = pager) {
                        when (page) {
                            0 -> RemotePage(view, link, actions, clock)
                            else -> CapturePage(capture, actions.onStopCapture, appLabel)
                        }
                    }
                }
            }
        }
    }
}

/**
 * A page list's padding on a round screen: the scaffold's [scaffold] padding, with the bottom raised to a fifth of the
 * screen so the last item clears the bottom curve and the page indicator.
 */
@Composable
internal fun roundListPadding(scaffold: PaddingValues): PaddingValues {
    val dir = LocalLayoutDirection.current
    val bottom = maxOf(scaffold.calculateBottomPadding(), (LocalConfiguration.current.screenHeightDp * 0.2f).dp)
    return PaddingValues(
        start = scaffold.calculateStartPadding(dir),
        top = scaffold.calculateTopPadding(),
        end = scaffold.calculateEndPadding(dir),
        bottom = bottom,
    )
}

/** Side padding as a [fraction] of the screen's width, so text near the top of a round screen stays inside it. */
@Composable
internal fun sidePadding(fraction: Float): Dp = (LocalConfiguration.current.screenWidthDp * fraction).dp

/** Titles sit at the top, where the round screen is narrowest. */
internal const val TITLE_SIDE = 0.2f

/** Body lines sit a little lower, where it's wider. */
internal const val BODY_SIDE = 0.1f
