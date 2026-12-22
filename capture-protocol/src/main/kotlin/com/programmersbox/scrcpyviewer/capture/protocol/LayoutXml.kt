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
    if (value != null) {
        var i = 0
        while (i < value.length) {
            val c = value[i]
            when {
                c == '&' -> append("&amp;")
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '"' -> append("&quot;")
                c == '\'' -> append("&apos;")
                c == '\n' -> append("&#10;")
                c == '\r' -> append("&#13;")
                c == '\t' -> append("&#9;")
                c.isHighSurrogate() && i + 1 < value.length && value[i + 1].isLowSurrogate() -> {
                    append(c).append(value[i + 1])
                    i++
                }
                // What XML 1.0 forbids or discourages becomes '.', as uiautomator's stripInvalidXMLChars does: one odd
                // character must not make the whole screen unreadable on the desktop.
                c.isSurrogate() || c < ' ' || c.code in 0x7F..0x84 || c.code in 0x86..0x9F ||
                    c.code in 0xFDD0..0xFDDF || c == '\uFFFE' || c == '\uFFFF' -> append('.')
                else -> append(c)
            }
            i++
        }
    }
    append('"')
}
