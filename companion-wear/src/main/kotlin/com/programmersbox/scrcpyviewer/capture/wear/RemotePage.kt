package com.programmersbox.scrcpyviewer.capture.wear

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalScrollCaptureInProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonColors
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.capture.remote.OPEN_DEVELOPER_OPTIONS
import com.programmersbox.scrcpyviewer.capture.remote.TURN_ON_STEPS_TITLE
import com.programmersbox.scrcpyviewer.capture.remote.TurnOnLines
import com.programmersbox.scrcpyviewer.capture.remote.showsTurnOn
import com.programmersbox.scrcpyviewer.capture.remote.turnOnLines
import com.programmersbox.scrcpyviewer.capture.remote.turnOnSteps
import com.programmersbox.scrcpyviewer.capture.remote.RemoteAction
import com.programmersbox.scrcpyviewer.capture.remote.RemoteCard
import com.programmersbox.scrcpyviewer.capture.remote.RemoteState
import com.programmersbox.scrcpyviewer.capture.remote.RemoteView
import com.programmersbox.scrcpyviewer.capture.remote.codeLinkLines
import com.programmersbox.scrcpyviewer.capture.remote.label
import com.programmersbox.scrcpyviewer.capture.remote.watchCard
import com.programmersbox.scrcpyviewer.capture.remote.watchCodeLine
import com.programmersbox.scrcpyviewer.capture.ui.CODE_LIFETIME_MS
import com.programmersbox.scrcpyviewer.capture.ui.WatchWords
import com.programmersbox.scrcpyviewer.capture.ui.codeLeft
import kotlinx.coroutines.delay

/** What the Remote page shows: the status card, a code, a link result, or why linking can't go on. */
private sealed interface RemoteMode {
    /** [turnOn]: the remote debugging lines while adb is off or a turn-on run goes ([showsTurnOn]). */
    data class Card(val card: RemoteCard, val canLink: Boolean, val turnOn: TurnOnLines? = null) : RemoteMode
    data class Code(val code: CodeLinkState.Showing) : RemoteMode
    data class Linked(val state: CodeLinkState.Linked) : RemoteMode
    data class Unavailable(val message: String) : RemoteMode
}

/**
 * The Remote page: a ring around the screen's edge for the state (grey off, a turning sweep while starting, teal online,
 * blue and slowly pulsing in a session, amber draining while a code shows), the title and body, one large button and
 * **Link a computer**. While a computer asks, a dialog shows the match code with Allow and Deny over the code.
 */
