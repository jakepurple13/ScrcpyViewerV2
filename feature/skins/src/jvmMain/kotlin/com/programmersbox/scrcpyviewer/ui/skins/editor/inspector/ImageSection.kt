package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.alpha
import com.programmersbox.scrcpyviewer.ui.theme.skin.SkinBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.programmersbox.scrcpyviewer.skins.editor.recipeAt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinImageFiles
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import com.programmersbox.scrcpyviewer.skins.hiDpi
import com.programmersbox.scrcpyviewer.skins.editor.imageAt
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.collapseSpring
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.skin.SkinImageCache
import java.nio.file.Files
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import kotlinx.coroutines.launch
import java.nio.file.Path
import kotlin.math.roundToInt

/**
 * What the image section does, already bound to the picked part: [replace] and [replaceDark] ask for a file (a
 * cancelled pick does nothing), [sameDark] goes back to one image for both modes, [slice] sets the insets
 * [top, right, bottom, left] (edits of one [Any] gesture are one undo step, ended by [sliceDone]), [pickState] picks
 * the part's state (null is Normal) and [recipe] draws the part with a recipe again.
 */
internal class ImageActions(
    val replace: () -> Unit,
    val replaceDark: () -> Unit,
    val sameDark: () -> Unit,
    val slice: (List<Int>, Any?) -> Unit,
    val sliceDone: () -> Unit,
    val repeat: (SliceRepeat) -> Unit,
    val pixelated: (Boolean) -> Unit,
    val pickState: (SkinState?) -> Unit,
    val recipe: () -> Unit,
)

private val RepeatOptions = listOf(
    SegmentOption<SliceRepeat?>(SliceRepeat.Stretch, "Stretch"),
    SegmentOption<SliceRepeat?>(SliceRepeat.Tile, "Tile"),
)

private enum class DarkKind(val label: String) { Same("Same image"), Own("Own image") }

private val DarkOptions = DarkKind.entries.map { SegmentOption<DarkKind?>(it, it.label) }

private val StateNames = mapOf(
    SkinState.Hover to "Hover",
    SkinState.Pressed to "Pressed",
    SkinState.Selected to "Selected",
    SkinState.Checked to "Checked",
    SkinState.Focus to "Focus",
    SkinState.Disabled to "Disabled",
)

/** How faint an inherited image or file row draws. */
private const val DimAlpha = 0.4f

private val SliceLabels = listOf("Top", "Right", "Bottom", "Left")

/** The last non-null [value] seen, so an exit animation still draws what was there. */
@Composable
private fun <T : Any> rememberLastNonNull(value: T?): T? {
    var last by remember { mutableStateOf(value) }
    LaunchedEffect(value) { if (value != null) last = value }
    return value ?: last
}

/** What a draft image path points at on disk: read off the main thread. */
private class FileInfo(val file: Path?, val size: Pair<Long, Long>?, val hiDpi: Boolean)

@Composable
private fun rememberFileInfo(path: String, imageFile: (String) -> Path?): FileInfo? =
    produceState<FileInfo?>(null, path) {
        value = withContext(Dispatchers.IO) {
            val file = imageFile(path)
            FileInfo(file, file?.let(SkinImageFiles::size), file != null && Files.isRegularFile(SkinImageFiles.hiDpi(file)))
        }
    }.value

/**
 * The inspector's rows for a part drawn with an image: which state's image, the file (name, size, `@2x`), the
 * stretch edges, how the middle and edges fill, pixelated, and the dark-mode image. [image] is the picked state's
 * fill, or Normal's when [inherited] (the picked state has none of its own: only the file row shows, dimmed, with
 * `Replace…` giving the state its own). [notes] (the editor's) explain an image that is missing or unusable; [imageFile] maps a draft path to its
 * file.
 */
