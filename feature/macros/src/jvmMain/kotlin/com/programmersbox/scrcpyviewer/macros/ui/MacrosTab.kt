package com.programmersbox.scrcpyviewer.macros.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import com.programmersbox.scrcpyviewer.ui.actions.ActionImportDialog
import com.programmersbox.scrcpyviewer.ui.presets.NativePresetFileDialogs
import com.programmersbox.scrcpyviewer.ui.presets.PresetFileDialogs
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.programmersbox.scrcpyviewer.ui.theme.Button
import androidx.compose.material3.ButtonDefaults
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.PlayResult
import com.programmersbox.scrcpyviewer.actions.macros.PlayTiming
import com.programmersbox.scrcpyviewer.macros.Draft
import com.programmersbox.scrcpyviewer.macros.MacrosScreen
import com.programmersbox.scrcpyviewer.macros.MacrosState
import com.programmersbox.scrcpyviewer.macros.SCROLL_NOTE
import com.programmersbox.scrcpyviewer.macros.failureLine
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.SearchField
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

const val MACROS_TAB_LABEL = "Macros"

/** ⌘⇧M on macOS, Ctrl+Shift+M elsewhere. */
private val RECORD_SHORTCUT = if (System.getProperty("os.name").orEmpty().startsWith("Mac")) "⌘⇧M" else "Ctrl+Shift+M"

/** Where a screen sits, so moving deeper slides in from the right and back from the left. */
private fun MacrosScreen.depth() = when (this) {
    MacrosScreen.FirstTime, MacrosScreen.Library -> 0
    is MacrosScreen.Recording, is MacrosScreen.Playing, is MacrosScreen.AskText -> 1
    is MacrosScreen.Review -> 2
}

/**
 * The mirror window's Macros tab: the guided first screen, a recording, Review, the library and a play, each from
 * [state]. [width] is the sheet's width; [motion] false (reduce motion) swaps screens without sliding. [files] picks
 * the files Import… and Export… use; [onPlayOnMany] opens the Many screen on a macro (null hides Play on many…).
 */
@Composable
fun MacrosTab(
    state: MacrosState,
    width: Dp,
    motion: Boolean,
    deviceName: String,
    modifier: Modifier = Modifier,
    files: PresetFileDialogs = remember { NativePresetFileDialogs(what = "macros") },
    onPlayOnMany: ((String) -> Unit)? = null,
) {
    val screen by state.screen.collectAsState()
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf<Set<String>?>(null) }
    val flash = remember(scope) { FlashMessage(scope) }
    val message = flash.text
    val library = LibraryFiles(
        onImport = {
            scope.launch {
                val path = files.chooseImportFile() ?: return@launch
                val text = withContext(Dispatchers.IO) { runCatching { Files.readString(path) } }
                text.onSuccess(state::beginImport).onFailure { flash.show("Couldn't read ${path.fileName}") }
            }
        },
        onExport = { ids -> exporting = ids },
        onPlayOnMany = onPlayOnMany,
        message = message,
    )
    exporting?.let { picked ->
        val macros by state.macros.collectAsState()
        ExportMacrosDialog(
            macros, picked,
            onExport = { ids, leaveOut ->
                exporting = null
                val json = state.exportJson(ids, leaveOut)
                scope.launch {
                    val path = files.chooseExportFile("macros.json") ?: return@launch
                    withContext(Dispatchers.IO) { runCatching { Files.writeString(path, json) } }
                        .onSuccess { flash.show(if (ids.size == 1) "Exported 1 macro" else "Exported ${ids.size} macros") }
                        .onFailure { flash.show("Couldn't write ${path.fileName}") }
                }
            },
            onCancel = { exporting = null },
        )
    }
    val import by state.import.collectAsState()
    import?.let { i ->
        ActionImportDialog(
            i, state::setImportChoice, state::setImportInclude,
            onConfirm = { state.confirmImport()?.let(flash::show) },
            onCancel = state::cancelImport,
        )
    }
    AnimatedContent(
        screen,
        modifier.fillMaxSize(),
        contentKey = { it::class },
        transitionSpec = {
            if (!motion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val forward = targetState.depth() >= initialState.depth()
                val shift = 36
                (slideInHorizontally(layoutSpring<IntOffset>()) { if (forward) shift else -shift } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(layoutSpring<IntOffset>()) { if (forward) -shift else shift } + fadeOut(tween(160)))
            }
        },
        label = "macrosScreen",
    ) { s ->
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            when (s) {
                // The first screen scrolls: in a short window its cards push Record below the sheet.
                MacrosScreen.FirstTime -> Column(Modifier.verticalScroll(rememberScrollState())) { FirstTime(state, width) }
                MacrosScreen.Library -> Library(state, motion, library)
                is MacrosScreen.AskText -> AskText(state, s)
                is MacrosScreen.Recording -> Recording(state, s, motion)
                is MacrosScreen.Review -> Review(state, s.draft, width, motion)
                is MacrosScreen.Playing -> Playing(state, s, deviceName, motion)
            }
        }
    }
}

