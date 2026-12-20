package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.skins.SkinEntry
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.editor.DiskNotice
import com.programmersbox.scrcpyviewer.skins.contrastWarnings
import com.programmersbox.scrcpyviewer.skins.editor.DraftError
import com.programmersbox.scrcpyviewer.skins.editor.InspectOrCode
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.skins.systemFontFamilies
import com.programmersbox.scrcpyviewer.ui.skins.editor.inspector.ColorsAndTypePage
import com.programmersbox.scrcpyviewer.ui.skins.editor.inspector.SlotInspector
import com.programmersbox.scrcpyviewer.ui.skins.editor.inspector.imageActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorViewModel
import com.programmersbox.scrcpyviewer.skins.skinSlug
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.NativeFileDialogs
import com.programmersbox.scrcpyviewer.ui.common.collapseSpring
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.nativeFileDialogs
import com.programmersbox.scrcpyviewer.ui.common.onPickerThread
import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.LocalAppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.SnackbarHost
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.isDark
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.nio.file.Path

/** "Skin editor · <name>", plus " •" while there are unsaved changes. */
fun skinEditorTitle(name: String, dirty: Boolean): String = "Skin editor · $name" + if (dirty) " •" else ""

/** "Line <n>: <message>", or just the message when the error isn't in one place. */
fun draftErrorText(error: DraftError): String = error.line?.let { "Line $it: ${error.message}" } ?: error.message

/** The banner above the layout: the file changed under unsaved edits, or was deleted. Slides open and shut. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiskBanner(notice: DiskNotice?, file: String, onReload: () -> Unit, onKeep: () -> Unit) {
    val reduce = LocalReduceMotion.current
    // Kept through the exit, when the notice itself is already gone.
    var shown by remember { mutableStateOf(notice) }
    if (notice != null) shown = notice
    AnimatedVisibility(
        visible = notice != null,
        enter = fadeIn(tween(150)) + if (reduce) EnterTransition.None else expandVertically(layoutSpring()),
        exit = fadeOut(tween(150)) + if (reduce) ExitTransition.None else shrinkVertically(collapseSpring()),
    ) {
        val deleted = shown == DiskNotice.Deleted
        Surface(
            Modifier.fillMaxWidth(),
            color = if (deleted) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        ) {
            FlowRow(
                Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.Center,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (deleted) {
                    Text("$file was deleted. Save writes it again.")
                } else {
                    Text("$file changed on disk.")
                    TextButton(onClick = onReload) { Text("Reload from disk") }
                    TextButton(onClick = onKeep) { Text("Keep my edits") }
                }
            }
        }
    }
}

/**
 * Asks the editor to close: the window's close button calls [request]. The content decides whether that closes at
 * once (nothing unsaved) or asks first.
 */
class SkinEditorCloseRequest {
    internal var count by mutableIntStateOf(0)
        private set

    fun request() {
        count++
    }
}

/**
 * The skin editor's inside, without its window (scene tests render this). It is always drawn in the Material style
 * with no skin, whatever the user's own theme is, so the editor's own chrome never changes with the skin being
 * edited. [onCloseConfirmed] runs once a close request is accepted: nothing unsaved, Don't save, or a save that worked.
 * [onCloseCancelled] runs when the close prompt is cancelled. A close while a save runs waits for it: a save that
 * worked closes, a failed one asks.
 */
@Composable
fun SkinEditorContent(
    vm: SkinEditorViewModel,
    onCloseConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    onCloseCancelled: () -> Unit = {},
    closeRequest: SkinEditorCloseRequest = remember { SkinEditorCloseRequest() },
    skins: List<SkinEntry> = emptyList(),
    skinsDir: Path? = null,
    onOpenSkin: (SkinId) -> Unit = {},
    onDuplicated: (old: SkinId, new: SkinId) -> Unit = { _, _ -> },
    dialogs: () -> NativeFileDialogs = { nativeFileDialogs() },
) {
    val user = LocalAppTheme.current ?: AppTheme()
    val chrome = user.copy(style = ThemeStyle.Material, skin = null)
    ScrcpyViewerTheme(chrome) {
        Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            EditorBody(vm, user, onCloseConfirmed, onCloseCancelled, closeRequest, skins, skinsDir, onOpenSkin, onDuplicated, dialogs)
        }
    }
}

/** Asks for one PNG or JPEG on the picker thread; null when cancelled. */
internal suspend fun pickImageFile(dialogs: NativeFileDialogs): Path? =
    onPickerThread { dialogs.open("Choose an image", listOf("png", "jpg", "jpeg"), multiple = false) }.firstOrNull()

