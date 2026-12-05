package com.programmersbox.scrcpyviewer.capture.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinker
import com.programmersbox.scrcpyviewer.capture.remote.LinkedComputer
import com.programmersbox.scrcpyviewer.capture.remote.PastSession
import com.programmersbox.scrcpyviewer.capture.remote.RemoteAction
import com.programmersbox.scrcpyviewer.capture.remote.RemoteState
import com.programmersbox.scrcpyviewer.capture.remote.RemoteView
import com.programmersbox.scrcpyviewer.capture.remote.deviceKind
import com.programmersbox.scrcpyviewer.capture.remote.remoteCard
import com.programmersbox.scrcpyviewer.capture.remote.showsTurnOn
import com.programmersbox.scrcpyviewer.capture.remote.turnOnLines
import kotlinx.coroutines.delay

/** What the remote access section asks of the service (`RemoteActions` in the app). */
data class RemoteSectionActions(
    val onAction: (RemoteAction) -> Unit,
    val onToggle: (Boolean) -> Unit,
    val onRemove: (LinkedComputer) -> Unit,
    /** **Turn on remote debugging** (no cable). */
    val onTurnOnAdb: () -> Unit = {},
    /** Cancel in the steps card. */
    val onCancelTurnOn: () -> Unit = {},
    /** **Open Developer options** in the steps card. */
    val onOpenDeveloperOptions: () -> Unit = {},
    /** **Allow notifications**, shown instead of the turn-on button while the pairing notification would be dropped. */
    val onAllowNotifications: () -> Unit = {},
    /** Runs **Link a computer**'s start; the app asks for notifications first (Android 13+). */
    val beforeLink: (start: () -> Unit) -> Unit = { it() },
)

/** Sessions the phone shows; the tablet shows every kept one (the store keeps the last 20). */
private const val PHONE_RECENT = 3
private const val TABLET_RECENT = 20

/**
 * The phone's Remote access sections, as the mockup: the status card, the computers that can connect with the last few
 * sessions under them, then **Link a computer** with its code. [linker] is null where remote access isn't available.
 */
@Composable
fun RemoteSection(view: RemoteView, linker: CodeLinker?, actions: RemoteSectionActions) {
    val kind = screenKind()
    val now = rememberClock(view)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Section("Remote access")
        TurnOnCards(view, kind, now, actions)
        Folding(view.computers) { computers ->
            Section("Computers that can connect")
            ComputersCard(computers, now, actions.onRemove)
        }
        Folding(view.recent) { recent: List<PastSession> ->
            Section("Recent sessions")
            RecentSessionsCard(recent, now, PHONE_RECENT)
        }
        if (linker != null) {
            Section("Link a computer")
            LinkCodeCard(linker, actions.beforeLink)
        }
    }
}

/**
 * The tablet's Remote access pane, as the Tablet mockup: the status card, every recent session, the computers that can
 * connect, then **Link a computer**. The pane's own title stands in for the "Remote access" section title.
 */
@Composable
fun RemotePane(view: RemoteView, linker: CodeLinker?, actions: RemoteSectionActions) {
    val kind = screenKind()
    val now = rememberClock(view)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TurnOnCards(view, kind, now, actions)
        Folding(view.recent) { recent: List<PastSession> ->
            Section("Recent sessions")
            RecentSessionsCard(recent, now, TABLET_RECENT)
        }
        Folding(view.computers) { computers ->
            Section("Computers that can connect")
            ComputersCard(computers, now, actions.onRemove)
        }
        if (linker != null) {
            Section("Link a computer")
            LinkCodeCard(linker, actions.beforeLink)
        }
    }
}

/**
 * The status card, with **Turn on remote debugging** in it while adb is off ([showsTurnOn]), and the steps card under
 * it while a run waits. Android 10 shows the button disabled.
 */
@Composable
private fun TurnOnCards(view: RemoteView, kind: String, now: Long, actions: RemoteSectionActions) {
    val lines = turnOnLines(view.turnOn, kind, view.adbReady, view.adbPaired, Build.VERSION.SDK_INT, view.notificationsBlocked)
    RemoteStatusCard(
        remoteCard(view, kind, now), actions.onAction, actions.onToggle,
        turnOn = lines.takeIf { showsTurnOn(view) },
        onTurnOn = if (lines.allowNotifications) actions.onAllowNotifications else actions.onTurnOnAdb,
    )
    TurnOnStepsCard(
        if (showsTurnOn(view)) lines else lines.copy(steps = false),
        kind, actions.onOpenDeveloperOptions, actions.onCancelTurnOn,
    )
}

/** "phone" or "tablet", for the copy functions. */
@Composable
internal fun screenKind(): String =
    deviceKind(isWatch = false, LocalConfiguration.current.smallestScreenWidthDp).name.lowercase()

/** The clock the cards read: ticks every second during a session; otherwise fresh whenever [view] changes. */
@Composable
private fun rememberClock(view: RemoteView): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(view) {
        now = System.currentTimeMillis()
        while (view.state is RemoteState.InSession) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** Shows [content] while [items] has any, expanding and fading; keeps the last rows while it folds away. */
@Composable
private fun <T> Folding(items: List<T>, content: @Composable (List<T>) -> Unit) {
    var kept by remember { mutableStateOf(items) }
    if (items.isNotEmpty() && kept != items) kept = items
    AnimatedVisibility(
        visible = items.isNotEmpty(),
        enter = fadeIn(tween(200)) + expandVertically(spring(0.8f, Spring.StiffnessMediumLow)),
        exit = fadeOut(tween(120)) + shrinkVertically(tween(200)),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content(kept) }
    }
}
