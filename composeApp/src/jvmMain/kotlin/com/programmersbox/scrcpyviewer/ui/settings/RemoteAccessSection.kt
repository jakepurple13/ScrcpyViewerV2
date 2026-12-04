package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.TabletAndroid
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.RemoteInfo
import com.programmersbox.scrcpyviewer.remote.DeviceKind
import com.programmersbox.scrcpyviewer.remote.LinkPath
import com.programmersbox.scrcpyviewer.remote.Parked
import com.programmersbox.scrcpyviewer.remote.RelayCheckResult
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import com.programmersbox.scrcpyviewer.remote.isHttpsRelayUrl
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.collapseSpring
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.devices.notConnectedLine
import com.programmersbox.scrcpyviewer.ui.devices.seenAgo
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

const val REMOTE_ACCESS_DESCRIPTION =
    "Reach linked phones and watches from anywhere. Link a new one from Devices (on its cable, or with a code)."
const val RELAY_ENTRY_ID = "relay"
const val RELAY_TITLE = "Relay"
const val RELAY_DESCRIPTION =
    "Helps a computer and a device find each other when they can't connect directly. Your screen and data stay end-to-end encrypted either way."
const val RELAY_PUBLIC = "Public"
const val RELAY_PUBLIC_LINE = "Free and shared. It can be slow at busy times."
const val RELAY_CUSTOM = "Custom relay"
const val RELAY_CUSTOM_LINE = "Your own iroh relay, or a paid one."
const val RELAY_USE = "Use this relay"
const val RELAY_CHECKING = "Checking…"
const val RELAY_NOT_HTTPS = "Enter an https:// address."
const val RELAY_UNREACHABLE = "Couldn't reach that relay."
const val RELAY_DEBUG_NOTE = "Debug builds always use the public relay."
private const val RELAY_PLACEHOLDER = "https://relay.example.com"
private const val RELAY_FADE_MILLIS = 200

const val LINKED_ENTRY_ID = "linked-devices"
const val LINKED_TITLE = "Linked devices"
const val LINKED_EMPTY = "No linked devices yet."
const val LINKED_DISCONNECT = "Disconnect"
const val LINKED_CONNECT = "Connect"
const val LINKED_CONNECTING = "Connecting…"
const val LINKED_RENAME = "Rename…"
const val LINKED_REMOVE = "Remove…"
/** The ⋮ button's description, followed by the device's name. */
const val LINKED_MORE = "More options for"
/** The main action's slot (Disconnect, Connect or none), for tests. */
const val LINKED_ACTION_TAG = "linkedAction"

/**
 * What Settings › Remote access shows besides the saved settings. [debugBuild]: the relay choice is fixed to Public.
 * [linked]: every linked device with its link's live status.
 */
data class RemoteSettingsUiState(val debugBuild: Boolean = false, val linked: List<RemoteInfo> = emptyList())

/** The line shown once a relay is saved. */
fun relayToast(relay: RelayConfig): String = when (relay) {
    RelayConfig.Public -> "Using the public relay. Linked devices reconnect."
    is RelayConfig.Custom -> "Using ${relay.urls.firstOrNull().orEmpty()}. Linked devices reconnect."
}

