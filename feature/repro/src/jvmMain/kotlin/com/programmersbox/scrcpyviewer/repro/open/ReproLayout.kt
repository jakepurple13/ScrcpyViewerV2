package com.programmersbox.scrcpyviewer.repro.open

import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** One view of a repro's screen layout, [depth] under the top. */
data class LayoutRow(val depth: Int, val className: String, val text: String?, val resourceId: String?, val bounds: String?)

/** The views of a uiautomator dump, top down; empty for text that isn't one. External entities are never read. */
fun layoutRows(xml: String): List<LayoutRow> {
    val doc = runCatching {
        val f = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isExpandEntityReferences = false
        }
        f.newDocumentBuilder().parse(xml.byteInputStream())
    }.getOrNull() ?: return emptyList()
    val rows = mutableListOf<LayoutRow>()
    fun walk(n: Node, depth: Int) {
        val kids = n.childNodes
        for (i in 0 until kids.length) {
            val c = kids.item(i) as? Element ?: continue
            if (c.tagName != "node") continue
            fun attr(name: String) = c.getAttribute(name).takeIf { it.isNotEmpty() }
            rows += LayoutRow(depth, attr("class").orEmpty(), attr("text"), attr("resource-id"), attr("bounds"))
            walk(c, depth + 1)
        }
    }
    walk(doc.documentElement, 0)
    return rows
}
