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
import com.programmersbox.scrcpyviewer.agent.ServerState
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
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
            override val containerSize get() = IntSize(window, 4000)
        }
        val d = SceneDriver(ImageComposeScene(1280, 4000, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides false, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(content.dp).height(4000.dp)) {
                            SettingsContent(state, UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), SettingsActions())
                        }
                    }
                }
            }
        })
        try {
            d.frames(150)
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
        frames(150)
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
    fun `only the selected tab has a label under 520`() {
        for (window in windows) scene(window) {
            // Whether the selected tab's label fits depends on the font (Linux's is wider), so narrow windows only
            // promise that no other tab shows one; at 360 not even the selected tab's label fits next to four icons.
            fun check(selected: String) {
                val labels = tabLabels()
                when {
                    window >= 1000 -> assertEquals(AgentTab.entries.map { it.title }.sorted(), labels.sorted(), "at $window")
                    window <= 360 -> assertEquals(emptyList(), labels, "at $window, $selected")
                    else -> assertTrue(labels.all { it == selected }, "at $window, $selected: only the selected tab has a label, got $labels")
                }
            }
            check("Overview")
            open("Connection")
            check("Connection")
        }
    }
}
