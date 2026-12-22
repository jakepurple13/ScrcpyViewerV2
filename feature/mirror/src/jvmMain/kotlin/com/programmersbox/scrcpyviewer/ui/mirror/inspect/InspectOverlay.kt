package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import kotlin.math.roundToInt

const val INSPECT_HOVER_TAG = "inspect-hover-box"
const val INSPECT_PICKED_TAG = "inspect-picked-box"

/** Each pin's tag is this plus "-" and its number. */
const val A11Y_PIN_TAG = "a11y-pin"

private val PIN_SIZE = 22.dp
private const val PIN_STAGGER_MS = 70L
private val PIN_WARNING = Color(0xFFB86E00)

/** The picked node's box colour (the mockup's pink), apart from the hover box's primary. */
internal val PICKED = Color(0xFFE0679A)

/** The accessibility check's open-issue box colour: the theme's tertiary, apart from Layout's pink and hover primary. */
@Composable
internal fun a11yBoxColor(): Color = MaterialTheme.colorScheme.tertiary

/**
 * Layout's boxes over the mirror: the hovered node (with a "Button #add · 96×40dp" tag) and the picked one. [rectOf]
 * places tree bounds in this box's pixels, null when there is no frame. Boxes glide with [layoutSpring] when [motion].
 */
@Composable
fun BoxScope.InspectOverlay(state: InspectState, rectOf: (Bounds) -> Rect?, motion: Boolean) {
    val hovered by state.hovered.collectAsState()
    val picked by state.picked.collectAsState()
    val dpi by state.densityDpi.collectAsState()
    picked?.let { NodeBox(it, rectOf, motion, PICKED, INSPECT_PICKED_TAG, tag = null) }
    hovered?.let { node ->
        val b = node.bounds
        val size = dpi?.let { "${b.width * 160 / it}×${b.height * 160 / it}dp" } ?: "${b.width}×${b.height}px"
        NodeBox(node, rectOf, motion, MaterialTheme.colorScheme.primary, INSPECT_HOVER_TAG, tag = "${hoverName(node)} · $size")
    }
}

/**
 * The accessibility check's numbered pins over the mirror, one per issue the filter shows, at each node's top-right
 * corner (kept inside the view). They pop in one after another; the open issue's pin pulses once and its node gets the
 * picked box. Clicking a pin opens (or closes) its issue.
 */
@Composable
fun BoxScope.A11yPins(state: InspectState, rectOf: (Bounds) -> Rect?, motion: Boolean) {
    val a11y = state.a11y
    val run by a11y.run.collectAsState()
    val filter by a11y.filter.collectAsState()
    val expanded by a11y.expanded.collectAsState()
    // The last result stays up while checking again; a rotation leaves it pointing at the wrong things.
    val done = run.result?.takeIf { !it.stale } ?: return
    val boxColor = a11yBoxColor()
    expanded?.let { NodeBox(it.node, rectOf, motion, boxColor, INSPECT_PICKED_TAG, tag = null) }
    BoxWithConstraints(Modifier.matchParentSize()) {
        val viewW = constraints.maxWidth.toFloat()
        val viewH = constraints.maxHeight.toFloat()
        val pinPx = with(LocalDensity.current) { PIN_SIZE.toPx() }
        var k = 0
        // How many of the same issue came before: a key of its own for each of two identical issues.
        val seen = HashMap<A11yIssue, Int>()
        done.issues.forEachIndexed { i, issue ->
            val occurrence = seen.merge(issue, 1, Int::plus)!!
            if (filter != null && issue.kind != filter) return@forEachIndexed
            val r = rectOf(issue.node.bounds) ?: return@forEachIndexed
            // Zoomed in, a node scrolled out of the view has no pin: clamped, it would point at the wrong thing.
            if (r.right < 0f || r.left > viewW || r.bottom < 0f || r.top > viewH) return@forEachIndexed
            val x = (r.right - pinPx).coerceIn(0f, (viewW - pinPx).coerceAtLeast(0f))
            val y = r.top.coerceIn(0f, (viewH - pinPx).coerceAtLeast(0f))
            // Keyed by what the issue is, so a check that finds it again doesn't pop its pin in again.
            key(issue.kind, issue.node.bounds, issue.node.resourceId, issue.node.text, occurrence) {
                Pin(i + 1, issue, x, y, delayMs = k * PIN_STAGGER_MS, open = issue == expanded, motion = motion) {
                    a11y.expanded.value = if (a11y.expanded.value == issue) null else issue
                }
            }
            k++
        }
    }
}

