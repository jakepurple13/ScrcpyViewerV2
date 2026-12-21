package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap

/** The sheet's six-segment tab control, its slide between tabs and the Files badge. */
@OptIn(ExperimentalComposeUiApi::class)
class SheetTabsTest {
    private fun SceneDriver.nodes(merged: Boolean = false): List<SemanticsNode> {
        val all = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            all += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(if (merged) it.rootSemanticsNode else it.unmergedRootSemanticsNode) }
        return all
    }

    private fun SceneDriver.texts(): Map<String, SemanticsNode> = nodes().mapNotNull { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text?.let { it to node }
    }.toMap()

    private fun SceneDriver.described(description: String): SemanticsNode? = nodes().firstOrNull {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true
    }

    private fun SceneDriver.click(node: SemanticsNode) {
        val at = node.boundsInRoot.center
        scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = PointerButton.Primary)
        frames(5)
    }

    private fun panel(
        state: () -> QuickActionsUiState,
        events: MutableList<QuickActionEvent>,
        motion: Boolean = true,
        rowWidth: androidx.compose.ui.unit.Dp? = null,
        /** Wide enough for the sheet widths a test asks for (the sheet never passes the scene). */
        sceneWidth: Int = 600,
    ): SceneDriver =
        SceneDriver(ImageComposeScene(sceneWidth, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) { QuickActionsPanel(state(), { events += it }, console = null, rowWidth = rowWidth, motion = motion) }
            }
        }).also { it.frames(5) }

    @Test
    fun `slide enters from the right to a later tab and from the left to an earlier one`() = onEdt {
        var tab by mutableStateOf(SheetTab.Actions)
        val driver = SceneDriver(ImageComposeScene(600, 200, Density(1f)) {
            Surface(Modifier.fillMaxSize()) {
                AnimatedContent(tab, transitionSpec = { slideTransform(initialState, targetState, Density(1f)) }) {
                    Text(it.name)
                }
            }
        })
        driver.frames(40)
        val rest = checkNotNull(driver.texts()["Actions"]).positionInRoot.x

        fun enterOffset(to: SheetTab): Float {
            tab = to
            driver.frames(3)
            val entering = checkNotNull(driver.texts()[to.name]).positionInRoot.x - rest
            driver.frames(60)
            return entering
        }

        for (from in SheetTab.entries) for (to in SheetTab.entries) {
            if (from == to) continue
            if (tab != from) enterOffset(from)
            val offset = enterOffset(to)
            if (to.ordinal > from.ordinal) {
                assertTrue(offset > 0f, "$from to $to enters from the right")
            } else {
                assertTrue(offset < 0f, "$from to $to enters from the left")
            }
        }
    }

    @Test
    fun `the tabs run Actions, Apps, Files, Data, Network, Logcat, Links, Macros, Shell, Inspect`() {
        assertEquals(
            listOf("Actions", "Apps", "Files", "Data", "Network", "Logcat", "Links", "Macros", "Shell", "Inspect"),
            SheetTab.entries.map { it.label() },
        )
    }

    @Test
    fun `ten tabs, Logcat selects, and the header follows the tab`() = onEdt {
        val events = mutableListOf<QuickActionEvent>()
        var state by mutableStateOf(QuickActionsUiState(open = true, enabled = true))
        val driver = panel({ state }, events)

        val tabs = driver.nodes(merged = true).filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
        // At the Actions tab's 280 dp the segments show icons, each named by its icon.
        assertEquals(
            listOf("Actions", "Apps", "Files", "Data", "Network", "Logcat", "Links", "Macros", "Shell", "Inspect"),
            tabs.map {
                it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
                    ?: it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
                    ?: error("tab without a name")
            },
        )
        assertTrue("Runs adb shell on this device" in driver.texts())

        driver.click(tabs[SheetTab.Files.ordinal])
        assertEquals(listOf<QuickActionEvent>(QuickActionEvent.SelectTab(SheetTab.Files)), events)

        state = state.copy(tab = SheetTab.Files)
        driver.frames(5)
        assertTrue("Browse and move files on this device" in driver.texts())
        assertNull(driver.texts()["Runs adb shell on this device"])
        // No Files tab content: there is no adb, and the tab says so instead of showing nothing.
        assertTrue("adb isn’t available" in driver.texts(), driver.texts().keys.toString())

        events.clear()
        driver.click(tabs[SheetTab.Logcat.ordinal])
        assertEquals(listOf<QuickActionEvent>(QuickActionEvent.SelectTab(SheetTab.Logcat)), events)
        state = state.copy(tab = SheetTab.Logcat)
        driver.frames(40)
        assertTrue("Live log from this device" in driver.texts())
        assertNull(driver.texts()["Browse and move files on this device"])
        // No logcat controller means no adb, said the same way.
        assertTrue("adb isn’t available" in driver.texts(), driver.texts().keys.toString())
    }

    private fun busy(tab: SheetTab, logcatPopped: Boolean) = QuickActionsUiState(
        open = true, enabled = true, tab = tab, consoleRunning = true, filesTransfersRunning = 2,
        logcatPopped = logcatPopped, logcatLive = logcatPopped,
    )

    @Test
    fun `at the Actions width the tabs are compact, with the Shell dot and the Files badge on their icons`() = onEdt {
        assertSegmentsFit(QUICK_ACTIONS_WIDTH.value.toInt(), busy(SheetTab.Actions, logcatPopped = false), compact = true)
    }

    @Test
    fun `at the Actions width a two-digit Files count still fits on its icon`() = onEdt {
        assertSegmentsFit(QUICK_ACTIONS_WIDTH.value.toInt(), busy(SheetTab.Actions, logcatPopped = false).copy(filesTransfersRunning = 12), compact = true)
    }

    @Test
    fun `compact, the selected Files segment shows its name after the badged icon`() = onEdt {
        assertSegmentsFit(QUICK_ACTIONS_WIDTH.value.toInt(), busy(SheetTab.Files, logcatPopped = false), compact = true, rowWidth = 344.dp)
    }

    @Test
    fun `at the Actions width a popped Logcat segment shows the window icon with the live badge instead`() = onEdt {
        assertSegmentsFit(QUICK_ACTIONS_WIDTH.value.toInt(), busy(SheetTab.Actions, logcatPopped = true), logcatIconOnly = true, compact = true)
    }

    @Test
    fun `just above 380 dp the tabs are icons only, and the compact ones below`() = onEdt {
        assertSegmentsFit(380, busy(SheetTab.Actions, logcatPopped = false).copy(widths = SheetWidths(actions = 380.dp)), icons = true)
        assertSegmentsFit(379, busy(SheetTab.Actions, logcatPopped = false).copy(widths = SheetWidths(actions = 379.dp)), compact = true)
    }

    @Test
    fun `compact, the selected segment springs wider and the highlight follows it`() = onEdt {
        var state by mutableStateOf(QuickActionsUiState(open = true, enabled = true))
        // A 344 dp row: every tab's sheet is 280 dp (full), so the tabs stay compact across the switch.
        val driver = panel({ state }, mutableListOf(), rowWidth = 344.dp)
        fun tabs() = driver.nodes(merged = true).filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
        driver.frames(60)
        val wide = tabs()[SheetTab.Actions.ordinal].boundsInRoot.width
        val narrow = tabs()[SheetTab.Apps.ordinal].boundsInRoot.width
        assertEquals(2.2f, wide / narrow, 0.1f)
        state = state.copy(tab = SheetTab.Apps)
        driver.frames(4)
        val mid = tabs()[SheetTab.Apps.ordinal].boundsInRoot.width
        assertTrue(mid > narrow + 1f && mid < wide - 1f, "the Apps segment springs wider: $narrow, $mid, $wide")
        driver.frames(60)
        assertEquals(wide, tabs()[SheetTab.Apps.ordinal].boundsInRoot.width, 1f)
        // The highlight (the surface color) fills the selected segment, not the old one.
        val pixels = driver.snapshot()
        val surface = androidx.compose.material3.lightColorScheme().surface
        fun colorAt(r: androidx.compose.ui.geometry.Rect) = pixels[(r.left + 6).toInt(), r.center.y.toInt()]
        val apps = tabs()[SheetTab.Apps.ordinal].boundsInRoot
        val actions = tabs()[SheetTab.Actions.ordinal].boundsInRoot
        assertTrue(colorAt(apps) != colorAt(actions), "only the selected segment is highlighted")
    }

    @Test
    fun `at the Shell and Links width the eight segments show icons`() = onEdt {
        assertSegmentsFit(QUICK_ACTIONS_LINKS_WIDTH.value.toInt(), busy(SheetTab.Links, logcatPopped = false), icons = true)
    }

    @Test
    fun `icons replace names just under 50 dp a segment, and names come back from 50 dp`() = onEdt {
        // A segment is (sheet - drag bar - side paddings - track padding) / 10: 50 dp at 538 dp.
        fun tabNames(width: Int): List<String?> {
            val driver = SceneDriver(ImageComposeScene(width, 400, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        QuickActionsPanel(QuickActionsUiState(open = true, enabled = true, widths = SheetWidths(actions = width.dp)), {}, console = null)
                    }
                }
            })
            driver.frames(30)
            return driver.nodes(merged = true).filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
                .map { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }
                .also { driver.scene.close() }
        }
        assertEquals(List(10) { null }, tabNames(537), "537 dp: icons")
        assertEquals(SheetTab.entries.map { it.label() }, tabNames(538), "538 dp: names")
    }

    @Test
    fun `at the Shell width a popped Logcat segment shows the window icon with the live badge instead`() = onEdt {
        assertSegmentsFit(QUICK_ACTIONS_SHELL_WIDTH.value.toInt(), busy(SheetTab.Shell, logcatPopped = true), logcatIconOnly = true, icons = true)
    }

    @Test
    fun `segment labels fit at the Logcat width, the popped Logcat segment as its window icon`() = onEdt {
        assertSegmentsFit(QUICK_ACTIONS_LOGCAT_WIDTH.value.toInt(), busy(SheetTab.Logcat, logcatPopped = true), logcatIconOnly = true)
    }

    @Test
    fun `at 900 dp the popped Logcat segment shows its label with the window icon and live dot`() = onEdt {
        // 900 dp, not 800: Linux's wider DejaVu Sans needs 54 px for the selected "Logcat" plus 32 for the dot, the icon
        // and their gaps, so it rightly falls back to the window icon at 800 dp with nine segments (about 89 dp each).
        // At 900 dp (100 dp a segment) the label fits on every CI font.
        val state = busy(SheetTab.Logcat, logcatPopped = true)
        assertSegmentsFit(900, state.copy(widths = state.widths.with(SheetTab.Logcat, 900.dp)))
    }

    private fun assertSegmentsFit(
        width: Int,
        state: QuickActionsUiState,
        logcatIconOnly: Boolean = false,
        icons: Boolean = false,
        compact: Boolean = false,
        /** The content row the sheet sits in; 344 dp makes every tab's sheet 280 dp (SheetPlacement.Full). */
        rowWidth: androidx.compose.ui.unit.Dp? = null,
    ) {
        val driver = SceneDriver(ImageComposeScene(width, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) { QuickActionsPanel(state, {}, console = null, rowWidth = rowWidth) }
            }
        })
        driver.frames(60) // the Files badge has scaled in
        val tabs = driver.nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
        assertEquals(SheetTab.entries.size, tabs.size)
        fun descendants(n: SemanticsNode): List<SemanticsNode> = n.children.flatMap { listOf(it) + descendants(it) }
        fun SemanticsNode.description() = config.getOrNull(SemanticsProperties.ContentDescription)?.first()
        for (tab in tabs) {
            if (logcatIconOnly && tab === tabs[SheetTab.Logcat.ordinal]) {
                // The label gave way to the window icon, which names the segment; the dot is a badge on its corner.
                val nodes = descendants(tab)
                // Read out as merged: the hidden label sits under a node that replaces its semantics.
                val merged = driver.nodes(merged = true).filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }[SheetTab.Logcat.ordinal]
                assertNull(merged.config.getOrNull(SemanticsProperties.Text), "the hidden label is not read out")
                assertEquals(listOf("Logcat, open in its own window", "Logcat running"), merged.config.getOrNull(SemanticsProperties.ContentDescription))
                assertTrue(nodes.none { it.description() == "In its own window" }, "no icon beside the label")
                val icon = checkNotNull(nodes.firstOrNull { it.description() == "Logcat, open in its own window" }) { "the window icon" }
                val dot = checkNotNull(nodes.firstOrNull { it.description() == "Logcat running" }) { "the live badge" }
                assertEquals(14f, icon.boundsInRoot.width)
                assertTrue(dot.boundsInRoot.width >= 6f, "the badge is squeezed to ${dot.boundsInRoot.width} px")
                for (n in listOf(icon, dot)) {
                    val b = n.boundsInRoot
                    assertTrue(b.left >= tab.boundsInRoot.left && b.right <= tab.boundsInRoot.right, "${n.description()} spills out at $width")
                    assertTrue(b.top >= tab.boundsInRoot.top, "${n.description()} spills over the top at $width")
                }
                val i = icon.boundsInRoot
                assertTrue(dot.boundsInRoot.center.x > i.center.x && dot.boundsInRoot.center.y < i.center.y, "the badge sits on the top-end corner")
                continue
            }
            if (compact) {
                // Compact (under 380 dp): every segment its icon, the selected one also its name; the Shell dot and
                // the Files badge sit on the icon's top-end corner, inside the segment.
                val nodes = descendants(tab)
                val segment = SheetTab.entries[tabs.indexOf(tab)]
                val label = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == segment.label() }
                // The selected segment's name names it; the others' icons do (16 dp, inside the segment).
                val icon = nodes.firstOrNull { it.description() == segment.label() }
                if (segment == state.tab) {
                    assertNotNull(label, "the selected ${segment.label()} shows its name")
                    assertTrue(label.boundsInRoot.right <= tab.boundsInRoot.right + 0.5f, "${segment.label()} name spills out at $width")
                } else {
                    assertNull(label, "${segment.label()} shows no name")
                    assertNotNull(icon, "the ${segment.label()} icon names it")
                    assertEquals(16f, icon.boundsInRoot.width, "${segment.label()} icon width")
                    assertTrue(icon.boundsInRoot.left >= tab.boundsInRoot.left && icon.boundsInRoot.right <= tab.boundsInRoot.right, "${segment.label()} icon spills out at $width")
                }
                val extras = nodes.filter { it.description() == "Command running" || it.description()?.endsWith("transfers running") == true }
                for (extra in extras) {
                    val b = extra.boundsInRoot
                    assertTrue(b.left >= tab.boundsInRoot.left && b.right <= tab.boundsInRoot.right && b.top >= tab.boundsInRoot.top, "${extra.description()} spills out of ${segment.label()}")
                    icon?.boundsInRoot?.let { i ->
                        assertTrue(b.center.x > i.center.x && b.center.y < i.center.y, "${extra.description()} sits on the ${segment.label()} icon's top-end corner")
                    }
                    if (label != null) assertTrue(label.boundsInRoot.left >= b.right - 0.5f, "${extra.description()} overlaps the ${segment.label()} name")
                }
                when (segment) {
                    SheetTab.Shell -> assertEquals(listOf("Command running"), extras.map { it.description() })
                    SheetTab.Files -> assertEquals(1, extras.size, extras.map { it.description() }.toString())
                    else -> assertEquals(emptyList(), extras.map { it.description() }, segment.label())
                }
                continue
            }
            if (icons) {
                // The icon names the segment (its hidden label is not read out); the dot and badge sit after it.
                val nodes = descendants(tab)
                val names = SheetTab.entries.map { it.label() }
                assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text in names }, "a hidden name is read out")
                val name = SheetTab.entries[tabs.indexOf(tab)].label()
                val icon = checkNotNull(nodes.firstOrNull { it.description() == name }) { "the $name icon" }
                val i = icon.boundsInRoot
                assertEquals(16f, i.width, "$name icon width")
                assertTrue(i.left >= tab.boundsInRoot.left && i.right <= tab.boundsInRoot.right, "$name icon spills out at $width")
                val extras = nodes.filter { it !== icon && it.description() != null }
                for (extra in extras) {
                    val what = extra.description()!!
                    val minWidth = when (what) { "Command running" -> 6f; else -> 16f }
                    assertTrue(extra.boundsInRoot.width >= minWidth, "$what in $name is squeezed to ${extra.boundsInRoot.width} px")
                    assertTrue(extra.boundsInRoot.right <= tab.boundsInRoot.right, "$what spills out of $name")
                    assertTrue(extra.boundsInRoot.left >= i.right, "$what overlaps the $name icon")
                }
                when (name) {
                    "Shell" -> assertEquals(listOf("Command running"), extras.map { it.description() })
                    "Files" -> assertEquals(1, extras.size, extras.map { it.description() }.toString())
                    else -> assertEquals(emptyList(), extras.map { it.description() }, name)
                }
                continue
            }
            val label = descendants(tab).first { it.config.getOrNull(SemanticsProperties.Text) != null }
            val name = label.config[SemanticsProperties.Text].first().text
            val layouts = mutableListOf<TextLayoutResult>()
            label.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            val layout = layouts.single()
            // Not hasVisualOverflow: the semantics action lays the paragraph out at the full max width, so a label that
            // fits still reports a width overflow. The label's natural width against the width it may take is exact.
            val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            val room = layout.layoutInput.constraints.maxWidth
            assertTrue(natural <= room, "$name is $natural px wide in a $room px segment")
            assertFalse(layout.didOverflowHeight, "$name is cut off")
            // The dot and the badge keep their full size and stay inside the segment, after the label.
            // The badge sits under its AnimatedVisibility's own node: search the segment, not just its children.
            val extras = descendants(tab).filter { it.config.getOrNull(SemanticsProperties.ContentDescription) != null }
            for (extra in extras) {
                val what = extra.config[SemanticsProperties.ContentDescription].first()
                val minWidth = when (what) { "Command running", "Logcat running" -> 6f; "In its own window" -> 14f; else -> 16f }
                assertTrue(extra.boundsInRoot.width >= minWidth, "$what in $name is squeezed to ${extra.boundsInRoot.width} px")
                assertTrue(extra.boundsInRoot.right <= tab.boundsInRoot.right, "$what spills out of $name")
                assertTrue(extra.boundsInRoot.left >= label.boundsInRoot.right, "$what overlaps the $name label")
            }
            when (name) {
                "Shell" -> assertEquals(listOf("Command running"), extras.map { it.config[SemanticsProperties.ContentDescription].first() })
                "Files" -> assertEquals(listOf("2 transfers running"), extras.map { it.config[SemanticsProperties.ContentDescription].first() })
                "Logcat" -> if (state.logcatPopped) {
                    assertEquals(listOf("Logcat running", "In its own window"), extras.map { it.config[SemanticsProperties.ContentDescription].first() })
                }
            }
        }
    }

    @Test
    fun `segment labels ease to the larger size as the sheet grows, without a snap`() = onEdt {
        // 620 dp: segments of 58 dp, names in the small size (under 50 dp they would be icons).
        var state by mutableStateOf(QuickActionsUiState(open = true, enabled = true, widths = SheetWidths(actions = 620.dp, database = 720.dp)))
        val driver = SceneDriver(ImageComposeScene(800, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                // Motion on explicitly: CI's macOS and Windows runners report the OS's reduce motion as on.
                Surface(Modifier.fillMaxSize()) { QuickActionsPanel(state, {}, console = null, motion = true) }
            }
        })
        driver.frames(5)
        fun labelSize(): Float {
            fun descendants(n: SemanticsNode): List<SemanticsNode> = n.children.flatMap { listOf(it) + descendants(it) }
            val label = descendants(driver.nodes().first { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab })
                .first { it.config.getOrNull(SemanticsProperties.Text) != null }
            val layouts = mutableListOf<TextLayoutResult>()
            label.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            return layouts.single().layoutInput.style.fontSize.value
        }
        val small = labelSize()
        state = state.copy(tab = SheetTab.Database) // 620 dp to 720 dp
        driver.frames(6)
        val mid = labelSize()
        driver.frames(60)
        val large = labelSize()
        assertTrue(small < large, "$small then $large")
        assertTrue(mid > small && mid < large, "mid-switch $mid is between $small and $large")
    }

    @Test
    fun `the Files badge shows the running transfer count`() = onEdt {
        var state by mutableStateOf(QuickActionsUiState(open = true, enabled = true))
        val driver = panel({ state }, mutableListOf())
        assertNull(driver.described("2 transfers running"))

        state = state.copy(filesTransfersRunning = 2)
        driver.frames(40)
        assertNotNull(driver.described("2 transfers running"))
        assertTrue("2" in driver.texts())

        state = state.copy(filesTransfersRunning = 1)
        driver.frames(40)
        assertNotNull(driver.described("1 transfer running"))

        state = state.copy(filesTransfersRunning = 0)
        driver.frames(60)
        assertNull(driver.described("1 transfer running"))
    }

    @Test
    fun `the Shell dot still shows while a command runs`() = onEdt {
        val driver = panel({ QuickActionsUiState(open = true, enabled = true, consoleRunning = true) }, mutableListOf())
        assertNotNull(driver.described("Command running"))
    }

    @Test
    fun `a narrow popped Logcat segment cross-fades its label to the icon, and back as the sheet widens`() = onEdt {
        var state by mutableStateOf(QuickActionsUiState(open = true, enabled = true)) // Actions: 280 dp
        val driver = panel({ state }, mutableListOf(), sceneWidth = 1000)
        state = state.copy(logcatPopped = true, logcatLive = true)
        driver.frames(3)
        // Mid-fade, the icon is already the segment's name (decided at once, from the width), the label is going.
        assertNotNull(driver.described("Logcat, open in its own window"))
        driver.frames(60)
        assertNotNull(driver.described("Logcat, open in its own window"))
        assertNotNull(driver.described("Logcat running"))
        assertNull(driver.described("In its own window"))

        // To the Logcat tab, widened to 900 dp: from the first frame of the sheet's growth, the label comes back with the marks
        // beside it, rather than snapping when the width gets there.
        state = state.copy(tab = SheetTab.Logcat, widths = SheetWidths(logcat = 900.dp))
        driver.frames(2)
        assertNull(driver.described("Logcat, open in its own window"))
        assertNotNull(driver.described("In its own window"))
        driver.frames(60)
        assertNotNull(driver.described("Logcat running"))
        assertEquals(14f, checkNotNull(driver.described("In its own window")).boundsInRoot.width)
    }

    @Test
    fun `segment shows the window icon, and the live dot only while running`() = onEdt {
        var state by mutableStateOf(QuickActionsUiState(open = true, enabled = true, tab = SheetTab.Logcat, widths = SheetWidths(logcat = 900.dp)))
        val driver = panel({ state }, mutableListOf(), sceneWidth = 1000)
        assertNull(driver.described("In its own window"))
        assertNull(driver.described("Logcat running"))

        state = state.copy(logcatPopped = true)
        driver.frames(3)
        // Mid-way, the icon is still growing from 0 to 14 dp.
        val growing = checkNotNull(driver.described("In its own window")).boundsInRoot.width
        assertTrue(growing < 14f, "the icon grows in, $growing px after 3 frames")
        driver.frames(60)
        assertEquals(14f, checkNotNull(driver.described("In its own window")).boundsInRoot.width)
        assertNull(driver.described("Logcat running"))

        state = state.copy(logcatLive = true)
        driver.frames(60)
        assertNotNull(driver.described("Logcat running"))

        state = state.copy(logcatLive = false)
        driver.frames(60)
        assertNull(driver.described("Logcat running"))
        assertNotNull(driver.described("In its own window"))

        state = state.copy(logcatPopped = false)
        driver.frames(60)
        assertNull(driver.described("In its own window"))
    }

    @Test
    fun `under reduced motion the Logcat segment's icon, live dot and badge snap`() = onEdt {
        // Settled sizes, from a run with motion.
        var state by mutableStateOf(QuickActionsUiState(open = true, enabled = true, tab = SheetTab.Logcat, widths = SheetWidths(logcat = 900.dp)))
        val moving = panel({ state }, mutableListOf(), sceneWidth = 1000)
        state = state.copy(logcatPopped = true, logcatLive = true)
        moving.frames(1)
        val dotMidway = checkNotNull(moving.described("Logcat running")).boundsInRoot.width
        moving.frames(60)
        val dotSize = checkNotNull(moving.described("Logcat running")).boundsInRoot.width
        assertTrue(dotMidway < dotSize, "with motion the dot scales in: $dotMidway then $dotSize")
        moving.scene.close()

        var still by mutableStateOf(QuickActionsUiState(open = true, enabled = true, tab = SheetTab.Logcat, widths = SheetWidths(logcat = 900.dp)))
        val driver = panel({ still }, mutableListOf(), motion = false, sceneWidth = 1000)
        still = still.copy(logcatPopped = true, logcatLive = true)
        driver.frames(2)
        assertEquals(14f, checkNotNull(driver.described("In its own window")).boundsInRoot.width)
        assertEquals(dotSize, checkNotNull(driver.described("Logcat running")).boundsInRoot.width)

        // Narrow (Actions): the label gives way to the icon with its badge at once, and both go at once.
        still = still.copy(tab = SheetTab.Actions)
        driver.frames(2)
        assertNull(driver.described("In its own window"))
        val badge = checkNotNull(driver.described("Logcat running")).boundsInRoot.width
        driver.frames(60)
        assertEquals(badge, checkNotNull(driver.described("Logcat running")).boundsInRoot.width)
        still = still.copy(logcatPopped = false, logcatLive = false)
        driver.frames(2)
        assertNull(driver.described("Logcat running"))
        assertNull(driver.described("Logcat, open in its own window"))
        driver.scene.close()
    }

    @Test
    fun `the highlight sits under the selected segment only`() = onEdt {
        var state by mutableStateOf(QuickActionsUiState(open = true, enabled = true))
        var scheme: ColorScheme? = null
        val driver = SceneDriver(ImageComposeScene(600, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                scheme = MaterialTheme.colorScheme
                Surface(Modifier.fillMaxSize()) { QuickActionsPanel(state, {}, console = null) }
            }
        })
        driver.frames(5)
        val colors = checkNotNull(scheme)
        for (selected in SheetTab.entries) {
            state = state.copy(tab = selected)
            driver.frames(80)
            val bitmap = driver.scene.render(100_000_000_000L + selected.ordinal * 1_000_000_000L).use { Bitmap.makeFromImage(it) }
            // A point inside each segment, at its center and above its label (or icon, at the Actions width): a name
            // may fill its segment nearly edge to edge (Linux's DejaVu Sans sets the selected "Network" 68 px wide in a
            // 70 px segment), so there is no room to probe beside it.
            val tabs = driver.nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
            assertEquals(SheetTab.entries.size, tabs.size)
            for (segment in SheetTab.entries) {
                val tab = tabs[segment.ordinal].boundsInRoot
                val label = checkNotNull(driver.texts()[segment.label()] ?: driver.described(segment.label())).boundsInRoot
                val y = tab.top + 3f
                assertTrue(y < label.top, "$segment's label starts at ${label.top}, above the probe at $y")
                val pixel = bitmap.getColor(tab.center.x.toInt(), y.toInt())
                val expected = if (segment == selected) colors.surface else colors.surfaceContainerHighest
                assertEquals(expected.toArgb(), pixel, "$segment segment while $selected is selected")
            }
        }
    }

    @Test
    fun `resizing across 50 dp a segment cross-fades icons and names over 200 ms, at once without motion`() = onEdt {
        for (motion in listOf(true, false)) {
            // 400 dp: icons only (names from 538 dp; under 380 dp the tabs are compact instead).
            var state by mutableStateOf(QuickActionsUiState(open = true, enabled = true, consoleRunning = true, widths = SheetWidths(actions = 400.dp)))
            val driver = panel({ state }, mutableListOf(), motion)
            driver.frames(30)
            // The Shell dot sits after the segment's name, all centered: its distance from the segment's center follows
            // the name's width (icon 16 dp, then the word) and the gap, so it shows the cross-fade's progress.
            fun dot(): Float {
                val shell = driver.nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }[SheetTab.Shell.ordinal]
                return checkNotNull(driver.described("Command running")).boundsInRoot.left - shell.boundsInRoot.center.x
            }
            assertNotNull(driver.described("Shell"), "icons at 400 dp")
            val start = dot()
            state = state.copy(widths = SheetWidths(actions = 560.dp)) // a resize: the sheet follows at once
            val path = listOf(start) + List(24) {
                driver.frame()
                dot()
            }
            val end = path.last()
            assertNull(driver.described("Shell"), "names at 560 dp")
            // "Shell" in the small size is only a few px wider than the 16 dp icon with Windows' fonts.
            assertTrue(end - start > 4f, "the word is wider than the icon: $start then $end")
            if (motion) {
                val steps = path.zipWithNext { a, b -> b - a }
                assertTrue(steps.all { it >= -0.5f }, "the dot moves one way: $path")
                assertTrue(steps.max() < (end - start) * 0.35f, "no frame jumps most of the way: $path")
                // A margin relative to the distance: with Windows' fonts the dot moves only about 5 px in all.
                val margin = (end - start) * 0.05f
                assertTrue(path.count { it > start + margin && it < end - margin } >= 5, "several frames in between: $path")
            } else {
                assertEquals(end, path[2], 0.5f, "without motion the names are back at once: $path")
            }
            driver.scene.close()
        }
    }

    @Test
    fun `an icon segment's name shows as a tooltip on hover`() = onEdt {
        val driver = panel({ QuickActionsUiState(open = true, enabled = true) }, mutableListOf())
        val apps = checkNotNull(driver.described("Apps")).boundsInRoot.center
        assertNull(driver.texts()["Apps"])
        driver.scene.sendPointerEvent(PointerEventType.Move, apps, type = PointerType.Mouse)
        driver.frames(2)
        driver.scene.sendPointerEvent(PointerEventType.Move, apps.copy(x = apps.x + 1f), type = PointerType.Mouse)
        val until = System.currentTimeMillis() + 10_000
        while (driver.texts()["Apps"] == null && System.currentTimeMillis() < until) {
            Thread.sleep(50)
            driver.frames(1)
        }
        assertNotNull(driver.texts()["Apps"], "the tooltip names the segment")
    }

    /** The Network segment's marks at sheet widths from compact to wide: never clipped by the segment. */
    private fun assertNetworkMarksInside(popped: Boolean, live: Boolean) {
        for (sheet in (300..800 step 20)) onEdt {
            val state = QuickActionsUiState(
                open = true, enabled = true, widths = SheetWidths(actions = sheet.dp), networkPopped = popped, networkLive = live,
            )
            // The panel fills the scene: the scene is the sheet.
            val driver = panel({ state }, mutableListOf(), sceneWidth = sheet)
            driver.frames(60)
            val tab = driver.nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }[SheetTab.Network.ordinal]
            fun inside(label: String) {
                val b = checkNotNull(driver.described(label)) { "$label at $sheet" }.boundsInRoot
                assertTrue(b.width >= 5.9f, "$label squeezed to ${b.width} px at $sheet")
                assertTrue(
                    b.left >= tab.boundsInRoot.left - 0.5f && b.right <= tab.boundsInRoot.right + 0.5f,
                    "$label spills out of the segment at $sheet: $b in ${tab.boundsInRoot}",
                )
            }
            if (live) inside("Capturing network traffic")
            if (popped) {
                val icon = driver.described("Network, open in its own window") ?: driver.described("In its own window")
                assertNotNull(icon, "the window icon at $sheet")
                inside(icon.config[SemanticsProperties.ContentDescription].first())
            }
            driver.scene.close()
        }
    }

    @Test
    fun `the Network live dot is never clipped, falling back to the corner of the icon`() =
        assertNetworkMarksInside(popped = false, live = true)

    @Test
    fun `the Network segment shows the window icon while a window is out, with the live dot`() =
        assertNetworkMarksInside(popped = true, live = true)

    @Test
    fun `a wide Network segment keeps its label beside the window icon`() = onEdt {
        val state = QuickActionsUiState(
            open = true, enabled = true, tab = SheetTab.Network, widths = SheetWidths(network = 1100.dp), networkPopped = true,
        )
        // Wide enough for ten tabs with Linux's wider font, where 900 dp gave Network no room for its icon.
        val driver = panel({ state }, mutableListOf(), sceneWidth = 1200)
        driver.frames(60)
        assertNotNull(driver.texts()["Network"], "the label stays")
        assertEquals(14f, checkNotNull(driver.described("In its own window")).boundsInRoot.width)
        assertNull(driver.described("Network, open in its own window"))
        driver.scene.close()
    }
}
