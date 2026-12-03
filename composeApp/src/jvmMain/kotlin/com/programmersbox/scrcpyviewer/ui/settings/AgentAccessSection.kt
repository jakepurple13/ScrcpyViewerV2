package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.actions.AiTool
import com.programmersbox.scrcpyviewer.agent.ActivityEvent
import com.programmersbox.scrcpyviewer.agent.AgentConfigStatus
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.isOn
import com.programmersbox.scrcpyviewer.agent.AgentLabels
import com.programmersbox.scrcpyviewer.agent.AgentSession
import com.programmersbox.scrcpyviewer.agent.BODY_LIMITS_KB
import com.programmersbox.scrcpyviewer.agent.SecretMask
import com.programmersbox.scrcpyviewer.agent.ServerState
import com.programmersbox.scrcpyviewer.agent.agentServerUrl
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.rememberCopyAction
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import java.time.ZoneId
import java.time.format.DateTimeFormatter

const val AGENT_ACCESS_TITLE = "Let AI agents use network captures"
const val AGENT_ACCESS_DESCRIPTION =
    "Agents on this computer can read what the Network tab captures and, if you allow it, start and stop watching. " +
        "Only this computer can connect."
const val NEW_KEY_WARNING = "Every connected tool disconnects until you add it again."
const val NO_AGENT_ACTIVITY = "No agent activity yet."

/** Newest activity lines shown; the rest stay in memory. */
internal const val AGENT_ACTIVITY_SHOWN = 20

fun toolsConnected(n: Int): String = if (n == 1) "1 tool connected" else "$n tools connected"

/** The status line under the switch. [wantedPort] is the port in Settings, which a fallback did not get. */
fun agentStatusText(enabled: Boolean, server: ServerState, connected: Int, wantedPort: Int): String = when {
    !enabled -> "Off"
    server is ServerState.Listening && server.fellBack ->
        "$wantedPort was taken; listening on ${server.port} · ${toolsConnected(connected)}"
    server is ServerState.Listening -> "Listening on 127.0.0.1:${server.port} · ${toolsConnected(connected)}"
    server is ServerState.Failed -> server.message
    else -> "Starting…"
}

/** After a fallback: tools set up for [wantedPort] would send their key to whatever holds it now. */
fun agentFallbackNote(wantedPort: Int) = "Tools set up for $wantedPort need Update."

/** "sv_••••••••" and the key's last 4 characters. */
fun maskedAgentKey(key: String): String = "sv_••••••••" + key.takeLast(4)

private val activityTime: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

/** The line under a tool's name in Connect a tool. */
fun agentToolLine(status: AgentConfigStatus, session: AgentSession?): String = when {
    session != null -> session.lastCallAt?.let { "Connected · last call ${activityTime.format(it)}" } ?: "Connected"
    status == AgentConfigStatus.Added -> "Added, not connected yet"
    status == AgentConfigStatus.NeedsUpdate -> "Its settings have an old address or key"
    else -> "Not added"
}

fun agentToolBadge(status: AgentConfigStatus): String = when (status) {
    AgentConfigStatus.Added -> "Added"
    AgentConfigStatus.NeedsUpdate -> "Update"
    AgentConfigStatus.NotAdded -> "Not added"
}

/** The two letters on a tool's tile. */
fun agentToolInitials(tool: AiTool): String = when (tool) {
    AiTool.Claude -> "CC"
    AiTool.Gemini -> "GE"
    AiTool.Codex -> "CX"
    AiTool.Grok -> "GR"
}

/** The newest [AGENT_ACTIVITY_SHOWN] lines, newest first. */
fun agentActivityShown(events: List<ActivityEvent>): List<ActivityEvent> =
    events.asReversed().take(AGENT_ACTIVITY_SHOWN).distinctBy(::activityKey)

/** A line's identity: its [ActivityEvent.id], which a repeat keeps; the whole value for a line made outside [AgentActivity]. */
fun activityKey(e: ActivityEvent): Any = if (e.id != 0L) e.id else e