@Composable
internal fun ImageSection(
    image: SkinFill.Image,
    slot: SkinSlot,
    state: SkinState?,
    file: SkinFile,
    imageFile: (String) -> Path?,
    enabled: Boolean,
    actions: ImageActions,
    modifier: Modifier = Modifier,
    notes: List<String> = emptyList(),
    inherited: Boolean = false,
) {
    val reduce = LocalReduceMotion.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (slot.states.isNotEmpty()) StateThumbnails(slot, state, file, imageFile, actions.pickState)
        ImageFileRow(image.path, imageFile, notes, enabled, actions.replace, inherited = inherited)
        if (inherited) {
            SectionNote()
            return@Column
        }

        Text("Stretch edges", style = MaterialTheme.typography.titleSmall)
        SliceFields(image.slice, "${slot.json}/${state?.json ?: "normal"}/slice", enabled, actions)
        ChoiceRow(
            "Middle and edges", RepeatOptions, image.repeat,
            { r -> if (r != null && r != image.repeat) actions.repeat(r) }, enabled,
        )
        PixelatedRow(image.pixelated, enabled, actions.pixelated)

        val darkPath = rememberLastNonNull(image.dark)
        Column {
            ChoiceRow(
                "Dark mode", DarkOptions, if (image.dark != null) DarkKind.Own else DarkKind.Same,
                { kind ->
                    when {
                        kind == DarkKind.Own && image.dark == null -> actions.replaceDark()
                        kind == DarkKind.Same && image.dark != null -> actions.sameDark()
                    }
                },
                enabled,
            )
            AnimatedVisibility(
                visible = image.dark != null,
                modifier = Modifier.testTag("darkRow"),
                enter = if (reduce) EnterTransition.None else expandVertically(layoutSpring()) + fadeIn(tween(150)),
                exit = if (reduce) ExitTransition.None else shrinkVertically(collapseSpring()) + fadeOut(tween(100)),
            ) {
                Box(Modifier.padding(top = 8.dp)) {
                    ImageFileRow(
                        darkPath.orEmpty(), imageFile, notes, enabled, actions.replaceDark,
                        caption = "Uses the same stretch edges",
                    )
                }
            }
        }
        SectionNote()
    }
}

