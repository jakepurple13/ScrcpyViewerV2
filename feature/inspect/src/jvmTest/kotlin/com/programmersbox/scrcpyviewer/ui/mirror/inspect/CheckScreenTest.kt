package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.ui.graphics.asComposeImageBitmap
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CheckScreenTest {
    private fun n(
        cls: String, id: String? = null, text: String? = null, desc: String? = null, b: Bounds, clickable: Boolean = true,
        pkg: String = "com.trailhead", children: List<ScreenNode> = emptyList(),
    ) = ScreenNode(cls, id, text, desc, b, pkg, clickable, false, false, false, false, true, false, children)

    private val unlabeled = n("android.widget.ImageButton", "p:id/search_btn", b = Bounds(0, 300, 200, 500))
    private val small = n("android.widget.ImageButton", "p:id/fav_1", desc = "Save", b = Bounds(300, 300, 320, 320))
    private val note = n("android.widget.TextView", text = "Free shipping", b = Bounds(0, 600, 1080, 660), clickable = false)
    private val tree = ScreenTree(listOf(n("android.widget.FrameLayout", b = Bounds(0, 0, 1080, 2340), clickable = false, children = listOf(unlabeled, small, note))))

    /** A white frame the size of the screen, with "Free shipping"'s rows in light grey: low contrast. */
    private fun frame(): Pixels {
        val argb = IntArray(1080 * 2340) { 0xFFFFFFFF.toInt() }
        for (y in 620 until 640) for (x in 10 until 300) argb[y * 1080 + x] = 0xFFCCCCCC.toInt()
        return Pixels(1080, 2340, argb)
    }

    @Test
    fun checkScreenFindsAllThreeKinds() {
        val done = checkScreen(tree, densityDpi = 160, screenSize = 1080 to 2340, pixels = frame(), at = 42)
        assertEquals(setOf(IssueKind.Labels, IssueKind.Targets, IssueKind.Contrast), done.issues.map { it.kind }.toSet())
        assertEquals(emptyMap(), done.skipped)
        assertEquals("com.trailhead", done.app)
        assertEquals(42, done.at)
    }

    @Test
    fun noFrameSkipsContrastByName() {
        val done = checkScreen(tree, 160, 1080 to 2340, pixels = null, at = 0)
        assertEquals(mapOf(IssueKind.Contrast to "no mirror frame"), done.skipped)
        assertTrue(done.issues.none { it.kind == IssueKind.Contrast })
    }

    @Test
    fun nullDensitySkipsTargets() {
        val done = checkScreen(tree, null, 1080 to 2340, frame(), 0)
        assertEquals("screen density unknown", done.skipped[IssueKind.Targets])
        assertTrue(done.issues.none { it.kind == IssueKind.Targets })
    }

    @Test
    fun sizeFallsBackToTheTreesRoot() {
        val done = checkScreen(tree, 160, screenSize = null, pixels = frame(), at = 0)
        assertNull(done.skipped[IssueKind.Contrast])
    }

    @Test
    fun pngRoundTrip() {
        val colors = intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF808080.toInt(), 0xFF123456.toInt(), 0xFFABCDEF.toInt())
        val bitmap = Bitmap().apply {
            allocN32Pixels(4, 2)
            colors.forEachIndexed { i, c -> erase(c, org.jetbrains.skia.IRect.makeXYWH(i % 4, i / 4, 1, 1)) }
        }
        val png = assertNotNull(Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG)).bytes
        val fromPng = assertNotNull(pixelsFromPng(png))
        val fromBitmap = bitmap.asComposeImageBitmap().toPixels()
        assertEquals(4, fromPng.width)
        assertEquals(2, fromPng.height)
        assertContentEquals(colors, fromBitmap.argb)
        assertContentEquals(fromBitmap.argb, fromPng.argb)
        assertNull(pixelsFromPng(ByteArray(0)))
        assertNull(pixelsFromPng(byteArrayOf(1, 2, 3)))
    }
}
