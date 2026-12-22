package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree

/**
 * The node [target] names on this screen, or null.
 *
 * With a resource id, the id must match. When only one element on screen has it, the id alone is enough, so a
 * macro still plays after a language change; when several share it (list rows), the recorded text or description
 * must match too. Without an id, the recorded text or description must match. Nodes with no area, or whose center
 * is off [screen] (the display, in pixels), never match. Of the remaining, the one nearest [near] wins.
 */
fun ScreenTree.find(target: StepTarget, near: Point, screen: IntSize): ScreenNode? {
    val onScreen = all().map { it.first }.filter { n ->
        n.bounds.width > 0 && n.bounds.height > 0 &&
            n.bounds.center.let { (x, y) -> x in 0 until screen.width && y in 0 until screen.height }
    }.toList()
    val id = target.resourceId?.takeIf { it.isNotEmpty() }
    val text = target.text?.takeIf { it.isNotEmpty() }
    val desc = target.desc?.takeIf { it.isNotEmpty() }
    fun wordsMatch(n: ScreenNode) = (text != null && n.text == text) || (desc != null && n.desc == desc)
    val candidates = if (id != null) onScreen.filter { it.resourceId == id } else onScreen.filter(::wordsMatch)
    val worded = candidates.filter(::wordsMatch)
    val preferred = when {
        worded.isNotEmpty() || (text == null && desc == null) -> worded.ifEmpty { candidates }
        candidates.size == 1 -> candidates
        else -> return null
    }
    val nx = near.x * screen.width
    val ny = near.y * screen.height
    return preferred.minByOrNull { n ->
        val (cx, cy) = n.bounds.center
        (cx - nx) * (cx - nx) + (cy - ny) * (cy - ny)
    }
}

/**
 * A node whose text or description contains [text], ignoring case, and whose bounds touch [screen] (the display, in
 * pixels): a list row scrolled out of view is still in the dump, but isn't showing.
 */
fun ScreenTree.findText(text: String, screen: IntSize): ScreenNode? = all().map { it.first }.firstOrNull { n ->
    (n.text?.contains(text, ignoreCase = true) == true || n.desc?.contains(text, ignoreCase = true) == true) &&
        n.bounds.width > 0 && n.bounds.height > 0 &&
        n.bounds.left < screen.width && n.bounds.right > 0 && n.bounds.top < screen.height && n.bounds.bottom > 0
}

/** [node]'s center as fractions of [screen], the display in pixels (not the dumped window, which may be a dialog). */
@Suppress("UnusedReceiverParameter")
fun ScreenTree.centerOf(node: ScreenNode, screen: IntSize): Point {
    val (x, y) = node.bounds.center
    return Point(x.toFloat() / screen.width, y.toFloat() / screen.height)
}