/** The master switch's row toggles it. */
@Composable
internal fun agentAccessToggle(b: SettingsBindings) = Modifier.toggleable(
    value = b.state.settings.agent.enabled, role = Role.Switch, onValueChange = b.actions.onAgentEnabled,
)

@Composable
internal fun AgentAccessSwitch(b: SettingsBindings) {
    Switch(checked = b.state.settings.agent.enabled, onCheckedChange = null)
}

/** A dot (pulsing while listening, unless reduce motion) and the status text, which crossfades as it changes. */
@Composable
internal fun AgentStatusLine(b: SettingsBindings) {
    val settings = b.state.settings.agent
    val server = b.state.agent.server
    val reduceMotion = LocalReduceMotion.current
    val listening = settings.enabled && server is ServerState.Listening
    val failed = settings.enabled && server is ServerState.Failed
    val scheme = MaterialTheme.colorScheme
    val dot by animateColorAsState(
        when {
            listening -> scheme.primary
            failed -> scheme.error
            else -> scheme.outline
        },
        tween(PRIVACY_FADE_MILLIS), label = "agentDot",
    )
    val text = agentStatusText(settings.enabled, server, b.state.agent.sessions.size, settings.port)
    val note = if (settings.enabled && server is ServerState.Listening && server.fellBack) agentFallbackNote(settings.port) else null
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusDot(dot, pulse = listening && !reduceMotion)
            AnimatedContent(
                targetState = text,
                transitionSpec = {
                    (fadeIn(tween(PRIVACY_FADE_MILLIS)) togetherWith fadeOut(tween(PRIVACY_FADE_MILLIS)))
                        .using(SizeTransform(clip = false) { _, _ -> if (reduceMotion) snap() else layoutSpring() })
                },
                label = "agentStatus",
            ) { t ->
                Text(
                    t, style = MaterialTheme.typography.bodySmall,
                    color = if (failed) scheme.error else scheme.onSurfaceVariant,
                )
            }
        }
        AnimatedVisibility(visible = note != null, enter = privacyEnter(reduceMotion), exit = privacyExit(reduceMotion)) {
            Text(note.orEmpty(), style = MaterialTheme.typography.bodySmall, color = scheme.error)
        }
    }
}

@Composable
private fun StatusDot(color: Color, pulse: Boolean) {
    val ring = if (pulse) {
        val t = rememberInfiniteTransition(label = "agentPulse")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(2000), RepeatMode.Restart), label = "agentPulseRing")
    } else {
        null
    }
    // The ring is read only while drawing, so the pulse redraws the dot without recomposing anything.
    Box(
        Modifier.size(8.dp)
            .drawBehind {
                val r = ring?.value
                if (r != null && r < 0.8f) {
                    val f = r / 0.8f
                    drawCircle(color.copy(alpha = 0.55f * (1f - f)), radius = size.minDimension / 2 + 7.dp.toPx() * f)
                }
            }
            .background(color, CircleShape),
    )
}

