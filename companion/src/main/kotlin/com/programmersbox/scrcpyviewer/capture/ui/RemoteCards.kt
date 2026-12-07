package com.programmersbox.scrcpyviewer.capture.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinker
import com.programmersbox.scrcpyviewer.capture.remote.LinkedComputer
import com.programmersbox.scrcpyviewer.capture.remote.PastSession
import com.programmersbox.scrcpyviewer.capture.remote.RemoteAction
import com.programmersbox.scrcpyviewer.capture.remote.OPEN_DEVELOPER_OPTIONS
import com.programmersbox.scrcpyviewer.capture.remote.RemoteCard
import com.programmersbox.scrcpyviewer.capture.remote.SESSION_NOTIFICATIONS_HIDDEN
import com.programmersbox.scrcpyviewer.capture.remote.TURN_ON_STEPS_TITLE
import com.programmersbox.scrcpyviewer.capture.remote.TurnOnLines
import com.programmersbox.scrcpyviewer.capture.remote.turnOnSteps
import com.programmersbox.scrcpyviewer.capture.remote.codeLinkLines
import com.programmersbox.scrcpyviewer.capture.remote.computerLine
import com.programmersbox.scrcpyviewer.capture.remote.label
import com.programmersbox.scrcpyviewer.capture.remote.removeConfirm
import com.programmersbox.scrcpyviewer.capture.remote.sessionLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

// Material "public" and "computer" glyphs.
private const val GLOBE = "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-1 17.93c-3.95-.49-7-3.85-7-7.93 0-.62.08-1.21.21-1.79L9 15v1c0 1.1.9 2 2 2v1.93zm6.9-2.54c-.26-.81-1-1.39-1.9-1.39h-1v-3c0-.55-.45-1-1-1H8v-2h2c.55 0 1-.45 1-1V7h2c1.1 0 2-.9 2-2v-.41c2.93 1.19 5 4.06 5 7.41 0 2.08-.8 3.97-2.1 5.39z"
private const val COMPUTER = "M20 18c1.1 0 1.99-.9 1.99-2L22 6c0-1.1-.9-2-2-2H4c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2H0v2h24v-2h-4zM4 6h16v10H4V6z"
private val GlobeIcon = glyph("globe", GLOBE)
private val ComputerIcon = glyph("computer", COMPUTER)

private val HeightSpring = spring<IntSize>(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)

/** Lazy lists sit inside the screen's scroll; they need a finite height bound and show every row. */
private val ListMax = 4000.dp

/** Card colors for each state, from the mockup: grey off, pale teal starting, teal online, blue in a session. */
private data class StatusColors(val bg: Color, val fg: Color, val orb: Color, val orbFg: Color, val pulse: Boolean)

@Composable
private fun statusColors(primary: RemoteAction?): StatusColors {
    val s = MaterialTheme.colorScheme
    val dark = s.background.luminance() < 0.5f
    return when (primary) {
        RemoteAction.Cancel -> StatusColors(s.secondaryContainer, s.onSecondaryContainer, s.surface, s.primary, false)
        RemoteAction.TurnOff -> StatusColors(s.primaryContainer, s.onPrimaryContainer, s.primary, s.onPrimary, true)
        RemoteAction.EndSession -> if (dark) {
            StatusColors(Color(0xFF304A66), Color(0xFFD3E4FF), Color(0xFFAFC9EA), Color(0xFF17324D), true)
        } else {
            StatusColors(Color(0xFFD3E4FF), Color(0xFF041C35), Color(0xFF48617D), Color.White, true)
        }
        RemoteAction.TurnOn, null ->
            StatusColors(s.surfaceContainer, s.onSurface, s.surfaceContainerHighest, s.onSurfaceVariant, false)
    }
}

/**
 * Remote access on or off: the orb, title and body (crossfading), the switch at the right (none when remote access
 * isn't available), the session chip and the primary button. The switch follows [RemoteCard.toggleOn] only.
 *
 * With [turnOn], the body is its line, and **Turn on remote debugging** with its note folds in under it ([onTurnOn]).
 */