/** A panel opening in place: it grows with the layout spring and fades in, or shows at once without [motion]. */
private fun opens(motion: Boolean): EnterTransition =
    if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None

private fun closes(motion: Boolean): ExitTransition =
    if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None

@Composable
private fun Title(text: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        trailing()
    }
}

@Composable
private fun Sub(text: String) {
    Text(text, Modifier.padding(top = 4.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun RecordDot() {
    Spacer(Modifier.size(8.dp).background(MaterialTheme.colorScheme.error, CircleShape))
}

@Composable
private fun ColumnScope.FirstTime(state: MacrosState, width: Dp) {
    Title("Macros")
    Sub("Turn taps and typing into one button. Good for logging in, filling forms, or getting an app back to the screen you're testing.")
    val cards = listOf(
        "Record" to "Press Record, then use the phone in this window as usual. Each tap, swipe, key and piece of text becomes a step.",
        "Review" to "Fix the text, delete stray taps, and add waits so playback doesn’t outrun the app.",
        "Play" to "Play it here, on many phones at once, or let an AI agent run it.",
    )
    // Side by side when each card gets at least 150 dp, else stacked.
    val card: @Composable (Int, Modifier) -> Unit = { i, m ->
        val (title, body) = cards[i]
        Surface(m, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(12.dp)) {
                Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(body, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (width >= 520.dp) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            cards.indices.forEach { card(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { cards.indices.forEach { card(it, Modifier.fillMaxWidth()) } }
    }
    Spacer(Modifier.height(16.dp))
    val cant = state.cantRecord
    if (cant != null) Note(cant)
    Button(onClick = state::record, enabled = cant == null) {
        RecordDot()
        Spacer(Modifier.size(8.dp))
        Text("Record a macro")
    }
    Note("or press $RECORD_SHORTCUT in any mirror window")
}

@Composable
private fun ColumnScope.Recording(state: MacrosState, s: MacrosScreen.Recording, motion: Boolean) {
    val steps by s.recording.steps.collectAsState()
    val elapsed by state.elapsedMs.collectAsState()
    val again = s.replacing
    Title(if (again != null) "Record step ${again + 1} again" else "Recording") {
        val sec = elapsed / 1000
        Text(
            "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}",
            Modifier.background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
    Sub(
        if (again != null) {
            "Tap the new step on the phone. Review comes back as soon as it's recorded."
        } else {
            "Use the phone on the left. Steps show up here as you go."
        },
    )
    state.typingNote?.let { Note(it) }
    Note(SCROLL_NOTE)
    Surface(Modifier.fillMaxWidth().weight(1f, fill = false), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        if (steps.isEmpty()) {
            Text("Waiting for your first tap…", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            // The newest step stays in view as the list grows.
            val list = rememberLazyListState()
            LaunchedEffect(steps.size) {
                if (steps.isNotEmpty()) {
                    if (motion) list.animateScrollToItem(steps.lastIndex) else list.scrollToItem(steps.lastIndex)
                }
            }
            LazyColumn(Modifier.padding(horizontal = 12.dp), state = list) {
                itemsIndexed(steps, key = { i, _ -> i }) { _, step -> StepLine(step, Modifier.animateItem()) }
            }
        }
    }
    var waitText by remember { mutableStateOf<String?>(null) }
    AnimatedVisibility(waitText != null, enter = opens(motion), exit = closes(motion)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(waitText.orEmpty(), { waitText = it }, Modifier.weight(1f), label = { Text("Text to wait for") }, singleLine = true)
            TextButton(onClick = {
                waitText?.takeIf { it.isNotBlank() }?.let(state::addWait)
                waitText = null
            }) { Text("Add") }
        }
    }
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = state::stopRecording, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
            Text("Stop and review")
        }
        if (again == null) {
            OutlinedButton(onClick = { waitText = "" }) { Text("Add a wait") }
            TextButton(onClick = state::undo, enabled = steps.isNotEmpty()) { Text("Undo last step") }
        }
    }
    if (again == null) Note("A wait pauses playback until text shows on screen, so a slow network doesn't break the macro.")
}

@Composable
private fun ColumnScope.Review(state: MacrosState, draft: Draft, width: Dp, motion: Boolean) {
    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
        item(key = "head") {
            Column {
                Title("Review your macro")
                Sub("Check each step before saving. You can change any of this later.")
                // The field keeps its own text: the draft catches up a moment later, and a redraw before then
                // mustn't undo a keystroke.
                var name by remember(draft.id) { mutableStateOf(draft.name) }
                OutlinedTextField(
                    name,
                    {
                        name = it
                        state.rename(it)
                    },
                    Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
                )
                Text("Steps", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
        itemsIndexed(draft.steps, key = { i, _ -> draft.stepKeys.getOrElse(i) { -1L - i } }) { i, step ->
            ReviewStepRow(
                i, step,
                StepEdits(
                    onDelete = { state.deleteStep(i) },
                    onAddWaitAfter = { state.addWaitAfter(i) },
                    onRecordAgain = { state.recordStepAgain(i) },
                    onText = { state.setStepText(i, it) },
                    onWaitText = { t -> state.setWaitText(i, t) },
                    onWaitTime = { state.setWaitTime(i, it) },
                    onWaitUntilText = { state.setWaitUntilText(i, it) },
                ),
                Modifier.animateItem(),
            )
        }
        item(key = "timing") {
            Column(Modifier.padding(top = 12.dp)) {
                Text("When playing", style = MaterialTheme.typography.labelLarge)
                AdaptiveSegmentedButtons(
                    listOf(SegmentOption(PlayTiming.WaitForScreen, "Wait for the screen"), SegmentOption(PlayTiming.KeepMyTiming, "Keep my timing")),
                    draft.timing,
                    state::setTiming,
                    size = if (width < 400.dp) ControlSize.Menu else ControlSize.Full,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
                AnimatedContent(
                    draft.timing,
                    transitionSpec = {
                        if (motion) {
                            (fadeIn(tween(200)) togetherWith fadeOut(tween(120))) using SizeTransform { _, _ -> layoutSpring() }
                        } else {
                            (EnterTransition.None togetherWith ExitTransition.None) using SizeTransform { _, _ -> snap() }
                        }
                    },
                    label = "timingHelp",
                ) { t ->
                    Note(
                        if (t == PlayTiming.WaitForScreen) {
                            "Waits until the screen stops changing before each step. Slower but steadier."
                        } else {
                            "Plays with the same pauses you made while recording."
                        },
                    )
                }
            }
        }
    }
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = state::save, enabled = state.canSave) { Text("Save macro") }
        if (draft.id == null) {
            TextButton(onClick = { state.discard(); state.record() }) { Text("Record again") }
        } else {
            TextButton(onClick = state::discard) { Text("Cancel") }
        }
    }
}

@Composable
private fun ColumnScope.Library(state: MacrosState, motion: Boolean, files: LibraryFiles) {
    val macros by state.macros.collectAsState()
    val result by state.lastResult.collectAsState()
    var query by remember { mutableStateOf("") }
    Title("Macros") {
        FilledTonalButton(onClick = state::record, enabled = state.cantRecord == null) {
            RecordDot()
            Spacer(Modifier.size(6.dp))
            Text("Record")
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = files.onImport) { Text("Import…") }
        TextButton(onClick = { files.onExport(macros.mapTo(HashSet()) { it.id }) }, enabled = macros.isNotEmpty()) { Text("Export…") }
        files.message?.let { Note(it) }
    }
    state.cantRecord?.let { Note(it) }
    val failed = result as? PlayResult.Failed
    AnimatedVisibility(failed != null, enter = opens(motion), exit = closes(motion)) {
        val f = failed ?: return@AnimatedVisibility
        Surface(Modifier.fillMaxWidth().padding(vertical = 8.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
            Column(Modifier.padding(12.dp)) {
                Text(failureLine(f), color = MaterialTheme.colorScheme.onErrorContainer)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val failedMacro = remember(f) { state.lastPlayedId }
                    TextButton(onClick = { failedMacro?.let(state::edit); state.dismissResult() }, enabled = failedMacro != null) { Text("Edit macro") }
                    TextButton(onClick = state::dismissResult) { Text("Dismiss") }
                }
            }
        }
    }
    SearchField(query, { query = it }, "Search macros", Modifier.fillMaxWidth().padding(vertical = 8.dp))
    val shown = macros.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
    LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(shown.size, key = { shown[it].id }) { i -> MacroCard(state, shown[i], files, Modifier.animateItem()) }
    }
}

@Composable
private fun MacroCard(state: MacrosState, macro: StepsAction, files: LibraryFiles, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    macro.name, Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "${macro.name} options") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        files.onPlayOnMany?.let { many ->
                            DropdownMenuItem(text = { Text("Play on many…") }, onClick = { menu = false; many(macro.id) })
                        }
                        DropdownMenuItem(text = { Text("Export…") }, onClick = { menu = false; files.onExport(setOf(macro.id)) })
                    }
                }
            }
            FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                macro.steps.take(5).forEach { StepPill(it) }
                if (macro.steps.size > 5) Text("+${macro.steps.size - 5}", style = MaterialTheme.typography.labelSmall)
                Text(
                    "${macro.steps.size} ${if (macro.steps.size == 1) "step" else "steps"}",
                    Modifier.padding(start = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.adbWarning(macro.id)?.let { Note(it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { state.play(macro.id) }) { Text("Play") }
                TextButton(onClick = { state.edit(macro.id) }) { Text("Edit") }
            }
        }
    }
}

/** What the library's Import…, Export… and Play on many… do, and the last import or export's [message]. */
private class LibraryFiles(
    val onImport: () -> Unit,
    val onExport: (Set<String>) -> Unit,
    val onPlayOnMany: ((String) -> Unit)?,
    val message: String?,
)

@Composable
private fun ColumnScope.AskText(state: MacrosState, s: MacrosScreen.AskText) {
    Title("Text for ${s.macro.name}")
    Sub("This macro left out what it types. What you enter here plays once and isn't saved.")
    val texts = remember(s) { mutableStateMapOf<Int, String>() }
    // The text can be a password: hidden until the user asks to see it.
    var shown by remember(s) { mutableStateOf(false) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        s.steps.forEach { step ->
            OutlinedTextField(
                texts[step].orEmpty(), { texts[step] = it }, Modifier.fillMaxWidth(), label = { Text("Step $step") }, singleLine = true,
                visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { shown = !shown }) {
                        Icon(if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (shown) "Hide text" else "Show text")
                    }
                },
            )
        }
    }
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { state.playWithTexts(texts.toMap()) }, enabled = s.steps.all { !texts[it].isNullOrEmpty() }) { Text("Play") }
        TextButton(onClick = state::cancelAskText) { Text("Cancel") }
    }
}

