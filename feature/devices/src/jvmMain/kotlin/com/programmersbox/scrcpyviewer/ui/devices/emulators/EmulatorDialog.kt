package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.DialogSurface
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle

/**
 * The shell of the Emulators section's dialogs, and of an agent's question about an emulator. The scrim fades in over
 * 300 ms while the card scales from .88 and rises 14 dp over 450 ms; closing reverses over 150 ms (reduced motion:
 * 150 ms fades). Esc and a click on the scrim call [onDismiss]. A real [Dialog] layer, so it covers the window and keeps
 * keyboard focus inside. [card] sizes the card.
 *
 * [content] gets `close`, which starts closing and runs its argument. Only the first click or key acts: while the
 * dialog closes, the rest do nothing.
 *
 * When the control with focus goes away, the dialog takes focus itself, so Esc and Tab go on working.
 *
 * With [holdsOpen], Esc and the scrim only call [onDismiss], and the dialog stays until [visible] turns false. [gate]
 * sees every pointer and key event before the dialog does.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun EmulatorDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
    card: Modifier,
    motion: Boolean,
    holdsOpen: Boolean = false,
    gate: Modifier = Modifier,
    content: @Composable (close: (then: () -> Unit) -> Unit) -> Unit,
) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = visible
    if (!shown.currentState && !shown.targetState) return
    val close = remember {
        { then: () -> Unit ->
            if (shown.targetState) {
                shown.targetState = false
                then()
            }
        }
    }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val dismiss = remember { { if (holdsOpen) currentOnDismiss() else close { currentOnDismiss() } } }
    val scrimColor = remember { DialogProperties().scrimColor }
    // A dialog layer brings Compose's own, which needs AWT; the app's works without (see ProvideAppClipboard).
    val clipboard = LocalClipboard.current
    val shape = if (currentStyle == ThemeStyle.Retro) RectangleShape else MaterialTheme.shapes.extraLarge
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            usePlatformInsets = false,
            scrimColor = Color.Transparent,
            animateTransition = false,
        ),
    ) {
        val transition = rememberTransition(shown, label = "emulator dialog")
        val scrim by transition.animateFloat({ wipeScrimSpec(motion, targetState) }, label = "scrim") { if (it) 1f else 0f }
        val open by transition.animateFloat({ wipeCardSpec(motion, targetState) }, label = "card") { if (it) 1f else 0f }
        val fade by transition.animateFloat({ wipeCardFadeSpec(motion, targetState) }, label = "fade") { if (it) 1f else 0f }
        val rise = with(LocalDensity.current) { WIPE_CARD_RISE.toPx() }
        Box(
            Modifier.fillMaxSize().then(gate).keepsFocus(active = { shown.targetState })
                .drawBehind { drawRect(scrimColor, alpha = scrimColor.alpha * scrim) }
                .pointerInput(Unit) { detectTapGestures { dismiss() } }
                // Esc closes it wherever focus is inside (the dialog layer's own Esc handling may also call dismiss).
                .onPreviewKeyEvent {
                    if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                        dismiss()
                        true
                    } else {
                        false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            DialogSurface(
                card.graphicsLayer {
                    val scale = WIPE_CARD_FROM_SCALE + (1f - WIPE_CARD_FROM_SCALE) * open
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - open) * rise
                    alpha = fade
                    // Taps on the card stay off the scrim, which closes the dialog.
                }.pointerInput(Unit) { detectTapGestures { } },
                shape = shape,
            ) {
                // The shared controls inside read reduce motion from here.
                CompositionLocalProvider(LocalReduceMotion provides !motion, LocalClipboard provides clipboard) { content(close) }
            }
        }
    }
}

/**
 * Takes focus when it had been inside and the control that held it is gone, while [active]. It can't be focused
 * otherwise, so Tab doesn't stop here. A popup has a focus of its own, which this leaves alone.
 */
@Composable
private fun Modifier.keepsFocus(active: () -> Boolean): Modifier {
    val requester = remember { FocusRequester() }
    var wasInside by remember { mutableStateOf(false) }
    var inside by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    // In an effect: by then a focus that only moved from one control to another has arrived.
    LaunchedEffect(inside, windowFocused) {
        if (wasInside && !inside && windowFocused && active()) {
            holding = true
            runCatching { requester.requestFocus() }
        }
    }
    return focusRequester(requester)
        .onFocusChanged {
            inside = it.hasFocus
            if (it.hasFocus) wasInside = true
            if (!it.isFocused) holding = false
        }
        .focusProperties { canFocus = holding }
        .focusTarget()
}

/**
 * [cancel] and [label] (error-colored while [danger]), on a line each when they don't fit on one. Focus starts on
 * [cancel], so Enter there cancels.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DangerButtons(
    label: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    cancel: String = "Cancel",
    enabled: Boolean = true,
    danger: Boolean = true,
) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        TextButton(onCancel, Modifier.focusRequester(cancelFocus)) { Text(cancel) }
        Button(onConfirm, enabled = enabled, colors = if (danger) dangerColors() else ButtonDefaults.buttonColors()) { Text(label) }
    }
}

@Composable
internal fun dangerColors() = ButtonDefaults.buttonColors(
    containerColor = MaterialTheme.colorScheme.error,
    contentColor = MaterialTheme.colorScheme.onError,
)

/** Remembered outside of snapshot state, so composition can write it. */
internal class Held<T>(var value: T)

/** [value], but the same instance as long as it is equal: for what is made anew with each state of a screen. */
@Composable
internal fun <T> sameWhileEqual(value: T): T {
    val held = remember { Held(value) }
    if (held.value != value) held.value = value
    return held.value
}

/**
 * [value] while [live], then the last one it had: what is on its way out keeps what it showed, even when the state
 * behind it is already gone.
 */
@Composable
internal fun <T> heldWhileLeaving(live: Boolean, value: T): T {
    val held = remember { Held(value) }
    if (live) held.value = value
    return held.value
}
