package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.DeviceProfile
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.nio.file.Path
import kotlinx.coroutines.flow.takeWhile

/** Narrower than this, the four kinds of device show their icons only. */
private val KIND_LABELS_MIN_WIDTH = 380.dp

private val STORAGE_CHOICES = listOf(6, 16, 32)

/** The form while the dialog is open. */
private class NewEmulatorState(private var known: Known) {
    var form by mutableStateOf(newEmulatorForm(known.images, known.names, known.emulator, known.tools))
    var allVersions by mutableStateOf(false)

    /** Keeps the choices that are still possible when the catalog changes under the open dialog. */
    fun update(next: Known) {
        val same = next.images == known.images && next.names == known.names && next.emulator == known.emulator &&
            next.tools == known.tools
        known = next
        if (!same) form = form.refreshed(next.images, next.names, next.emulator, next.tools)
    }
}

/** What the dialog goes by. */
private data class Known(
    val images: List<SystemImage>,
    val names: Set<String>,
    val emulator: Revision?,
    val remote: RemoteState,
    val freeSpace: Long?,
    val licensesToAccept: Map<String, License>,
    val downloading: Set<Path>,
    val tools: EmulatorTools,
)

/**
 * The New emulator dialog: one form that opens filled in, so Create works straight away. [images] are the Android
 * versions, installed or to download, and [names] the names emulators already have; [emulator] is the installed
 * emulator's version. All may change while it is open. Create is off until a license in [licensesToAccept] (by its id)
 * that the chosen version comes with is accepted; a caller that doesn't know which are gets all of them asked.
 * [downloading] are the folders ([SystemImage.dir]) of the versions that another new emulator is downloading.
 * [tools] are what has to be downloaded with a version; their licenses are asked for too.
 * [onCreate] also gets the licenses that were accepted here, if any were asked for. [onLoad] loads the versions to
 * download again after it failed.
 *
 * Only the middle scrolls: the title and the footer stay in view. Each opening starts fresh.
 */
@Composable
fun NewEmulatorDialog(
    visible: Boolean,
    images: List<SystemImage>,
    names: Set<String>,
    onCreate: (NewAvd, Set<License>) -> Unit,
    onDismiss: () -> Unit,
    motion: Boolean = !LocalReduceMotion.current,
    emulator: Revision? = null,
    remote: RemoteState = RemoteState.Loaded,
    freeSpace: Long? = null,
    licensesToAccept: Map<String, License> = images.mapNotNull { it.download?.license }.associateBy { it.id },
    downloading: Set<Path> = emptySet(),
    onLoad: () -> Unit = {},
    tools: EmulatorTools = EmulatorTools(),
) {
    // While it closes after Create, the new emulator's own name must not turn up as taken.
    val known = heldWhileLeaving(visible, Known(images, names, emulator, remote, freeSpace, licensesToAccept, downloading, tools))
    EmulatorDialog(visible, onDismiss, Modifier.dialogWidth(460.dp), motion) { close ->
        val state = remember { NewEmulatorState(known) }
        state.update(known)
        val form = state.form
        val nameError = form.nameError(known.names)
        val toolList = form.image?.let(form.tools::forImage)
        val licenses = (listOfNotNull(form.image?.download) + toolList.orEmpty())
            .map { it.license }.filter { it.id in known.licensesToAccept }
        // One box for now: it covers those with the same text.
        val license = licenses.firstOrNull()
        // A tick is for the text it was put under: another license, or a new text of the same one, clears it.
        val asked = heldWhileLeaving(license != null, license)
        var accepted by remember(asked) { mutableStateOf(false) }
        val note = footerNote(form, known.freeSpace, known.downloading, loading = known.remote == RemoteState.Loading)
        val image = form.image.takeIf {
            nameError == null && toolList != null && note?.problem != true && (license == null || accepted)
        }
        var reading by remember { mutableStateOf(false) }
        val create = {
            if (image != null) {
                val ticked = licenses.filterTo(mutableSetOf()) { it.id == license?.id && it.text == license.text }
                close { onCreate(NewAvd(form.name.trim(), form.device, image, form.storageGb, form.memoryMb), ticked) }
            }
        }
        // Focus starts on the title, which shows nothing: Esc works at once and Tab goes on to the first field.
        val titleFocus = remember { FocusRequester() }
        val linkFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { titleFocus.requestFocus() } }
        Column {
            Text(
                "New emulator",
                Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 6.dp).focusRequester(titleFocus).focusable().semantics { heading() },
                style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface,
            )
            Fields(state, known, onLoad, nameError, create, motion, Modifier.weight(1f, fill = false))
            NewEmulatorFooter(
                note, license, accepted,
                onAccept = {
                    accepted = it
                    state.form = state.form.copy(picked = true)
                },
                onRead = { reading = true }, linkFocus,
                canCreate = image != null, create, onCancel = { close(onDismiss) }, motion,
            )
        }
        if (asked != null) {
            LicenseDialog(
                reading, asked, motion,
                onDismiss = {
                    reading = false
                    runCatching { linkFocus.requestFocus() }
                },
            )
        }
    }
}

