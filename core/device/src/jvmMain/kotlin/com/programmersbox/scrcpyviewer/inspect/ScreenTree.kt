package com.programmersbox.scrcpyviewer.inspect

import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/** A rectangle in the phone's screen pixels: [left] and [top] inclusive, [right] and [bottom] exclusive. */
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val center: Pair<Int, Int> get() = (left + right) / 2 to (top + bottom) / 2

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
}

/**
 * One element of a `uiautomator dump`, with nothing dropped. [cls] is the full class name; [resourceId] is the whole
 * attribute (`pkg:id/name`, or a bare Compose test tag when the app sets `testTagsAsResourceId`).
 */
data class ScreenNode(
    val cls: String,
    val resourceId: String?,
    val text: String?,
    val desc: String?,
    val bounds: Bounds,
    val pkg: String,
    val clickable: Boolean,
    val longClickable: Boolean,
    val focusable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val enabled: Boolean,
    val scrollable: Boolean,
    val children: List<ScreenNode>,
)

/** A screen's element tree, its windows' roots in drawing order. */
data class ScreenTree(val roots: List<ScreenNode>) {
    /** Every node with its depth (roots are 0), in document order. */
    fun all(): Sequence<Pair<ScreenNode, Int>> = roots.asSequence().flatMap { walk(it, 0) }

    /** The deepest node at screen pixel ([x], [y]); between overlapping siblings the later one, drawn on top, wins. */
    fun deepestAt(x: Int, y: Int): ScreenNode? {
        var found: ScreenNode? = null
        var level = roots
        while (true) {
            val hit = level.lastOrNull { it.bounds.contains(x, y) } ?: return found
            found = hit
            level = hit.children
        }
    }

    /** The union of the roots' bounds: the dumped windows, which may leave out the system bars. */
    val size: Bounds? get() = roots.map { it.bounds }.reduceOrNull { a, b ->
        Bounds(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    }

    private fun walk(n: ScreenNode, depth: Int): Sequence<Pair<ScreenNode, Int>> =
        sequenceOf(n to depth) + n.children.asSequence().flatMap { walk(it, depth + 1) }
}

/** A screen read that failed; [reason] is what to show, often the phone's own line. */
class TreeReadException(val reason: String, cause: Throwable? = null) : Exception(reason, cause)

private val BOUNDS = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")

/**
 * The tree in a `uiautomator dump` [xml]. Throws [TreeReadException]: with the phone's first line when it printed no
 * `<hierarchy>` (a secure screen, "null root node"), else when the XML doesn't parse or declares a DOCTYPE (refused, so
 * no external entity is ever read).
 */
fun parseScreenTree(xml: String): ScreenTree {
    if ("<hierarchy" !in xml) {
        throw TreeReadException(xml.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "The phone returned no screen layout.")
    }
    val root = try {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }
        factory.newDocumentBuilder().parse(InputSource(StringReader(xml.substring(xml.indexOf("<?xml").coerceAtLeast(0))))).documentElement
    } catch (e: SAXException) {
        throw TreeReadException(
            if ("DOCTYPE" in e.message.orEmpty()) "The screen layout declared a DOCTYPE, which Scrcpy Vwr refuses to read."
            else "The screen layout wasn't valid XML.",
            e,
        )
    }
    return ScreenTree(root.childElements().map { it.toNode() })
}

private fun Element.childElements(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

private fun Element.toNode(): ScreenNode {
    fun flag(name: String) = getAttribute(name) == "true"
    val b = BOUNDS.matchEntire(getAttribute("bounds"))?.groupValues?.drop(1)?.map(String::toInt) ?: listOf(0, 0, 0, 0)
    return ScreenNode(
        cls = getAttribute("class"),
        resourceId = getAttribute("resource-id").ifEmpty { null },
        text = getAttribute("text").ifEmpty { null },
        desc = getAttribute("content-desc").ifEmpty { null },
        bounds = Bounds(b[0], b[1], b[2], b[3]),
        pkg = getAttribute("package"),
        clickable = flag("clickable"),
        longClickable = flag("long-clickable"),
        focusable = flag("focusable"),
        checkable = flag("checkable"),
        checked = flag("checked"),
        enabled = getAttribute("enabled") != "false",
        scrollable = flag("scrollable"),
        children = childElements().map { it.toNode() },
    )
}

private val OVERRIDE_DENSITY = Regex("""Override density:\s*(\d+)""")
private val PHYSICAL_DENSITY = Regex("""Physical density:\s*(\d+)""")
private val OVERRIDE_SIZE = Regex("""Override size:\s*(\d+)x(\d+)""")
private val PHYSICAL_SIZE = Regex("""Physical size:\s*(\d+)x(\d+)""")

/** The dpi `wm density` prints: the override when one is set. */
fun parseWmDensity(out: String): Int? =
    (OVERRIDE_DENSITY.find(out) ?: PHYSICAL_DENSITY.find(out))?.groupValues?.get(1)?.toIntOrNull()

/** The screen size `wm size` prints, width to height in portrait-natural pixels: the override when one is set. */
fun parseWmSize(out: String): Pair<Int, Int>? =
    (OVERRIDE_SIZE.find(out) ?: PHYSICAL_SIZE.find(out))?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