/** The category's line under its title. */
@Composable
internal fun RemoteAccessHeader() {
    Text(
        REMOTE_ACCESS_DESCRIPTION, Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * Public or Custom relay. Public saves at once. Custom unfolds the URL row; Use this relay checks the address and saves
 * it only when a relay answers. A debug build always uses Public: the radios are disabled and show Public.
 */
@Composable
internal fun RelayControl(b: SettingsBindings) {
    val saved = b.state.settings.remoteRelay
    val debug = b.state.remote.debugBuild
    val reduceMotion = LocalReduceMotion.current
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val savedUrl = (saved as? RelayConfig.Custom)?.urls?.firstOrNull().orEmpty()
    // Follows the saved relay; picking Custom only unfolds the row until a relay is saved.
    var custom by remember(saved is RelayConfig.Custom, debug) { mutableStateOf(!debug && saved is RelayConfig.Custom) }
    var draft by remember(savedUrl) { mutableStateOf(savedUrl) }
    var checking by remember { mutableStateOf(false) }
    // The running check: picking Public cancels it, so a late Ok can't save Custom over Public.
    var checkJob by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // The last error, kept while its line folds away.
    var lastError by remember { mutableStateOf("") }

    fun fail(message: String) {
        error = message
        lastError = message
    }

    fun toast(relay: RelayConfig) {
        snackbar?.let { s -> scope.launch { s.showSnackbar(relayToast(relay)) } }
    }

    fun usePublic() {
        checkJob?.cancel()
        checkJob = null
        checking = false
        custom = false
        error = null
        if (saved != RelayConfig.Public) {
            b.actions.onRemoteRelay(RelayConfig.Public)
            toast(RelayConfig.Public)
        }
    }

    fun useCustom() {
        if (checking) return
        val url = draft.trim()
        if (!isHttpsRelayUrl(url)) {
            fail(RELAY_NOT_HTTPS)
            return
        }
        error = null
        checking = true
        checkJob = scope.launch {
            val result = try {
                b.actions.onCheckRelay(url)
            } finally {
                checking = false
            }
            // A check that ignores cancellation still mustn't save once Public was picked.
            ensureActive()
            when (result) {
                RelayCheckResult.Ok -> {
                    val relay = RelayConfig.Custom(listOf(url))
                    b.actions.onRemoteRelay(relay)
                    toast(relay)
                }
                RelayCheckResult.NotHttps -> fail(RELAY_NOT_HTTPS)
                is RelayCheckResult.Unreachable -> fail(RELAY_UNREACHABLE)
            }
        }
    }

    Column(Modifier.fillMaxWidth().selectableGroup()) {
        // The guards too: a semantics action still reaches a disabled row's onClick.
        RelayRadio(RELAY_PUBLIC, RELAY_PUBLIC_LINE, selected = !custom, enabled = !debug, onClick = { if (!debug) usePublic() })
        RelayRadio(RELAY_CUSTOM, RELAY_CUSTOM_LINE, selected = custom, enabled = !debug, onClick = { if (!debug) custom = true })
        AnimatedVisibility(
            visible = custom,
            enter = if (reduceMotion) fadeIn(tween(RELAY_FADE_MILLIS)) else expandVertically(layoutSpring(), expandFrom = Alignment.Top) + fadeIn(tween(RELAY_FADE_MILLIS)),
            exit = if (reduceMotion) fadeOut(tween(RELAY_FADE_MILLIS)) else shrinkVertically(collapseSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(RELAY_FADE_MILLIS / 2)),
        ) {
            // Lined up with the radio texts: the 24 dp radio, then its 12 dp gap.
            Column(Modifier.fillMaxWidth().padding(start = 36.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // The address keeps 200 dp beside the button, else the button goes under it.
                AdaptiveRow(
                    text = {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = {
                                draft = it
                                error = null
                            },
                            singleLine = true, enabled = !checking, isError = error != null,
                            placeholder = { Text(RELAY_PLACEHOLDER, maxLines = 1) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    control = {
                        Button(onClick = ::useCustom, enabled = !checking, modifier = Modifier.padding(top = 4.dp)) {
                            AnimatedContent(
                                targetState = checking,
                                transitionSpec = {
                                    (fadeIn(tween(RELAY_FADE_MILLIS)) togetherWith fadeOut(tween(RELAY_FADE_MILLIS / 2))).using(
                                        SizeTransform(clip = false) { _, _ -> if (reduceMotion) snap<IntSize>() else layoutSpring<IntSize>() },
                                    )
                                },
                                label = "relayButton",
                            ) { busy -> Text(if (busy) RELAY_CHECKING else RELAY_USE, maxLines = 1) }
                        }
                    },
                    textMin = 200.dp, gap = 12.dp, fillControlWhenStacked = true, verticalAlignment = Alignment.Top,
                )
                AnimatedVisibility(
                    visible = error != null,
                    enter = if (reduceMotion) fadeIn(tween(RELAY_FADE_MILLIS)) else expandVertically(layoutSpring(), expandFrom = Alignment.Top) + fadeIn(tween(RELAY_FADE_MILLIS)),
                    exit = if (reduceMotion) fadeOut(tween(RELAY_FADE_MILLIS)) else shrinkVertically(collapseSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(RELAY_FADE_MILLIS / 2)),
                ) {
                    Text(lastError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (debug) {
            Text(
                RELAY_DEBUG_NOTE, Modifier.padding(start = 36.dp, top = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RelayRadio(title: String, line: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
            val alpha = if (enabled) 1f else 0.5f
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
        }
    }
}

/**
 * A linked device's status line in Settings: "Connected · direct" or "Connected · relay" while its link is up; "In use
 * by <computer>" while another computer has it; the Not connected section's line when it is parked or turned off;
 * else "Not reachable · seen <when>".
 */
internal fun linkedStatusLine(info: RemoteInfo, now: Long): String = when {
    info.reachable -> when (info.path) {
        LinkPath.Direct -> "Connected · direct"
        LinkPath.Relay -> "Connected · relay"
        else -> "Connected"
    }
    info.busyWith != null -> "In use by ${info.busyWith}"
    info.parked != null || !info.enabled -> notConnectedLine(info, now)
    else -> "Not reachable · seen ${seenAgo(info.lastSeen, now)}"
}

/** The Remove dialog's line: a reachable device is told to forget this computer; another keeps it in its list. */
internal fun removeDialogText(info: RemoteInfo): String =
    if (info.reachable) "It forgets this computer too. You'll need to link it again to connect."
    else "${info.name} keeps this computer in its list until its owner removes it there. You'll need to link it again to connect."

/** The one main action a row offers. */
private enum class LinkedAction { None, Disconnect, Connect }

private const val LINKED_FADE_IN_MILLIS = 220
private const val LINKED_FADE_OUT_MILLIS = 90
private const val SEEN_TICK_MILLIS = 30_000L
private const val CONNECTING_LIMIT_MILLIS = 60_000L

/**
 * Settings › Remote access › Linked devices: one row per linked phone or watch, with its status line, its one main
 * action (Disconnect while connected; Connect while parked or turned off; none while not reachable or in use) and a ⋮
 * menu with Rename… and Remove…. Rows that arrive or leave unfold and fold on the layout spring (a fade under reduce
 * motion).
 */
@Composable
internal fun LinkedDevicesControl(b: SettingsBindings) {
    val linked = b.state.remote.linked
    val reduceMotion = LocalReduceMotion.current
    // Snackbars outlive a row: a removed row leaves composition while its "removed" line still shows.
    val scope = rememberCoroutineScope()
    // "seen N min ago" moves on while the page is open.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(SEEN_TICK_MILLIS)
            value = System.currentTimeMillis()
        }
    }
    val enter = if (reduceMotion) fadeIn(tween(RELAY_FADE_MILLIS)) else expandVertically(layoutSpring(), expandFrom = Alignment.Top) + fadeIn(tween(RELAY_FADE_MILLIS))
    val exit = if (reduceMotion) fadeOut(tween(RELAY_FADE_MILLIS)) else shrinkVertically(collapseSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(RELAY_FADE_MILLIS / 2))
    Column(Modifier.fillMaxWidth()) {
        val empty = remember { MutableTransitionState(linked.isEmpty()) }
        empty.targetState = linked.isEmpty()
        AnimatedVisibility(empty, enter = enter, exit = exit) {
            Text(
                LINKED_EMPTY, Modifier.padding(vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedEach(linked, keyOf = { it.hardwareSerial }, enter = enter, exit = exit) { info ->
            LinkedDeviceRow(info, now, b.actions, scope, reduceMotion)
        }
    }
}

@Composable
private fun LinkedDeviceRow(info: RemoteInfo, now: Long, actions: SettingsActions, scope: CoroutineScope, reduceMotion: Boolean) {
    val serial = info.hardwareSerial
    val snackbar = LocalSnackbarHostState.current
    fun say(message: String) {
        snackbar?.let { s -> scope.launch { s.showSnackbar(message) } }
    }

    // Connecting from the click until the link is up or in use, or until the device is parked with a park other than
    // the one it had at the click (a failed dial parks it again with a new time, even when the clear in between was
    // never seen). It never sticks: a minute without either ends it too.
    var connecting by remember(serial) { mutableStateOf(false) }
    var parkAtClick by remember(serial) { mutableStateOf<Parked?>(null) }
    LaunchedEffect(connecting, info) {
        if (!connecting) return@LaunchedEffect
        val parkedAgain = info.parked != null && info.parked != parkAtClick
        if (info.reachable || info.busyWith != null || parkedAgain) {
            connecting = false
            return@LaunchedEffect
        }
        delay(CONNECTING_LIMIT_MILLIS)
        connecting = false
    }
    val action = when {
        connecting -> LinkedAction.Connect
        info.reachable -> LinkedAction.Disconnect
        info.busyWith == null && (info.parked != null || !info.enabled) -> LinkedAction.Connect
        else -> LinkedAction.None
    }
    var renaming by remember(serial) { mutableStateOf(false) }
    var menu by remember(serial) { mutableStateOf(false) }
    var confirming by remember(serial) { mutableStateOf(false) }

    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            kindIcon(info.kind), contentDescription = null, Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        // The action moves under the name and status when they would get less than 120 dp beside it.
        AdaptiveRow(
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    AnimatedContent(
                        renaming,
                        transitionSpec = { linkedSwap(reduceMotion) },
                        label = "linkedName",
                    ) { editing ->
                        if (editing) {
                            RenameField(info.name, onDone = { name ->
                                renaming = false
                                val trimmed = name?.trim()
                                if (!trimmed.isNullOrEmpty() && trimmed != info.name) actions.onRemoteRename(serial, trimmed)
                            })
                        } else {
                            Text(
                                info.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        linkedStatusLine(info, now),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (info.parked?.failed == true && info.enabled) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            control = {
                LinkedActionButton(
                    action, connecting, reduceMotion,
                    onDisconnect = { scope.launch { say(actions.onRemoteDisconnect(serial)) } },
                    onConnect = {
                        parkAtClick = info.parked
                        connecting = actions.onRemoteConnect(serial)
                    },
                )
            },
            modifier = Modifier.weight(1f),
            textMin = 120.dp, gap = 8.dp,
        )
        // The menu sits beside its button, outside any probed slot.
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "$LINKED_MORE ${info.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(LINKED_RENAME) }, onClick = {
                    menu = false
                    renaming = true
                })
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(LINKED_REMOVE, color = MaterialTheme.colorScheme.error) },
                    onClick = {
                        menu = false
                        confirming = true
                    },
                )
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Remove ${info.name}?") },
            // Live: the copy follows the bridge while the dialog is open.
            text = { Text(removeDialogText(info)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    scope.launch { say(actions.onRemoteRemove(serial)) }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

/** A fade between two contents while their slot's size follows on the layout spring; it snaps under reduce motion. */
private fun AnimatedContentTransitionScope<*>.linkedSwap(reduceMotion: Boolean): ContentTransform {
    val fade = if (reduceMotion) fadeIn(tween(RELAY_FADE_MILLIS)) togetherWith fadeOut(tween(RELAY_FADE_MILLIS / 2))
    else fadeIn(tween(LINKED_FADE_IN_MILLIS, easing = EmphasizedDecelerate)) togetherWith fadeOut(tween(LINKED_FADE_OUT_MILLIS))
    return fade using SizeTransform(clip = false) { _, _ -> if (reduceMotion) snap() else layoutSpring() }
}

/**
 * Disconnect, Connect (then Connecting…), or nothing. It is also composed in [AdaptiveRow]'s hidden probes, so it holds
 * no effects: the clicks only call back.
 */
@Composable
private fun LinkedActionButton(
    action: LinkedAction,
    connecting: Boolean,
    reduceMotion: Boolean,
    onDisconnect: () -> Unit,
    onConnect: () -> Unit,
) {
    AnimatedContent(
        action,
        Modifier.testTag(LINKED_ACTION_TAG),
        transitionSpec = { linkedSwap(reduceMotion) },
        contentAlignment = Alignment.CenterEnd,
        label = "linkedAction",
    ) { a ->
        when (a) {
            LinkedAction.None -> Spacer(Modifier.size(0.dp))
            LinkedAction.Disconnect -> TextButton(onClick = onDisconnect) { Text(LINKED_DISCONNECT, maxLines = 1) }
            LinkedAction.Connect -> OutlinedButton(
                onClick = onConnect, enabled = !connecting, contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                AnimatedContent(
                    connecting,
                    transitionSpec = { linkedSwap(reduceMotion) },
                    label = "linkedConnect",
                ) { busy ->
                    if (busy) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(LINKED_CONNECTING, maxLines = 1)
                        }
                    } else {
                        Text(LINKED_CONNECT, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The name, editable: Enter saves, Esc cancels ([onDone] gets null), and leaving the field saves. */
@Composable
private fun RenameField(name: String, onDone: (String?) -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    var done by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    fun finish(result: String?) {
        if (done) return
        done = true
        onDone(result)
    }
    OutlinedTextField(
        value = value,
        onValueChange = { value = it },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth()
            .focusRequester(focus)
            .onFocusChanged { state ->
                if (focused && !state.isFocused) finish(value.text)
                focused = state.isFocused
            }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.Enter, Key.NumPadEnter -> { finish(value.text); true }
                    Key.Escape -> { finish(null); true }
                    else -> false
                }
            },
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

private fun kindIcon(kind: DeviceKind) = when (kind) {
    DeviceKind.Phone -> Icons.Filled.PhoneAndroid
    DeviceKind.Tablet -> Icons.Filled.TabletAndroid
    DeviceKind.Watch -> Icons.Filled.Watch
    else -> Icons.Filled.Devices
}
