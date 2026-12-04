package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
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
import com.programmersbox.scrcpyviewer.remote.RelayCheckResult
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import com.programmersbox.scrcpyviewer.remote.isHttpsRelayUrl
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.collapseSpring
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.Button
import kotlinx.coroutines.Job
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

/** What Settings › Remote access shows besides the saved settings. [debugBuild]: the relay choice is fixed to Public. */
data class RemoteSettingsUiState(val debugBuild: Boolean = false)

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
