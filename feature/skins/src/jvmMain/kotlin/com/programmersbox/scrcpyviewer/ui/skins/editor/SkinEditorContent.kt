package com.programmersbox.scrcpyviewer.ui.skins.editor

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
import com.programmersbox.scrcpyviewer.skins.editor.DraftError
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorViewModel
import com.programmersbox.scrcpyviewer.skins.skinSlug
import com.programmersbox.scrcpyviewer.ui.common.NativeFileDialogs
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
import kotlinx.coroutines.launch
import java.nio.file.Path

/** "Skin editor · <name>", plus " •" while there are unsaved changes. */
fun skinEditorTitle(name: String, dirty: Boolean): String = "Skin editor · $name" + if (dirty) " •" else ""

/** "Line <n>: <message>", or just the message when the error isn't in one place. */
fun draftErrorText(error: DraftError): String = error.line?.let { "Line $it: ${error.message}" } ?: error.message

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
 */
@Composable
fun SkinEditorContent(
    vm: SkinEditorViewModel,
    onCloseConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    closeRequest: SkinEditorCloseRequest = remember { SkinEditorCloseRequest() },
    skins: List<SkinEntry> = emptyList(),
    skinsDir: Path? = null,
    onOpenSkin: (SkinId) -> Unit = {},
    onDuplicated: (old: SkinId, new: SkinId) -> Unit = { _, _ -> },
    dialogs: () -> NativeFileDialogs = { nativeFileDialogs() },
) {
    val chrome = (LocalAppTheme.current ?: AppTheme()).copy(style = ThemeStyle.Material, skin = null)
    ScrcpyViewerTheme(chrome) {
        Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            EditorBody(vm, onCloseConfirmed, closeRequest, skins, skinsDir, onOpenSkin, onDuplicated, dialogs)
        }
    }
}

@Composable
private fun EditorBody(
    vm: SkinEditorViewModel,
    onCloseConfirmed: () -> Unit,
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
    var asking by remember { mutableStateOf(false) }
    var askError by remember { mutableStateOf<DraftError?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val focus = remember { FocusRequester() }
    // Read inside the actions, which are remembered once.
    val openSkin by rememberUpdatedState(onOpenSkin)
    val duplicated by rememberUpdatedState(onDuplicated)
    val dialogsOf by rememberUpdatedState(dialogs)
    val dir by rememberUpdatedState(skinsDir)
    val actions = remember(vm, scope) {
        EditorActions(
            onPickSkin = { openSkin(it.id) },
            onUndo = vm::undo,
            onRedo = vm::redo,
            onToggleMode = vm::togglePreviewDark,
            onToggleCode = vm::toggleCode,
            onSave = { scope.launch { vm.save() } },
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
                    val target = onPickerThread { dialogsOf().save("Export skin", "${skinSlug(name)}.json", "json") }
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

    // A close request: straight out when nothing is unsaved, else the prompt.
    LaunchedEffect(closeRequest.count) {
        if (closeRequest.count == 0) return@LaunchedEffect
        if (vm.state.value.dirty) {
            askError = null
            asking = true
        } else {
            confirmed()
        }
    }
    // A failed save, duplicate or export: shown once, then cleared.
    LaunchedEffect(state.failure) {
        val reason = state.failure ?: return@LaunchedEffect
        vm.clearFailure()
        snackbar.showSnackbar("Couldn't save: $reason")
    }

    LaunchedEffect(Unit) { focus.requestFocus() }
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
            EditorToolbar(state, skins, actions)
            // Task 6's layout (parts list, preview, code) goes here.
            Box(Modifier.fillMaxWidth().weight(1f))
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Save changes to ${state.name}?") },
            text = {
                Column {
                    Text("Your edits are lost if you don't save.")
                    askError?.let {
                        Text(draftErrorText(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        asking = false
                        confirmed()
                    }) { Text("Don't save") }
                    Button(onClick = {
                        scope.launch {
                            if (vm.save()) {
                                asking = false
                                confirmed()
                            } else {
                                // A broken draft stays open with its error; a failed write is the snackbar's.
                                val error = vm.state.value.error
                                askError = error
                                if (error == null) asking = false
                            }
                        }
                    }) { Text("Save") }
                }
            },
        )
    }
}