@Composable
internal fun RemotePage(view: RemoteView, link: CodeLinkState, actions: WearActions, clock: () -> Long) {
    // The countdown's clock ticks only while a code shows; otherwise it's fresh whenever the state changes.
    var now by remember { mutableLongStateOf(clock()) }
    LaunchedEffect(link, view.state) {
        now = clock()
        while (link is CodeLinkState.Showing || view.state is RemoteState.InSession) {
            delay(1_000)
            now = clock()
        }
    }
    // While asking, the page keeps the code it showed under the dialog.
    var lastCode by remember { mutableStateOf<CodeLinkState.Showing?>(null) }
    if (link is CodeLinkState.Showing && lastCode != link) lastCode = link
    val code = when (link) {
        is CodeLinkState.Showing -> link
        is CodeLinkState.Asking -> lastCode
        else -> null
    }
    val card = watchCard(view, now)
    val mode: RemoteMode = when {
        code != null -> RemoteMode.Code(code)
        link is CodeLinkState.Linked -> RemoteMode.Linked(link)
        link is CodeLinkState.Unavailable -> RemoteMode.Unavailable(link.message)
        else -> RemoteMode.Card(
            card,
            canLink = view.available && (view.state == RemoteState.Off || view.state is RemoteState.Online),
            turnOn = if (showsTurnOn(view)) {
                turnOnLines(view.turnOn, "watch", view.adbReady, view.adbPaired, Build.VERSION.SDK_INT, view.notificationsBlocked)
            } else {
                null
            },
        )
    }

    val list = rememberTransformingLazyColumnState()
    KeepAtTop(list)
    val spec = rememberTransformationSpec()
    Box(Modifier.fillMaxSize()) {
        StatusRing(view, code, clock)
        ScreenScaffold(
            scrollState = list,
            scrollIndicator = { if (!LocalScrollCaptureInProgress.current) ScrollIndicator(list, Modifier.align(Alignment.CenterEnd)) },
        ) { padding ->
            TransformingLazyColumn(state = list, contentPadding = roundListPadding(padding)) {
                when (mode) {
                    is RemoteMode.Card -> cardItems(mode, actions, spec)
                    is RemoteMode.Code -> codeItems(mode.code, now, actions, spec)
                    is RemoteMode.Linked -> {
                        val lines = codeLinkLines(mode.state, now, view.enabled)
                        titleItem(lines.title, spec)
                        lines.body.forEachIndexed { i, line -> bodyItem("linked$i", line, spec) }
                        buttonItem("done", WatchWords.DONE, actions.onCloseLink, spec, tonal = true)
                    }
                    is RemoteMode.Unavailable -> {
                        bodyItem("reason", mode.message, spec)
                        buttonItem("ok", WatchWords.OK, actions.onCloseLink, spec, tonal = true)
                    }
                }
            }
        }
    }

    AskDialog(link as? CodeLinkState.Asking, now, actions.onAnswer)
}

/**
 * Keeps [list] at its top while the user hasn't scrolled it. The list holds on to an anchor item when items above it
 * change height (Off to Online, a one-line card title to a two-line code title), which would leave the title scrolled
 * under the time. Scrolling to the top after each such layout puts it back; once the user scrolls down, the list stays
 * where they left it, and scrolling back to the top pins it again.
 */
@Composable
internal fun KeepAtTop(list: TransformingLazyColumnState) {
    var pinned by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { scrolling -> if (!scrolling) pinned = !list.canScrollBackward }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo }.collect {
            if (pinned && !list.isScrollInProgress && list.canScrollBackward) list.requestScrollToItem(0)
        }
    }
}

private fun TransformingLazyColumnScope.cardItems(mode: RemoteMode.Card, actions: WearActions, spec: TransformationSpec) {
    val card = mode.card
    titleItem(card.title, spec)
    if (card.body.isNotEmpty()) bodyItem("body", card.body, spec)
    card.session?.let { bodyItem("session", it, spec) }
    mode.turnOn?.let { turnOnItems(it, actions, spec) }
    card.primary?.let { action ->
        item(key = "primary") {
            val colors = MaterialTheme.colorScheme
            val buttonColors = when (action) {
                RemoteAction.TurnOn -> ButtonDefaults.buttonColors()
                RemoteAction.EndSession -> ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)
                RemoteAction.TurnOff, RemoteAction.Cancel -> ButtonDefaults.filledTonalButtonColors()
            }
            WideButton(action.label(watch = true), { actions.onRemote(action) }, buttonColors, spec)
        }
    }
    if (mode.canLink) buttonItem("link", WatchWords.LINK, actions.onLink, spec, tonal = true)
}

/**
 * Remote debugging on the watch: its line, **Turn on** with a note, or while a run waits the steps, the waiting line,
 * **Open Developer options** and **Cancel**. Lines crossfade; items come and go with the list's item animation.
 */
