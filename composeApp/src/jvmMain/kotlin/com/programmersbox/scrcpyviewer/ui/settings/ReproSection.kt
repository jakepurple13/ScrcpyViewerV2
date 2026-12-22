package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.state.KeepWindow
import com.programmersbox.scrcpyviewer.state.REPRO_WARN_BYTES
import com.programmersbox.scrcpyviewer.state.ReproSettings
import com.programmersbox.scrcpyviewer.state.memoryBytesPerPhone
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import kotlin.math.roundToLong

private val SettingsBindings.repro: ReproSettings get() = state.settings.repro

/** One source's row: the whole row toggles, unless [keeper] and nothing is kept (Keep the last is Off). */
private fun source(
    id: String,
    title: String,
    description: String,
    cost: String,
    keywords: List<String>,
    keeper: Boolean,
    get: (ReproSettings) -> Boolean,
    set: ReproSettings.(Boolean) -> ReproSettings,
    shown: (SettingsBindings) -> Boolean = { true },
) = SettingEntry(
    id, title, description,
    keywords = keywords + listOf("repro", "replay", "buffer"),
    notes = { b ->
        Text(cost, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    },
    rowModifier = { b ->
        Modifier.toggleable(
            value = get(b.repro), role = Role.Switch, enabled = !keeper || b.repro.window != KeepWindow.Off,
            onValueChange = { v -> b.actions.onRepro { it.set(v) } },
        )
    },
    content = { b, _ -> Switch(checked = get(b.repro), onCheckedChange = null, enabled = !keeper || b.repro.window != KeepWindow.Off) },
    shown = shown,
)

private fun mb(bytes: Long) = (bytes / 1_000_000.0).roundToLong()

@Composable
private fun ReproHeader(b: SettingsBindings) {
    val perPhone = b.repro.memoryBytesPerPhone()
    val windows = b.state.openMirrorCount
    val total = perPhone * windows
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Each mirror window keeps these in memory, so a repro can be saved after the bug.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (b.repro.window == KeepWindow.Off) {
            Text("Nothing is kept. A repro has only what is read when it's saved.", style = MaterialTheme.typography.bodyMedium)
        } else {
            Text("≈ ${mb(perPhone)} MB per phone", style = MaterialTheme.typography.titleMedium)
            if (windows > 1) {
                Text("≈ ${mb(total)} MB with $windows windows open now", style = MaterialTheme.typography.bodyMedium)
            }
            if (total > REPRO_WARN_BYTES) {
                Text(
                    "That's a lot of memory. Keep a shorter time or fewer windows.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** Settings › Repro: what every mirror window keeps for a repro, and what a repro reads when it is saved. */
internal val reproCategory = SettingsCategory(
    SettingsCategoryId.Repro, "Repro", Icons.Outlined.History,
    listOf(
        SettingEntry(
            "repro-window", "Keep the last", "Off keeps nothing; a repro then has only what is read when it's saved.",
            keywords = listOf("repro", "replay", "buffer", "seconds", "minute", "memory"),
            layout = EntryLayout.Block,
            content = { b, size ->
                AdaptiveSegmentedButtons(
                    KeepWindow.entries.map { SegmentOption(it, it.label) }, b.repro.window,
                    { w -> b.actions.onRepro { it.copy(window = w) } }, size,
                )
            },
        ),
        source(
            "repro-video", "Screen video", "What the mirror shows, with its sound. No extra work for the phone.",
            "About 1 MB per second at the default 8 Mbps", listOf("video", "screen", "recording"), keeper = true,
            { it.video }, { copy(video = it) },
        ),
        source(
            "repro-steps", "Taps and keys", "What you, a macro or an agent did, as steps on the timeline.",
            "Tiny", listOf("taps", "keys", "input", "steps", "macro"), keeper = true,
            { it.steps }, { copy(steps = it) },
        ),
        source(
            "repro-hide-typed", "Hide typed text", "Typed text is left out of saved files, so passwords stay off them.",
            "Steps show “Type (text left out)”", listOf("password", "text", "privacy"), keeper = true,
            { it.hideTypedText }, { copy(hideTypedText = it) }, shown = { it.repro.steps },
        ),
        source(
            "repro-logcat", "Logcat", "The log from the phone's own buffer, read when you save.",
            "About 2 MB at save", listOf("log", "logcat"), keeper = false,
            { it.logcat }, { copy(logcat = it) },
        ),
        source(
            "repro-network", "Network requests", "What the Network tab captured. Secrets stay hidden.",
            "Only while the Network tab captures", listOf("network", "requests", "har", "http"), keeper = false,
            { it.network }, { copy(network = it) },
        ),
        source(
            "repro-screenshot", "Screenshot", "A full-size picture of the screen when you save.",
            "At save", listOf("screenshot", "picture", "image"), keeper = false,
            { it.screenshot }, { copy(screenshot = it) },
        ),
        source(
            "repro-layout", "Screen layout", "Every view on screen with its id and text, read when you save.",
            "0.5 to 2 s at save, can break running UI tests", listOf("layout", "views", "uiautomator", "tree"), keeper = false,
            { it.layout }, { copy(layout = it) },
        ),
        source(
            "repro-bugreport", "Bug report", "A full Android bug report, started when you save.",
            "1 to 3 minutes, about 20 MB", listOf("bug report", "bugreport", "dumpsys"), keeper = false,
            { it.bugReport }, { copy(bugReport = it) },
        ),
        source(
            "repro-autosave", "Save a repro when an app crashes or stops responding",
            "Saves with every source that is on, except a bug report.",
            "Off until you turn it on", listOf("crash", "anr", "auto", "automatic", "freeze"), keeper = false,
            { it.autoSaveOnCrash }, { copy(autoSaveOnCrash = it) },
        ),
    ),
    header = { ReproHeader(it) },
)
