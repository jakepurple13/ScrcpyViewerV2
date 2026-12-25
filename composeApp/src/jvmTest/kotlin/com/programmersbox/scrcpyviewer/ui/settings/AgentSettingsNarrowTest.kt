package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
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
import com.programmersbox.scrcpyviewer.actions.AiTool
import com.programmersbox.scrcpyviewer.agent.ActivityEvent
import com.programmersbox.scrcpyviewer.agent.AgentConfigStatus
import com.programmersbox.scrcpyviewer.agent.AgentSession
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentTab
import com.programmersbox.scrcpyviewer.agent.SessionMode
import com.programmersbox.scrcpyviewer.agent.ServerState
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.endlessAnimationsHeld
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Settings › AI's tabs at 360, 520, 700 and 1000 dp windows, a new scene per width (an offscreen scene's
 * LocalWindowInfo never changes size): every tab's text keeps its room, the master switch stays inside the window,
 * and under a 520 dp pane only the selected tab shows its label (none when even that one would not fit). Motion is passed explicitly: CI reports reduce motion.
 */
class AgentSettingsNarrowTest {
    private val windows = listOf(360, 520, 700, 1000)
    private val now = Instant.parse("2026-12-03T10:00:00Z")

    private val state = SettingsUiState(
        settings = Settings(agent = AgentSettings(enabled = true, key = "sv_abcdefghijklmnopqrstuvwxyz3f9a", extraSecretNames = listOf("X-Api-Key"))),
        agent = AgentUiState(
            server = ServerState.Listening(50000, fellBack = true),
            sessions = listOf(AgentSession("1", "claude-code", now, now)),
            activity = listOf(
                ActivityEvent(now, "claude-code", "list_requests", "com.example.shop → 2 requests", false),
                ActivityEvent(now, null, "auth", "Refused (wrong key)", true, count = 3),
            ),
            tools = listOf(
                AgentToolRow(AiTool.Claude, AgentConfigStatus.Added),
                AgentToolRow(AiTool.Gemini, AgentConfigStatus.NeedsUpdate),
                AgentToolRow(AiTool.Codex, AgentConfigStatus.NotAdded),
            ),
            snippet = "{}",
        ),
    )

