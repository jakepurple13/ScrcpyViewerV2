package com.programmersbox.scrcpyviewer.capture.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinker
import com.programmersbox.scrcpyviewer.capture.remote.REMOTE_UNAVAILABLE
import com.programmersbox.scrcpyviewer.capture.remote.codeLinkLines
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The phone's minimal Remote access section (spec 5.4; sub-PR 7 restyles it to the mockup): on or off, **Link a
 * computer**, then the code with its countdown, and the Allow prompt with the match code. [linker] is null where
 * remote access isn't available.
 */
@Composable
internal fun RemoteSection(linker: CodeLinker?, remoteOn: Boolean) {
    val scope = rememberCoroutineScope()
    val flow = linker?.state ?: remember { MutableStateFlow(CodeLinkState.Unavailable(REMOTE_UNAVAILABLE)) }
    val state by flow.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Linking turns remote access on; the idle line says so without waiting for the next resume.
    var linkedHere by remember { mutableStateOf(false) }
    if (state is CodeLinkState.Linked) linkedHere = true
    val on = remoteOn || linkedHere
    LaunchedEffect(state) {
        while (state is CodeLinkState.Showing) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    Section("Remote access")
    Card {
        AnimatedContent(
            targetState = state,
            contentKey = { it::class },
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
            label = "remote",
        ) { shown ->
            // While asking, the card keeps showing the code under the dialog.
            val lines = codeLinkLines(shown, now, on)
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (shown !is CodeLinkState.Asking) {
                    Text(lines.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                lines.big?.let {
                    Text(it, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace)
                }
                if (shown !is CodeLinkState.Asking) {
                    lines.body.forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                when (shown) {
                    CodeLinkState.Idle -> if (linker != null) {
                        Button(onClick = { linker.start(scope) }, Modifier.fillMaxWidth()) { Text("Link a computer") }
                    }
                    is CodeLinkState.Showing, is CodeLinkState.Asking ->
                        TextButton(onClick = { linker?.stop() }) { Text("Cancel") }
                    is CodeLinkState.Linked -> Button(onClick = { linker?.stop() }, Modifier.fillMaxWidth()) { Text("Done") }
                    is CodeLinkState.Unavailable -> if (linker != null) {
                        TextButton(onClick = { linker.stop() }) { Text("OK") }
                    }
                }
            }
        }
    }
    (state as? CodeLinkState.Asking)?.let { asking ->
        val lines = codeLinkLines(asking, now, on)
        AlertDialog(
            onDismissRequest = {},
            title = { Text(lines.title) },
            text = { Text(lines.body.joinToString("\n")) },
            confirmButton = { Button(onClick = { linker?.answer(true) }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { linker?.answer(false) }) { Text("Deny") } },
        )
    }
}
