package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.send.Components
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField

/** Which components the picker lists. */
enum class PickKind { Activity, Receiver }

/** The most apps the picker lists at once; typing narrows the rest. */
private const val MAX_APPS = 60
private val MENU_WIDTH = 320.dp

/** The picker's two levels: every app, then one app's components. */
private sealed interface Level {
    data object Apps : Level
    data class App(val app: DeviceApp) : Level
}

/** What one app's components came back as. */
private sealed interface Loaded {
    data object Loading : Loaded
    data object Failed : Loaded
    data class Done(val components: List<String>) : Loaded
}

/**
 * A component field (`package/.Class`), typed by hand or picked: Pick opens a menu of the phone's apps, then the chosen
 * app's activities or receivers ([kind]) from [load]. The two levels slide on the layout spring; cross-fade without
 * [motion].
 */
@Composable
fun ComponentField(
    value: String,
    onValue: (String) -> Unit,
    kind: PickKind,
    apps: () -> List<DeviceApp>?,
    load: suspend (packageName: String) -> Components?,
    motion: Boolean,
    enabled: Boolean = true,
    supporting: String? = null,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth()) {
        OutlinedTextField(
            value, onValue, Modifier.fillMaxWidth(),
            enabled = enabled, singleLine = true,
            label = { Text("Component") },
            placeholder = { Text("package/.Class", fontFamily = FontFamily.Monospace) },
            supportingText = supporting?.let { s -> { Text(s) } },
            trailingIcon = {
                IconButton(onClick = { open = true }, enabled = enabled) { Icon(Icons.Filled.Apps, "Pick") }
            },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.width(MENU_WIDTH)) {
            PickerContent(kind, apps, load, motion) { picked ->
                open = false
                onValue(picked)
            }
        }
    }
}

@Composable
private fun PickerContent(
    kind: PickKind,
    apps: () -> List<DeviceApp>?,
    load: suspend (String) -> Components?,
    motion: Boolean,
    onPick: (String) -> Unit,
) {
    var level by remember { mutableStateOf<Level>(Level.Apps) }
    var query by remember { mutableStateOf("") }
    AnimatedContent(
        targetState = level,
        transitionSpec = {
            if (motion) {
                val forward = targetState is Level.App
                (slideInHorizontally(layoutSpring()) { if (forward) it else -it } + fadeIn(tween(150)) togetherWith
                    slideOutHorizontally(layoutSpring()) { if (forward) -it else it } + fadeOut(tween(100)))
                    .using(SizeTransform(clip = true) { _, _ -> layoutSpring() })
            } else {
                fadeIn(tween(120)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = true) { _, _ -> snap() }
            }
        },
        label = "componentPicker",
    ) { shown ->
        Column {
            when (shown) {
                Level.Apps -> {
                    OutlinedTextField(
                        query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        singleLine = true, label = { Text("Search apps") },
                    )
                    val all = apps()
                    val matches = all.orEmpty()
                        .filter { query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true) }
                        .sortedWith(compareBy<DeviceApp> { it.system }.thenBy { it.label.lowercase() })
                    when {
                        all == null -> Note("Loading apps…")
                        matches.isEmpty() -> Note("No apps match")
                        else -> matches.take(MAX_APPS).forEach { app ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                                onClick = { level = Level.App(app) },
                            )
                        }
                    }
                    if (matches.size > MAX_APPS) Note("Type to see more")
                }
                is Level.App -> {
                    DropdownMenuItem(text = { Text("‹ ${shown.app.label}") }, onClick = { level = Level.Apps })
                    var loaded by remember(shown.app.packageName) { mutableStateOf<Loaded>(Loaded.Loading) }
                    LaunchedEffect(shown.app.packageName) {
                        loaded = load(shown.app.packageName)
                            ?.let { Loaded.Done(if (kind == PickKind.Activity) it.activities else it.receivers) }
                            ?: Loaded.Failed
                    }
                    when (val l = loaded) {
                        Loaded.Loading -> Note("Loading…")
                        Loaded.Failed -> Note("Couldn't read this app")
                        is Loaded.Done -> if (l.components.isEmpty()) {
                            Note(if (kind == PickKind.Activity) "No activities found; type one" else "No receivers found; type one")
                        } else {
                            l.components.forEach { c ->
                                DropdownMenuItem(
                                    text = {
                                        Text(c.substringAfter('/'), fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    onClick = { onPick(c) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text, Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
