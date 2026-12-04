package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.assertTrue

/** The widths every viewer tab is checked at. */
internal val TabWidths = listOf(360, 520, 700, 1000)

/**
 * [content] in a [width] × [height] scene (one scene per width: the window's size is the scene's), themed, with reduce
 * motion as given (CI runners report it on, so tests always say). Runs [block] after 60 frames.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun tabScene(
    width: Int,
    height: Int = 700,
    reduce: Boolean = true,
    content: @Composable () -> Unit,
    block: SceneDriver.() -> Unit,
) = onEdt {
    val info = object : WindowInfo {
        override val isWindowFocused = true
        override val containerSize get() = IntSize(width, height)
    }
    val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
        ScrcpyViewerTheme(ThemeMode.Light) {
            CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWindowInfo provides info) {
                Surface { Box(Modifier.width(width.dp).height(height.dp)) { content() } }
            }
        }
    })
    try {
        d.frames(60)
        d.block()
    } finally {
        d.scene.close()
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal fun SceneDriver.nodes(): List<SemanticsNode> {
    val out = mutableListOf<SemanticsNode>()
    fun walk(node: SemanticsNode) {
        out += node
        node.children.forEach(::walk)
    }
    scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
    return out.filter { it.layoutInfo.isPlaced }
}

internal fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
internal fun SemanticsNode.described() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
internal fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
internal fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)

internal fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
internal fun SceneDriver.tagged(tag: String) = nodes().filter { it.tag() == tag }

/** Clicks the smallest clickable node under [label]'s text (or description). */
internal fun SceneDriver.click(label: String) {
    val target = nodes().first { label in it.texts() || label in it.described() }.bounds()
    val node = nodes().filter {
        it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(target.center)
    }.minBy { it.bounds().width * it.bounds().height }
    node.config[SemanticsActions.OnClick].action?.invoke()
}

private fun SemanticsNode.layout(): TextLayoutResult {
    val out = mutableListOf<TextLayoutResult>()
    config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
    return out.single()
}

/**
 * No text of 6 characters or more on screen is squeezed: one under 40 px is shown whole on one line. Text inside a
 * sideways scroller may run past the window's edge ([inside] false); otherwise it is inside it.
 */
internal fun SceneDriver.assertTextsFit(w: Int, h: Int, inside: Boolean = true) {
    for (n in nodes()) {
        val t = n.texts().firstOrNull() ?: continue
        val b = n.bounds()
        if (t.length < 6 || b.top > h || b.bottom < 0) continue
        if (inside) assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: \"$t\" inside the window ($b)")
        if (b.width >= 40f) continue
        val layout = n.layout()
        val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
        assertTrue(
            layout.lineCount == 1 && !layout.isLineEllipsized(0) && b.width >= natural - 0.5f,
            "$w: \"$t\" not squeezed (${b.width} px, needs $natural)",
        )
    }
}