@Composable
private fun SectionNote() = Text(
    "Text and its colors come from the skin's colors.",
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** One thumbnail for Normal and one per state of [slot]; a state without its own image says so. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StateThumbnails(
    slot: SkinSlot,
    picked: SkinState?,
    file: SkinFile,
    imageFile: (String) -> Path?,
    onPick: (SkinState?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Image for", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val all = listOf<SkinState?>(null) + slot.states.sortedBy { it.ordinal }
            for (st in all) {
                val own = file.imageAt(slot, st)
                // A state that sets no fill of its own draws Normal's image, so its thumbnail shows that, dimmed.
                val sameAsNormal = st != null && file.recipeAt(slot, st).fill == null && file.imageAt(slot, null) != null
                val drawn = own ?: if (sameAsNormal) file.imageAt(slot, null) else null
                val selected = st == picked
                Column(
                    Modifier.width(76.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(
                            if (selected) 2.dp else 0.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                            RoundedCornerShape(10.dp),
                        )
                        .clickable(role = Role.Button) { onPick(st) }
                        .semantics { this.selected = selected }
                        .padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val thumbFile = drawn?.let { rememberFileInfo(it.path, imageFile)?.file }
                    ImageThumb(
                        thumbFile, 48.dp, 32.dp, alpha = if (own == null) DimAlpha else 1f,
                        modifier = Modifier.testTag("thumb-${st?.json ?: "normal"}"),
                    )
                    Text(
                        st?.let(StateNames::getValue) ?: "Normal",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (sameAsNormal && own == null) {
                        Text(
                            "Same as normal",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * A file: its thumbnail, name, then its size and `@2x` when it has a sibling; an image that can't be used shows the
 * editor's note about it instead. [onReplace] is the `Replace…` button.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImageFileRow(
    path: String,
    imageFile: (String) -> Path?,
    notes: List<String>,
    enabled: Boolean,
    onReplace: () -> Unit,
    caption: String? = null,
    inherited: Boolean = false,
) {
    val info = rememberFileInfo(path, imageFile)
    val file = info?.file
    Row(
        Modifier.alpha(if (inherited) DimAlpha else 1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(start = 10.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ImageThumb(file, 44.dp, 30.dp)
        Column(Modifier.weight(1f)) {
            Text(path.substringAfterLast('/'), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val small = MaterialTheme.typography.labelSmall
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            if (info == null) {
                // Still reading the file.
            } else if (file != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    info.size?.let { (w, h) -> Text("$w × $h px", style = small, color = muted) }
                    if (info.hiDpi) Text("@2x", style = small, color = muted)
                }
            } else {
                val reason = notes.firstOrNull { it.startsWith("Image $path: ") }?.removePrefix("Image $path: ") ?: "File is missing"
                Text(reason, style = small, color = MaterialTheme.colorScheme.error)
            }
            if (inherited) Text("Same as normal", style = small, color = muted)
            if (caption != null) Text(caption, style = small, color = muted)
        }
        TextButton(onClick = onReplace, enabled = enabled) { Text("Replace…") }
    }
}

/** [file] fitted into a [width] × [height] box on a checkerboard, decoded off the main thread; empty for null. */
@Composable
private fun ImageThumb(
    file: Path?,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
) {
    val bitmap by produceState<SkinBitmap?>(null, file) {
        value = if (file == null) {
            null
        } else withContext(Dispatchers.IO) {
            val stamp = SkinImageFiles.stamp(listOf(file))
            SkinImageCache.peek(file, stamp, hiDpi = false) ?: SkinImageCache.load(file, stamp, hiDpi = false)
        }
    }
    val light = MaterialTheme.colorScheme.surfaceVariant
    val dark = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(
        modifier.size(width, height).clip(RoundedCornerShape(4.dp)).drawBehind { checkerboard(light, dark, 6.dp.toPx()) },
    ) {
        val image = bitmap?.image
        if (image != null) {
            Canvas(Modifier.fillMaxSize()) {
                val scale = minOf(size.width / image.width, size.height / image.height)
                val w = (image.width * scale).roundToInt().coerceAtLeast(1)
                val h = (image.height * scale).roundToInt().coerceAtLeast(1)
                drawImage(
                    image,
                    srcSize = IntSize(image.width, image.height),
                    dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), ((size.height - h) / 2).roundToInt()),
                    dstSize = IntSize(w, h),
                    alpha = alpha,
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
    }
}

private fun DrawScope.checkerboard(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color, cell: Float) {
    drawRect(a)
    var y = 0
    while (y * cell < size.height) {
        var x = 0
        while (x * cell < size.width) {
            if ((x + y) % 2 == 1) drawRect(b, Offset(x * cell, y * cell), Size(cell, cell))
            x++
        }
        y++
    }
}

/** Four number fields for the insets. Typing sends each valid number; a focus loss ends the gesture. */
@Composable
private fun SliceFields(slice: List<Int>, gesture: String, enabled: Boolean, actions: ImageActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in 0 until 4) {
            val value = slice.getOrElse(i) { 0 }
            var text by remember(value) { mutableStateOf(value.toString()) }
            var hadFocus by remember { mutableStateOf(false) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(SliceLabels[i], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = text,
                    onValueChange = { raw ->
                        val digits = raw.filter(Char::isDigit).take(4)
                        text = digits
                        val n = digits.toIntOrNull()
                        if (n != null && n != value) actions.slice(slice.toMutableList().also { it[i] = n }, "$gesture/$i")
                    },
                    modifier = Modifier.onFocusChanged {
                        if (hadFocus && !it.isFocused) actions.sliceDone()
                        hadFocus = it.isFocused
                    },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        }
    }
}

@Composable
private fun PixelatedRow(pixelated: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.toggleable(value = pixelated, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(pixelated, null, enabled = enabled)
        Column {
            Text("Pixelated", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Keep hard pixel edges (for pixel art)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The actions for [slot]'s [state] on [vm]. [pick] asks for a file on the picker thread (null when cancelled); it
 * runs in [scope], and a chosen file goes to the view model, which does the copying and checking.
 */
internal fun imageActions(
    vm: com.programmersbox.scrcpyviewer.skins.editor.SkinEditorViewModel,
    slot: SkinSlot,
    state: SkinState?,
    scope: kotlinx.coroutines.CoroutineScope,
    pick: suspend () -> Path?,
) = ImageActions(
    replace = { scope.launch { pick()?.let { vm.useImage(slot, state, it) } } },
    replaceDark = { scope.launch { pick()?.let { vm.useDarkImage(slot, state, it) } } },
    sameDark = { vm.useDarkImage(slot, state, null) },
    slice = { slice, gesture -> vm.setSlice(slot, state, slice, gesture) },
    sliceDone = vm::endGesture,
    repeat = { vm.setRepeat(slot, state, it) },
    pixelated = { vm.setPixelated(slot, state, it) },
    pickState = { vm.pick(SkinPart.Slot(slot, it)) },
    recipe = { vm.useRecipe(slot, state) },
)
