package com.programmersbox.scrcpyviewer.capture.layout

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.programmersbox.scrcpyviewer.capture.protocol.LayoutNode

/** Deeper than any real screen; stops a cyclic or runaway tree from overflowing the stack. */
private const val MAX_DEPTH = 150

/**
 * This node and its descendants as `uiautomator dump` writes them: children not visible to the user (a list's
 * off-screen rows) are skipped but keep their place in [LayoutNode.index], and bounds are clipped to the [width] ×
 * [height] screen, `[0,0][0,0]` when nothing of a node is on it.
 */
fun AccessibilityNodeInfo.toLayoutNode(index: Int, width: Int, height: Int, depth: Int = 0): LayoutNode {
    val r = Rect()
    getBoundsInScreen(r)
    if (!r.intersect(0, 0, width, height)) r.setEmpty()
    val children = if (depth >= MAX_DEPTH) emptyList() else (0 until childCount).mapNotNull { i ->
        val child = getChild(i) ?: return@mapNotNull null
        try {
            if (child.isVisibleToUser) child.toLayoutNode(i, width, height, depth + 1) else null
        } finally {
            @Suppress("DEPRECATION") child.recycle()
        }
    }
    return LayoutNode(
        text = text?.toString(),
        resourceId = viewIdResourceName,
        cls = className?.toString(),
        pkg = packageName?.toString(),
        desc = contentDescription?.toString(),
        checkable = isCheckable,
        checked = isChecked,
        clickable = isClickable,
        enabled = isEnabled,
        focusable = isFocusable,
        focused = isFocused,
        scrollable = isScrollable,
        longClickable = isLongClickable,
        password = isPassword,
        selected = isSelected,
        left = r.left,
        top = r.top,
        right = r.right,
        bottom = r.bottom,
        children = children,
        index = index,
    )
}
