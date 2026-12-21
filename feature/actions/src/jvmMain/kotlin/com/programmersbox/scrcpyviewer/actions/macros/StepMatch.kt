package com.programmersbox.scrcpyviewer.actions.macros

import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree

/**
 * The node [target] names on this screen, or null.
 *
 * With a resource id, the id must match and the text or description only breaks ties, so a macro still plays after
 * a language change. Without one, the recorded text or description must match. Nodes with no area, or whose center
 * is off the screen, never match. Of the remaining, the one nearest [near] wins.
 */
fun ScreenTree.find(target: StepTarget, near: Point): ScreenNode? {
    val screen = size ?: return null
    val onScreen = all().map { it.first }.filter { n ->
        n.bounds.width > 0 && n.bounds.height > 0 && n.bounds.center.let { (x, y) -> screen.contains(x, y) }
    }.toList()
    val id = target.resourceId?.takeIf { it.isNotEmpty() }
    val text = target.text?.takeIf { it.isNotEmpty() }
    val desc = target.desc?.takeIf { it.isNotEmpty() }
    fun wordsMatch(n: ScreenNode) = (text != null && n.text == text) || (desc != null && n.desc == desc)
    val candidates = if (id != null) onScreen.filter { it.resourceId == id } else onScreen.filter(::wordsMatch)
    val preferred = candidates.filter(::wordsMatch).ifEmpty { candidates }
    val nx = near.x * screen.width
    val ny = near.y * screen.height
    return preferred.minByOrNull { n ->
        val (cx, cy) = n.bounds.center
        (cx - nx) * (cx - nx) + (cy - ny) * (cy - ny)
    }
}

/** A node whose text or description contains [text], ignoring case. */
fun ScreenTree.findText(text: String): ScreenNode? = all().map { it.first }.firstOrNull { n ->
    n.text?.contains(text, ignoreCase = true) == true || n.desc?.contains(text, ignoreCase = true) == true
}

/** [node]'s center as fractions of this screen. */
fun ScreenTree.centerOf(node: ScreenNode): Point? {
    val screen = size ?: return null
    val (x, y) = node.bounds.center
    return Point(x.toFloat() / screen.width, y.toFloat() / screen.height)
}