@Composable
fun RemoteStatusCard(
    card: RemoteCard,
    onAction: (RemoteAction) -> Unit,
    onToggle: (Boolean) -> Unit,
    turnOn: TurnOnLines? = null,
    onTurnOn: () -> Unit = {},
) {
    @Suppress("NAME_SHADOWING")
    val card = if (turnOn != null) {
        // The turn-on line replaces the body, but a hidden-notifications notice stays.
        val notice = SESSION_NOTIFICATIONS_HIDDEN.takeIf { card.body.endsWith(it) }
        card.copy(body = listOfNotNull(turnOn.line, notice).joinToString(" "))
    } else {
        card
    }
    val c = statusColors(card.primary)
    val bg by animateColorAsState(c.bg, tween(350), label = "remoteBg")
    val fg by animateColorAsState(c.fg, tween(350), label = "remoteFg")
    val orb by animateColorAsState(c.orb, tween(350), label = "remoteOrb")
    val orbFg by animateColorAsState(c.orbFg, tween(350), label = "remoteOrbFg")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(bg).animateContentSize(HeightSpring)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Orb(GlobeIcon, orb, orbFg, pulse = c.pulse, ringColor = orb)
            AnimatedContent(
                targetState = card.title to card.body,
                contentKey = { it },
                transitionSpec = {
                    (fadeIn(tween(200)) + slideInVertically(tween(200)) { -it / 6 })
                        .togetherWith(fadeOut(tween(120)))
                        .using(SizeTransform(clip = false) { _, _ -> HeightSpring })
                },
                label = "remoteText",
                modifier = Modifier.weight(1f),
            ) { (title, body) ->
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = fg)
                    Text(body, style = MaterialTheme.typography.bodyMedium, color = fg.copy(alpha = 0.85f))
                }
            }
            if (card.primary != null) {
                Switch(
                    checked = card.toggleOn,
                    onCheckedChange = onToggle,
                    modifier = Modifier.semantics { contentDescription = "Remote access" },
                )
            }
        }
        TurnOnButton(turnOn, fg, onTurnOn)
        // Remembered so the chip keeps its words while it leaves.
        var session by remember { mutableStateOf(card.session.orEmpty()) }
        card.session?.let { session = it }
        AnimatedVisibility(
            visible = card.session != null,
            enter = fadeIn(tween(200)) + expandVertically(spring(0.8f, Spring.StiffnessMediumLow)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(200)),
        ) {
            Text(
                session,
                Modifier.clip(RoundedCornerShape(10.dp)).background(fg.copy(alpha = 0.1f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = fg,
            )
        }
        AnimatedContent(
            targetState = card.primary,
            transitionSpec = {
                fadeIn(tween(200)).togetherWith(fadeOut(tween(120)))
                    .using(SizeTransform(clip = false) { _, _ -> HeightSpring })
            },
            label = "remoteButton",
        ) { action ->
            when (action) {
                null -> Spacer(Modifier.fillMaxWidth())
                RemoteAction.TurnOn -> Button(onClick = { onAction(action) }, Modifier.fillMaxWidth()) { Text(action.label()) }
                RemoteAction.EndSession -> Button(
                    onClick = { onAction(action) },
                    Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text(action.label()) }
                RemoteAction.TurnOff, RemoteAction.Cancel ->
                    OutlinedButton(onClick = { onAction(action) }, Modifier.fillMaxWidth()) { Text(action.label(), color = fg) }
            }
        }
    }
}

/** **Turn on remote debugging** and the note under it; folds in and out, the note crossfades between states. */
@Composable
private fun TurnOnButton(turnOn: TurnOnLines?, fg: Color, onTurnOn: () -> Unit) {
    // Keeps its words while it folds away.
    var kept by remember { mutableStateOf(turnOn?.takeIf { it.button != null }) }
    if (turnOn?.button != null && kept != turnOn) kept = turnOn
    AnimatedVisibility(
        visible = turnOn?.button != null,
        enter = fadeIn(tween(200)) + expandVertically(spring(0.8f, Spring.StiffnessMediumLow)),
        exit = fadeOut(tween(120)) + shrinkVertically(tween(200)),
    ) {
        val shown = kept ?: return@AnimatedVisibility
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = onTurnOn, Modifier.fillMaxWidth(), enabled = shown.enabled) { Text(shown.button.orEmpty()) }
            AnimatedContent(
                targetState = shown.note.orEmpty(),
                transitionSpec = {
                    fadeIn(tween(200)).togetherWith(fadeOut(tween(120)))
                        .using(SizeTransform(clip = false) { _, _ -> HeightSpring })
                },
                label = "turnOnNote",
            ) { note ->
                Text(note, style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.75f))
            }
        }
    }
}

/**
 * The steps card while a turn-on run waits: **Turn on Wireless debugging**, its three steps (done ones dimmed and
 * struck through, the current one bold), **Open Developer options** and **Cancel**, and the waiting line with a
 * spinner. It folds open and shut; the waiting line crossfades.
 */
