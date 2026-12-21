package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.skin.SkinBitmap
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private val SliceLabels = listOf("Top", "Right", "Bottom", "Left")
private val EdgeNames = listOf("Top edge", "Right edge", "Bottom edge", "Left edge")
private val EdgeTags = listOf("guide-top", "guide-right", "guide-bottom", "guide-left")

/** How near a press must be to a guide to take it. */
private val GuideReach = 8.dp

/** The tallest the preview grows; a taller image fits inside it instead of filling the width. */
private val MaxPreviewHeight = 320.dp

private val GuideHit = 16.dp

/** The largest [edge] can be: the image's extent across it, less the opposite edge and a pixel between them; no limit while the size is unknown. */
private fun maxInset(slice: List<Int>, edge: Int, size: Pair<Int, Int>): Int {
    val extent = if (edge % 2 == 0) size.second else size.first
    return if (extent <= 0) Int.MAX_VALUE else (extent - 1 - slice[(edge + 2) % 4]).coerceAtLeast(0)
}

/** [slice] with [edge] set to [value], kept inside the image and whole. */
internal fun withEdge(slice: List<Int>, edge: Int, value: Int, size: Pair<Int, Int>): List<Int> =
    slice.toMutableList().also { it[edge] = value.coerceIn(0, maxInset(slice, edge, size)) }

/**
 * [slice] after the pointer moves [deltaImagePx] (in image pixels) with [edge] (0 top, 1 right, 2 bottom, 3 left)
 * grabbed. The top and left insets follow the pointer; the bottom and right ones grow as it moves up or left. The
 * result is whole pixels, kept within `0..(extent - 1 - opposite)`, and the other edges stay as they were.
 */
internal fun dragSlice(slice: List<Int>, edge: Int, deltaImagePx: Float, size: Pair<Int, Int>): List<Int> {
    val sign = if (edge == 0 || edge == 3) 1f else -1f
    return withEdge(slice, edge, (slice[edge] + sign * deltaImagePx).roundToInt(), size)
}

/**
 * The stretch-edge editor: [bitmap] drawn fitted to the width over a checkerboard, four dashed guides with their
 * values, and four number fields. A guide follows the pointer in the same frame (no animation), and arrow keys move
 * a focused one by 1 px. Each edit goes to [onSlice]; [onDone] ends a drag, a held key (or a press of another key) or a
 * field edit.
 */
@Composable
internal fun SliceEditor(
    bitmap: SkinBitmap?,
    size: Pair<Int, Int>,
    slice: List<Int>,
    pixelated: Boolean,
    enabled: Boolean,
    onSlice: (List<Int>) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val insets = if (slice.size == 4) slice else listOf(0, 0, 0, 0)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SlicePreview(bitmap, size, insets, pixelated, enabled, onSlice, onDone)
        SliceFields(insets, size, enabled, onSlice, onDone)
    }
}

