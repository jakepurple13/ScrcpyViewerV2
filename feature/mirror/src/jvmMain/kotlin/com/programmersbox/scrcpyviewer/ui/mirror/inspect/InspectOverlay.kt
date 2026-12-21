package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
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

/** The picked node's box colour (the mockup's pink), apart from the hover box's primary. */
private val PICKED = Color(0xFFE0679A)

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
