package com.programmersbox.scrcpyviewer.ui.mirror.inspect.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.inspect.live.CompanionLayoutStatus
import com.programmersbox.scrcpyviewer.inspect.live.LiveState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.INSPECT_TREE_TAG
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.LayoutRead
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveUiTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val widths = listOf(360, 520, 700, 1000)
    private val now = 1_000_000L

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun SceneDriver.tagged(tag: String): SemanticsNode? =
        nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    /** Frames until [check] holds (state changes land on another thread). */
    private fun SceneDriver.until(what: String, check: () -> Boolean) {
        repeat(300) {
            if (check()) return
            frame()
            Thread.sleep(5)
        }
        error("never: $what")
    }

    /** Every text node at least 40 px wide, and inside the window's width. */
    private fun SceneDriver.textsFit(width: Int) {
        for (n in nodes()) {
            val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: continue
            if (text.isBlank()) continue
            // Unclipped: words scrolled out of the card's capped body still have their width.
            assertTrue(n.size.width >= 40, "\"$text\" squeezed to ${n.size.width} px at $width dp")
            assertTrue(n.positionInRoot.x + n.size.width <= width + 0.5f, "\"$text\" ends past $width dp")
        }
    }

    private fun live(fake: FakeLiveControl = FakeLiveControl()) = LiveLayoutState(fake, scope)

    private fun panel(width: Int, s: LiveLayoutState, read: LayoutRead = LayoutRead.Idle, lastReadAt: Long? = now - 1_400, motion: Boolean = false) =
        helpScene(width, 1400) {
            Column(Modifier.fillMaxWidth()) {
                LiveSourceRow(s, read, lastReadAt, motion, nowMs = { now })
                LiveSheetCard(s, "Pixel 8", motion)
                LiveHintCard(s, motion)
            }
        }.also { it.frames(3) }

    @Test
    fun snapshotChipShowsItsAgeAndTheLink() {
        for (w in widths) {
            val d = panel(w, live())
            assertNotNull(d.node("Snapshot"), "$w")
            assertNotNull(d.node("read 1.4 s ago"), "$w")
            assertNotNull(d.node("Make it live"), "$w")
            d.textsFit(w)
        }
    }

    @Test
    fun offerSheetShowsTheFiveGainsThePrivacyLineAndTheTickedBox() {
        for (w in widths) {
            val s = live()
            val d = panel(w, s)
            d.click("Make it live")
            d.until("offer") { d.node("Make the layout live") != null }
            d.framesUntilStill(150)
            for (t in listOf("Follows the screen", "About 30 ms a read", "Works while it moves", "Leaves your tests alone", "Faster everywhere")) {
                assertNotNull(d.node(t), "$t at $w")
            }
            assertNotNull(
                d.node(
                    "It turns on the accessibility service in Scrcpy Vwr Capture on Pixel 8. The service reads the screen " +
                        "only when Scrcpy Vwr asks, and sends it only to this computer.",
                ),
            )
            // The consent words and the tick are never hidden below the card's scroll.
            for (t in listOf("Turn off when this phone disconnects", "It turns on the accessibility service in Scrcpy Vwr Capture on Pixel 8. The service reads the screen only when Scrcpy Vwr asks, and sends it only to this computer.")) {
                val n = assertNotNull(d.node(t))
                assertEquals(n.size.height.toFloat(), n.boundsInRoot.height, 0.5f, "\"${t.take(30)}\" clipped at $w")
            }
            val tick = assertNotNull(d.node("Turn off when this phone disconnects"))
            assertNotNull(tick)
            assertTrue(s.control.offOnDisconnect.value)
            val on = assertNotNull(d.node("Turn on"))
            assertTrue(on.boundsInRoot.right <= w + 0.5f, "Turn on inside $w dp")
            d.textsFit(w)
        }
    }

    @Test
    fun eachSheetVariantHasItsPrimaryButtonInsideTheWindow() {
        fun check(w: Int, label: String, setup: (FakeLiveControl, LiveLayoutState) -> Unit) {
            val fake = FakeLiveControl()
            val s = live(fake)
            val d = panel(w, s)
            setup(fake, s)
            d.until(label) { d.node(label) != null }
            d.framesUntilStill(150)
            val b = assertNotNull(d.node(label)).boundsInRoot
            assertTrue(b.right <= w + 0.5f && b.left >= 0f, "$label inside $w dp")
            d.textsFit(w)
        }
        for (w in widths) {
            check(w, "Install and turn on") { f, s -> f.companion = CompanionLayoutStatus.Missing; s.openSheet() }
            check(w, "Update and turn on") { f, s -> f.companion = CompanionLayoutStatus.Outdated; s.openSheet() }
            check(w, "Open the setting on the phone") { f, s -> f.turnOnResult = LiveState.Blocked; s.turnOn() }
            check(w, "Cancel") { _, s -> s.openSettingsAndWait() }
        }
        // Try again: a short wait limit stands in for the 2 minutes.
        for (w in widths) {
            val s = LiveLayoutState(FakeLiveControl(), scope, pollMs = 10, waitLimitMs = 50)
            val d = panel(w, s)
            s.openSettingsAndWait()
            d.until("Try again") { d.node("Try again") != null }
            assertNotNull(d.node("Pixel 8 didn't answer"))
            d.framesUntilStill(150)
            assertTrue(assertNotNull(d.node("Try again")).boundsInRoot.right <= w + 0.5f)
            d.textsFit(w)
        }
    }

    @Test
    fun liveChipAndMenu() {
        for (w in widths) {
            val fake = FakeLiveControl().apply { state.value = LiveState.On(28, 214) }
            val s = live(fake)
            val d = panel(w, s, lastReadAt = now - 200)
            d.until("live") { d.node("Live") != null }
            assertNotNull(d.node("updated just now · 28 ms"))
            assertNull(d.node("Make it live"), "no offer while live")
            d.click("Live")
            d.until("menu") { d.node("Live layout is on") != null }
            assertNotNull(d.node("Last read 28 ms · 214 updates since it turned on. Macros, agents and repros are using it too."))
            d.click("Turn off live layout")
            d.until("turned off") { fake.turnOffs == 1 }
        }
    }

    @Test
    fun hintCardSitsAboveTheTree() {
        val tree = ScreenTree(listOf(ScreenNode("android.widget.FrameLayout", null, null, null, Bounds(0, 0, 10, 10), "p", false, false, false, false, false, true, false, emptyList())))
        for (w in widths) {
            var fail = true
            val source = object : TreeSource {
                override suspend fun read(serial: String): ScreenTree = if (fail) throw TreeReadException("ERROR: could not get idle state.") else tree
            }
            val l = live()
            val st = InspectState("s", source, scope, shell = { "" }, deviceName = { "Pixel 8" }, live = l)
            st.setOn(InspectTool.Layout, true)
            val d = helpScene(w, 1600) { Column { InspectTab(st, w.dp, motion = false, onTap = {}, onCopy = {}) } }
            d.until("hint") { d.tagged(LIVE_HINT_TAG) != null }
            fail = false
            st.retry()
            d.until("tree") { d.tagged(INSPECT_TREE_TAG) != null }
            d.framesUntilStill(150)
            val hint = assertNotNull(d.tagged(LIVE_HINT_TAG)).boundsInRoot
            val treeBox = assertNotNull(d.tagged(INSPECT_TREE_TAG)).boundsInRoot
            assertTrue(hint.bottom <= treeBox.top, "hint ${hint.bottom} over tree ${treeBox.top} at $w")
        }
    }

    @Test
    fun aShortPanelKeepsTheButtonsOnScreen() {
        // Wider fonts (Linux) or a short window: the card's words scroll in less room, the buttons stay in the panel.
        val s = live()
        s.openSheet()
        val height = 340
        val d = helpScene(280, height) {
            Column(Modifier.fillMaxSize()) {
                LiveSourceRow(s, LayoutRead.Idle, now - 1_400, motion = false, nowMs = { now })
                LiveSheetCard(s, "Pixel 8", motion = false)
                Box(Modifier.weight(1f).fillMaxWidth())
            }
        }.also { it.frames(3) }
        d.until("sheet") { d.node("Turn on") != null }
        d.frames(3)
        for (label in listOf("Turn on", "Not now")) {
            val b = assertNotNull(d.node(label), label)
            assertTrue(b.size.height > 0 && b.boundsInRoot.height > 0f, "\"$label\" squeezed to ${b.size} (clipped ${b.boundsInRoot})")
            assertTrue(b.positionInRoot.y + b.size.height <= height + 0.5f, "\"$label\" ends at ${b.positionInRoot.y + b.size.height} in $height")
        }
    }

    @Test
    fun sheetOpensWithMotion() {
        val s = live()
        val d = panel(520, s, motion = true)
        s.openSheet()
        d.until("sheet") { d.tagged(LIVE_SHEET_TAG) != null }
        d.frames(2)
        val early = assertNotNull(d.tagged(LIVE_SHEET_TAG)).boundsInRoot.height
        d.framesUntilStill(150)
        val settled = assertNotNull(d.tagged(LIVE_SHEET_TAG)).boundsInRoot.height
        assertTrue(early > 0f, "already moving after 2 frames: $early")
        assertTrue(early < settled, "grows: $early then $settled")
    }

    @Test
    fun theInstallFailedNoteSlidesIn() {
        val fake = FakeLiveControl().apply {
            companion = com.programmersbox.scrcpyviewer.inspect.live.CompanionLayoutStatus.Missing
            installResult = false
        }
        val s = live(fake)
        val d = panel(520, s, motion = true)
        s.openSheet()
        d.until("sheet") { d.tagged(LIVE_SHEET_TAG) != null }
        d.framesUntilStill(150)
        val before = assertNotNull(d.tagged(LIVE_SHEET_TAG)).boundsInRoot.height
        s.installAndTurnOn()
        d.until("note") { d.nodeContaining("Couldn't install") != null }
        d.frames(6)
        val moving = assertNotNull(d.tagged(LIVE_SHEET_TAG)).boundsInRoot.height
        d.framesUntilStill(150)
        val after = assertNotNull(d.tagged(LIVE_SHEET_TAG)).boundsInRoot.height
        assertTrue(after > before, "the note adds height: $before then $after")
        assertTrue(moving > before && moving < after, "grows through the change: $before, $moving, $after")
    }

    @Test
    fun sheetSnapsUnderReduceMotion() {
        val s = live()
        val d = panel(520, s, motion = false)
        s.openSheet()
        d.until("sheet") { d.tagged(LIVE_SHEET_TAG) != null }
        val first = assertNotNull(d.tagged(LIVE_SHEET_TAG)).boundsInRoot.height
        d.framesUntilStill(150)
        assertEquals(first, assertNotNull(d.tagged(LIVE_SHEET_TAG)).boundsInRoot.height)
    }

    @Test
    fun wideLayoutHasNoLiveChipWithoutLive() {
        val st = InspectState("s", object : TreeSource { override suspend fun read(serial: String) = ScreenTree(emptyList()) }, scope, shell = { "" })
        st.setOn(InspectTool.Layout, true)
        val d = helpScene(1000, 1000) { Column { InspectTab(st, 1000.dp, motion = false, onTap = {}, onCopy = {}) } }
        d.frames(5)
        assertNull(d.tagged(LIVE_CHIP_TAG))
        assertNull(d.node("Make it live"))
    }
}