@Composable
fun TurnOnStepsCard(lines: TurnOnLines, kind: String, onOpenDeveloperOptions: () -> Unit, onCancel: () -> Unit) {
    // Opening Developer options counts as step 1 done (nothing tells the app when it is).
    var opened by remember { mutableStateOf(false) }
    if (!lines.steps && opened) opened = false
    var kept by remember { mutableStateOf(lines.takeIf { it.steps }) }
    if (lines.steps && kept != lines) kept = lines
    AnimatedVisibility(
        visible = lines.steps,
        enter = fadeIn(tween(200)) + expandVertically(spring(0.8f, Spring.StiffnessMediumLow), expandFrom = Alignment.Top),
        exit = fadeOut(tween(120)) + shrinkVertically(tween(200)),
    ) {
        val shown = kept ?: return@AnimatedVisibility
        val current = maxOf(shown.step, if (opened) 1 else 0)
        Card {
            Column(
                Modifier.fillMaxWidth().animateContentSize(HeightSpring).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(TURN_ON_STEPS_TITLE, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                turnOnSteps(kind).forEachIndexed { i, step -> StepLine(i + 1, step, done = i < current, now = i == current) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { opened = true; onOpenDeveloperOptions() }) { Text(OPEN_DEVELOPER_OPTIONS) }
                    TextButton(onClick = onCancel) { Text(RemoteAction.Cancel.label()) }
                }
                AnimatedContent(
                    targetState = shown.wait.orEmpty(),
                    transitionSpec = {
                        (fadeIn(tween(200)) + slideInVertically(tween(200)) { -it / 4 }).togetherWith(fadeOut(tween(120)))
                            .using(SizeTransform(clip = false) { _, _ -> HeightSpring })
                    },
                    label = "turnOnWait",
                ) { wait ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(wait, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun StepLine(number: Int, text: String, done: Boolean, now: Boolean) {
    val s = MaterialTheme.colorScheme
    val color by animateColorAsState(if (done) s.onSurfaceVariant else s.onSurface, tween(300), label = "stepColor")
    Text(
        "$number. $text",
        style = MaterialTheme.typography.bodyMedium.copy(
            textDecoration = if (done) TextDecoration.LineThrough else null,
            fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal,
        ),
        color = color,
    )
}

/** The linked computers, each with Remove; Remove asks once ([removeConfirm]) before [onRemove]. */
@Composable
fun ComputersCard(computers: List<LinkedComputer>, now: Long, onRemove: (LinkedComputer) -> Unit) {
    var confirming by remember { mutableStateOf<LinkedComputer?>(null) }
    Card {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = ListMax), userScrollEnabled = false) {
            items(computers, key = { it.id.hex }) { c ->
                Row(
                    Modifier.animateItem().fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(rememberVectorPainter(ComputerIcon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.weight(1f)) {
                        Text(
                            c.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                        )
                        Text(
                            computerLine(c, now), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { confirming = c }) {
                        Text("Remove", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    confirming?.let { c ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            text = { Text(removeConfirm(c.name)) },
            confirmButton = {
                TextButton(onClick = { confirming = null; onRemove(c) }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("Cancel") } },
        )
    }
}

/** The last [limit] sessions, newest first: who, when, and for how long. */
@Composable
fun RecentSessionsCard(recent: List<PastSession>, now: Long, limit: Int) {
    Card {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = ListMax), userScrollEnabled = false) {
            val shown = recent.take(limit)
            // Same computer and start can repeat; the n-th repeat gets its own key.
            val seen = HashMap<String, Int>()
            val keys = shown.map { s ->
                val base = "${s.start}-${s.computer}"
                val n = seen.merge(base, 1, Int::plus)!!
                if (n == 1) base else "$base#$n"
            }
            itemsIndexed(shown, key = { i, _ -> keys[i] }) { _, s ->
                val (whenLine, length) = sessionLine(s, now)
                Row(
                    Modifier.animateItem().fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            s.computer, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                        )
                        Text(whenLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(length, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** **Link a computer**, then the code with its countdown, the Allow prompt, and the result (spec 5.4). */
@Composable
fun LinkCodeCard(linker: CodeLinker?, beforeLink: (start: () -> Unit) -> Unit = { it() }) {
    if (linker == null) return
    val scope = rememberCoroutineScope()
    LinkCodeContent(linker.state, onStart = { beforeLink { linker.start(scope) } }, onCancel = linker::stop, onAnswer = linker::answer)
}

@Composable
internal fun LinkCodeContent(
    state: StateFlow<CodeLinkState>,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onAnswer: (Boolean) -> Unit,
) {
    val st by state.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(st) {
        while (st is CodeLinkState.Showing) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    // While asking, the card keeps the code it showed under the dialog; while leaving, the panel keeps its content.
    var lastCode by remember { mutableStateOf<CodeLinkState.Showing?>(null) }
    var panel by remember { mutableStateOf<CodeLinkState?>(null) }
    if (st is CodeLinkState.Showing && lastCode != st) lastCode = st as CodeLinkState.Showing
    if (st !is CodeLinkState.Idle && panel != st) panel = st
    Card {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            AnimatedVisibility(
                visible = st is CodeLinkState.Idle,
                enter = fadeIn(tween(200)) + expandVertically(spring(0.8f, Spring.StiffnessMediumLow)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(200)),
            ) {
                OutlinedButton(onClick = onStart, Modifier.padding(4.dp)) { Text("Link a computer") }
            }
            AnimatedVisibility(
                visible = st !is CodeLinkState.Idle,
                enter = fadeIn(tween(200)) + expandVertically(spring(0.8f, Spring.StiffnessMediumLow), expandFrom = Alignment.Top),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(200)),
            ) {
                AnimatedContent(
                    targetState = panel,
                    contentKey = { if (it is CodeLinkState.Showing || it is CodeLinkState.Asking) "code" else it?.let { s -> s::class } },
                    transitionSpec = {
                        fadeIn(tween(200)).togetherWith(fadeOut(tween(120)))
                            .using(SizeTransform(clip = false) { _, _ -> HeightSpring })
                    },
                    label = "linkPanel",
                ) { shown ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val code = if (shown is CodeLinkState.Asking) lastCode else shown as? CodeLinkState.Showing
                        when {
                            code != null -> CodePanel(code, now, onCancel)
                            shown != null -> ResultPanel(shown, onCancel)
                        }
                    }
                }
            }
        }
    }
    (st as? CodeLinkState.Asking)?.let { asking ->
        val lines = codeLinkLines(asking, now, true)
        AlertDialog(
            onDismissRequest = {},
            title = { Text(lines.title) },
            text = { Text(lines.body.joinToString("\n")) },
            confirmButton = { Button(onClick = { onAnswer(true) }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Deny") } },
        )
    }
}

@Composable
private fun CodePanel(showing: CodeLinkState.Showing, now: Long, onCancel: () -> Unit) {
    val lines = codeLinkLines(showing, now, true)
    // The note (why a new code) and the instruction go above the digits; the countdown and warnings below.
    val above = if (showing.note != null) 2 else 1
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    lines.body.take(above).forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = muted, textAlign = TextAlign.Center) }
    Digits(showing.code.digits)
    CountdownBar(showing, now)
    lines.body.drop(above).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, textAlign = TextAlign.Center) }
    TextButton(onClick = onCancel) { Text(RemoteAction.Cancel.label()) }
}

/** Six digit boxes with a wider gap after the third; each digit slides in when a new code arrives. */
@Composable
private fun Digits(digits: String) {
    val s = MaterialTheme.colorScheme
    Row(Modifier.widthIn(max = 264.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        digits.forEachIndexed { i, ch ->
            if (i == 3) Spacer(Modifier.width(4.dp))
            Box(
                Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(12.dp)).background(s.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = {
                        (fadeIn(tween(300)) + slideInVertically(tween(300)) { -it / 3 }).togetherWith(fadeOut(tween(120)))
                    },
                    label = "digit",
                ) { d ->
                    Text(d.toString(), color = s.onPrimaryContainer, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Time left on the code; glides linearly from one second to the next. */
@Composable
private fun CountdownBar(showing: CodeLinkState.Showing, now: Long) {
    val total = remember(showing.code, showing.expiresAt) {
        (showing.expiresAt - System.currentTimeMillis()).coerceAtLeast(1_000)
    }
    val target = ((showing.expiresAt - now).toFloat() / total).coerceIn(0f, 1f)
    val left by animateFloatAsState(target, tween(1_000, easing = LinearEasing), label = "countdown")
    Box(
        Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(left.coerceIn(0f, 1f)).background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun ResultPanel(state: CodeLinkState, onDone: () -> Unit) {
    val lines = codeLinkLines(state, System.currentTimeMillis(), true)
    Text(lines.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    lines.body.forEach {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
    when (state) {
        is CodeLinkState.Linked -> Button(onClick = onDone, Modifier.fillMaxWidth()) { Text("Done") }
        else -> TextButton(onClick = onDone) { Text("OK") }
    }
}
