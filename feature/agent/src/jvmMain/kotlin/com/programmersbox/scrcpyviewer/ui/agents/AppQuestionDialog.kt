package com.programmersbox.scrcpyviewer.ui.agents

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.agent.AppQuestion
import com.programmersbox.scrcpyviewer.agent.Notifier
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.devices.emulators.DangerButtons
import com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorDialog
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer

/** How long a question that has just appeared takes nothing, so a click or key meant for what was there can't answer it. */
private const val ARM_MILLIS = 500L

/** How long the dialog waits for the next question before it closes, so the scrim doesn't blink between two. */
private const val NEXT_QUESTION_MILLIS = 100L

private const val SWAP_FADE_MILLIS = 150

/**
 * An agent's [question] about an emulator, over whatever the main window shows. Don't allow, the other button, and
 * Esc or a click outside (Dismissed) go to [onAnswer] with the id of the question they were pressed on.
 *
 * A question that has just appeared, replaced another, or whose window just got the focus back takes no click and no key
 * for [ARM_MILLIS], and one that is leaving takes none. A press or key has to start after that: letting go of an earlier
 * one does nothing.
 */
@Composable
fun AppQuestionDialog(
    question: AppQuestion?,
    onAnswer: (id: Long, answer: AgentAnswer) -> Unit,
    motion: Boolean = !LocalReduceMotion.current,
) {
    var open by remember { mutableStateOf(question != null) }
    LaunchedEffect(question == null) {
        if (question == null && open) awaitFrameMillis(NEXT_QUESTION_MILLIS)
        open = question != null
    }
    // Kept while the dialog leaves, when the question itself is already gone.
    val held = remember { arrayOfNulls<AppQuestion>(1) }
    if (question != null) held[0] = question
    val shown = held[0] ?: return

    val focused = LocalWindowInfo.current.isWindowFocused
    val live by rememberUpdatedState(question?.id)
    val focusedNow by rememberUpdatedState(focused)
    val send by rememberUpdatedState(onAnswer)
    var armedFor by remember { mutableStateOf<Pair<Long, Boolean>?>(null) }
    val armed = remember { { live.let { it != null && armedFor == it to focusedNow } } }
    val keys = remember { FreshKeys() }
    LaunchedEffect(question?.id, focused) {
        armedFor = null
        keys.forget()
        val id = question?.id ?: return@LaunchedEffect
        awaitFrameMillis(ARM_MILLIS)
        armedFor = id to focused
    }
    val answer = remember { { id: Long, answer: AgentAnswer -> if (armed() && id == live) send(id, answer) } }
    val gate = remember {
        Modifier
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (!armed()) event.changes.forEach { it.consume() }
                    }
                }
            }
            .onPreviewKeyEvent { !keys.lets(it, armed()) }
    }

    EmulatorDialog(
        visible = question != null || open,
        onDismiss = { live?.let { answer(it, AgentAnswer.Dismissed) } },
        card = Modifier.dialogWidth(400.dp),
        motion = motion,
        holdsOpen = true,
        gate = gate,
    ) {
        AnimatedContent(
            shown,
            transitionSpec = {
                (fadeIn(tween(SWAP_FADE_MILLIS)) togetherWith fadeOut(tween(SWAP_FADE_MILLIS))) using
                    SizeTransform(clip = false) { _, _ -> if (motion) layoutSpring<IntSize>() else snap() }
            },
            contentKey = { it.id },
            label = "agent question",
        ) { q -> QuestionContent(q) { answer(q.id, it) } }
    }
}

@Composable
private fun QuestionContent(q: AppQuestion, onAnswer: (AgentAnswer) -> Unit) {
    Column(Modifier.padding(24.dp)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(q.title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            val lines = q.text.split('\n')
            lines.forEachIndexed { i, line ->
                // A first line above others is the emulator's name.
                val name = i == 0 && lines.size > 1
                Text(
                    line, Modifier.padding(top = if (i == 0) 12.dp else 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold.takeIf { name },
                    color = if (name) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        DangerButtons(
            q.allow, onConfirm = { onAnswer(AgentAnswer.Allowed) }, onCancel = { onAnswer(AgentAnswer.Denied) },
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp), cancel = Notifier.DONT_ALLOW, danger = q.destructive,
        )
    }
}

/**
 * Which key events reach the dialog: only those of a key that went down while the question was ready. A key held from
 * before (its repeats too) does nothing until it is let go and pressed again.
 */
private class FreshKeys {
    private val fresh = mutableSetOf<Key>()
    private val stale = mutableSetOf<Key>()

    fun lets(event: KeyEvent, armed: Boolean): Boolean = when (event.type) {
        KeyEventType.KeyDown -> {
            if (!armed) stale += event.key
            (event.key !in stale).also { if (it) fresh += event.key }
        }
        KeyEventType.KeyUp -> {
            val down = fresh.remove(event.key)
            stale.remove(event.key)
            down && armed
        }
        else -> armed
    }

    /** Another question: what is held down now was meant for the last one. */
    fun forget() {
        stale += fresh
        fresh.clear()
    }
}

/** Waits for [millis] of drawn frames. A gap with no frames (a minimized window) counts as one short frame. */
private suspend fun awaitFrameMillis(millis: Long) {
    var last = withFrameNanos { it }
    var passed = 0L
    while (passed < millis * 1_000_000) {
        withFrameNanos {
            passed += (it - last).coerceAtMost(MAX_FRAME_NANOS)
            last = it
        }
    }
}

private const val MAX_FRAME_NANOS = 50_000_000L