/** Everything under the master switch; unfolds with [layoutSpring] when it turns on (fades under reduce motion). */
@Composable
internal fun AgentAccessDetails(b: SettingsBindings) {
    val reduceMotion = LocalReduceMotion.current
    AnimatedVisibility(
        visible = b.state.settings.agent.enabled,
        enter = privacyEnter(reduceMotion),
        exit = privacyExit(reduceMotion),
        label = "agentDetails",
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ConnectTools(b)
            WhatAgentsCanDo(b)
            AgentPrivacy(b)
            AgentConnection(b)
            AgentActivityList(b)
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun TitleAndDescription(title: String, description: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        description?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A row whose whole width toggles its switch. */
@Composable
private fun SwitchRow(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    AdaptiveRow(
        text = { TitleAndDescription(title, description) },
        control = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        textMin = 120.dp,
    )
}

@Composable
private fun Pill(text: String, container: Color, content: Color) {
    Surface(shape = MaterialTheme.shapes.small, color = container) {
        Text(
            text, style = MaterialTheme.typography.labelMedium, color = content, maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectTools(b: SettingsBindings) {
    val copy = rememberCopyAction()
    val sessions = b.state.agent.sessions
    GroupTitle("Connect a tool")
    b.state.agent.tools.forEach { row ->
        val session = sessions.filter { AgentLabels.label(it.toolName) == row.tool.label }.maxByOrNull { it.lastCallAt ?: it.connectedAt }
        AdaptiveRow(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.size(28.dp).background(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.shapes.small),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            agentToolInitials(row.tool),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onTertiaryContainer,
                            maxLines = 1,
                        )
                    }
                    TitleAndDescription(row.tool.label, agentToolLine(row.status, session))
                }
            },
            control = {
                val scheme = MaterialTheme.colorScheme
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (row.status) {
                        AgentConfigStatus.Added -> Pill(agentToolBadge(row.status), scheme.primaryContainer, scheme.onPrimaryContainer)
                        AgentConfigStatus.NeedsUpdate -> Pill(agentToolBadge(row.status), scheme.errorContainer, scheme.onErrorContainer)
                        AgentConfigStatus.NotAdded -> Pill(agentToolBadge(row.status), scheme.surfaceVariant, scheme.onSurfaceVariant)
                    }
                    if (row.status == AgentConfigStatus.NeedsUpdate) {
                        TextButton(onClick = { b.actions.onAgentUpdateTool(row.tool) }) { Text("Update", maxLines = 1) }
                    }
                    if (row.status != AgentConfigStatus.NotAdded) {
                        TextButton(onClick = { b.actions.onAgentRemoveFromTool(row.tool) }) { Text("Remove", maxLines = 1) }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            textMin = 120.dp,
        )
    }
    AdaptiveRow(
        text = {
            Text(
                "Adds the server to the tool's settings with this computer's address and key.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        control = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = b.actions.onAgentOpenAddTools) { Text("Add to an AI tool…", maxLines = 2, overflow = TextOverflow.Ellipsis) }
                TextButton(onClick = { copy(b.state.agent.snippet) }, enabled = b.state.agent.snippet.isNotEmpty()) {
                    Text("Copy settings", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
        textMin = 120.dp,
    )
}

@Composable
private fun WhatAgentsCanDo(b: SettingsBindings) {
    val a = b.state.settings.agent
    val scheme = MaterialTheme.colorScheme
    GroupTitle("What agents can do")
    AdaptiveRow(
        text = {
            TitleAndDescription(
                "Read captures",
                "List requests, search, open headers and bodies, wait for a request. Always on while agent access is on.",
            )
        },
        control = { Pill("Allowed", scheme.secondaryContainer, scheme.onSecondaryContainer) },
        modifier = Modifier.fillMaxWidth(),
        textMin = 120.dp,
    )
    AdaptiveRow(
        text = {
            TitleAndDescription(
                "Start, stop and pick apps",
                "\"Ask me\" shows a prompt in the mirror window the first time a tool wants control, once per window.",
            )
        },
        control = { size ->
            AdaptiveSegmentedButtons(
                options = remember { listOf(SegmentOption(ChangeMode.Ask, "Ask me"), SegmentOption(ChangeMode.Allow, "Allow")) },
                selected = a.changeMode,
                onSelect = b.actions.onAgentChangeMode,
                size = size,
                wholeLabels = true,
            )
        },
        modifier = Modifier.fillMaxWidth(),
        textMin = 120.dp,
    )
    SwitchRow(
        "Watch every app (All apps)", "Agents may switch a capture to the whole phone. Off: they can only watch apps by name.",
        a.isOn(AgentSwitch.AllApps), { b.actions.onAgentSwitch(AgentSwitch.AllApps, it) },
    )
    SwitchRow(
        "Clear and save captures", "Agents may clear a window's list or save it as a HAR file.",
        a.isOn(AgentSwitch.ClearSave), { b.actions.onAgentSwitch(AgentSwitch.ClearSave, it) },
    )
}

/**
 * [items] each keyed by itself: one that appears unfolds with [enter], one that leaves keeps its place and folds away
 * with [exit]. Those already there when this is first composed show at once.
 */
@Composable
internal fun <T : Any, K : Any> AnimatedEach(
    items: List<T>,
    keyOf: (T) -> K,
    enter: EnterTransition,
    exit: ExitTransition,
    content: @Composable (T) -> Unit,
) {
    val byKey = items.associateBy(keyOf)
    val initial = remember { byKey.keys.toSet() }
    val states = remember { HashMap<K, MutableTransitionState<Boolean>>() }
    // The last value of each key shown, so a leaving row keeps drawing what it showed.
    val latest = remember { HashMap<K, T>() }
    // The keys composed last time, leaving ones included; not state: it only feeds the next composition.
    val last = remember { arrayOf(emptyList<K>()) }
    val shown = withLeaving(last[0], byKey.keys.toList()).filter { k ->
        val s = states.getOrPut(k) { MutableTransitionState(k in initial) }
        k in byKey || (latest.containsKey(k) && !(s.isIdle && !s.currentState))
    }
    SideEffect {
        last[0] = shown
        latest.putAll(byKey)
        val keep = shown.toSet()
        states.keys.retainAll(keep)
        latest.keys.retainAll(keep)
        for (k in shown) states[k]?.targetState = k in byKey
    }
    shown.forEach { k ->
        val item = byKey[k] ?: latest.getValue(k)
        key(k) { AnimatedVisibility(visibleState = states.getValue(k), enter = enter, exit = exit) { content(item) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentPrivacy(b: SettingsBindings) {
    val a = b.state.settings.agent
    val reduceMotion = LocalReduceMotion.current
    GroupTitle("Privacy")
    SwitchRow(
        "Hide secrets from agents", "Shown to agents as ${SecretMask.MASK}. MQTT passwords are always hidden.",
        a.hideSecrets, b.actions.onAgentHideSecrets,
    )
    AnimatedVisibility(visible = a.hideSecrets, enter = privacyEnter(reduceMotion), exit = privacyExit(reduceMotion)) {
        var adding by remember { mutableStateOf(false) }
        var draft by remember { mutableStateOf("") }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (SecretMask.DEFAULT_HEADERS + SecretMask.DEFAULT_QUERY.map { "?$it" }).forEach { name ->
                    SecretChip(name, onRemove = null)
                }
                // A chip opens and closes its width with layoutSpring, so the chips after it glide along.
                val chipEnter = if (reduceMotion) fadeIn(tween(PRIVACY_FADE_MILLIS)) else expandHorizontally(layoutSpring()) + fadeIn(tween(PRIVACY_FADE_MILLIS))
                val chipExit = if (reduceMotion) fadeOut(tween(PRIVACY_FADE_MILLIS)) else shrinkHorizontally(layoutSpring()) + fadeOut(tween(PRIVACY_FADE_MILLIS))
                AnimatedEach(a.extraSecretNames, { it }, chipEnter, chipExit) { name ->
                    SecretChip(name, onRemove = { b.actions.onAgentRemoveSecretName(name) })
                }
                if (!adding) {
                    TextButton(onClick = { adding = true }) { Text("+ Add header or query name", maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }
            AnimatedVisibility(visible = adding, enter = privacyEnter(reduceMotion), exit = privacyExit(reduceMotion)) {
                val clean = cleanSecretName(draft)
                AdaptiveRow(
                    text = {
                        OutlinedTextField(
                            value = draft, onValueChange = { draft = it }, singleLine = true,
                            placeholder = { Text("Header or query name", maxLines = 1) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    control = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { draft = ""; adding = false }) { Text("Cancel", maxLines = 1) }
                            TextButton(
                                onClick = {
                                    clean?.let(b.actions.onAgentAddSecretName)
                                    draft = ""
                                    adding = false
                                },
                                enabled = clean != null,
                            ) { Text("Add", maxLines = 1) }
                        }
                    },
                    textMin = 120.dp, gap = 8.dp,
                )
            }
        }
    }
    AdaptiveRow(
        text = {
            TitleAndDescription(
                "Largest body an agent reads",
                "Longer bodies are cut with a note saying how much is left. Keeps big responses from filling the agent's memory.",
            )
        },
        control = { size ->
            AdaptiveSegmentedButtons(
                options = remember { BODY_LIMITS_KB.map { SegmentOption(it, "$it KB") } },
                selected = a.bodyLimitKb,
                onSelect = b.actions.onAgentBodyLimit,
                size = size,
                wholeLabels = true,
            )
        },
        modifier = Modifier.fillMaxWidth(),
        textMin = 120.dp,
    )
}

@Composable
private fun SecretChip(name: String, onRemove: (() -> Unit)?) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.padding(start = 10.dp, end = if (onRemove == null) 10.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                name, style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 5.dp).weight(1f, fill = false),
            )
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove $name", modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentConnection(b: SettingsBindings) {
    val a = b.state.settings.agent
    val copy = rememberCopyAction()
    var askNewKey by remember { mutableStateOf(false) }
    var draft by remember(a.port) { mutableStateOf(a.port.toString()) }
    val error = agentPortError(draft)
    GroupTitle("Connection")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TitleAndDescription(
            "Port",
            "Tools connect to ${agentServerUrl(a.port)}. Apply restarts the server; connected tools reconnect.",
        )
        AdaptiveRow(
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { v -> draft = v.filter(Char::isDigit).take(5) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    // The title above names it on screen; this names it for screen readers.
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Port" },
                )
            },
            control = {
                OutlinedButton(
                    onClick = { draft.toIntOrNull()?.let(b.actions.onAgentPort) },
                    enabled = error == null && draft.toIntOrNull() != a.port,
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text("Apply", maxLines = 1) }
            },
            textMin = 100.dp, gap = 12.dp, verticalAlignment = Alignment.Top,
        )
    }
    SwitchRow(
        "Use a free port if this one is taken", "Off: agent access stays off while another app holds the port.",
        a.portFallback, b.actions.onAgentPortFallback,
    )
    val key = a.key
    AdaptiveRow(
        text = {
            TitleAndDescription(
                "Access key",
                "Tools send this key with every call. A new key disconnects every tool until you add them again.",
            )
        },
        control = {
            FlowRow(verticalArrangement = Arrangement.Center, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (key != null) {
                    Surface(
                        shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    ) {
                        Text(
                            maskedAgentKey(key), maxLines = 1,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
                TextButton(
                    onClick = { key?.let(copy) }, enabled = key != null,
                    modifier = Modifier.semantics { contentDescription = "Copy access key" },
                ) { Text("Copy", maxLines = 1) }
                TextButton(
                    onClick = { askNewKey = true },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("New key", maxLines = 1) }
            }
        },
        modifier = Modifier.fillMaxWidth(),
        textMin = 120.dp,
    )
    if (askNewKey) {
        AlertDialog(
            onDismissRequest = { askNewKey = false },
            title = { Text("Make a new key?") },
            text = { Text(NEW_KEY_WARNING) },
            confirmButton = {
                TextButton(onClick = {
                    askNewKey = false
                    b.actions.onAgentNewKey()
                }) { Text("Make new key") }
            },
            dismissButton = { TextButton(onClick = { askNewKey = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentActivityList(b: SettingsBindings) {
    val reduceMotion = LocalReduceMotion.current
    val shown = agentActivityShown(b.state.agent.activity)
    GroupTitle("Recent agent activity")
    Surface(
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
            AnimatedVisibility(visible = shown.isEmpty(), enter = privacyEnter(reduceMotion), exit = privacyExit(reduceMotion)) {
                Text(
                    NO_AGENT_ACTIVITY, Modifier.padding(vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedEach(shown, ::activityKey, privacyEnter(reduceMotion), privacyExit(reduceMotion)) { e -> ActivityRow(e) }
        }
    }
    AdaptiveRow(
        text = {
            Text(
                "Kept until the app closes.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        control = {
            TextButton(
                onClick = b.actions.onAgentDisconnectAll,
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Disconnect all", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
        modifier = Modifier.fillMaxWidth(),
        textMin = 120.dp,
    )
}

/** Count text for a refusal that repeated. */
fun activityCount(count: Int): String = if (count > 1) " · $count times" else ""

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityRow(e: ActivityEvent) {
    val scheme = MaterialTheme.colorScheme
    val muted = scheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                activityTime.format(e.time), maxLines = 1,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = muted,
            )
            Text(
                e.tool?.let(AgentLabels::label) ?: "Unknown tool", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(e.call) }
                append(" ")
                append(e.summary)
                append(activityCount(e.count))
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (e.refused) scheme.error else scheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** After Add to an AI tool…: one line per tool. */
@Composable
fun AgentAddResultDialog(results: List<AgentAddLine>, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (results.any { it.error != null }) "Some tools weren't changed" else "Added to AI tools") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (results.isEmpty()) Text("Every tool already has it.")
                results.forEach { Text(agentAddLineText(it)) }
                if (results.any { it.error == null }) {
                    Text(
                        "Restart a tool that was already open.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
    )
}

fun agentAddLineText(line: AgentAddLine): String =
    installResultLine(line.label, line.error) + (line.note?.takeIf { line.error == null }?.let { " · $it" } ?: "")

/** The settings file each tool reads, as the picker shows it. */
fun agentConfigPathLabel(tool: AiTool): String = when (tool) {
    AiTool.Claude -> "~/.claude.json"
    AiTool.Gemini -> "~/.gemini/settings.json"
    AiTool.Codex -> "~/.codex/config.toml"
    AiTool.Grok -> "~/.grok/config.toml"
}

/** Tools that start checked in the picker: found on this computer and not already pointing at this app. */
fun agentPreChecked(rows: List<AgentToolRow>): Set<AiTool> =
    rows.filter { it.found && it.status != AgentConfigStatus.Added }.mapTo(linkedSetOf()) { it.tool }

/** Add to an AI tool…: one checkbox per tool. Only checked tools are written; nothing else is created. */
@Composable
fun AgentAddToolsDialog(rows: List<AgentToolRow>, onAdd: (List<AiTool>) -> Unit, onDismiss: () -> Unit) {
    var checked by remember { mutableStateOf(agentPreChecked(rows)) }
    val selected = rows.map { it.tool }.filter { it in checked }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to AI tools") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Adds the server, with this computer's address and key, to each checked tool's settings. " +
                        "Uses each tool's default settings folder.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                rows.forEach { row ->
                    val on = row.tool in checked
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = on, role = Role.Checkbox) {
                            checked = if (it) checked + row.tool else checked - row.tool
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = on, onCheckedChange = null)
                        Column(Modifier.weight(1f)) {
                            Text(row.tool.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                agentConfigPathLabel(row.tool),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val scheme = MaterialTheme.colorScheme
                        when {
                            row.status == AgentConfigStatus.Added -> Pill("Added", scheme.primaryContainer, scheme.onPrimaryContainer)
                            row.found -> Pill("Found", scheme.surfaceVariant, scheme.onSurfaceVariant)
                            else -> Pill("Not found", scheme.surfaceVariant, scheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(selected) }, enabled = selected.isNotEmpty()) { Text(addButtonLabel(selected.size)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
