package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.ViewNode
import com.programmersbox.scrcpyviewer.bugreport.WindowDump
import com.programmersbox.scrcpyviewer.bugreport.sections.RunningData
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.RunningListTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.RunningScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.windowTitle
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The What was running section inside a report window at 360, 520, 700 and 1000 dp, one scene per width (with a
 * matching window size), read off the semantics tree. Motion is off unless a test turns it on: CI runners report
 * reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class RunningSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    private fun view(cls: String, id: String? = null, visibility: String = "visible", props: Map<String, String> = emptyMap(), children: List<ViewNode> = emptyList()) =
        ViewNode(cls, id, 100, 40, visibility, props, children)

    private val tree = view(
        "com.android.internal.policy.DecorView",
        props = mapOf("meta:__hash__" to "123", "drawing:alpha" to "1.0"),
        children = listOf(
            view("android.widget.LinearLayout", "id/content_frame", children = listOf(view("android.widget.TextView", "id/title"))),
            view("android.widget.ImageView", "id/icon", visibility = "gone", props = mapOf("text:hint" to "Search")),
        ),
    )

    private var data = RunningData(
        focusedPackage = "com.gabb.launcherphone",
        activity = "app.lawnchair.LawnchairLauncher",
        taskId = 9,
        resumed = true,
        notifications = 0,
        windows = listOf(
            WindowDump("d7780d0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher", tree, null, 12_345),
            WindowDump("c96de9d com.android.systemui.ImageWallpaper", null, "Empty window dump"),
        ),
    )

    private var primary = Color.Unspecified

    private fun scene(width: Int, reduceMotion: Boolean = true, block: SceneDriver.() -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, 700)
        }
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                primary = MaterialTheme.colorScheme.primary
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Running,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { RunningScreen(data) }
                        }
                    }
                }
            }
        })
        try {
            d.frames(120)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SemanticsNode.allTexts(): List<String> = texts() + children.flatMap { it.allTexts() }
    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    /** Presses the clickable row whose texts include one starting with [prefix]; no frames after. */
    private fun SceneDriver.press(prefix: String) {
        nodes().filter { SemanticsActions.OnClick in it.config && it.allTexts().any { t -> t.startsWith(prefix) } }
            .last().config[SemanticsActions.OnClick].action!!.invoke()
    }

    /** Renders frames until every placed node's bounds hold for 5 frames in a row (at most 600), so no fixed count races an animation. */
    private fun SceneDriver.settle() {
        var last = nodes().map { it.bounds() }
        var steady = 0
        repeat(600) {
            frame()
            val now = nodes().map { it.bounds() }
            steady = if (now == last) steady + 1 else 0
            last = now
            if (steady >= 5) return
        }
        error("the layout never settled")
    }

    private fun SceneDriver.click(prefix: String) {
        press(prefix)
        frames(60)
    }

    /** Every visible text of six or more characters is inside the window and at least 40 px wide, or shown whole. */
    private fun SceneDriver.assertTextsFit(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > 700 || b.bottom < 0) continue
            assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: \"$t\" inside the window ($b)")
            if (b.width >= 40f) continue
            val layout = n.layout()
            val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                layout.lineCount == 1 && !layout.isLineEllipsized(0) && b.width >= natural - 0.5f,
                "$w: \"$t\" not squeezed (${b.width} px, needs $natural)",
            )
        }
    }

    @Test
    fun factsAt360To1000() {
        for (w in widths) scene(w) {
            for (label in listOf("Focused app", "com.gabb.launcherphone", "Activity", "Task", "#9 · resumed", "Notifications posted", "0")) {
                assertTrue(text(label).isNotEmpty(), "$w: \"$label\" shown")
            }
            assertTextsFit(w)
        }
    }

    @Test
    fun windowTitlesAreShortNames() {
        assertEquals("LawnchairLauncher", windowTitle("d7780d0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher"))
        assertEquals("ImageWallpaper", windowTitle("c96de9d com.android.systemui.ImageWallpaper"))
        assertEquals("visible_windows.zip", windowTitle("visible_windows.zip"))
    }

    @Test
    fun windowExpandsToItsTree() {
        for (w in widths) scene(w) {
            assertTrue(text("LinearLayout").isEmpty(), "$w: closed at first")
            click("LawnchairLauncher")
            for (cls in listOf("DecorView", "LinearLayout", "ImageView")) assertTrue(text(cls).isNotEmpty(), "$w: $cls row")
            assertTrue(text("gone").isNotEmpty(), "$w: the gone pill")
            val id = assertNotNull(text("id/content_frame").singleOrNull(), "$w: the id")
            // Its glyphs are drawn in the primary color.
            val b = id.bounds()
            val pixels = snapshot()
            val drawn = (b.left.toInt() until b.right.toInt()).any { x ->
                (b.top.toInt() until b.bottom.toInt()).any { y -> pixels[x, y].near(primary) }
            }
            assertTrue(drawn, "$w: the id in the primary color")
            assertTextsFit(w)
        }
    }

    private fun Color.near(o: Color) = abs(red - o.red) < 0.08f && abs(green - o.green) < 0.08f && abs(blue - o.blue) < 0.08f

    @Test
    fun nestedExpandCollapse() {
        scene(1000, reduceMotion = false) {
            fun wallpaperTop() = text("ImageWallpaper").single().bounds().top
            val closed = wallpaperTop()
            click("LawnchairLauncher")
            click("LinearLayout")
            assertTrue(text("TextView").isNotEmpty(), "the nested child shown")
            val open = wallpaperTop()
            assertTrue(open > closed + 50f, "the open tree pushes the next window down ($closed to $open)")
            press("LawnchairLauncher")
            frames(4)
            val mid = wallpaperTop()
            assertTrue(mid > closed && mid < open, "the next window glides up: $mid strictly between $closed and $open")
            frames(60)
            assertEquals(closed, wallpaperTop(), "settled where it started")
            assertTrue(text("TextView").isEmpty() && text("LinearLayout").isEmpty(), "child rows gone")
        }
    }

    /** The clickable row whose texts include [label]: its role, state and its chevron's description. */
    private fun SceneDriver.rowSemantics(label: String): Triple<Role?, String?, List<String>> {
        val row = nodes().last { SemanticsActions.OnClick in it.config && label in it.allTexts() }
        fun SemanticsNode.descriptions(): List<String> =
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + children.flatMap { it.descriptions() }
        return Triple(
            row.config.getOrNull(SemanticsProperties.Role),
            row.config.getOrNull(SemanticsProperties.StateDescription),
            row.descriptions(),
        )
    }

    @Test
    fun windowAndViewRowsAreExpandableButtons() {
        scene(700) {
            assertEquals(Triple(Role.Button, "Collapsed", listOf("Expand")), rowSemantics("LawnchairLauncher"))
            click("LawnchairLauncher")
            assertEquals(Triple(Role.Button, "Expanded", listOf("Collapse")), rowSemantics("LawnchairLauncher"))
            assertEquals(Triple(Role.Button, "Expanded", listOf("Collapse")), rowSemantics("DecorView"), "the open root")
            assertEquals(Triple(Role.Button, "Collapsed", listOf("Expand")), rowSemantics("ImageView"))
            click("ImageView")
            assertEquals(Triple(Role.Button, "Expanded", listOf("Collapse")), rowSemantics("ImageView"))
            // A window that could not be read is no button.
            assertTrue(nodes().none { SemanticsActions.OnClick in it.config && "ImageWallpaper" in it.allTexts() })
        }
    }

    @Test
    fun failedWindowShowsMessage() {
        for (w in widths) scene(w) {
            assertTrue(text("Couldn't read this window (Empty window dump)").isNotEmpty(), "$w: the error line")
            assertTrue(text("ImageWallpaper").isNotEmpty(), "$w: its short name")
            assertTextsFit(w)
        }
    }

    @Test
    fun propertiesOnRowExpand() {
        scene(700) {
            click("LawnchairLauncher")
            assertTrue(text("drawing:alpha: 1.0").isNotEmpty(), "the open root's properties")
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("meta:") } }, "meta: bookkeeping left out")
            assertTrue(text("text:hint: Search").isEmpty(), "closed view's properties hidden")
            click("ImageView")
            assertTrue(text("text:hint: Search").isNotEmpty(), "the opened view's properties")
            click("ImageView")
            assertTrue(text("text:hint: Search").isEmpty(), "closed again")
        }
    }

    @Test
    fun deepTreeScrollsSidewaysInsideItself() {
        var deep = view("android.view.Leaf")
        for (i in 11 downTo 0) deep = view("android.view.Level$i", children = listOf(deep))
        data = data.copy(windows = listOf(WindowDump("1a2b3c4 com.example/com.example.Deep", deep, null)))
        scene(360) {
            click("Deep")
            // Deeper rows land under the fold: scroll the page down (the list's own scroll action, so no platform's
            // wheel step matters) until each is on screen, then wait for the layout to stop moving.
            fun onScreen(label: String) {
                repeat(60) {
                    val row = text(label).singleOrNull()
                    if (row != null && row.bounds().bottom < 690f) return
                    val page = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == RunningListTag }
                    page.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 100f)
                    settle()
                }
            }
            // The root (Level0) opens with its window.
            for (i in 1..11) {
                onScreen("Level$i")
                press("Level$i")
                settle()
            }
            onScreen("Leaf")
            val leaf = text("Leaf").single()
            val list = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == RunningListTag }
            assertTrue(list.bounds().right <= 360.5f, "the page itself is not wider than the window")
            // Each line of the tree scrolls sideways; the deepest one reaches past the tree's width.
            val lines = nodes().filter { SemanticsProperties.HorizontalScrollAxisRange in it.config }
            val leafLine = lines.single { "Leaf" in it.allTexts() }
            val range = leafLine.config[SemanticsProperties.HorizontalScrollAxisRange]
            assertTrue(range.maxValue() > 0f, "the tree is wider than its card at 360 (${range.maxValue()})")
            val before = leaf.bounds().left
            val rootBefore = text("Level11").single().bounds().left
            // A scroll can't be sent as a horizontal wheel in a test scene; the semantics action scrolls the same state.
            leafLine.config[SemanticsActions.ScrollBy].action!!.invoke(60f, 0f)
            settle()
            assertEquals(before - 60f, text("Leaf").single().bounds().left, "the deepest line moved left")
            assertEquals(rootBefore - 60f, text("Level11").single().bounds().left, "every line of the tree moves with it")
            assertEquals(list.bounds(), nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == RunningListTag }.bounds(), "the page stays put")
        }
    }

    @Test
    fun sizeHidesUnder520() {
        scene(360) { assertTrue(text("13 KB").isEmpty(), "no size at 360") }
        for (w in listOf(520, 700, 1000)) scene(w) { assertTrue(text("13 KB").isNotEmpty(), "the size at $w") }
    }
}