@Composable
private fun SlicePreview(
    bitmap: SkinBitmap?,
    size: Pair<Int, Int>,
    slice: List<Int>,
    pixelated: Boolean,
    enabled: Boolean,
    onSlice: (List<Int>) -> Unit,
    onDone: () -> Unit,
) {
    val light = MaterialTheme.colorScheme.surfaceVariant
    val dark = MaterialTheme.colorScheme.surfaceContainerHighest
    val imageSize = size
    val (iw, ih) = size
    if (bitmap == null || iw <= 0 || ih <= 0) {
        // Still reading the file, or it can't be drawn: an empty checkerboard keeps the room.
        Box(
            Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(8.dp)).drawBehind { checkerboard(light, dark, 8.dp.toPx()) },
        )
        return
    }
    val density = LocalDensity.current
    val focusers = remember { List(4) { FocusRequester() } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = min(constraints.maxWidth / iw.toFloat(), with(density) { MaxPreviewHeight.toPx() } / ih)
        val wPx = (iw * scale).roundToInt().coerceAtLeast(1)
        val hPx = (ih * scale).roundToInt().coerceAtLeast(1)
        val currentSlice by rememberUpdatedState(slice)
        val currentOnSlice by rememberUpdatedState(onSlice)
        val currentOnDone by rememberUpdatedState(onDone)
        val guideColor = MaterialTheme.colorScheme.primary
        val haloColor = Color.White.copy(alpha = 0.85f)
        val reduce = LocalReduceMotion.current
        // The arrow key held on a guide, as (edge, key): its repeats are one edit, ended by its release.
        var held by remember { mutableStateOf<Pair<Int, Key>?>(null) }
        // A key still down when the guides go (the editor turns off or leaves) ends its edit; no release will arrive.
        DisposableEffect(Unit) { onDispose { if (held != null) currentOnDone() } }
        LaunchedEffect(enabled) {
            if (!enabled && held != null) {
                held = null
                currentOnDone()
            }
        }
        // Guide positions inside the image box, in px.
        val pos = listOf(slice[0] * scale, wPx - slice[1] * scale, hPx - slice[2] * scale, slice[3] * scale)

        Box(
            Modifier.align(Alignment.TopCenter)
                .size(with(density) { wPx.toDp() }, with(density) { hPx.toDp() })
                .testTag("sliceImage")
                .clip(RoundedCornerShape(4.dp))
                .drawBehind { checkerboard(light, dark, 8.dp.toPx()) }
                .pointerInput(enabled, scale, iw, ih) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = currentSlice
                        val reach = GuideReach.toPx()
                        val w = iw * scale
                        val h = ih * scale
                        val at = listOf(start[0] * scale, w - start[1] * scale, h - start[2] * scale, start[3] * scale)
                        val edge = (0 until 4)
                            .minByOrNull { abs((if (it % 2 == 0) down.position.y else down.position.x) - at[it]) }
                            ?.takeIf { abs((if (it % 2 == 0) down.position.y else down.position.x) - at[it]) <= reach }
                            ?: return@awaitEachGesture
                        focusers[edge].requestFocus()
                        down.consume()
                        var moved = false
                        // The pointer's own position, not the drag amounts: those lose the touch slop.
                        drag(down.id) { change ->
                            val travel = if (edge % 2 == 0) change.position.y - down.position.y else change.position.x - down.position.x
                            currentOnSlice(dragSlice(start, edge, travel / scale, imageSize))
                            moved = true
                            change.consume()
                        }
                        if (moved) currentOnDone()
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val image = bitmap.image
                drawImage(
                    image,
                    srcSize = IntSize(image.width, image.height),
                    dstSize = IntSize(wPx, hPx),
                    // Hard edges for pixel art; the same sampling the skin itself is drawn with.
                    filterQuality = if (pixelated) FilterQuality.None else FilterQuality.Low,
                )
                val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                for (edge in 0 until 4) {
                    val p = pos[edge]
                    val (a, b) = if (edge % 2 == 0) Offset(0f, p) to Offset(this.size.width, p) else Offset(p, 0f) to Offset(p, this.size.height)
                    drawLine(haloColor, a, b, strokeWidth = 3.dp.toPx())
                    drawLine(guideColor, a, b, strokeWidth = 1.5.dp.toPx(), pathEffect = dash)
                }
            }
            for (edge in 0 until 4) {
                val vertical = edge % 2 == 1
                val hit = with(density) { GuideHit.toPx() }
                var focused by remember { mutableStateOf(false) }
                // The focus cue fades with a short tween; under reduce motion it snaps.
                val cue by animateFloatAsState(if (focused) 1f else 0f, if (reduce) snap() else tween(120))
                // The strip a guide is found, focused and keyed by; the line itself is drawn above.
                Box(
                    (if (vertical) Modifier.size(GuideHit, with(density) { hPx.toDp() }) else Modifier.size(with(density) { wPx.toDp() }, GuideHit))
                        .offset {
                            if (vertical) IntOffset((pos[edge] - hit / 2).roundToInt(), 0) else IntOffset(0, (pos[edge] - hit / 2).roundToInt())
                        }
                        .testTag(EdgeTags[edge])
                        .semantics { contentDescription = EdgeNames[edge] }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .onKeyEvent { e ->
                            if (!enabled) return@onKeyEvent false
                            if (e.type == KeyEventType.KeyUp) {
                                if (held != edge to e.key) return@onKeyEvent false
                                held = null
                                currentOnDone()
                                return@onKeyEvent true
                            }
                            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                            // Arrows move the guide the way it looks: up/left is toward the top/left.
                            val step = when (e.key) {
                                Key.DirectionDown, Key.DirectionRight -> 1f
                                Key.DirectionUp, Key.DirectionLeft -> -1f
                                else -> return@onKeyEvent false
                            }
                            if ((e.key == Key.DirectionDown || e.key == Key.DirectionUp) == vertical) return@onKeyEvent false
                            // Another key or edge while one is held ends that edit first.
                            if (held != null && held != edge to e.key) currentOnDone()
                            held = edge to e.key
                            currentOnSlice(dragSlice(currentSlice, edge, step, imageSize))
                            true
                        }
                        .focusRequester(focusers[edge])
                        .onFocusChanged {
                            focused = it.isFocused
                            // Losing focus with a key held ends its edit; the release will not arrive here.
                            if (!it.isFocused && held?.first == edge) {
                                held = null
                                currentOnDone()
                            }
                        }
                        .focusable(enabled)
                        .drawBehind {
                            if (cue <= 0f) return@drawBehind
                            val mid = this.size.center
                            val (a, b) = if (vertical) Offset(mid.x, 0f) to Offset(mid.x, this.size.height) else Offset(0f, mid.y) to Offset(this.size.width, mid.y)
                            drawLine(guideColor.copy(alpha = 0.3f * cue), a, b, strokeWidth = 4.dp.toPx())
                            drawLine(guideColor.copy(alpha = cue), a, b, strokeWidth = 2.dp.toPx())
                        },
                )
                val inset = (slice[edge] * scale).roundToInt()
                GuideLabel(
                    slice[edge],
                    when (edge) {
                        0 -> Alignment.TopCenter
                        1 -> Alignment.CenterEnd
                        2 -> Alignment.BottomCenter
                        else -> Alignment.CenterStart
                    },
                    when (edge) {
                        0 -> IntOffset(0, inset)
                        1 -> IntOffset(-inset, 0)
                        2 -> IntOffset(0, -inset)
                        else -> IntOffset(inset, 0)
                    },
                    guideColor,
                )
            }
        }
    }
}

/** A guide's value chip, [offset] from the image's edge so it sits just inside its guide. Nothing here animates. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.GuideLabel(value: Int, align: Alignment, offset: IntOffset, accent: Color) {
    Text(
        "$value px",
        modifier = Modifier.align(align)
            .offset { offset }
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelSmall,
        color = accent,
        maxLines = 1,
        softWrap = false,
    )
}

/** Four number fields for the insets. Typing sends each valid number, kept inside the image; a focus loss ends the edit. */
@Composable
private fun SliceFields(slice: List<Int>, size: Pair<Int, Int>, enabled: Boolean, onSlice: (List<Int>) -> Unit, onDone: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in 0 until 4) {
            val value = slice[i]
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
                        if (n != null) {
                            val next = withEdge(slice, i, n, size)
                            if (next[i] != n) text = next[i].toString()
                            if (next[i] != value) onSlice(next)
                        }
                    },
                    modifier = Modifier.onFocusChanged {
                        if (hadFocus && !it.isFocused) {
                            // A blank or clamped-away entry goes back to the value the slice really has.
                            if (text != value.toString()) text = value.toString()
                            onDone()
                        }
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