@Composable
private fun Pin(number: Int, issue: A11yIssue, x: Float, y: Float, delayMs: Long, open: Boolean, motion: Boolean, onClick: () -> Unit) {
    val scale = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(motion) {
        if (motion) {
            frameDelay(delayMs)
            scale.animateTo(1f, layoutSpring())
        } else {
            scale.snapTo(1f)
        }
    }
    // One ring pulse when the pin's issue opens.
    val ring = remember { Animatable(0f) }
    LaunchedEffect(open, motion) {
        if (open && motion) {
            ring.snapTo(1f)
            ring.animateTo(0f, tween(1_000))
        } else {
            ring.snapTo(0f)
        }
    }
    val color = if (issue.severity == Severity.Error) MaterialTheme.colorScheme.error else PIN_WARNING
    Box(
        Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .graphicsLayer {
                val s = scale.value.coerceAtLeast(0f)
                scaleX = s
                scaleY = s
            }
            .testTag("$A11Y_PIN_TAG-$number")
            .size(PIN_SIZE),
        contentAlignment = Alignment.Center,
    ) {
        if (ring.value > 0f) {
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    val grow = 1f + (1f - ring.value) * 0.9f
                    scaleX = grow
                    scaleY = grow
                    alpha = ring.value
                }.border(2.dp, color, CircleShape),
            )
        }
        Box(
            Modifier.matchParentSize().background(color, CircleShape).border(1.5.dp, Color.White, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(number.toString(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
        }
    }
}

/** "Button #add_to_cart_0": the short class and the id's name. */
internal fun hoverName(node: ScreenNode): String =
    node.cls.substringAfterLast('.') + (node.resourceId?.let { " #" + it.substringAfter(":id/") } ?: "")

@Composable
private fun NodeBox(node: ScreenNode, rectOf: (Bounds) -> Rect?, motion: Boolean, color: Color, testTag: String, tag: String?) {
    val target = rectOf(node.bounds) ?: return
    val animated = remember { Animatable(target, Rect.VectorConverter) }
    // Glides only to another node; the same node's box follows a window resize in the same frame.
    val lastNode = remember { arrayOfNulls<ScreenNode>(1) }
    val glide = motion && lastNode[0] != null && lastNode[0] != node
    LaunchedEffect(target, node, motion) {
        lastNode[0] = node
        if (glide) animated.animateTo(target, layoutSpring()) else animated.snapTo(target)
    }
    val r = if (glide || animated.isRunning) animated.value else target
    val density = LocalDensity.current
    with(density) {
        Box(
            Modifier.offset { IntOffset(r.left.roundToInt(), r.top.roundToInt()) }
                .testTag(testTag)
                .size(r.width.coerceAtLeast(0f).toDp(), r.height.coerceAtLeast(0f).toDp())
                .background(color.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                .border(2.dp, color, RoundedCornerShape(4.dp)),
        )
        if (tag != null) {
            Text(
                tag,
                Modifier.offset { IntOffset(r.left.roundToInt(), (if (r.top > 26.dp.toPx()) r.top - 22.dp.toPx() else r.bottom + 4.dp.toPx()).roundToInt()) }
                    .background(Color(0xFF16302F), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
                color = Color(0xFFE8FFFE),
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                maxLines = 1,
            )
        }
    }
}
