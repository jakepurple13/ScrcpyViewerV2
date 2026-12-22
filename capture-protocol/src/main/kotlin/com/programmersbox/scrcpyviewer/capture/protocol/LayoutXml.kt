package com.programmersbox.scrcpyviewer.capture.protocol

/**
 * One element of the screen, as the companion reads it from an `AccessibilityNodeInfo`. The fields are the attributes
 * `uiautomator dump` writes; null strings are written as empty ones, as uiautomator does. [index] is the position among
 * the parent's children, invisible ones included (uiautomator skips those but keeps counting); null means this node's
 * position in the list it's written from.
 */
data class LayoutNode(
    val text: String?,
    val resourceId: String?,
    val cls: String?,
    val pkg: String?,
    val desc: String?,
    val checkable: Boolean,
    val checked: Boolean,
    val clickable: Boolean,
    val enabled: Boolean,
    val focusable: Boolean,
    val focused: Boolean,
    val scrollable: Boolean,
    val longClickable: Boolean,
    val password: Boolean,
    val selected: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val children: List<LayoutNode> = emptyList(),
    val index: Int? = null,
)

/**
 * [roots] (one per window, in drawing order) as the one-line document `uiautomator dump` writes, attributes in its
 * order, so every reader of a dump on the desktop reads a live one the same way. Built by hand, not with an XML
 * library, so Android and the JVM give the same bytes.
 */
fun uiAutomatorXml(roots: List<LayoutNode>, rotation: Int): String = buildString {
    append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>")
    append("<hierarchy rotation=\"").append(rotation).append("\">")
    roots.forEachIndexed { i, n -> appendNode(n, i) }
    append("</hierarchy>")
}

private fun StringBuilder.appendNode(n: LayoutNode, index: Int) {
    append("<node index=\"").append(n.index ?: index).append('"')
    attr("text", n.text)
    attr("resource-id", n.resourceId)
    attr("class", n.cls)
    attr("package", n.pkg)
    attr("content-desc", n.desc)
    attr("checkable", n.checkable)
    attr("checked", n.checked)
    attr("clickable", n.clickable)
    attr("enabled", n.enabled)
    attr("focusable", n.focusable)
    attr("focused", n.focused)
    attr("scrollable", n.scrollable)
    attr("long-clickable", n.longClickable)
    attr("password", n.password)
    attr("selected", n.selected)
    append(" bounds=\"[").append(n.left).append(',').append(n.top).append("][")
        .append(n.right).append(',').append(n.bottom).append("]\"")
    if (n.children.isEmpty()) {
        append(" />")
    } else {
        append('>')
        n.children.forEachIndexed { i, c -> appendNode(c, i) }
        append("</node>")
    }
}

private fun StringBuilder.attr(name: String, value: Boolean) {
    append(' ').append(name).append("=\"").append(value).append('"')
}

private fun StringBuilder.attr(name: String, value: String?) {
    append(' ').append(name).append("=\"")
    value?.forEach { c ->
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            '\n' -> append("&#10;")
            '\r' -> append("&#13;")
            '\t' -> append("&#9;")
            // Other control characters aren't allowed in XML 1.0; uiautomator drops them too.
            else -> if (c >= ' ') append(c)
        }
    }
    append('"')
}
