package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

/** What an accessibility issue is about, with its filter chip's name and its row's title. */
enum class IssueKind(val chip: String, val title: String) {
    Labels("Labels", "No label"),
    Targets("Targets", "Small touch target"),
    Contrast("Contrast", "Low contrast"),
}

enum class Severity { Error, Warning }

/** One problem on the screen: [node] is where it is, [detail] what is wrong, [fix] what to change. */
data class A11yIssue(val kind: IssueKind, val severity: Severity, val node: ScreenNode, val detail: String, val fix: String)

/** A block of ARGB pixels, row by row. */
class Pixels(val width: Int, val height: Int, val argb: IntArray)

/** The smallest comfortable touch target, in dp, on each side. */
private const val TARGET_DP = 48

/** Text this size (sp) and up counts as large: it needs [LARGE_RATIO], smaller text [NORMAL_RATIO]. */
private const val LARGE_SP = 18.0
private const val NORMAL_RATIO = 4.5
private const val LARGE_RATIO = 3.0

/** A line of text's ink, ascenders to descenders, is about this many times its font size. */
private const val INK_PER_SP = 1.0

/** Under this share of a region in its two main colours, it is an image or a gradient: no contrast verdict. */
private const val TWO_COLOR_SHARE = 0.6

private val TRAILING_INDEX = Regex("_\\d+$")

private val ScreenNode.shortClass get() = cls.substringAfterLast('.')
private val ScreenNode.shortId get() = resourceId?.substringAfter(":id/")
/** A list that scrolls sideways, so it can cut a child at its left or right. */
private fun ScreenNode.sideways(): Boolean = cls.endsWith("HorizontalScrollView") || cls.contains("ViewPager")

private fun ScreenNode.labeled(): Boolean = !text.isNullOrBlank() || !desc.isNullOrBlank() || children.any { it.labeled() }

/** How a row names [this] node: `#id`, else `Button “Add”`, else the short class. */
internal fun ScreenNode.issueName(): String = shortId?.let { "#$it" }
    ?: text?.takeIf { it.isNotBlank() }?.let { "$shortClass “$it”" }
    ?: shortClass

/**
 * Clickable or focusable nodes, and images, with no text, no description and no labeled child. Nodes of one class
 * whose ids differ only by a trailing `_<n>` (a list's rows) come as one issue on the first.
 */
fun labelIssues(tree: ScreenTree): List<A11yIssue> {
    val missing = mutableListOf<ScreenNode>()
    // An image that isn't itself actionable, inside an actionable node with words, is decoration: the row reads its text.
    fun walk(n: ScreenNode, inLabeledAction: Boolean) {
        val actionable = n.clickable || n.focusable
        val image = n.cls.endsWith("ImageView") || n.cls.endsWith("ImageButton")
        if (n.enabled && n.bounds.width > 0 && n.bounds.height > 0 && (actionable || (image && !inLabeledAction)) && !n.labeled()) {
            missing += n
        }
        val labeledHere = inLabeledAction || (actionable && n.labeled())
        n.children.forEach { walk(it, labeledHere) }
    }
    tree.roots.forEach { walk(it, false) }
    val groups = LinkedHashMap<Any, MutableList<ScreenNode>>()
    missing.forEachIndexed { i, n ->
        val key: Any = n.shortId?.let { n.cls to it.replace(TRAILING_INDEX, "") } ?: i
        groups.getOrPut(key) { mutableListOf() } += n
    }
    return groups.values.map { nodes ->
        val first = nodes.first()
        val name = first.shortClass + (first.shortId?.let { " #$it" } ?: "")
        val detail = if (nodes.size == 1) {
            "$name has no content description."
        } else {
            "$name (and ${nodes.size - 1} more like it) have no content description."
        }
        A11yIssue(IssueKind.Labels, Severity.Error, first, detail, "Add contentDescription = \"…\".")
    }
}