@Composable
private fun Fields(
    state: NewEmulatorState,
    known: Known,
    onLoad: () -> Unit,
    nameError: String?,
    onEnter: () -> Unit,
    motion: Boolean,
    modifier: Modifier,
) {
    val form = state.form
    val images = known.images
    val names = known.names
    val scroll = rememberScrollState()
    val more = remember { MutableTransitionState(false) }
    // More options is last, so it opens below the edge of a small window: follow it while it grows.
    LaunchedEffect(more.targetState) {
        if (more.targetState) snapshotFlow { more.isIdle to scroll.maxValue }.takeWhile { !it.first }.collect { scroll.scrollTo(it.second) }
    }
    Column(modifier.verticalScroll(scroll).padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) {
        BoxWithConstraints(Modifier.padding(top = 10.dp)) {
            AdaptiveSegmentedButtons(
                AvdKind.entries.map { SegmentOption(it, it.label, it.icon()) }, form.kind,
                onSelect = { state.form = form.withKind(it, images, names) },
                size = if (maxWidth >= KIND_LABELS_MIN_WIDTH) ControlSize.Full else ControlSize.Icons,
                fillWidth = true,
            )
        }
        Labelled("Device") {
            DeviceField(form.device, deviceProfiles.filter { it.kind == form.kind }) { state.form = form.withDevice(it, names) }
        }
        Labelled("Android version") {
            VersionList(
                form, images, state.allVersions, onOlder = { state.allVersions = true },
                onPick = { state.form = form.withImage(it, names) }, known.remote, onLoad, motion, known.downloading,
            )
        }
        AnimatedVisibility(form.kind.hasPlayStoreChoice, enter = growEnter(motion), exit = shrinkExit(motion)) {
            PlayStoreRow(form.playStore, onChange = { state.form = form.withPlayStore(it, images, names) }, motion)
        }
        Labelled("Name") {
            NameField(form.name, nameError, onChange = { state.form = form.withName(it) }, onEnter, motion)
        }
        MoreOptions(form, more, onChange = { state.form = it }, motion)
    }
}

/** The room above each field. A field that can go away carries it, so it goes along. */
private val FieldGap = 14.dp

@Composable
private fun Labelled(label: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = FieldGap), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

private val AvdKind.label: String
    get() = when (this) {
        AvdKind.Phone -> "Phone"
        AvdKind.Tablet -> "Tablet"
        AvdKind.Watch -> "Watch"
        AvdKind.Tv -> "TV"
    }

private val DeviceProfile.line: String get() = "$name, $inches″, $width × $height"

@Composable
private fun DeviceField(device: DeviceProfile, devices: List<DeviceProfile>, onPick: (DeviceProfile) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "Device, ${device.line}" },
            shape = styledCorner(8.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            contentPadding = PaddingValues(start = 16.dp, end = 12.dp),
        ) {
            Text(
                device.line, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            devices.forEach {
                DropdownMenuItem(
                    text = { Text(it.line) },
                    onClick = {
                        open = false
                        onPick(it)
                    },
                    trailingIcon = if (it == device) ({ Icon(Icons.Filled.Check, contentDescription = "Selected") }) else null,
                )
            }
        }
    }
}

/** A small text button whose label lines up with the fields. Retro draws the button itself, so there its edge does. */
@Composable
internal fun InlineButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val inset = 12.dp
    TextButton(
        onClick, modifier.offset(x = if (currentStyle == ThemeStyle.Retro) 0.dp else -inset).height(32.dp),
        contentPadding = PaddingValues(horizontal = inset), content = content,
    )
}

@Composable
private fun PlayStoreRow(on: Boolean, onChange: (Boolean) -> Unit, motion: Boolean) {
    Row(
        Modifier.padding(top = FieldGap).fillMaxWidth().clip(styledCorner(8.dp)).toggleable(on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Play Store", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            AnimatedContent(on, transitionSpec = { bodyTransform(motion) }, label = "play store") {
                Text(
                    if (it) "Install apps from Google Play. No root." else "No Play Store. Root works, for the Data tab.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(on, onCheckedChange = null)
    }
}

@Composable
private fun NameField(name: String, problem: String?, onChange: (String) -> Unit, onEnter: () -> Unit, motion: Boolean) {
    Column {
        OutlinedTextField(
            name, onChange,
            Modifier.fillMaxWidth().semantics {
                contentDescription = "Name"
                problem?.let { error(it) }
            },
            textStyle = MaterialTheme.typography.bodyMedium,
            isError = problem != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onEnter() }),
            shape = styledCorner(8.dp),
        )
        val shown = heldWhileLeaving(problem != null, problem)
        AnimatedVisibility(problem != null, enter = growEnter(motion), exit = shrinkExit(motion)) {
            Text(
                shown.orEmpty(), Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun MoreOptions(form: NewEmulatorForm, open: MutableTransitionState<Boolean>, onChange: (NewEmulatorForm) -> Unit, motion: Boolean) {
    val turn by animateFloatAsState(if (open.targetState) 180f else 0f, chevronSpec(motion), label = "more options")
    InlineButton(
        onClick = { open.targetState = !open.targetState },
        Modifier.padding(top = 10.dp).semantics { stateDescription = if (open.targetState) "Open" else "Closed" },
    ) {
        Text("More options")
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Filled.ExpandMore, contentDescription = null, Modifier.size(18.dp).graphicsLayer { rotationZ = turn })
    }
    AnimatedVisibility(open, enter = growEnter(motion), exit = shrinkExit(motion)) {
        Column {
            Labelled("Storage") {
                GigabyteChoice(STORAGE_CHOICES, form.storageGb) { onChange(form.copy(storageGb = it, picked = true)) }
            }
            Labelled("Memory") {
                GigabyteChoice(form.memoryChoices().map { it / 1024 }, form.memoryMb / 1024) { onChange(form.copy(memoryMb = it * 1024, picked = true)) }
            }
        }
    }
}

@Composable
private fun GigabyteChoice(choices: List<Int>, selected: Int, onPick: (Int) -> Unit) = AdaptiveSegmentedButtons(
    choices.map { SegmentOption(it, "$it GB") }, selected, onPick, ControlSize.Full, fillWidth = true,
)
