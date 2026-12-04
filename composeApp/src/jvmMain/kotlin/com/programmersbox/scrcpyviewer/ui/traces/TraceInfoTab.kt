package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.DataSource
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceInfo
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReflowGrid
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.formatBytes
import com.programmersbox.scrcpyviewer.ui.common.CopyButton
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

const val ConfigTitle = "Config"
const val NoConfigText = "This trace doesn't carry the config it was recorded with."
const val NotRecordedText = "Not recorded"

private val RecordedFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())

/** The file a trace key names: the file name, or the entry's name inside its report. */
internal fun TraceKey.fileName(): String = when (this) {
    is TraceKey.File -> path.fileName?.toString() ?: path.toString()
    is TraceKey.InReport -> entry.substringAfterLast('/')
}

/**
 * Trace info's facts as label and value, in two halves (the two columns). Device is [recordedDevice] (the name the
 * user saw when recording, from the sidecar) when known, else what the trace itself says.
 */
internal fun infoRows(
    info: TraceInfo,
    sources: Set<DataSource>,
    key: TraceKey,
    fileBytes: Long,
    recordedDevice: String? = null,
): Pair<List<Pair<String, String>>, List<Pair<String, String>>> {
    fun count(n: Long) = String.format(Locale.US, "%,d", n)
    // The trace's own record of its size, else the file's.
    val bytes = info.traceBytes ?: fileBytes.takeIf { it > 0 }
    val left = listOf(
        "File" to key.fileName(),
        "Size" to (bytes?.let(::formatBytes) ?: NotRecordedText),
        "Recorded" to (info.recordedAt?.let(RecordedFormat::format) ?: NotRecordedText),
        "Length" to String.format(Locale.US, "%.1f s", info.durationNs / 1e9),
        "Device" to (recordedDevice?.takeIf { it.isNotBlank() } ?: info.device ?: NotRecordedText),
        "Build" to (info.build ?: NotRecordedText),
        "Android SDK" to (info.sdk?.toString() ?: NotRecordedText),
    )
    val right = listOf(
        "Trace processor" to info.processorVersion,
        "Buffer used" to (info.bufferUsedPct?.let { "$it%" } ?: NotRecordedText),
        "Dropped events" to count(info.droppedEvents),
        "Overruns" to count(info.overruns),
        "ftrace errors" to count(info.ftraceErrors),
        "Data sources" to DataSource.entries.filter { it in sources }.joinToString(", ") { sourceLabel(it) }.ifEmpty { "None found" },
    )
    return left to right
}

/**
 * Trace info: the trace's facts in two label-value columns (one column under 520 dp, gliding on the flip), then the
 * config it was recorded with in a selectable monospace box with Copy.
 */
@Composable
internal fun TraceInfoTab(load: FactsLoad<InfoFacts>, key: TraceKey, header: TraceHeader, modifier: Modifier) {
    val fileBytes by produceState(0L, key) { value = fileSize(key) }
    FactsSwitch(load, modifier) { (info, sources) ->
        val (left, right) = remember(info, sources, key, fileBytes, header.device) {
            infoRows(info, sources, key, fileBytes, header.device)
        }
        val flips = remember { LayoutFlips() }
        val reduce = LocalReduceMotion.current
        LookaheadScope {
            val glide = Modifier.glideOnFlip(this, flips, enabled = !reduce)
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(header.name, style = MaterialTheme.typography.titleMedium)
                ReflowGrid(2, flips, ::twoColumns, ::twoColumns, Modifier.fillMaxWidth(), gap = 24.dp) { i, m ->
                    KeyValues(if (i == 0) left else right, m)
                }
                ConfigBox(info.config, glide.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun KeyValues(rows: List<Pair<String, String>>, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value) in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, Modifier.width(112.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
                SelectionContainer(Modifier.weight(1f)) { Text(value, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun ConfigBox(config: String?, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(ConfigTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (config != null) CopyButton(text = { config })
        }
        if (config == null) {
            Text(NoConfigText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Surface(Modifier.fillMaxWidth(), shape = styledCorner(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            SelectionContainer(Modifier.padding(12.dp)) {
                Text(config, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
    }
}
