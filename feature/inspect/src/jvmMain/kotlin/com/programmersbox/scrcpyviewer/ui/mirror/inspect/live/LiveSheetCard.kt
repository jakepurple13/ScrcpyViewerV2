package com.programmersbox.scrcpyviewer.ui.mirror.inspect.live

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

const val LIVE_SHEET_TAG = "live-sheet"

/** The card's words scroll past this height; the buttons below them always show. */
private val BODY_MAX_HEIGHT = 180.dp

private val GAINS = listOf(
    "Follows the screen" to "The tree and the pink bounds update as the screen changes. No Refresh, no 1 s wait.",
    "About 30 ms a read" to "Instead of 1 to 2 s. Picking an element feels instant.",
    "Works while it moves" to "Reads no longer fail while a list scrolls or a screen animates.",
    "Leaves your tests alone" to "A UI test running on the phone isn't interrupted by a read.",
    "Faster everywhere" to "Macros, agents and repros use it too, with nothing to set.",
)

/**
 * "Make it live", in place under the source row: it springs open and pushes the tree down, and its variants (offer,
 * companion needed, blocked, waiting, no answer) swap with a fade while the card's height springs. Reduce motion: fades
 * and snaps only.
 */
@Composable
internal fun LiveSheetCard(state: LiveLayoutState, phone: String, motion: Boolean) {
    val sheet by state.sheet.collectAsState()
    // The variant last shown, so the card keeps its words while it folds away. A plain holder.
    val last = remember { arrayOfNulls<LiveSheet>(1) }
    sheet?.let { last[0] = it }
    AnimatedVisibility(
        visible = sheet != null,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(150)) else fadeIn(tween(0)),
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(150)) else ExitTransition.None,
    ) {
        val shown = sheet ?: last[0] ?: return@AnimatedVisibility
        Surface(
            Modifier.fillMaxWidth().padding(top = 4.dp).testTag(LIVE_SHEET_TAG),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            AnimatedContent(
                targetState = shown,
                transitionSpec = {
                    if (motion) (fadeIn(tween(150)) togetherWith fadeOut(tween(150))).using(SizeTransform { _, _ -> layoutSpring() })
                    else (fadeIn(tween(0)) togetherWith fadeOut(tween(0))).using(SizeTransform(clip = false) { _, _ -> tween(0) })
                },
                contentKey = { it::class },
            ) { variant ->
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Variant(state, variant, phone, motion)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Variant(state: LiveLayoutState, variant: LiveSheet, phone: String, motion: Boolean) {
    val busy by state.busy.collectAsState()
    val idle = busy == null
    when (variant) {
        LiveSheet.Offer -> {
            Scroller {
                Title("Make the layout live")
                Body("Today each read asks the phone for a fresh dump. Live layout keeps the tree ready in Scrcpy Vwr Capture instead.")
                Gains()
            }
            // What turning on does, and the tick, stay outside the scroll: never hidden below the fold.
            Body(
                "It turns on the accessibility service in Scrcpy Vwr Capture on $phone. The service reads the screen only " +
                    "when Scrcpy Vwr asks, and sends it only to this computer.",
            )
            Tick(state)
            Buttons("Not now" to state::closeSheet, "Turn on" to state::turnOn, idle)
        }
        is LiveSheet.NeedsCompanion -> {
            Scroller {
                Title("Make the layout live")
                Body(
                    if (variant.outdated) {
                        "Live layout needs a newer Scrcpy Vwr Capture on $phone. Updating keeps what the Network tab set up. " +
                            "Snapshot keeps working meanwhile."
                    } else {
                        "Live layout needs Scrcpy Vwr Capture on $phone, the small app the Network tab already installs. " +
                            "Snapshot keeps working without it."
                    },
                )
                Gains()
            }
            // Outside the scroll, so it shows above the buttons; it slides in, pushing them down.
            AnimatedVisibility(
                visible = variant.installFailed,
                enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(150)) else EnterTransition.None,
                exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(150)) else ExitTransition.None,
            ) {
                Note("Couldn't install Scrcpy Vwr Capture on $phone. Snapshot keeps working.")
            }
            Buttons("Not now" to state::closeSheet, (if (variant.outdated) "Update and turn on" else "Install and turn on") to state::installAndTurnOn, idle)
        }
        LiveSheet.Blocked -> {
            Scroller {
                Title("$phone didn't allow it over USB")
                Note("This phone blocks accessibility services set from a computer (often a work phone).")
                Body("You can turn it on on the phone: Settings › Accessibility › Scrcpy Vwr Capture. Snapshot keeps working meanwhile.")
            }
            Buttons("Keep snapshot" to state::closeSheet, "Open the setting on the phone" to state::openSettingsAndWait, idle)
        }
        LiveSheet.Waiting -> {
            Scroller {
                Title("Waiting for the phone")
                Body("Accessibility settings is open on $phone. Turn on Scrcpy Vwr Capture there, then tap Allow.")
            }
            Buttons("Cancel" to state::closeSheet, null, true)
        }
        LiveSheet.NoAnswer -> {
            Scroller {
                Title("$phone didn't answer")
                Body(
                    "We checked for 2 minutes and live layout didn't start. If you turned it on, it may need a moment; " +
                        "Inspect picks it up next time it opens.",
                )
            }
            Buttons("Not now" to state::closeSheet, "Try again" to state::openSettingsAndWait, idle)
        }
    }
}

/** A card's words, capped in height and scrolling, so its buttons stay in view in a short window. */
@Composable
private fun ColumnScope.Scroller(content: @Composable ColumnScope.() -> Unit) {
    Column(
        // Weighted, not filling: in a short panel (or with wider fonts) the words give up room first, never the buttons.
        Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = BODY_MAX_HEIGHT).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleSmall)

@Composable
private fun Body(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Note(text: String) {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer) {
        Text(text, Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Gains() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GAINS.forEach { (title, line) ->
            Column {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Tick(state: LiveLayoutState) {
    val on by state.control.offOnDisconnect.collectAsState()
    Row(Modifier.clickable { state.setOffOnDisconnect(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = on, onCheckedChange = { state.setOffOnDisconnect(it) })
        Text("Turn off when this phone disconnects", style = MaterialTheme.typography.bodyMedium)
    }
}

/** End-aligned; at narrow widths they wrap to two lines rather than squeeze. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(secondary: Pair<String, () -> Unit>, primary: Pair<String, () -> Unit>?, enabled: Boolean) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(onClick = secondary.second) { Text(secondary.first) }
        if (primary != null) Button(onClick = primary.second, enabled = enabled) { Text(primary.first) }
    }
}