    /** Settings › AI in a [window] dp window (its content gives up the 60 dp rail and its divider). */
    private fun scene(window: Int, block: SceneDriver.(content: Int) -> Unit) = onEdt {
        val content = window - 61
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(window, 7000)
        }
        val d = SceneDriver(ImageComposeScene(1280, 7000, Density(1f), endlessAnimationsHeld) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides false, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(content.dp).height(7000.dp)) {
                            SettingsContent(state, UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), SettingsActions())
                        }
                    }
                }
            }
        })
        try {
            d.framesUntilStill(150)
            d.block(content)
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described(label: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    private fun SemanticsNode.isTab() = config.getOrNull(SemanticsProperties.Role) == Role.Tab

    private fun SemanticsNode.displayed(width: Int): Boolean {
        val laid = Rect(positionInRoot, size.toSize())
        return laid.width > 0f && laid.height > 0f && boundsInRoot.width > 0f && boundsInRoot.height > 0f &&
            laid.left >= -0.5f && laid.right <= width + 0.5f
    }

    /** The AI page's tabs (the settings sidebar's categories are tabs too). */
    private fun SceneDriver.tabs() = nodes().filter { n -> n.isTab() && AgentTab.entries.any { n.described(it.title) } }

    private fun SceneDriver.open(tab: String) {
        val node = assertNotNull(tabs().firstOrNull { it.described(tab) }, "no $tab tab")
        node.config[SemanticsActions.OnClick].action?.invoke()
        framesUntilStill(150)
    }

    /** The labels the tabs show as text, visible and at least half drawn. */
    private fun SceneDriver.tabLabels(): List<String> = tabs().flatMap { tab ->
        fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
        tab.all().filter { it.texts().isNotEmpty() && it.boundsInRoot.width > 4f }.flatMap { it.texts() }
    }.distinct()

    private fun SceneDriver.assertNoShortTexts(where: String) {
        val squeezed = nodes().filter { node ->
            if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "$where: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
    }

    private fun SemanticsNode.unclippedRight() = positionInRoot.x + size.width

    /** No text of the AI page wraps inside a word ("Networ / k capture"): every line ends at a space or hyphen. */
    private fun SceneDriver.assertNoMidWordBreaks(where: String) {
        val broken = nodes().filter { it.boundsInRoot.height > 0f }.mapNotNull { node ->
            // A URL has no spaces to wrap at.
            val text = node.texts().singleOrNull()?.takeIf { "://" !in it } ?: return@mapNotNull null
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val l = layouts.singleOrNull() ?: return@mapNotNull null
            text.takeIf {
                (0 until l.lineCount - 1).any { i ->
                    val end = l.getLineEnd(i)
                    end in 1 until text.length && !text[end - 1].isWhitespace() && text[end - 1] != '-' && !text[end].isWhitespace()
                }
            }
        }
        assertTrue(broken.isEmpty(), "$where: texts broken inside a word: $broken")
    }

    @Test
    fun `every tab fits at every width`() {
        for (window in windows) scene(window) { content ->
            for (tab in listOf("Overview", "Phone", "Network", "Connection")) {
                open(tab)
                val where = "$tab at $window"
                assertNoShortTexts(where)
                assertTrue(nodes().any { it.described("Agent access") && it.displayed(content) }, "$where: the master switch is inside the window")
                assertNoMidWordBreaks(where)
                // Every switch (tools, groups, settings) inside the window, not pushed past the card's edge.
                for (n in nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Switch && it.boundsInRoot.height > 0f }) {
                    assertTrue(n.displayed(content), "$where: a switch ${n.unclippedRight()} past $content")
                }
                for (t in tabs()) assertTrue(t.displayed(content), "$where: tab ${t.config.getOrNull(SemanticsProperties.ContentDescription)} inside the window")
            }
        }
    }

    @Test
    fun `the session mode row and its choice stay inside at every width`() {
        for (window in windows) scene(window) { content ->
            open("Overview")
            val where = "Overview at $window"
            assertTrue(nodes().any { SESSION_MODE_TITLE in it.texts() && it.displayed(content) }, "$where: the title shows")
            val tag = sessionModeTag(SessionMode.Ask)
            val chosen = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            assertTrue(chosen.any { it.displayed(content) }, "$where: the selected choice is inside the window")
            assertTrue(nodes().any { sessionModeHint(SessionMode.Ask) in it.texts() && it.displayed(content) }, "$where: the hint shows")
        }
    }

    @Test
    fun `a change row's Off, Ask and Allow stay inside at every width`() {
        for (window in windows) scene(window) { content ->
            open("Network")
            val where = "Network at $window"
            // The menu form describes only the selected level, so finding Allow finds the selected one there too.
            val allow = nodes().filter {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { d -> d == "Start, stop and pick apps: Allow" } == true
            }
            assertTrue(allow.any { it.displayed(content) }, "$where: the selected level is inside the window")
        }
    }

    /** The width of [tab]'s label text as it shows when selected. */
    private fun SceneDriver.labelWidth(tab: String): Int {
        fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
        val node = assertNotNull(tabs().firstOrNull { it.described(tab) }, "no $tab tab")
        return assertNotNull(node.all().firstOrNull { it.texts() == listOf(tab) }, "$tab shows no label").size.width
    }

    private fun SceneDriver.paneWidth(): Int =
        assertNotNull(nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == AgentTabContentTag }).size.width

    @Test
    fun `only the selected tab has a label under 520, when the room left after the other icons holds it`() {
        val tested = listOf("Overview", "Phone", "Connection")
        // Each label's width as the selected tab shows it, read in a wide window: no font width is assumed (Linux's
        // is wider than macOS's).
        val widths = mutableMapOf<String, Int>()
        scene(1000) {
            for (t in tested) {
                open(t)
                widths[t] = labelWidth(t)
            }
        }
        for (window in windows) scene(window) {
            for (selected in tested) {
                open(selected)
                val labels = tabLabels()
                if (window >= 1000) {
                    assertEquals(AgentTab.entries.map { it.title }.sorted(), labels.sorted(), "at $window")
                    continue
                }
                assertTrue(labels.all { it == selected }, "at $window, $selected: only the selected tab has a label, got $labels")
                // The other three tabs take an icon's room each; the selected one gets the rest.
                val icon = AgentTabIconMinWidth.value.toInt()
                val room = paneWidth() - 3 * icon
                val need = icon + AgentTabLabelGap.value.toInt() + widths.getValue(selected)
                if (need + 1 <= room) {
                    assertEquals(listOf(selected), labels, "at $window: $selected's label ($need) fits the room left ($room)")
                }
            }
        }
    }

    @Test
    fun `the Phone tab opens its first group and keeps the legend inside`() {
        for (window in windows) scene(window) { content ->
            open("Phone")
            val where = "Phone at $window"
            assertTrue(nodes().any { it.described("Hide Logs and bug reports tools") }, "$where: the first group starts open")
            for (g in listOf("Screen", "Apps", "Files", "Device", "Quick actions")) {
                assertTrue(nodes().any { it.described("Show $g tools") }, "$where: $g starts closed")
            }
            for (g in listOf("Logs and bug reports", "Screen", "Apps", "Files", "Device", "Quick actions")) {
                val n = assertNotNull(nodes().firstOrNull { it.described("Show $g tools") || it.described("Hide $g tools") }, "$where: $g group")
                assertTrue(n.displayed(content), "$where: $g group inside the window")
            }
            // Opening the private-data groups keeps their switches and tags inside the window.
            // Opening every other group shows the Changes switches too.
            for (g in listOf("Screen", "Apps", "Files", "Device", "Quick actions")) {
                assertNotNull(nodes().firstOrNull { it.described("Show $g tools") }, "$where: $g opens").config[SemanticsActions.OnClick].action?.invoke()
                framesUntilStill(150)
            }
            for (title in listOf(
                "Clear logcat", "Screenshots", "Screen recording", "Tap, swipe and type", "App databases", "Open, stop and reset apps",
                "Copy files from the phone", "Copy files to the phone", "Change device settings", "Run quick actions",
            )) {
                val n = assertNotNull(nodes().firstOrNull { title in it.texts() && it.boundsInRoot.height > 0f }, "$where: row $title; have ${nodes().flatMap { it.texts() }}")
                assertTrue(n.displayed(content), "$where: row $title inside the window")
            }
            assertNoShortTexts(where)
            for (tag in listOf("Changes")) {
                val tags = nodes().filter { tag in it.texts() && it.boundsInRoot.height > 0f }
                assertTrue(tags.size >= 7, "$where: every Changes switch has its tag, got ${tags.size}")
                for (t in tags) assertTrue(t.displayed(content), "$where: tag $tag inside the window")
            }
            for (line in listOf("only looks.", "can show private things.", "changes the phone or your emulators. Each one is Off, Ask or Allow.")) {
                val n = assertNotNull(nodes().firstOrNull { line in it.texts() }, "$where: legend line $line")
                assertTrue(n.displayed(content), "$where: legend line $line inside the window")
            }
        }
    }
}