@Composable
private fun EditorBody(
    vm: SkinEditorViewModel,
    user: AppTheme,
    onCloseConfirmed: () -> Unit,
    onCloseCancelled: () -> Unit,
    closeRequest: SkinEditorCloseRequest,
    skins: List<SkinEntry>,
    skinsDir: Path?,
    onOpenSkin: (SkinId) -> Unit,
    onDuplicated: (old: SkinId, new: SkinId) -> Unit,
    dialogs: () -> NativeFileDialogs,
) {
    val state by vm.state.collectAsState()
    val scope = rememberCoroutineScope()
    val confirmed by rememberUpdatedState(onCloseConfirmed)
    val cancelled by rememberUpdatedState(onCloseCancelled)
    // The preview starts in the user's own mode; a toggle after that sticks.
    val userDark = user.mode.isDark()
    remember(vm) { vm.startPreviewIn(userDark) }
    // Installed font families, read once off the main thread; the inspector's font pickers list them.
    var fonts by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) { fonts = withContext(Dispatchers.IO) { systemFontFamilies() } }
    // Stable, so the slot inspector can key its inherited-value cache on it.
    val lookup = remember(vm, skins) { vm.lookup() }
    var asking by remember { mutableStateOf(false) }
    var askError by remember { mutableStateOf<DraftError?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val focus = remember { FocusRequester() }
    // Tab skips the preview: on to the code field (or round to the start), Shift+Tab back to the part picker or list.
    val codeFocus = remember { FocusRequester() }
    val sideFocus = remember { FocusRequester() }
    val inspectorFocus = remember { FocusRequester() }
    // Counts saves refused for a broken draft: each opens the code view and moves focus to it, so its error shows.
    var revealError by remember { mutableIntStateOf(0) }
    // Read inside the actions, which are remembered once.
    val openSkin by rememberUpdatedState(onOpenSkin)
    val duplicated by rememberUpdatedState(onDuplicated)
    val dialogsOf by rememberUpdatedState(dialogs)
    val dir by rememberUpdatedState(skinsDir)
    // A save that made the skin a folder skin changed its id: the window follows it (history stays).
    val saveFollowing: suspend () -> Boolean = {
        val old = vm.state.value.id
        val saved = vm.save()
        val new = vm.state.value.id
        if (saved && old != null && new != null && old != new) duplicated(old, new)
        saved
    }
    val saveFollowingNow by rememberUpdatedState(saveFollowing)
    val actions = remember(vm, scope) {
        EditorActions(
            onPickSkin = { openSkin(it.id) },
            onUndo = vm::undo,
            onRedo = vm::redo,
            onToggleMode = vm::togglePreviewDark,
            setPreviewMode = vm::setPreviewMode,
            onToggleCode = vm::toggleCode,
            setInspectOrCode = vm::setInspectOrCode,
            onSave = {
                scope.launch {
                    if (!saveFollowingNow() && vm.state.value.error != null) {
                        vm.showCode()
                        vm.setInspectOrCode(InspectOrCode.Code)
                        revealError++
                    }
                }
            },
            onDuplicateToEdit = {
                val old = vm.state.value.id
                scope.launch {
                    val copy = vm.duplicate() ?: return@launch
                    // The window sees its id change and its view model moves to the copy.
                    if (old != null) duplicated(old, copy)
                }
            },
            onDuplicate = { scope.launch { vm.duplicate()?.let { openSkin(it) } } },
            onExport = {
                val name = vm.state.value.name
                scope.launch {
                    val extension = vm.exportExtension()
                    val target = onPickerThread { dialogsOf().save("Export skin", "${skinSlug(name)}.$extension", extension) }
                    if (target != null) vm.export(target)
                }
            },
            onReveal = {
                val file = vm.state.value.fileName
                val base = dir
                if (file != null && base != null) revealInFolder(base.resolve(file))
            },
            onRevert = vm::revert,
        )
    }

    // A close request: straight out when nothing is unsaved, else the prompt. A save still running counts as unsaved
    // until it ends; a failed write leaves the edits unsaved, so the prompt asks (and the snackbar says why).
    LaunchedEffect(closeRequest.count) {
        if (closeRequest.count == 0) return@LaunchedEffect
        if (vm.state.value.saving) vm.state.first { !it.saving }
        if (vm.state.value.dirty) {
            askError = null
            asking = true
        } else {
            confirmed()
        }
    }
    // A failed save, duplicate or export: shown once, then cleared. It names the operation ("Couldn't export: …").
    LaunchedEffect(state.failure) {
        val message = state.failure ?: return@LaunchedEffect
        vm.clearFailure()
        snackbar.showSnackbar(message)
    }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(revealError) {
        if (revealError == 0) return@LaunchedEffect
        // The code view joins the layout on the next frame.
        repeat(2) { withFrameNanos { } }
        codeFocus.requestFocus()
    }
    // Undo, redo and save are the editor's, handled before a text field sees the key.
    val shortcuts = Modifier.onPreviewKeyEvent { event ->
        val command = if (Os.isMac) event.isMetaPressed else event.isCtrlPressed
        if (event.type != KeyEventType.KeyDown || !command) return@onPreviewKeyEvent false
        when {
            event.key == Key.Z && event.isShiftPressed -> actions.onRedo()
            event.key == Key.Z -> actions.onUndo()
            event.key == Key.S && vm.state.value.canSave -> actions.onSave()
            else -> return@onPreviewKeyEvent false
        }
        true
    }

    Box(Modifier.fillMaxSize().then(shortcuts).focusRequester(focus).focusable()) {
        Column(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxWidth()) { EditorToolbar(state, skins, actions, editorShape(maxWidth)) }
            DiskBanner(state.disk, state.fileName ?: state.id?.value.orEmpty(), vm::reloadFromDisk, vm::keepMine)
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val swatches = remember(state.looks, state.previewDark) {
                    state.looks?.let { slotSwatches(if (state.previewDark) it.dark else it.light) }.orEmpty()
                }
                val images = remember(state.looks, state.previewDark) {
                    state.looks?.let { slotImages(if (state.previewDark) it.dark else it.light) }.orEmpty()
                }
                val warnings = remember(state.looks, state.previewDark) {
                    state.looks?.let { contrastWarnings(if (state.previewDark) it.dark else it.light) }.orEmpty()
                }
                // Under 840 dp the Inspect / Code switch decides what shows under the preview; from there the Code button does.
                val codeShown = if (editorShape(maxWidth) == EditorShape.Narrow) state.inspectOrCode == InspectOrCode.Code else state.showCode
                // Tab goes on to the inspector when it has controls to land on (not with a code error, nor for a read-only sample).
                val inspectorShown = (editorShape(maxWidth) != EditorShape.Narrow || state.inspectOrCode == InspectOrCode.Inspect) &&
                    state.error == null && !state.readOnly
                // The code view scrolls to the picked part when the pick changes, not as the text under it is edited.
                val highlight = remember(state.text, state.picked) { partRange(state.text, state.picked) }
                EditorLayout(
                    width = maxWidth,
                    showCode = state.showCode,
                    inspectOrCode = state.inspectOrCode,
                    partsList = {
                        PartsList(state.picked, swatches, vm::pick, Modifier.fillMaxSize().focusRequester(sideFocus).focusGroup(), warnings, images)
                    },
                    partPicker = { PartDropdown(state.picked, swatches, vm::pick, Modifier.focusRequester(sideFocus).focusGroup(), warnings, images) },
                    preview = {
                        SkinPreview(
                            state.looks, state.previewDark, user, Modifier.fillMaxSize(),
                            next = if (inspectorShown) inspectorFocus else if (codeShown) codeFocus else focus, previous = sideFocus,
                            picked = state.picked, force = state.forcePreview, onPick = vm::pick, mode = state.previewMode,
                        )
                    },
                    inspector = {
                        val picked = state.picked
                        if (picked is SkinPart.Slot) {
                            SlotInspector(
                                state, lookup, fonts, vm::editFile, vm::endGesture,
                                onPickState = { vm.pick(SkinPart.Slot(picked.slot, it)) },
                                onToggleForce = vm::toggleForcePreview,
                                modifier = Modifier.fillMaxSize().focusRequester(inspectorFocus).focusGroup(),
                                images = imageActions(vm, picked.slot, picked.state, scope) { pickImageFile(dialogsOf()) },
                                imageFile = vm::imageFile,
                            )
                        } else {
                            ColorsAndTypePage(state, fonts, vm::editFile, vm::endGesture, Modifier.fillMaxSize().focusRequester(inspectorFocus).focusGroup())
                        }
                    },
                    code = {
                        SkinCodeView(
                            text = state.text, readOnly = state.readOnly, error = state.error, highlight = highlight,
                            onEdit = vm::edit, modifier = Modifier.fillMaxSize(), revealKey = state.picked,
                            focusRequester = codeFocus,
                        )
                    },
                )
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = {
                asking = false
                cancelled()
            },
            title = { Text("Save changes to ${state.name}?") },
            text = {
                Column {
                    Text("Your edits are lost if you don't save.")
                    askError?.let {
                        Text(draftErrorText(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    asking = false
                    cancelled()
                }) { Text("Cancel") }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        asking = false
                        confirmed()
                    }) { Text("Don't save") }
                    Button(onClick = {
                        // A second click while the first save runs does nothing.
                        if (vm.state.value.saving) return@Button
                        scope.launch {
                            if (saveFollowingNow()) {
                                asking = false
                                confirmed()
                            } else {
                                // A broken draft stays open with its error. A failed write is the snackbar's: the
                                // prompt goes and the window stays, as after Cancel (a quit waiting on it stops).
                                val error = vm.state.value.error
                                askError = error
                                if (error == null) {
                                    asking = false
                                    cancelled()
                                }
                            }
                        }
                    }) { Text("Save") }
                }
            },
        )
    }
}
