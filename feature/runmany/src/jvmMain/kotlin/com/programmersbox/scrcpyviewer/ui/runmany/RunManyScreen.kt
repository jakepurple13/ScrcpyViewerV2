package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.material3.LocalTextStyle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.programmersbox.scrcpyviewer.ui.actions.ActionsNavigation
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.layoutDp
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.nativeFileDialogs
import com.programmersbox.scrcpyviewer.ui.common.onPickerThread
import com.programmersbox.scrcpyviewer.ui.common.rememberCopyActionWithMessage
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.roundToInt

/** Content width from which the phone list shows as a column beside the console (the mockup's container query). */
internal val RunManyWide: Dp = 760.dp

/** Content width from which the mode tabs keep their labels. */
internal val ModeLabelsMin: Dp = 640.dp

/** The phone list column's width. */
internal val PhoneColumnWidth: Dp = 264.dp

/** The console never gets shorter than this. */
internal val ConsoleMinHeight: Dp = 150.dp

/** Test tags: the console panel, the command card, the Run button and the mode tabs' sliding indicator. */
internal const val ConsoleTag = "runmany-console"
internal const val CardTag = "runmany-card"
internal const val RunButtonTag = "runmany-run"
internal const val ModeIndicatorTag = "runmany-mode-indicator"

internal val RunMode.label: String
    get() = when (this) {
        RunMode.Shell -> "Shell"
        RunMode.Adb -> "adb"
        RunMode.Install -> "Install"
        RunMode.Push -> "Push"
        RunMode.Action -> "Quick action"
    }

internal val RunMode.icon: ImageVector
    get() = when (this) {
        RunMode.Shell -> Icons.Filled.Terminal
        RunMode.Adb -> Icons.Filled.Code
        RunMode.Install -> Icons.Filled.InstallMobile
        RunMode.Push -> Icons.Filled.Upload
        RunMode.Action -> Icons.Filled.Bolt
    }

/**
 * The Run on many screen with its view model: shown and left (picks of phones that went away are forgotten), Copy's
 * text on the clipboard, messages as snackbars, the file pickers and the link to the Actions screen.
 */
@Composable
fun RunManyRoute(modifier: Modifier = Modifier) = RunManyRoute(koinViewModel<RunManyViewModel>(), modifier)

/**
 * [RunManyRoute] on a view model the caller holds: the main window makes it before Devices can send a request, since
 * requests aren't replayed.
 */
@Composable
fun RunManyRoute(vm: RunManyViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    val actionsNavigation = koinInject<ActionsNavigation>()
    DisposableEffect(vm) {
        vm.on(RunManyEvent.ScreenShown)
        onDispose { vm.on(RunManyEvent.ScreenLeft) }
    }
    val copy = rememberCopyActionWithMessage()
    LaunchedEffect(vm) { vm.copies.collect { copy(it, "Copied") } }
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        // Launched apart: clearing the message restarts this effect, which would cancel a snackbar shown in it.
        scope.launch { snackbar?.showSnackbar(message) }
        vm.on(RunManyEvent.MessageShown)
    }
    val dialogs = remember { nativeFileDialogs { message -> scope.launch { snackbar?.showSnackbar(message) } } }
    val mode by rememberUpdatedState(state.mode)
    RunManyScreen(
        state, vm::on, modifier,
        onChooseFile = { folder ->
            scope.launch {
                val install = mode == RunMode.Install
                val title = when {
                    install && folder -> "Choose a folder of split APKs"
                    install -> "Choose an APK"
                    folder -> "Choose a folder to push"
                    else -> "Choose a file to push"
                }
                val extensions = if (install && !folder) listOf("apk") else emptyList()
                val path = onPickerThread { dialogs.open(title, extensions, multiple = false, directories = folder) }.firstOrNull()
                    ?: return@launch
                vm.on(if (install) RunManyEvent.PickApk(path) else RunManyEvent.PickPush(path))
            }
        },
        onOpenActions = { actionsNavigation.open(null) },
    )
}

/**
 * Look 3, "Console": from [RunManyWide] the phone list is a column on the left; the main column holds the dark console
 * on top (filling what is left, at least [ConsoleMinHeight]) and the command card below it. Narrower, the list hides
 * and the card's footer gains a phones chip. [onChooseFile] opens a file (or, with folder, a folder) picker for the
 * current mode; [onOpenActions] shows the Actions screen.
 */
@Composable
fun RunManyScreen(
    state: RunManyUiState,
    onEvent: (RunManyEvent) -> Unit,
    modifier: Modifier = Modifier,
    onChooseFile: (folder: Boolean) -> Unit = {},
    onOpenActions: () -> Unit = {},
) {
    val motion = !LocalReduceMotion.current
    // Dense rows: line heights follow each text's own size, not the body style's 24 sp.
    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = 1.4.em)) {
        Screen(state, onEvent, modifier, motion, onChooseFile, onOpenActions)
    }
}

@Composable
private fun Screen(
    state: RunManyUiState,
    onEvent: (RunManyEvent) -> Unit,
    modifier: Modifier,
    motion: Boolean,
    onChooseFile: (folder: Boolean) -> Unit,
    onOpenActions: () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = maxWidth
        val height = maxHeight
        val wide = width >= RunManyWide
        val side by layoutFraction(wide, motion)
        val margin by layoutDp(if (wide) 20.dp else 12.dp, motion)
        Row(Modifier.fillMaxSize()) {
            if (side > 0f) {
                // The column slides in from the left at its full width, so its rows never reflow while it opens.
                Box(
                    Modifier.fillMaxHeight().clipToBounds().layout { measurable, constraints ->
                        val full = PhoneColumnWidth.roundToPx()
                        val shown = (full * side.coerceIn(0f, 1f)).roundToInt().coerceAtLeast(0)
                        val placeable = measurable.measure(Constraints.fixed(full, constraints.maxHeight))
                        layout(shown, constraints.maxHeight) { placeable.place(shown - full, 0) }
                    },
                ) {
                    PhoneList(state, onEvent, motion)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                val gap = margin.coerceAtLeast(0.dp)
                RunConsole(
                    state, onEvent, stacked = !wide, motion = motion,
                    modifier = Modifier.weight(1f).heightIn(min = ConsoleMinHeight).fillMaxWidth()
                        .padding(start = gap, end = gap, top = if (wide) 16.dp else 12.dp).testTag(ConsoleTag),
                )
                Spacer(Modifier.height(if (wide) 12.dp else 10.dp))
                CommandCard(
                    state, onEvent,
                    narrow = !wide,
                    labels = width >= ModeLabelsMin,
                    motion = motion,
                    onChooseFile = onChooseFile,
                    onOpenActions = onOpenActions,
                    modifier = Modifier.fillMaxWidth().padding(start = gap, end = gap, bottom = if (wide) 16.dp else 12.dp)
                        // The console keeps its minimum: a taller card scrolls its body instead.
                        .heightIn(max = (height - ConsoleMinHeight - 44.dp).coerceAtLeast(160.dp)).testTag(CardTag),
                )
            }
        }
        RunDialogs(state, onEvent, motion)
    }
}