/**
 * Clickable nodes under 48 × 48 dp at [densityDpi], unless a clickable ancestor covers a 48 × 48 dp square centred on
 * them (it takes the touches the node misses).
 */
fun targetIssues(tree: ScreenTree, densityDpi: Int): List<A11yIssue> {
    val minPx = TARGET_DP * densityDpi / 160.0
    fun dp(px: Int) = (px * 160.0 / densityDpi).roundToInt()
    val out = mutableListOf<A11yIssue>()
    // A node short on one side only, flush there with a scrolling list's edge or the screen's top or bottom (the bars
    // cover it), is cut off, not small. The screen's sides don't count: content isn't cut there.
    fun cut(b: Bounds, edges: List<ScreenNode>, screen: Bounds): Boolean {
        if (b.width < minPx && b.height < minPx) return false
        val vertical = { c: Bounds -> b.height < minPx && (b.top == c.top || b.bottom == c.bottom) }
        val horizontal = { c: Bounds -> b.width < minPx && (b.left == c.left || b.right == c.right) }
        return vertical(screen) || edges.any { e -> vertical(e.bounds) || (e.sideways() && horizontal(e.bounds)) }
    }
    val screen = tree.size ?: Bounds(0, 0, 0, 0)
    fun walk(n: ScreenNode, clickableAncestors: List<ScreenNode>, edges: List<ScreenNode>) {
        val b = n.bounds
        if (n.clickable && n.enabled && b.width > 0 && b.height > 0 && (b.width < minPx || b.height < minPx) && !cut(b, edges, screen)) {
            val cx = (b.left + b.right) / 2.0
            val cy = (b.top + b.bottom) / 2.0
            val h = minPx / 2
            val covered = clickableAncestors.any { a ->
                a.bounds.left <= cx - h && a.bounds.right >= cx + h && a.bounds.top <= cy - h && a.bounds.bottom >= cy + h
            }
            if (!covered) {
                out += A11yIssue(
                    IssueKind.Targets, Severity.Warning, n,
                    "${n.issueName()} is ${dp(b.width)} × ${dp(b.height)} dp. Minimum is $TARGET_DP × $TARGET_DP dp.",
                    "Use Modifier.minimumInteractiveComponentSize().",
                )
            }
        }
        val next = if (n.clickable) clickableAncestors + n else clickableAncestors
        val nextEdges = if (n.scrollable) edges + n else edges
        n.children.forEach { walk(it, next, nextEdges) }
    }
    tree.roots.forEach { walk(it, emptyList(), emptyList()) }
    return out
}

/** The WCAG 2 contrast ratio of two RGB colours (alpha ignored), from 1 to 21. */
fun wcagContrast(a: Int, b: Int): Double {
    val la = luminance(a)
    val lb = luminance(b)
    return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
}