private fun TransformingLazyColumnScope.turnOnItems(lines: TurnOnLines, actions: WearActions, spec: TransformationSpec) {
    fadingBodyItem("turnOnLine", lines.line, spec)
    lines.button?.let { label ->
        item(key = "turnOnAdb") {
            val onClick = if (lines.allowNotifications) actions.onAllowNotifications else actions.onTurnOnAdb
            WideButton(label, onClick, ButtonDefaults.buttonColors(), spec, enabled = lines.enabled)
        }
    }
    lines.note?.let { fadingBodyItem("turnOnNote", it, spec) }
    if (lines.steps) {
        bodyItem("stepsTitle", TURN_ON_STEPS_TITLE, spec)
        turnOnSteps("watch").forEachIndexed { i, step -> bodyItem("step$i", "${i + 1}. $step", spec) }
        lines.wait?.let { fadingBodyItem("turnOnWait", it, spec) }
        buttonItem("developerOptions", OPEN_DEVELOPER_OPTIONS, actions.onOpenDeveloperOptions, spec, tonal = true)
        buttonItem("cancelTurnOn", RemoteAction.Cancel.label(watch = true), actions.onCancelTurnOn, spec, tonal = true)
    }
}

/** A body line whose words crossfade when they change (the item keeps its place). */
private fun TransformingLazyColumnScope.fadingBodyItem(key: String, text: String, spec: TransformationSpec) {
    item(key = key) {
        AnimatedContent(
            text,
            Modifier.fillMaxWidth().transformedHeight(this, spec).animateItem(),
            transitionSpec = { fadeIn(tween(200)).togetherWith(fadeOut(tween(120))) },
            label = key,
        ) { t ->
            Text(
                t,
                Modifier.fillMaxWidth().padding(horizontal = sidePadding(BODY_SIDE)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun TransformingLazyColumnScope.codeItems(
    code: CodeLinkState.Showing,
    now: Long,
    actions: WearActions,
    spec: TransformationSpec,
) {
    val lines = codeLinkLines(code, now, true)
    titleItem(lines.title, spec)
    code.note?.let { bodyItem("note", it, spec) }
    item(key = "code") {
        // The code expands in with a scale and fade; a new code crossfades in place.
        val shown = remember { Animatable(0f) }
        LaunchedEffect(Unit) { shown.animateTo(1f, spring(0.7f, Spring.StiffnessMediumLow)) }
        AnimatedContent(
            lines.big.orEmpty(),
            Modifier.fillMaxWidth().transformedHeight(this, spec).animateItem()
                .graphicsLayer {
                    val f = shown.value
                    scaleX = 0.6f + 0.4f * f
                    scaleY = 0.6f + 0.4f * f
                    alpha = f.coerceIn(0f, 1f)
                },
            transitionSpec = { fadeIn(tween(200)).togetherWith(fadeOut(tween(120))) },
            label = "code",
        ) { digits ->
            Text(
                digits,
                Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.numeralSmall,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
            )
        }
    }
    bodyItem("countdown", watchCodeLine(code, now), spec)
    buttonItem("cancel", RemoteAction.Cancel.label(watch = true), actions.onCloseLink, spec, tonal = true)
}

private fun TransformingLazyColumnScope.titleItem(title: String, spec: TransformationSpec) {
    item(key = "title") {
        AnimatedContent(
            title,
            Modifier.fillMaxWidth().transformedHeight(this, spec),
            transitionSpec = { fadeIn(tween(200)).togetherWith(fadeOut(tween(120))) },
            label = "title",
        ) { t ->
            // Not full width: the title wraps, centered, inside the round screen's top.
            Box(Modifier.fillMaxWidth().padding(horizontal = sidePadding(TITLE_SIDE)), contentAlignment = Alignment.Center) {
                Text(t, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            }
        }
    }
}

private fun TransformingLazyColumnScope.bodyItem(key: String, text: String, spec: TransformationSpec) {
    item(key = key) {
        Text(
            text,
            Modifier.fillMaxWidth().padding(horizontal = sidePadding(BODY_SIDE)).transformedHeight(this, spec).animateItem(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun TransformingLazyColumnScope.buttonItem(
    key: String,
    label: String,
    onClick: () -> Unit,
    spec: TransformationSpec,
    tonal: Boolean,
) {
    item(key = key) {
        WideButton(label, onClick, if (tonal) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.buttonColors(), spec)
    }
}

@Composable
private fun TransformingLazyColumnItemScope.WideButton(
    label: String,
    onClick: () -> Unit,
    colors: ButtonColors,
    spec: TransformationSpec,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).animateItem(),
        enabled = enabled,
        colors = colors,
        transformation = SurfaceTransformation(spec),
    ) { Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
}

/** The Allow prompt: the computer's name, the match code to check, Allow and Deny (spec 5.4). */
@Composable
private fun AskDialog(asking: CodeLinkState.Asking?, now: Long, onAnswer: (Boolean) -> Unit) {
    // Keeps the last prompt's words while the dialog animates out.
    var shown by remember { mutableStateOf(asking) }
    if (asking != null && shown != asking) shown = asking
    val lines = shown?.let { codeLinkLines(it, now, true) }
    AlertDialog(
        visible = asking != null,
        onDismissRequest = {},
        title = { Text(lines?.title.orEmpty(), textAlign = TextAlign.Center) },
        text = { Text(lines?.body?.joinToString("\n").orEmpty(), textAlign = TextAlign.Center) },
        confirmButton = { AlertDialogDefaults.ConfirmButton(onClick = { onAnswer(true) }) { Text(WatchWords.ALLOW) } },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = { onAnswer(false) }) { Text(WatchWords.DENY) } },
    )
}

/**
 * The ring around the screen's edge. Its color and length animate between states; Starting turns a short sweep, a
 * session pulses slowly, and a code drains the ring continuously over its two minutes, from the code's expiresAt.
 */
@Composable
private fun StatusRing(view: RemoteView, code: CodeLinkState.Showing?, clock: () -> Long) {
    val colors = MaterialTheme.colorScheme
    val state = view.state
    val target = when {
        code != null -> colors.secondary
        !view.available || state == RemoteState.Off -> colors.outlineVariant
        state is RemoteState.InSession -> colors.tertiary
        else -> colors.primary
    }
    val color by animateColorAsState(target, tween(300), label = "ringColor")
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(code, state, view.available) {
        if (code != null) {
            val left = codeLeft(code, clock())
            sweep.animateTo(left, spring(0.8f, Spring.StiffnessMediumLow))
            val ms = ((code.expiresAt - clock()).coerceIn(0, CODE_LIFETIME_MS)).toInt()
            sweep.animateTo(0f, tween(ms, easing = LinearEasing))
        } else {
            val full = when {
                !view.available || state == RemoteState.Off -> 0f
                state == RemoteState.Starting -> 0.35f
                else -> 1f
            }
            sweep.animateTo(full, spring(0.8f, Spring.StiffnessLow))
        }
    }
    val starting = code == null && state == RemoteState.Starting
    val inSession = code == null && state is RemoteState.InSession
    // The endless animations run only in the states that show them, so an idle watch draws no frames; they are read
    // while drawing, so they redraw the ring without recomposing.
    val turn = if (starting) {
        rememberInfiniteTransition(label = "turn")
            .animateFloat(0f, 360f, infiniteRepeatable(tween(1_400, easing = LinearEasing)), label = "turn")
    } else {
        null
    }
    val pulse = if (inSession) {
        rememberInfiniteTransition(label = "pulse")
            .animateFloat(1f, 0.45f, infiniteRepeatable(tween(1_800), RepeatMode.Reverse), label = "pulse")
    } else {
        null
    }
    Canvas(Modifier.fillMaxSize()) {
        val width = 4.dp.toPx()
        val inset = width / 2 + 1.dp.toPx()
        val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
        val topLeft = Offset(inset, inset)
        drawArc(colors.surfaceContainer, 0f, 360f, false, topLeft, arcSize, style = Stroke(width))
        val start = -90f + (turn?.value ?: 0f)
        drawArc(
            color.copy(alpha = pulse?.value ?: 1f),
            start,
            360f * sweep.value.coerceIn(0f, 1f),
            false,
            topLeft,
            arcSize,
            style = Stroke(width, cap = StrokeCap.Round),
        )
    }
}