@Composable
private fun ColumnScope.Playing(state: MacrosState, s: MacrosScreen.Playing, deviceName: String, motion: Boolean) {
    Title(s.macro.name)
    Sub("Playing on $deviceName. Esc stops.")
    val progress by animateFloatAsState(s.step.toFloat() / s.total.coerceAtLeast(1), tween(800), label = "macroProgress")
    LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth().padding(bottom = 8.dp))
    // The step playing now stays in view.
    val list = rememberLazyListState()
    LaunchedEffect(s.step) {
        val at = (s.step - 1).coerceIn(0, (s.total - 1).coerceAtLeast(0))
        if (motion) list.animateScrollToItem(at) else list.scrollToItem(at)
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = list) {
        itemsIndexed(s.macro.steps, key = { i, _ -> i }) { i, step ->
            val current = i + 1 == s.step
            val done = i + 1 < s.step
            val alpha by animateFloatAsState(if (done) 0.55f else 1f, tween(200), label = "stepDone")
            Row(
                Modifier.fillMaxWidth()
                    .background(if (current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp),
            ) {
                StepLine(step, Modifier.weight(1f).alpha(alpha)) {
                    if (done) {
                        Text(
                            "Done",
                            Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }
    }
    OutlinedButton(onClick = state::stop, Modifier.padding(top = 8.dp)) { Text("Stop") }
}
