package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.actions.CommandTemplate
import com.programmersbox.scrcpyviewer.actions.Variable
import com.programmersbox.scrcpyviewer.ui.common.DialogButton
import com.programmersbox.scrcpyviewer.ui.common.DialogButtonView
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.mirror.VariablesDialog
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** Dialogs scale from this and rise 8 dp as they open; out in 150 ms (as the Files tab's). */
private const val DIALOG_SCALE = 0.92f
private val DIALOG_RISE = 8.dp
private const val DIALOG_OUT_MILLIS = 150

/** The phone list in a confirm scrolls past this many names. */
private const val LISTED_PHONES = 8

/**
 * The confirm dialogs Run shows first (a risky command, a Wi-Fi cut, an action that always asks), over a scrim that
 * cancels; they scale and fade in and out. The variables prompt of a quick action is the actions' [VariablesDialog].
 */
@Composable
internal fun RunDialogs(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, motion: Boolean) {
    ConfirmHost(state.confirm, onEvent, motion)
    val pending = state.variables
    if (pending != null) {
        val action = pending.action
        val names = remember(action) { CommandTemplate.variables(action.command) }
        VariablesDialog(
            title = action.name,
            variables = names.associateWith { action.variables[it] ?: Variable(label = it) },
            initialValues = pending.values,
            packages = state.packages,
            onLoadPackages = { onEvent(RunManyEvent.LoadPackages(includeSystem = it)) },
            onRun = { onEvent(RunManyEvent.Values(it)) },
            onCancel = { onEvent(RunManyEvent.DismissConfirm) },
        )
    }
    // A macro's text left out: asked once for every phone, like a quick action's variables.
    val texts = state.macroTexts
    if (texts != null) {
        VariablesDialog(
            title = "Text for ${texts.name}",
            variables = remember(texts) { texts.steps.associate { "Step $it" to Variable(label = "Step $it") } },
            initialValues = emptyMap(),
            packages = null,
            onLoadPackages = {},
            onRun = { values -> onEvent(RunManyEvent.MacroTexts(texts.steps.associateWith { values["Step $it"].orEmpty() })) },
            onCancel = { onEvent(RunManyEvent.DismissMacroTexts) },
        )
    }
}

@Composable
private fun ConfirmHost(confirm: Confirm?, onEvent: (RunManyEvent) -> Unit, motion: Boolean) {
    // The last dialog, so it keeps its content while it fades out. A plain holder.
    val kept = remember { arrayOfNulls<Confirm>(1) }
    if (confirm != null) kept[0] = confirm
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = confirm != null
    val shown = kept[0] ?: return
    if (!visible.currentState && !visible.targetState) return
    val rise = with(LocalDensity.current) { DIALOG_RISE.roundToPx() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visibleState = visible,
            enter = if (motion) fadeIn(tween(OPEN_MILLIS)) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(DIALOG_OUT_MILLIS)) else ExitTransition.None,
        ) {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        onEvent(RunManyEvent.DismissConfirm)
                    },
            )
        }
        AnimatedVisibility(
            visibleState = visible,
            enter = if (motion) {
                val spec = tween<Float>(OPEN_MILLIS, easing = EmphasizedDecelerate)
                fadeIn(spec) + scaleIn(spec, initialScale = DIALOG_SCALE) +
                    slideInVertically(tween(OPEN_MILLIS, easing = EmphasizedDecelerate)) { rise }
            } else {
                EnterTransition.None
            },
            exit = if (motion) {
                fadeOut(tween(DIALOG_OUT_MILLIS)) + scaleOut(tween(DIALOG_OUT_MILLIS), targetScale = DIALOG_SCALE)
            } else {
                ExitTransition.None
            },
        ) {
            ConfirmCard(shown, onEvent)
        }
    }
}

@Composable
private fun ConfirmCard(confirm: Confirm, onEvent: (RunManyEvent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val names = when (confirm) {
        is Confirm.Risky -> confirm.phones
        is Confirm.CutsWifi -> confirm.phones
        is Confirm.Action -> confirm.phones
    }
    val n = names.size
    val phones = if (n == 1) "1 phone" else "$n phones"
    val title = when (confirm) {
        is Confirm.Risky -> "Run on $phones?"
        is Confirm.CutsWifi -> "Disconnect $phones?"
        is Confirm.Action -> "Run ${confirm.name} on $phones?"
    }
    val go = when (confirm) {
        is Confirm.CutsWifi -> "Run anyway"
        else -> "Run on $n"
    }
    val cancel = remember { FocusRequester() }
    LaunchedEffect(confirm) { runCatching { cancel.requestFocus() } }
    Surface(
        Modifier.padding(16.dp).widthIn(max = 400.dp).onPreviewKeyEvent { e ->
            if (e.key == Key.Escape && e.type == KeyEventType.KeyDown) {
                onEvent(RunManyEvent.DismissConfirm)
                true
            } else {
                false
            }
        },
        shape = styledCorner(28.dp),
        color = colors.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Warning, contentDescription = null, Modifier.size(28.dp).align(Alignment.CenterHorizontally), tint = colors.error)
            Text(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            when (confirm) {
                is Confirm.Risky -> {
                    Text(
                        confirm.command,
                        Modifier.fillMaxWidth().background(colors.surfaceContainerHighest, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                        fontFamily = FontFamily.Monospace, fontSize = 12.5.sp,
                    )
                    Text("It changes or erases data, and it can't be undone.", color = colors.onSurfaceVariant, fontSize = 13.sp)
                }
                is Confirm.CutsWifi -> Text(
                    "$phones ${if (n == 1) "is" else "are"} connected over Wi-Fi and will disconnect. They'll show as Disconnected.",
                    color = colors.onSurfaceVariant, fontSize = 13.sp,
                )
                is Confirm.Action -> Text("This quick action asks before it runs.", color = colors.onSurfaceVariant, fontSize = 13.sp)
            }
            Column(
                Modifier.fillMaxWidth().heightIn(max = (20 * LISTED_PHONES).dp).verticalScroll(rememberScrollState()),
            ) {
                names.forEach { Text("• $it", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                DialogButtonView(DialogButton("Cancel") { onEvent(RunManyEvent.DismissConfirm) }, Modifier.focusRequester(cancel))
                DialogButtonView(DialogButton(go, danger = true) { onEvent(RunManyEvent.ConfirmRun) })
            }
        }
    }
}
