package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class A11yChecksTest {
    private fun node(
        cls: String = "android.widget.ImageButton",
        id: String? = null,
        text: String? = null,
        desc: String? = null,
        b: Bounds = Bounds(0, 0, 100, 100),
        clickable: Boolean = true,
        enabled: Boolean = true,
        scrollable: Boolean = false,
        children: List<ScreenNode> = emptyList(),
    ) = ScreenNode(cls, id, text, desc, b, "p", clickable, false, false, false, false, enabled, scrollable, children)

    private fun tree(vararg n: ScreenNode) = ScreenTree(n.toList())

    /** [w] × [h] pixels, the first [fgShare] of them [fg], the rest [bg]. */
    private fun pixels(bg: Int, fg: Int, fgShare: Double, w: Int = 100, h: Int = 20): Pixels {
        val n = w * h
        val cut = (n * fgShare).toInt()
        return Pixels(w, h, IntArray(n) { if (it < cut) fg or 0xFF000000.toInt() else bg or 0xFF000000.toInt() })
    }

    @Test
    fun wcagKnownPairs() {
        assertEquals(21.0, wcagContrast(0x000000, 0xFFFFFF), 0.01)
        assertEquals(4.48, wcagContrast(0x777777, 0xFFFFFF), 0.01)
        assertEquals(2.0, wcagContrast(0xB5B3AA, 0xFBFAF6), 0.05)
        assertEquals(wcagContrast(0x123456, 0xABCDEF), wcagContrast(0xABCDEF, 0x123456), 1e-9)
    }

    @Test
    fun unlabeledIconButtonIsAnError() {
        val issues = labelIssues(tree(node(id = "p:id/search_btn")))
        assertEquals(1, issues.size)
        val i = issues.single()
        assertEquals(IssueKind.Labels, i.kind)
        assertEquals(Severity.Error, i.severity)
        assertEquals("ImageButton #search_btn has no content description.", i.detail)
        assertEquals("Add contentDescription = \"…\".", i.fix)
    }

    @Test
    fun aLabeledChildCounts() {
        val child = node(cls = "android.widget.TextView", text = "Add", clickable = false)
        assertEquals(emptyList(), labelIssues(tree(node(cls = "android.widget.FrameLayout", children = listOf(child)))))
    }

    @Test
    fun nonClickableImageViewWithoutLabelIsAnError() {
        assertEquals(1, labelIssues(tree(node(cls = "android.widget.ImageView", clickable = false))).size)
    }

    @Test
    fun similarNodesGroup() {
        val issues = labelIssues(tree(node(id = "p:id/fav_0"), node(id = "p:id/fav_1"), node(id = "p:id/fav_2"), node(), node()))
        val fav = issues.single { it.node.resourceId == "p:id/fav_0" }
        assertEquals("ImageButton #fav_0 (and 2 more like it) have no content description.", fav.detail)
        assertEquals(3, issues.size, "nodes without an id never group")
    }

    @Test
    fun disabledOrEmptyNodesAreSkipped() {
        assertEquals(emptyList(), labelIssues(tree(node(enabled = false), node(b = Bounds(5, 5, 5, 5)))))
    }

    @Test
    fun smallClickableIsAWarning() {
        // 26 dp at 440 dpi is 71.5 px: 72 px.
        val issues = targetIssues(tree(node(id = "p:id/fav_1", desc = "Save", b = Bounds(0, 0, 72, 72))), densityDpi = 440)
        val i = issues.single()
        assertEquals(IssueKind.Targets, i.kind)
        assertEquals(Severity.Warning, i.severity)
        assertEquals("#fav_1 is 26 × 26 dp. Minimum is 48 × 48 dp.", i.detail)
        assertEquals("Use Modifier.minimumInteractiveComponentSize().", i.fix)
    }

    @Test
    fun bigClickableParentCoversIt() {
        // 160 dpi: px = dp.
        val small = node(desc = "x", b = Bounds(18, 18, 38, 38))
        val coveringParent = node(cls = "android.widget.FrameLayout", desc = "row", b = Bounds(0, 0, 56, 56), children = listOf(small))
        assertEquals(emptyList(), targetIssues(tree(coveringParent), 160).filter { it.node == small })
        val small2 = node(desc = "x", b = Bounds(10, 10, 30, 30))
        val thinParent = node(cls = "android.widget.FrameLayout", desc = "row", b = Bounds(0, 0, 300, 40), children = listOf(small2))
        assertEquals(1, targetIssues(tree(thinParent), 160).count { it.node == small2 })
    }

    private val shipping = node(cls = "android.widget.TextView", text = "Free shipping over \$50", clickable = false)

    @Test
    fun lowContrastTextIsAWarning() {
        val i = assertNotNull(contrastIssue(shipping, pixels(0xFBFAF6, 0xB5B3AA, 0.3), heightPx = 16, densityDpi = 160))
        assertEquals(IssueKind.Contrast, i.kind)
        assertEquals(Severity.Warning, i.severity)
        assertEquals("“Free shipping over \$50”: #B5B3AA on #FBFAF6 is 2.0:1. Text this size needs 4.5:1.", i.detail)
        val m = assertNotNull(Regex("""Darken to #([0-9A-F]{6}) or darker \((\d+\.\d):1\)\.""").matchEntire(i.fix), i.fix)
        val suggested = m.groupValues[1].toInt(16)
        assertTrue(wcagContrast(suggested, 0xFBFAF6) >= 4.5, i.fix)
        assertTrue(m.groupValues[2].toDouble() >= 4.5, i.fix)
    }

    @Test
    fun largeTextNeedsThree() {
        // #8C8C8C on #FBFAF6 is 3.2:1; the text's rows are 30 of 100, so 30 sp on a 100 dp node.
        assertNull(contrastIssue(shipping, pixels(0xFBFAF6, 0x8C8C8C, 0.3, h = 100), heightPx = 100, densityDpi = 160))
        assertNotNull(contrastIssue(shipping, pixels(0xFBFAF6, 0x8C8C8C, 0.3), heightPx = 16, densityDpi = 160))
    }

    @Test
    fun lightTextOnDarkSaysLighten() {
        val i = assertNotNull(contrastIssue(shipping, pixels(0x202020, 0x5A5A5A, 0.3), heightPx = 16, densityDpi = 160))
        assertTrue(i.fix.startsWith("Lighten to #"), i.fix)
    }

    @Test
    fun busyBackgroundIsSkipped() {
        val colors = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00)
        val p = Pixels(40, 40, IntArray(1600) { colors[it % 4] or 0xFF000000.toInt() })
        assertNull(contrastIssue(shipping, p, heightPx = 16, densityDpi = 160))
    }

    @Test
    fun offFrameNodeIsSkipped() {
        assertNull(contrastIssue(shipping, pixels(0xFBFAF6, 0xB5B3AA, 0.3, w = 2, h = 2), 16, 160))
        assertNull(contrastIssue(shipping, Pixels(0, 0, IntArray(0)), 16, 160))
    }

    @Test
    fun nodesWithoutTextAreNotContrastChecked() {
        assertNull(contrastIssue(node(), pixels(0xFBFAF6, 0xB5B3AA, 0.3), 16, 160))
    }

    // Settings on the emulator: each row's icon is a plain ImageView inside the clickable row that has the text.
    @Test
    fun decorativeIconInALabeledRowIsFine() {
        val icon = node("android.widget.ImageView", "android:id/icon", clickable = false, b = Bounds(0, 0, 60, 60))
        val row = node("android.widget.LinearLayout", children = listOf(icon, node("android.widget.TextView", text = "Network", clickable = false)), b = Bounds(0, 0, 1080, 200))
        assertEquals(emptyList(), labelIssues(tree(row)))
        // The same icon in a row with no words is still flagged.
        val bare = node("android.widget.LinearLayout", children = listOf(icon), b = Bounds(0, 0, 1080, 200))
        assertTrue(labelIssues(tree(bare)).any { it.node == icon })
    }

    // Clock on the emulator: the FAB's bounds are cut at the screen's bottom edge, so it reads 56 × 23 dp.
    @Test
    fun targetCutByTheScreenOrAListEdgeIsSkipped() {
        val fab = node(id = "p:id/fab", desc = "Add", b = Bounds(463, 2010, 617, 2072))
        val root = node("android.widget.FrameLayout", clickable = false, b = Bounds(0, 0, 1080, 2072), children = listOf(fab))
        assertEquals(emptyList(), targetIssues(tree(root), 440))
        val row = node("android.widget.LinearLayout", text = "Wi-Fi", b = Bounds(0, 1000, 1080, 1052))
        val list = node("androidx.recyclerview.widget.RecyclerView", clickable = false, scrollable = true, b = Bounds(0, 400, 1080, 1052), children = listOf(row))
        assertEquals(emptyList(), targetIssues(tree(node("android.widget.FrameLayout", clickable = false, b = Bounds(0, 0, 1080, 2072), children = listOf(list))), 440))
        // Clock's "More options" is 40 dp wide against the screen's right edge: really that narrow, so it counts.
        val more = node(desc = "More options", b = Bounds(969, 156, 1080, 288))
        assertEquals(1, targetIssues(tree(node("android.widget.FrameLayout", clickable = false, b = Bounds(0, 0, 1080, 2072), children = listOf(more))), 440).size)
        // A small button against a plain (not scrolling) parent's edge still counts.
        val small = node(id = "p:id/x", desc = "X", b = Bounds(0, 100, 40, 140))
        val bar = node("android.widget.LinearLayout", clickable = false, b = Bounds(0, 100, 1080, 140), children = listOf(small))
        assertEquals(1, targetIssues(tree(node("android.widget.FrameLayout", clickable = false, b = Bounds(0, 0, 1080, 2072), children = listOf(bar))), 440).size)
    }

    // Review 5: a 48 dp button with 14 sp text is held to 4.5:1, not the large-text 3:1.
    @Test
    fun textSizeComesFromTheGlyphsNotTheBox() {
        // 48 rows tall, the text's 14 rows in the middle: #8C8C8C on #FBFAF6 is 3.2:1.
        val w = 100
        val p = Pixels(w, 48, IntArray(w * 48) { i ->
            val row = i / w
            val col = i % w
            (if (row in 17 until 31 && col < 40) 0x8C8C8C else 0xFBFAF6) or 0xFF000000.toInt()
        })
        val i = assertNotNull(contrastIssue(shipping, p, heightPx = 48, densityDpi = 160))
        assertTrue("needs 4.5:1" in i.detail, i.detail)
    }

    // Review 12: WCAG exempts inactive controls.
    @Test
    fun disabledTextIsSkipped() {
        val off = shipping.copy(enabled = false)
        assertNull(contrastIssue(off, pixels(0xFBFAF6, 0xB5B3AA, 0.3), heightPx = 16, densityDpi = 160))
    }

    // Review 13: mid-grey background: white can't reach 4.5:1, black can.
    @Test
    fun suggestsTheDirectionThatPasses() {
        val i = assertNotNull(contrastIssue(shipping, pixels(0x808080, 0xA0A0A0, 0.3), heightPx = 16, densityDpi = 160))
        assertTrue(i.fix.startsWith("Darken"), i.fix)
        val reached = Regex("""\((\d+\.\d):1\)""").find(i.fix)!!.groupValues[1].toDouble()
        assertTrue(reached >= 4.5, i.fix)
    }

    // Review 14: a vertical list can't cut a node at its sides.
    @Test
    fun verticalListDoesNotCutSideways() {
        val box = node(desc = "Done", b = Bounds(0, 500, 110, 700))
        val list = node("androidx.recyclerview.widget.RecyclerView", clickable = false, scrollable = true, b = Bounds(0, 400, 1080, 1800), children = listOf(box))
        assertEquals(1, targetIssues(tree(node("android.widget.FrameLayout", clickable = false, b = Bounds(0, 0, 1080, 2072), children = listOf(list))), 440).size)
        val pager = list.copy(cls = "androidx.viewpager.widget.ViewPager")
        assertEquals(0, targetIssues(tree(node("android.widget.FrameLayout", clickable = false, b = Bounds(0, 0, 1080, 2072), children = listOf(pager))), 440).size)
    }

    // Text that crosses two backgrounds would report the two backgrounds' contrast, not the text's.
    @Test
    fun textAcrossTwoBackgroundsIsSkipped() {
        val w = 100
        val h = 20
        val p = Pixels(w, h, IntArray(w * h) { i -> (if (i % w < w / 2) 0xFBFAF6 else 0xB5B3AA) or 0xFF000000.toInt() })
        assertNull(contrastIssue(shipping, p, heightPx = 16, densityDpi = 160))
    }

    @Test
    fun textOnOneBackgroundStillReported() {
        // The same glyph rows, but across the whole width: the text is the minority on both halves.
        assertNotNull(contrastIssue(shipping, pixels(0xFBFAF6, 0xB5B3AA, 0.3), heightPx = 16, densityDpi = 160))
    }
}
