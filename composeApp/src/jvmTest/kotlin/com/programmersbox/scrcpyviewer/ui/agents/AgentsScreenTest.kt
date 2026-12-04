package com.programmersbox.scrcpyviewer.ui.agents

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.agent.AgentSession
import com.programmersbox.scrcpyviewer.agent.BoardState
import com.programmersbox.scrcpyviewer.agent.ControlRow
import com.programmersbox.scrcpyviewer.agent.RowKind
import com.programmersbox.scrcpyviewer.agent.RunMode
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.ListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Agents screen offscreen (1 px = 1 dp), read off the semantics tree. Motion is on and passed explicitly: CI
 * runners report reduce motion on. Widths are the screen's content width; the window width decides two panes (840).
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AgentsScreenTest {
    private val background = ControlRow(
        serial = "R5CX12GDWPZ", phone = "Galaxy A15", tool = "claude-code", agent = "Claude Code",
        mode = RunMode.Background, lastAction = "tapped “Search”", recordingSince = null,
    )
    private val window = ControlRow(
        serial = "39121FDJH004AB", phone = "Pixel 8", tool = "codex", agent = "Codex",
        mode = RunMode.Window, lastAction = "read logcat", recordingSince = null,
    )
    private val connected = listOf(
        AgentSession("s1", "claude-code", Instant.parse("2026-12-04T07:02:00Z"), null),
        AgentSession("s2", "codex", Instant.parse("2026-12-04T06:48:00Z"), null),
    )

    private var state by mutableStateOf(BoardState())
    private var width by mutableStateOf(0)
    private var reduceMotion = false
    private lateinit var panes: ListDetailPanes
    private lateinit var selection: AgentsSelection
    private val calls = mutableListOf<String>()
    /** Keys the screen left unhandled: they reached the Box around it. */
    private val passedOn = mutableListOf<Key>()
    private val actions = AgentsActions(
        showWindow = { calls += "show $it" },
        takeBack = { serial, tool -> calls += "take $serial $tool" },
        endSession = { calls += "end $it" },
        answer = { serial, agent, allowed -> calls += "answer $serial $agent $allowed" },
    )
    private val asking = ControlRow(
        serial = "R5CX12GDWPZ", phone = "Galaxy A15", tool = "Claude Code", agent = "Claude Code",
        mode = RunMode.Background, lastAction = null, recordingSince = null, kind = RowKind.Asking,
    )
    private val idle = ControlRow(
        serial = "R5CX12GDWPZ", phone = "Galaxy A15", tool = "", agent = "No agent",
        mode = RunMode.Background, lastAction = null, recordingSince = null, kind = RowKind.NoAgent,
    )

    private fun scene(screenWidth: Int, windowWidth: Int, start: BoardState, block: SceneDriver.() -> Unit) = onEdt {
        state = start
        width = screenWidth
        calls.clear()
        passedOn.clear()
        val driver = SceneDriver(ImageComposeScene(windowWidth, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                    Surface {
                        Box(
                            Modifier.width(width.dp).fillMaxHeight().onKeyEvent {
                                if (it.type == KeyEventType.KeyDown) passedOn += it.key
                                false
                            },
                        ) {
                            panes = rememberListDetailPanes()
                            selection = rememberAgentsSelection()
                            AgentsScreen(state, frames = { null }, actions = actions, panes = panes, selection = selection)
                        }
                    }
                }
            }
        })
        try {
            driver.frames(120)
            driver.block()
        } finally {
            driver.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced && it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SceneDriver.texts() = nodes().flatMap { it.texts() }
    private fun SceneDriver.described(label: String) =
        nodes().filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

    private fun SceneDriver.click(label: String) {
        fun SemanticsNode.has(): Boolean = label in texts() || children.any { it.has() }
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has() }, "no $label to click in ${texts()}")
        node.config[SemanticsActions.OnClick].action?.invoke()
        frames(120)
    }

    private fun SceneDriver.focus(label: String) {
        fun SemanticsNode.has(): Boolean = label in texts() || children.any { it.has() }
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.RequestFocus in it.config && it.has() }, "no $label to focus in ${texts()}")
        node.config[SemanticsActions.RequestFocus].action?.invoke()
        frame()
    }

    private fun SceneDriver.key(key: Key) {
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
            scene.sendKeyEvent(KeyEvent(key = key, type = type))
            frame()
        }
    }

    /** The height of the detail's preview-and-facts block. */
    private fun SceneDriver.besideHeight(): Float =
        nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == PREVIEW_BESIDE_TAG }.boundsInRoot.height

    /** Heights over the next [count] frames. */
    private fun SceneDriver.besideHeights(count: Int): List<Float> = (1..count).map {
        frame()
        besideHeight()
    }

    private fun SceneDriver.chipFades(): List<Float> = nodes().mapNotNull { it.config.getOrNull(AgentChipFade) }

    @Test
    fun emptyStateText() = scene(1000, 1100, BoardState()) {
        assertTrue(
            "When an agent controls a phone, in a window or in the background, it shows here." in texts(),
            "empty state in ${texts()}",
        )
    }

    @Test
    fun rowsShowPhoneAgentAndChip() = scene(1000, 1100, BoardState(listOf(background, window), connected)) {
        val t = texts()
        assertTrue("Galaxy A15" in t, "phone in $t")
        assertTrue("Claude Code · tapped “Search”" in t, "agent and last action in $t")
        assertTrue("Background" in t, "Background chip in $t")
        assertTrue("Window" in t, "Window chip in $t")
        assertTrue("Controlling a phone" in t && "Connected" in t, "sections in $t")
    }

    @Test
    fun detailButtonsFollowTheMode() = scene(1000, 1100, BoardState(listOf(background, window))) {
        // The first row is shown at first.
        var t = texts()
        assertTrue("Show window" in t && "Take back" in t && "End session" in t, "background buttons in $t")
        click("Take back")
        assertEquals(listOf("take R5CX12GDWPZ claude-code"), calls)
        click("Pixel 8")
        t = texts()
        assertTrue("Take back" in t, "Take back in $t")
        assertTrue("Show window" !in t && "End session" !in t, "a window row has only Take back: $t")
    }

    @Test
    fun narrowListFirstThenDetail() = scene(299, 360, BoardState(listOf(background, window))) {
        assertTrue("Galaxy A15" in texts(), "the list first")
        assertTrue(described("Back to list").isEmpty(), "no detail yet")
        click("Galaxy A15")
        assertTrue(described("Back to list").isNotEmpty(), "the detail slid over")
        assertTrue(panes.pushed)
        key(Key.Escape)
        frames(120)
        assertTrue(!panes.pushed, "Esc went back")
        assertTrue(described("Back to list").isEmpty(), "back on the list")
    }

    @Test
    fun escInTwoPanesKeepsTheShownPhoneAndLeavesTheKeyAlone() = scene(1000, 1100, BoardState(listOf(background, window))) {
        click("Pixel 8")
        focus("Take back")
        key(Key.Escape)
        frames(60)
        // As Devices, Presets and Actions: two panes always show a phone, so Esc has nothing to close there.
        assertEquals(window.key, selection.selected, "the picked phone stays")
        assertTrue("Pixel 8" in texts() && "Take back" in texts(), "its detail stays: ${texts()}")
        assertTrue(described("Back to list").isEmpty(), "still two panes")
        assertEquals(listOf(Key.Escape), passedOn, "Esc is not swallowed")
    }

    @Test
    fun theDetailsHeightGlidesWhenThePreviewMovesAboveTheFactsAndBack() = scene(700, 700, BoardState(listOf(background))) {
        click("Galaxy A15")
        val beside = besideHeight()
        // A narrow pane: the preview moves above the facts.
        width = 360
        val growing = besideHeights(6)
        frames(120)
        val stacked = besideHeight()
        assertTrue(stacked > beside, "stacked $stacked is taller than beside $beside")
        assertEquals(beside, growing.first(), "the flip's frame keeps the old height: $growing")
        assertTrue(growing.all { it in beside..stacked }, "never past either end yet: $growing")
        assertTrue(growing.last() > beside && growing.last() < (beside + stacked) / 2, "on its way: $growing")
        // Wide again: back beside the facts.
        width = 700
        val shrinking = besideHeights(6)
        frames(120)
        assertEquals(beside, besideHeight(), "settled beside again")
        assertEquals(stacked, shrinking.first(), "the flip's frame keeps the stacked height: $shrinking")
        assertTrue(shrinking.last() < stacked && shrinking.last() > (beside + stacked) / 2, "on its way: $shrinking")
    }

    @Test
    fun theDetailsHeightGlidesWhenItsButtonsFoldIntoOneLine() = scene(360, 360, BoardState(listOf(background))) {
        click("Galaxy A15")
        val twoLines = besideHeight()
        // A window: Show window and End session fold away, leaving Take back on one line.
        state = BoardState(listOf(background.copy(mode = RunMode.Window)))
        val heights = besideHeights(40)
        frames(120)
        val oneLine = besideHeight()
        assertTrue(oneLine < twoLines, "one line $oneLine is shorter than two $twoLines")
        assertTrue(heights.any { it < twoLines && it > oneLine }, "glides between: $heights")
        // Springs overshoot a little; a snap would jump a whole line in one frame.
        val steps = (listOf(twoLines) + heights).zipWithNext { a, b -> kotlin.math.abs(b - a) }
        assertTrue(steps.max() < (twoLines - oneLine) / 4, "no jump: $heights")
    }

    @Test
    fun underReduceMotionTheDetailsHeightSnaps() {
        reduceMotion = true
        try {
            scene(700, 700, BoardState(listOf(background))) {
                click("Galaxy A15")
                val beside = besideHeight()
                width = 360
                frame()
                val first = besideHeight()
                frames(120)
                assertTrue(first > beside, "changed at once")
                assertEquals(besideHeight(), first, "already at the stacked height")
            }
        } finally {
            reduceMotion = false
        }
    }

    @Test
    fun chipCrossFades() = scene(1000, 1100, BoardState(listOf(background))) {
        assertEquals(listOf(0f), chipFades(), "a Background chip at rest")
        state = BoardState(listOf(background.copy(mode = RunMode.Window)))
        frames(4)
        val mid = chipFades().single()
        assertTrue(mid > 0f && mid < 1f, "fading between Background and Window: $mid")
        frames(60)
        assertEquals(listOf(1f), chipFades(), "settled on Window")
    }

    @Test
    fun noticeSelectsThePhoneOnceItsRowArrives() = scene(299, 360, BoardState(listOf(window), asking = setOf("R5CX12GDWPZ"))) {
        selection.show("R5CX12GDWPZ")
        frames(30)
        assertTrue(!panes.pushed, "no row for the phone yet: the list stays")
        state = BoardState(listOf(background, window))
        frames(120)
        assertTrue(panes.pushed, "the phone's row arrived and opened")
        assertTrue("Galaxy A15" in texts() && "End session" in texts(), "its detail: ${texts()}")
    }

    @Test
    fun theOpenRowLeavingGoesBackToTheList() = scene(299, 360, BoardState(listOf(background, window))) {
        click("Galaxy A15")
        assertTrue(panes.pushed)
        state = BoardState(listOf(window))
        frames(120)
        assertTrue(!panes.pushed, "back on the list")
    }

    @Test
    fun aWaitingRowAnswersInTheApp() = scene(1000, 1100, BoardState(listOf(window), waiting = listOf(asking), asking = setOf("R5CX12GDWPZ"))) {
        val t = texts()
        assertTrue("Galaxy A15" in t && "Waiting for you" in t, "the waiting row in $t")
        assertTrue("Don't allow" in t && "Allow" in t, "both answers in $t")
        click("Allow")
        assertEquals(listOf("answer R5CX12GDWPZ Claude Code true"), calls)
        click("Don't allow")
        assertEquals("answer R5CX12GDWPZ Claude Code false", calls.last())
    }

    @Test
    fun aWaitingRowShowsAtTheNarrowestWidth() = scene(299, 360, BoardState(waiting = listOf(asking), asking = setOf("R5CX12GDWPZ"))) {
        val t = texts()
        assertTrue("Waiting for you" in t && "Allow" in t && "Don't allow" in t, "answerable from the list in $t")
        click("Allow")
        assertEquals(listOf("answer R5CX12GDWPZ Claude Code true"), calls)
    }

    @Test
    fun aNoticeClickOpensTheWaitingRow() = scene(299, 360, BoardState(listOf(window), waiting = listOf(asking), asking = setOf("R5CX12GDWPZ"))) {
        selection.show("R5CX12GDWPZ")
        frames(120)
        assertTrue(panes.pushed, "the waiting phone opened")
        assertTrue(described("Back to list").isNotEmpty())
        assertTrue("Allow" in texts() && "Don't allow" in texts(), "its detail answers too: ${texts()}")
    }

    @Test
    fun theOpenPhoneStaysOpenWhenItsQuestionBecomesControl() = scene(299, 360, BoardState(waiting = listOf(asking), asking = setOf("R5CX12GDWPZ"))) {
        click("Galaxy A15")
        assertTrue(panes.pushed)
        state = BoardState(listOf(background))
        frames(120)
        assertTrue(panes.pushed, "the same phone's new row stays open")
        assertTrue("Take back" in texts(), "now its control detail: ${texts()}")
    }

    @Test
    fun aSessionWithNoAgentOffersShowWindowAndEndSession() = scene(1000, 1100, BoardState(idle = listOf(idle))) {
        val t = texts()
        assertTrue("No agent" in t && "Background" in t, "the idle row in $t")
        assertTrue("Show window" in t && "End session" in t, "its detail in $t")
        assertTrue("Take back" !in t, "no agent to take back: $t")
        click("End session")
        assertEquals(listOf("end R5CX12GDWPZ"), calls)
        click("Show window")
        assertEquals("show R5CX12GDWPZ", calls.last())
    }
}
