package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.io.path.outputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViewHierarchyTest {
    private val dir: Path = createTempDirectory("view-hierarchy-test")

    /** One encoded object: its properties in order, then its children (written as `meta:__child__N` maps). */
    private class Obj(val className: String, vararg val props: Pair<String, Any>, val children: List<Obj> = emptyList())

    /**
     * Writes [root] the way `android.view.ViewHierarchyEncoder` does (as `ViewDebug.dumpEncoded` calls it): top-level
     * `window:left`/`window:top`, the root map, then the property-name table. Names in [dropNames] are left out of the
     * table.
     */
    private fun encode(root: Obj, dropNames: Set<String> = emptySet()): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        val ids = LinkedHashMap<String, Int>()
        fun key(name: String) {
            out.writeByte('S'.code)
            out.writeShort(ids.getOrPut(name) { ids.size + 1 })
        }
        fun string(s: String) {
            val b = s.toByteArray()
            out.writeByte('R'.code)
            out.writeShort(b.size)
            out.write(b)
        }
        lateinit var obj: (Obj) -> Unit
        fun value(v: Any) {
            when (v) {
                is Boolean -> { out.writeByte('Z'.code); out.writeByte(if (v) 1 else 0) }
                is Byte -> { out.writeByte('B'.code); out.writeByte(v.toInt()) }
                is Short -> { out.writeByte('S'.code); out.writeShort(v.toInt()) }
                is Int -> { out.writeByte('I'.code); out.writeInt(v) }
                is Long -> { out.writeByte('J'.code); out.writeLong(v) }
                is Float -> { out.writeByte('F'.code); out.writeFloat(v) }
                is Double -> { out.writeByte('D'.code); out.writeDouble(v) }
                is String -> string(v)
                is Obj -> obj(v)
                else -> error("Unsupported $v")
            }
        }
        fun endMap() { out.writeByte('S'.code); out.writeShort(0) }
        obj = { o ->
            out.writeByte('M'.code)
            key("meta:__name__"); string(o.className)
            key("meta:__hash__"); value(o.className.hashCode())
            for ((name, v) in o.props) { key(name); value(v) }
            if (o.children.isNotEmpty()) {
                key("meta:__childCount__"); value(o.children.size.toShort())
                o.children.forEachIndexed { i, child -> key("meta:__child__$i"); obj(child) }
            }
            endMap()
        }
        key("window:left"); value(0)
        key("window:top"); value(0)
        obj(root)
        out.writeByte('M'.code)
        key("__name__"); string("propertyIndex")
        for ((name, id) in ids) if (name !in dropNames) { out.writeByte('S'.code); out.writeShort(id); string(name) }
        endMap()
        return bytes.toByteArray()
    }

    private val sample = Obj(
        "android.widget.FrameLayout",
        "id" to "NO_ID",
        "layout:width" to 720,
        "layout:height" to 1560,
        "misc:visibility" to 0,
        "misc:activated" to false,
        "layoutParams" to Obj("android.view.WindowManager\$LayoutParams", "width" to -1),
        children = listOf(
            Obj("android.widget.TextView", "id" to "id/title", "layout:left" to 10, "layout:right" to 110, "layout:top" to 0, "layout:bottom" to 40, "misc:visibility" to 0, "drawing:alpha" to 0.5f),
            Obj("android.widget.ImageView", "id" to "id/icon", "layout:width" to 0, "layout:height" to 0, "misc:visibility" to 8),
        ),
    )

    @Test
    fun decodesNestedViews() {
        val root = decodeViewHierarchy(encode(sample))
        assertEquals("android.widget.FrameLayout", root.className)
        assertNull(root.id)
        assertEquals(720, root.width)
        assertEquals(1560, root.height)
        assertEquals("visible", root.visibility)
        assertEquals(listOf("android.widget.TextView", "android.widget.ImageView"), root.children.map { it.className })
        val (title, icon) = root.children
        assertEquals("id/title", title.id)
        assertEquals(100, title.width)
        assertEquals(40, title.height)
        assertEquals("0.5", title.properties["drawing:alpha"])
        assertEquals("id/icon", icon.id)
        assertEquals("gone", icon.visibility)
        assertTrue(icon.children.isEmpty())
        // A nested map that is not a child (layout params) folds into the properties under its key.
        assertEquals("android.view.WindowManager\$LayoutParams", root.properties["layoutParams"])
        assertEquals("-1", root.properties["layoutParams.width"])
        assertEquals("0", root.properties["window:left"])
    }

    @Test
    fun propertyTableNamesKeys() {
        val root = decodeViewHierarchy(encode(sample))
        assertEquals("false", root.properties["misc:activated"])
        assertEquals("2", root.properties["meta:__childCount__"])
        assertTrue(root.properties.keys.none { it.startsWith("#") }, root.properties.keys.toString())
        assertTrue(root.properties.keys.none { it.startsWith("meta:__child__") })
    }

    @Test
    fun unknownIdsStayNumbered() {
        // Ids go out in first-use order: window:left 1, window:top 2, meta:__name__ 3, meta:__hash__ 4, id 5,
        // layout:width 6, layout:height 7, misc:visibility 8, misc:activated 9.
        val root = decodeViewHierarchy(encode(sample, dropNames = setOf("misc:activated")))
        assertEquals("false", root.properties["#9"])
        assertNull(root.properties["misc:activated"])
    }

    @Test
    fun truncatedInputThrows() {
        val bytes = encode(sample)
        assertFailsWith<IllegalArgumentException> { decodeViewHierarchy(bytes.copyOf(bytes.size / 2)) }
        assertFailsWith<IllegalArgumentException> { decodeViewHierarchy(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { decodeViewHierarchy(byteArrayOf('Q'.code.toByte())) }
    }

    @Test
    fun deepNestingThrows() {
        var deep = Obj("v")
        repeat(250) { deep = Obj("v", children = listOf(deep)) }
        assertFailsWith<IllegalArgumentException> { decodeViewHierarchy(encode(deep)) }
    }

    private fun zipBytes(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun report(vararg entries: Pair<String, ByteArray>): Path {
        val path = dir.resolve("report.zip")
        val all = arrayOf(
            "main_entry.txt" to "bugreport-x.txt".toByteArray(),
            "bugreport-x.txt" to bugReportFixture("main-small.txt").toByteArray(),
        ) + entries
        path.outputStream().use { it.write(zipBytes(*all)) }
        return path
    }

    @Test
    fun emptyEntryIsAnError() = runTest {
        val windows = zipBytes(
            "c96de9d com.android.systemui.ImageWallpaper" to ByteArray(0),
            "34e0ccc com.example/com.example.MainActivity" to encode(sample),
            "1a2b3c4 Broken" to encode(sample).copyOf(20),
        )
        BugReportFile.open(report("visible_windows.zip" to windows), dir.resolve("cache")).use { f ->
            val dumps = readVisibleWindows(f)
            assertEquals(
                listOf("c96de9d com.android.systemui.ImageWallpaper", "34e0ccc com.example/com.example.MainActivity", "1a2b3c4 Broken"),
                dumps.map { it.name },
            )
            assertEquals(WindowDump("c96de9d com.android.systemui.ImageWallpaper", root = null, error = "Empty window dump"), dumps[0])
            assertEquals("android.widget.FrameLayout", dumps[1].root?.className)
            assertNull(dumps[1].error)
            assertNull(dumps[2].root)
            assertTrue(!dumps[2].error.isNullOrBlank())
        }
    }

    @Test
    fun corruptWindowsZipKeepsWhatWasReadAndAddsOneError() = runTest {
        val good = encode(sample)
        val windows = zipBytes("34e0ccc com.example/com.example.MainActivity" to good, "1a2b3c4 Second" to good)
        // The second entry's deflate data starts with 0xFF (block type 3, which does not exist): reading it throws.
        val second = windows.indexOfHeader(from = 4)
        val dataAt = second + 30 + "1a2b3c4 Second".length
        for (i in 0 until 8) windows[dataAt + i] = 0xFF.toByte()
        BugReportFile.open(report("visible_windows.zip" to windows), dir.resolve("cache")).use { f ->
            val dumps = readVisibleWindows(f)
            assertEquals(listOf("34e0ccc com.example/com.example.MainActivity", "visible_windows.zip"), dumps.map { it.name })
            assertEquals("android.widget.FrameLayout", dumps[0].root?.className)
            assertEquals(good.size, dumps[0].bytes)
            assertNull(dumps[1].root)
            assertTrue(!dumps[1].error.isNullOrBlank())
        }
    }

    @Test
    fun readsAtMost64Windows() = runTest {
        val windows = zipBytes(*Array(70) { "w$it Window$it" to ByteArray(0) })
        BugReportFile.open(report("visible_windows.zip" to windows), dir.resolve("cache")).use { f ->
            val dumps = readVisibleWindows(f)
            assertEquals(64, dumps.size)
            assertEquals("w63 Window63", dumps.last().name)
        }
    }

    /** The offset of the first zip local file header (`PK\u0003\u0004`) at or after [from]. */
    private fun ByteArray.indexOfHeader(from: Int): Int =
        (from until size - 3).first { this[it] == 'P'.code.toByte() && this[it + 1] == 'K'.code.toByte() && this[it + 2] == 3.toByte() && this[it + 3] == 4.toByte() }

    @Test
    fun noVisibleWindowsGivesEmptyList() = runTest {
        BugReportFile.open(report(), dir.resolve("cache")).use { f -> assertEquals(emptyList(), readVisibleWindows(f)) }
    }
}
