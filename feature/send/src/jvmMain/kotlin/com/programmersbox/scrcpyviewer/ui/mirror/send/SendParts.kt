package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.send.SendEntry
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.send.SendOutcome
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

private const val STRIP_MILLIS = 220
private const val FADE_MILLIS = 120

/** The command a send runs, as a local shell would take it; selectable. */
@Composable
internal fun CommandPreview(command: String, motion: Boolean, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = styledCorner(10.dp), modifier = modifier.fillMaxWidth()) {
        SelectionContainer {
            Text(
                command,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).semantics { contentDescription = "Command" },
            )
        }
    }
}

/** Expands in with the layout spring and fades; reduce motion only fades. */
internal fun stripEnter(motion: Boolean) =
    if (motion) expandVertically(layoutSpring()) + fadeIn(tween(STRIP_MILLIS)) else fadeIn(tween(FADE_MILLIS))

internal fun stripExit(motion: Boolean) =
    if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(FADE_MILLIS)) else fadeOut(tween(FADE_MILLIS))

/** The last send's outcome: green with the headline, or red with the phone's own lines. */
@Composable
internal fun ResultStrip(outcome: SendOutcome?, sends: Int, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    val last = remember { arrayOf<Pair<Int, SendOutcome>?>(null) }
    outcome?.let { last[0] = sends to it }
    AnimatedVisibility(outcome != null, enter = stripEnter(motion), exit = stripExit(motion)) {
        val shown = last[0] ?: return@AnimatedVisibility
        val ok = shown.second.ok
        val spec = tween<Color>(if (motion) STRIP_MILLIS else 0)
        val container by animateColorAsState(if (ok) colors.primaryContainer else colors.errorContainer, spec)
        val content by animateColorAsState(if (ok) colors.onPrimaryContainer else colors.onErrorContainer, spec)
        Row(
            Modifier.padding(top = 12.dp).fillMaxWidth().clip(styledCorner(10.dp)).background(container).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, null, Modifier.padding(top = 1.dp).size(18.dp), tint = content)
            Spacer(Modifier.width(10.dp))
            AnimatedContent(
                // Keyed by the send too, so the same outcome again still replays.
                targetState = shown,
                transitionSpec = {
                    if (motion) {
                        fadeIn(tween(STRIP_MILLIS)) togetherWith fadeOut(tween(FADE_MILLIS)) using SizeTransform(clip = false) { _, _ -> layoutSpring() }
                    } else {
                        fadeIn(tween(FADE_MILLIS)) togetherWith fadeOut(tween(FADE_MILLIS)) using SizeTransform(clip = false) { _, _ -> snap() }
                    }
                },
                modifier = Modifier.weight(1f),
                label = "sendResult",
            ) { (_, o) ->
                Column {
                    Text(o.headline, style = MaterialTheme.typography.bodyMedium, color = content)
                    o.raw?.takeIf { it != o.headline }?.let {
                        SelectionContainer {
                            Text(it, Modifier.padding(top = 2.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.9f))
                        }
                    }
                }
            }
        }
    }
}

/** A short warning card: "Needs Android 10 or newer". */
@Composable
internal fun Notice(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = styledCorner(10.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

/** "now", "5 min ago", "3 h ago", "2 d ago". */
internal fun ago(at: Long, now: Long): String {
    val s = ((now - at) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "now"
        s < 3600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        else -> "${s / 86_400} d ago"
    }
}

/** This phone's recent sends of one kind: click fills the form, the arrow sends again. */
@Composable
internal fun RecentList(
    rows: List<SendEntry>,
    detail: (SendEntry) -> String,
    now: () -> Long,
    onFill: (SendEntry) -> Unit,
    onSendAgain: (SendEntry) -> Unit,
    onClear: () -> Unit,
    motion: Boolean,
) {
    AnimatedVisibility(rows.isNotEmpty(), enter = stripEnter(motion), exit = stripExit(motion)) {
        Column(Modifier.padding(top = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Recent", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text("Clear") }
            }
            rows.forEach { e ->
                key(e) {
                    Row(
                        Modifier.fillMaxWidth().clip(styledCorner(10.dp)).clickable { onFill(e) }.padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(e.kind.icon(), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            Text(e.request.toRequest(e.kind).summary, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            val who = e.agent?.let { " · by $it" }.orEmpty()
                            Text(
                                "${detail(e)} · ${ago(e.at, now())}$who", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onSendAgain(e) }) {
                            Icon(Icons.AutoMirrored.Filled.Send, "Send again: ${e.request.toRequest(e.kind).summary}", Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private inline fun key(k: Any, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

internal fun SendKind.icon() = when (this) {
    SendKind.Notification -> Icons.Filled.Notifications
    SendKind.Broadcast -> Icons.Filled.CellTower
    SendKind.Activity -> Icons.AutoMirrored.Filled.OpenInNew
}
