package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.scrcpy.Position
import com.programmersbox.scrcpyviewer.ui.mirror.InputMapper
import kotlin.math.max
import kotlin.math.min

/** The tree on show: the last good one while a new read runs or after one failed. */
fun LayoutRead.treeOrNull(): ScreenTree? = when (this) {
    is LayoutRead.Ready -> tree
    is LayoutRead.Reading -> last
    is LayoutRead.Failed -> last
    LayoutRead.Idle -> null
}

/** A mirror pointer event as [PickGate] sees it. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun PointerEvent.pickInput(): PickInput = when (type) {
    PointerEventType.Press -> PickInput.Press(primary = button == PointerButton.Primary)
    PointerEventType.Move -> PickInput.Move(pressed = buttons.areAnyPressed)
    PointerEventType.Release -> PickInput.Release
    else -> PickInput.Other
}

/**
 * Maps between the mirror view and the screen tree: [mapper] places frame pixels in the view, and the tree measures in
 * the screen's pixels (`wm size`, else the tree's own size).
 */
class InspectMapping(
    private val state: InspectState,
    private val mapper: InputMapper,
    /** The frame on screen: the same size the [mapper] maps against, so boxes and picks never disagree. */
    private val frameSize: () -> IntSize?,
) {
    private fun screen(tree: ScreenTree): Pair<Int, Int>? =
        state.screenSize.value ?: tree.size?.let { it.right to it.bottom }

    /** The deepest node under the view point [p], or null off the frame or with no tree. */
    fun nodeAt(p: Offset): ScreenNode? {
        val tree = state.layout.value.treeOrNull() ?: return null
        val pos = mapper.toDevice(p, clamp = false) ?: return null
        val (sw, sh) = screen(tree) ?: return null
        val (x, y) = frameToTree(pos.x, pos.y, sw, sh, pos.screenWidth, pos.screenHeight)
        return tree.deepestAt(x, y)
    }

    /** [b] in view pixels, on the frame now on screen; null before the first frame. */
    fun viewRect(b: Bounds): Rect? {
        val (frameW, frameH) = frameSize()?.let { it.width to it.height } ?: return null
        val tree = state.layout.value.treeOrNull() ?: return null
        val (sw, sh) = screen(tree) ?: return null
        val f = treeToFrame(b, sw, sh, frameW, frameH)
        val a = mapper.toView(Position(f.left, f.top, frameW, frameH)) ?: return null
        val c = mapper.toView(Position((f.right - 1).coerceAtLeast(f.left), (f.bottom - 1).coerceAtLeast(f.top), frameW, frameH)) ?: return null
        return Rect(min(a.x, c.x), min(a.y, c.y), max(a.x, c.x), max(a.y, c.y))
    }

    /** The view point at [node]'s centre (what Tap it presses), or null before the first frame. */
    fun centerOf(node: ScreenNode): Offset? = viewRect(node.bounds)?.center
}

/** The chip's width in the title bar: its words, or only its icon when [compact]. */
fun inspectChipWidth(compact: Boolean): Dp = if (compact) INSPECT_CHIP_COMPACT else INSPECT_CHIP_MAX

private val INSPECT_CHIP_COMPACT = 28.dp
private val INSPECT_CHIP_MAX = 170.dp

/** "Layout on" in the title bar while an Inspect tool is on; only the icon when [compact]. */
@Composable
fun InspectTitleChip(text: String, compact: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.height(28.dp).widthIn(max = INSPECT_CHIP_MAX)
            .background(colors.tertiaryContainer, CircleShape)
            .semantics(mergeDescendants = true) { contentDescription = "Inspect: $text" }
            .padding(horizontal = if (compact) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(Icons.Outlined.Layers, contentDescription = null, Modifier.size(16.dp), tint = colors.onTertiaryContainer)
        if (!compact) {
            Text(
                text, style = MaterialTheme.typography.labelMedium, color = colors.onTertiaryContainer,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Wakes [state]'s reads when the mirror shows a new screen: every [everyMs] it compares [frame]'s [frameSignature] with
 * the last one. A new frame size is a rotation. Runs only while Layout is on (the caller's effect).
 */
suspend fun watchScreenChanges(frame: () -> com.programmersbox.scrcpyviewer.media.VideoFrame?, state: InspectState, everyMs: Long = 500) {
    var lastSig: Long? = null
    var lastSize: Pair<Int, Int>? = null
    while (true) {
        kotlinx.coroutines.delay(everyMs)
        val f = frame() ?: continue
        val size = f.width to f.height
        val sig = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { frameSignature(f) } ?: continue
        when {
            lastSize != null && size != lastSize -> state.onScreenChanged(sizeChanged = true)
            lastSig != null && sig != lastSig -> state.onScreenChanged(sizeChanged = false)
        }
        lastSig = sig
        lastSize = size
    }
}
