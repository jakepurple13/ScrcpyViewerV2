package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.RawTarget
import com.programmersbox.scrcpyviewer.bugreport.sections.EntryKind
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportEntry
import com.programmersbox.scrcpyviewer.files.formatSize
import com.programmersbox.scrcpyviewer.ui.bugreport.RawTextContent
import com.programmersbox.scrcpyviewer.ui.bugreport.RawTextState
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.BackArrowRow
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.openExternally
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.NoSuchFileException
import java.util.concurrent.atomic.AtomicReference

/** The All services detail's reader area (text, binary message or failure) test tag. */
const val EntryReaderTag = "allServicesReader"

/** What the All services detail shows for [entry]. */
private sealed interface EntryPane {
    val entry: ReportEntry

    /** Asking [textFor] for its reader (it reads the zip). */
    data class Loading(override val entry: ReportEntry) : EntryPane

    /** Its text in [state]; the pane closes [state] when it goes if it [owns] it (a file's own reader). */
    class Text(override val entry: ReportEntry, val state: RawTextState, val owns: Boolean) : EntryPane

    /** A binary file: its size and Show in Finder. */
    data class Binary(override val entry: ReportEntry) : EntryPane

    data class Failed(override val entry: ReportEntry, val message: String) : EntryPane
}

/**
 * The picked [entry]'s detail: its name, a kind pill and "Open in raw text window" ([onOpenRaw]), with the Back arrow
 * while [onBack] is set; under them its text in the raw text reader ([textFor], asked off the UI thread), moved to
 * the entry for a service or section, or for a binary file "Binary file, <size>" and [onShowInFinder]. Each pick
 * replaces the last: a pick still loading is cancelled and a file reader it made is closed, so the last pick wins.
 */
@Composable
internal fun AllServicesDetail(
    entry: ReportEntry?,
    onBack: (() -> Unit)?,
    textFor: (ReportEntry) -> RawTextState?,
    onOpenRaw: (ReportEntry) -> Unit,
    onShowInFinder: (ReportEntry) -> Unit,
) {
    if (entry == null) {
        return Message("Pick a service, section or file to read it.")
    }
    val currentTextFor by rememberUpdatedState(textFor)
    var pane by remember { mutableStateOf<EntryPane>(EntryPane.Loading(entry)) }
    LaunchedEffect(entry) {
        pane = EntryPane.Loading(entry)
        pane = load(entry, currentTextFor)
    }
    val loaded = pane
    DisposableEffect(loaded) { onDispose { if (loaded is EntryPane.Text && loaded.owns) loaded.state.close() } }
    // Until the effect starts on a new pick, the last pick's pane is not shown under the new name.
    val shown = loaded.takeIf { it.entry == entry } ?: EntryPane.Loading(entry)
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) {
            BackArrowRow(onBack) { m -> DetailHeader(entry, onOpenRaw, m) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.weight(1f).testTag(EntryReaderTag)) {
            when (shown) {
                is EntryPane.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is EntryPane.Text -> key(shown.state) { ReaderPane(shown.state) }
                is EntryPane.Binary -> BinaryMessage(shown.entry, onShowInFinder)
                is EntryPane.Failed -> Message(shown.message)
            }
        }
    }
}

/**
 * [entry]'s pane: its reader from [textFor] (on the IO dispatcher), moved to a section's start, or [EntryPane.Binary]
 * when there is none. A file reader made for a pick cancelled meanwhile is closed here.
 */
private suspend fun load(entry: ReportEntry, textFor: (ReportEntry) -> RawTextState?): EntryPane {
    val owns = entry.section == null
    val made = AtomicReference<RawTextState?>()
    var handed = false
    try {
        val state = withContext(Dispatchers.IO) { textFor(entry).also(made::set) }
        val pane = if (state == null) {
            EntryPane.Binary(entry)
        } else {
            entry.section?.let { state.goTo(RawTarget.Byte(it.start)) }
            EntryPane.Text(entry, state, owns)
        }
        handed = true
        return pane
    } catch (e: CancellationException) {
        throw e
    } catch (e: NoSuchFileException) {
        // Listed but not in the zip: there is no reason worth showing beyond its name.
        return EntryPane.Failed(entry, "Couldn't read ${entry.name}.")
    } catch (e: Exception) {
        return EntryPane.Failed(entry, "Couldn't read ${entry.name}: ${e.message ?: e.javaClass.simpleName}")
    } finally {
        if (!handed && owns) made.get()?.close()
    }
}

/** [entry]'s name (monospace) and kind pill beside "Open in raw text window", which drops its label when narrow. */
@Composable
private fun DetailHeader(entry: ReportEntry, onOpenRaw: (ReportEntry) -> Unit, modifier: Modifier) {
    AdaptiveRow(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    entry.name, Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                KindPill(entry.kind)
            }
        },
        control = { size ->
            if (size == ControlSize.Full) {
                TextButton(onClick = { onOpenRaw(entry) }) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, Modifier.size(16.dp))
                    Text("Open in raw text window", Modifier.padding(start = 6.dp), maxLines = 1)
                }
            } else {
                IconButton(onClick = { onOpenRaw(entry) }) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open in raw text window")
                }
            }
        },
        modifier = modifier,
        textMin = 120.dp,
        gap = 8.dp,
    )
}

@Composable
private fun KindPill(kind: EntryKind) {
    Surface(shape = styledCorner(999.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            kind.singular, Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 1,
        )
    }
}

private val EntryKind.singular: String
    get() = when (this) {
        EntryKind.Service -> "Service"
        EntryKind.Section -> "Section"
        EntryKind.File -> "File"
        else -> label
    }

/** The reader over [state]; Open in default app opens its file, or says it couldn't. */
@Composable
private fun ReaderPane(state: RawTextState) {
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbarHostState.current
    RawTextContent(state, onOpenExternally = {
        val file = state.path
        scope.launch {
            val opened = file != null && withContext(Dispatchers.IO) { openExternally(file.toString()) }
            if (!opened) snackbar?.showSnackbar("Couldn't open ${state.fileName}")
        }
    })
}

@Composable
private fun BinaryMessage(entry: ReportEntry, onShowInFinder: (ReportEntry) -> Unit) {
    val label = remember { revealLabel(OpenPlatform.current()) }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Binary file, ${formatSize(entry.size)}", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        Text(
            "It isn't text, so it can't be shown here.", textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { onShowInFinder(entry) }) {
            Icon(Icons.Outlined.FolderOpen, contentDescription = null, Modifier.size(16.dp))
            Text(label, Modifier.padding(start = 6.dp), maxLines = 1)
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