private fun luminance(c: Int): Double {
    fun ch(shift: Int): Double {
        val v = ((c shr shift) and 0xFF) / 255.0
        return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
}

private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
private fun ratio(r: Double) = String.format(Locale.ROOT, "%.1f", r)

/**
 * Low contrast for [node]'s text, from [region] (its pixels): the two most common colours are the background and the
 * text. Null when it passes, has no text, is too small to sample, or is not two-coloured (an image or a gradient).
 * [heightPx] is the node's height on the screen: it scales the text's rows in [region] to screen pixels.
 */
fun contrastIssue(node: ScreenNode, region: Pixels, heightPx: Int, densityDpi: Int): A11yIssue? {
    val text = node.text?.takeIf { it.isNotBlank() } ?: return null
    // WCAG exempts inactive controls.
    if (!node.enabled) return null
    if (region.width < 4 || region.height < 4) return null
    // 4 bits a channel, so anti-aliasing and video noise fall in with their colour.
    val counts = HashMap<Int, IntArray>() // bucket -> count, r, g, b sums
    for (p in region.argb) {
        val key = (p shr 4 and 0xF) or (p shr 8 and 0xF0) or (p shr 12 and 0xF00)
        val s = counts.getOrPut(key) { IntArray(4) }
        s[0]++
        s[1] += p shr 16 and 0xFF
        s[2] += p shr 8 and 0xFF
        s[3] += p and 0xFF
    }
    val top = counts.values.sortedByDescending { it[0] }.take(2)
    if (top.size < 2 || (top[0][0] + top[1][0]).toDouble() / region.argb.size < TWO_COLOR_SHARE) return null
    // Text across two backgrounds (a card's edge, a toggle's track) would report the backgrounds' contrast: when the
    // left and right halves are mostly different colours there is no one background to judge the text against.
    if (region.width >= 8 && dominantColor(region, 0, region.width / 2) != dominantColor(region, region.width / 2, region.width)) return null
    fun mean(s: IntArray) = ((s[1] / s[0]) shl 16) or ((s[2] / s[0]) shl 8) or (s[3] / s[0])
    val bg = mean(top[0])
    val fg = mean(top[1])
    // The text's size from its own rows (the tallest run of rows holding text colour), not the node's whole box: a
    // 48 dp button's 14 sp label is 14 sp.
    val fgKey = counts.entries.first { it.value === top[1] }.key
    var band = 0
    var run = 0
    for (row in 0 until region.height) {
        var has = false
        for (col in 0 until region.width) {
            val p = region.argb[row * region.width + col]
            if (((p shr 4 and 0xF) or (p shr 8 and 0xF0) or (p shr 12 and 0xF00)) == fgKey) {
                has = true
                break
            }
        }
        run = if (has) run + 1 else 0
        band = maxOf(band, run)
    }
    val bandPx = band * heightPx.toDouble() / region.height
    val sp = bandPx * 160.0 / densityDpi / INK_PER_SP
    val need = if (sp >= LARGE_SP) LARGE_RATIO else NORMAL_RATIO
    val have = wcagContrast(fg, bg)
    if (have >= need) return null
    // Toward white when the text is the lighter one, unless only black gets there (and the other way round).
    val lighterText = luminance(fg) > luminance(bg)
    val first = suggest(fg, bg, need, lighterText)
    val other = suggest(fg, bg, need, !lighterText)
    val lighten = if (first.second >= need || other.second < need) lighterText else !lighterText
    val (suggested, reached) = if (lighten == lighterText) first else other
    return A11yIssue(
        IssueKind.Contrast, Severity.Warning, node,
        "“$text”: ${hex(fg)} on ${hex(bg)} is ${ratio(have)}:1. Text this size needs ${ratio(need)}:1.",
        "${if (lighten) "Lighten" else "Darken"} to ${hex(suggested)} or ${if (lighten) "lighter" else "darker"} (${ratio(reached)}:1).",
    )
}

/** The colour bucket (4 bits a channel) most of [region]'s columns [from] until [to] are in. */
private fun dominantColor(region: Pixels, from: Int, to: Int): Int {
    val counts = HashMap<Int, Int>()
    for (row in 0 until region.height) {
        for (col in from until to) {
            val p = region.argb[row * region.width + col]
            val key = (p shr 4 and 0xF) or (p shr 8 and 0xF0) or (p shr 12 and 0xF00)
            counts[key] = (counts[key] ?: 0) + 1
        }
    }
    return counts.maxByOrNull { it.value }?.key ?: -1
}

/** [fg] moved toward black (or white when [lighten]) in 2 % steps until it reaches [need] against [bg]. */
private fun suggest(fg: Int, bg: Int, need: Double, lighten: Boolean): Pair<Int, Double> {
    var t = 0.0
    while (true) {
        t = (t + 0.02).coerceAtMost(1.0)
        fun ch(shift: Int): Int {
            val v = fg shr shift and 0xFF
            return (if (lighten) v + (255 - v) * t else v * (1 - t)).roundToInt()
        }
        val c = (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        val r = wcagContrast(c, bg)
        if (r >= need || t >= 1.0) return c to r
    }
}
