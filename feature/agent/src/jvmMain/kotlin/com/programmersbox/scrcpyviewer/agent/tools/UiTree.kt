package com.programmersbox.scrcpyviewer.agent.tools

import kotlinx.serialization.Serializable
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.StringReader
import java.util.Collections
import java.util.IdentityHashMap
import javax.xml.parsers.DocumentBuilderFactory

/** One element of the screen: [bounds] is left, top, right, bottom in pixels. */
@Serializable
data class UiNodeDto(
    val text: String? = null,
    val desc: String? = null,
    val id: String? = null,
    val cls: String,
    val bounds: List<Int>,
    val clickable: Boolean? = null,
    val checked: Boolean? = null,
    val enabled: Boolean? = null,
    val children: List<UiNodeDto>? = null,
)

@Serializable
data class UiTreeDto(val nodes: List<UiNodeDto>, val count: Int, val note: String? = null)

private val boundsRegex = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")

/** A kept element before it becomes a [UiNodeDto]; [pkg] is only for the package filter. */
private class Kept(val dto: UiNodeDto, val pkg: String) {
    val children = mutableListOf<Kept>()
}

private fun Element.flag(name: String) = getAttribute(name) == "true"

/** Keeps an element with text, a description, an id, or a way to interact; the rest dissolve into their parent. */
private fun Element.keep(): List<Kept> {
    val kids = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.flatMap { it.keep() }
    val text = getAttribute("text").ifEmpty { null }
    val desc = getAttribute("content-desc").ifEmpty { null }
    val id = getAttribute("resource-id").substringAfter(":id/").ifEmpty { null }
    val checkable = flag("checkable")
    val clickable = flag("clickable")
    if (text == null && desc == null && id == null && !clickable && !checkable && !flag("scrollable")) return kids
    val bounds = boundsRegex.matchEntire(getAttribute("bounds"))?.groupValues?.drop(1)?.map(String::toInt) ?: listOf(0, 0, 0, 0)
    val node = Kept(
        UiNodeDto(
            text = text, desc = desc, id = id, cls = getAttribute("class").substringAfterLast('.'), bounds = bounds,
            clickable = true.takeIf { clickable }, checked = flag("checked").takeIf { checkable },
            enabled = false.takeIf { getAttribute("enabled") == "false" },
        ),
        getAttribute("package"),
    )
    node.children += kids
    return listOf(node)
}

private fun Kept.all(): Sequence<Kept> = sequenceOf(this) + children.asSequence().flatMap { it.all() }

private fun Kept.build(keep: Set<Kept>): UiNodeDto {
    val kids = children.filter { it in keep }.map { it.build(keep) }
    return dto.copy(children = kids.ifEmpty { null })
}

/**
 * The elements of a `uiautomator dump` [xml], pruned: layout wrappers with nothing to say or do are dropped and
 * their children lifted. [text] (case-insensitive, on text or description) and [pkg] return a flat list of matches.
 * Keeps the first [maxNodes] breadth-first and says so in `note`. Throws [IllegalArgumentException] for XML that
 * doesn't parse, or that declares a DOCTYPE (refused, so no external entity is ever read).
 */
fun parseUiTree(xml: String, text: String? = null, pkg: String? = null, maxNodes: Int = 400): UiTreeDto {
    val tops = parseRoot(xml).keep()
    if (text != null || pkg != null) {
        val matches = tops.asSequence().flatMap { it.all() }.filter {
            (text == null || it.dto.text.orEmpty().contains(text, ignoreCase = true) || it.dto.desc.orEmpty().contains(text, ignoreCase = true)) &&
                (pkg == null || it.pkg == pkg)
        }.map { it.dto }.toList()
        val shown = matches.take(maxNodes)
        return UiTreeDto(shown, shown.size, cutNote(shown.size, matches.size, filtered = true))
    }
    val total = tops.sumOf { it.all().count() }
    val keep: MutableSet<Kept> = Collections.newSetFromMap(IdentityHashMap())
    val queue = ArrayDeque(tops)
    while (queue.isNotEmpty() && keep.size < maxNodes) {
        val next = queue.removeFirst()
        keep += next
        queue += next.children
    }
    return UiTreeDto(tops.filter { it in keep }.map { it.build(keep) }, keep.size, cutNote(keep.size, total))
}

/** The root element of a `uiautomator dump` [xml]; throws [IllegalArgumentException] as [parseUiTree] says. */
private fun parseRoot(xml: String): Element = try {
    val factory = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        isXIncludeAware = false
        isExpandEntityReferences = false
    }
    factory.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement
} catch (e: SAXException) {
    throw IllegalArgumentException(
        if ("DOCTYPE" in e.message.orEmpty()) "The screen layout declared a DOCTYPE, which Scrcpy Vwr refuses to read."
        else "The screen layout wasn't valid XML.",
        e,
    )
}

/** Class name endings of text fields; SearchView's field is `SearchView$SearchAutoComplete`. */
private val TEXT_FIELD_CLASSES = listOf("EditText", "AutoCompleteTextView", "SearchAutoComplete")

/** Whether a text field (an EditText, as Compose and WebView fields read too) has focus in a `uiautomator dump` [xml]. */
fun hasFocusedTextField(xml: String): Boolean {
    val nodes = parseRoot(xml).getElementsByTagName("node")
    return (0 until nodes.length).any { i ->
        val n = nodes.item(i) as Element
        n.flag("focused") && n.getAttribute("class").let { cls -> TEXT_FIELD_CLASSES.any { cls.endsWith(it) } }
    }
}

private fun cutNote(shown: Int, total: Int, filtered: Boolean = false) = when {
    total <= shown -> null
    filtered -> "Showing $shown of $total matching nodes."
    else -> "Showing $shown of $total nodes. Pass text to narrow it."
}
